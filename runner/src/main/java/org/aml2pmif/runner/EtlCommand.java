// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.epsilon.common.parse.problem.ParseProblem;
import org.eclipse.epsilon.emc.emf.InMemoryEmfModel;
import org.eclipse.epsilon.emc.plainxml.PlainXmlModel;
import org.eclipse.epsilon.eol.exceptions.EolRuntimeException;
import org.eclipse.epsilon.eol.exceptions.models.EolModelLoadingException;
import org.eclipse.epsilon.eol.execute.context.IEolContext;
import org.eclipse.epsilon.eol.execute.context.Variable;
import org.eclipse.epsilon.eol.models.IModel;
import org.eclipse.epsilon.etl.EtlModule;
import org.w3c.dom.Document;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;

/**
 * The {@code etl} sub-command (contracts/runner-cli.md §etl, research R-2/R-3).
 *
 * <ul>
 *   <li>{@code emf} sources are loaded into the {@link Metamodels} resource set and wrapped as
 *       read-only {@link InMemoryEmfModel}s (never stored); {@code xml} sources are parsed by the
 *       runner and wrapped as {@link PlainXmlModel}s;
 *   <li>{@code xml} targets start as an empty DOM document; children are saved in the order the
 *       script appended them (the order {@code pmif2jsim.etl} relies on);
 *   <li>targets are created empty and saved only after the whole run succeeded: every target is
 *       first serialised in memory, then written, so a failing run leaves no partial target file;
 *   <li>{@code --param NAME=VALUE} pairs are EOL global read-only String variables;
 *   <li>{@code println}/{@code errln} go to the given stdout/stderr;
 *   <li>any failure (load, parse, EOL {@code throw}, runtime error, save) returns exit code 1 with
 *       a first stderr line {@code ERROR: <message>} and no stack trace.
 * </ul>
 */
public final class EtlCommand {

    /** Exit code of a successful run. */
    public static final int OK = 0;
    /** Exit code of a load, parse, ETL runtime, EOL {@code throw} or save failure. */
    public static final int FAILED = 1;

    private final PrintStream out;
    private final PrintStream err;

    /** Creates the command writing script output and errors to the given streams. */
    public EtlCommand(PrintStream out, PrintStream err) {
        this.out = out;
        this.err = err;
    }

    /**
     * Runs an ETL script.
     *
     * @param script the {@code .etl} file
     * @param sources models loaded before the run, read-only
     * @param targets models created empty and saved after a successful run
     * @param params EOL global String variables
     * @return {@link #OK} or {@link #FAILED}
     */
    public int run(Path script, List<ModelSpec> sources, List<ModelSpec> targets, Map<String, String> params) {
        EtlModule module = new EtlModule();
        try {
            parse(module, script);
            Metamodels metamodels = new Metamodels();
            Map<Path, List<EPackage>> loadedMetamodels = new HashMap<>();
            IEolContext context = module.getContext();
            context.setOutputStream(out);
            context.setErrorStream(err);
            context.setWarningStream(err);

            Map<ModelSpec, Serializer> targetResources = new LinkedHashMap<>();
            // Epsilon's ModelRepository returns the first model of a given name: a target named as a
            // source would silently receive nothing while the script writes into the source.
            Set<String> names = new HashSet<>();
            for (ModelSpec spec : concat(sources, targets)) {
                if (!names.add(spec.name())) {
                    throw new Failure("duplicate model name '" + spec.name() + "'");
                }
            }
            Set<Path> sourcePaths = new HashSet<>();
            for (ModelSpec source : sources) {
                sourcePaths.add(source.path().toAbsolutePath().normalize());
            }
            Set<Path> targetPaths = new HashSet<>();
            for (ModelSpec target : targets) {
                Path normalized = target.path().toAbsolutePath().normalize();
                if (sourcePaths.contains(normalized)) {
                    throw new Failure("target '" + target.name() + "' would overwrite the source file '"
                            + target.path() + "'");
                }
                if (!targetPaths.add(normalized)) {
                    throw new Failure("target '" + target.name() + "': file '" + target.path()
                            + "' is already the file of another target");
                }
            }
            for (ModelSpec source : sources) {
                if (source.kind() == ModelSpec.Kind.XML) {
                    context.getModelRepository().addModel(xmlSource(source));
                } else {
                    List<EPackage> packages = metamodel(metamodels, loadedMetamodels, source);
                    Resource resource = metamodels.loadModel(source.path());
                    context.getModelRepository().addModel(wrap(source, resource, packages));
                }
            }
            for (ModelSpec target : targets) {
                if (target.kind() == ModelSpec.Kind.XML) {
                    PlainXmlModel model = xmlTarget(target);
                    targetResources.put(target, bytes -> writeXml(model.getDocument(), bytes));
                    context.getModelRepository().addModel(model);
                } else {
                    List<EPackage> packages = metamodel(metamodels, loadedMetamodels, target);
                    Resource resource = metamodels.createModel(target.path());
                    targetResources.put(target, bytes -> resource.save(bytes, null));
                    context.getModelRepository().addModel(wrap(target, resource, packages));
                }
            }
            for (Map.Entry<String, String> param : params.entrySet()) {
                context.getFrameStack().putGlobal(Variable.createReadOnlyVariable(param.getKey(), param.getValue()));
            }

            module.execute();
            save(targetResources);
            return OK;
        } catch (Failure e) {
            return fail(e.getMessage());
        } catch (Metamodels.LoadException e) {
            return fail(e.getMessage());
        } catch (EolRuntimeException e) {
            return fail(reasonOf(e));
        } catch (Exception e) {
            return fail(messageOf(e));
        } catch (StackOverflowError e) {
            // Unbounded recursion in the script: still an ERROR line, not a JVM stack trace.
            return fail("stack overflow while running script '" + script + "'");
        } finally {
            try {
                module.getContext().getModelRepository().dispose();
            } catch (RuntimeException e) {
                // Targets are already saved (or the run already failed); disposal must not
                // replace the exit code with an uncaught exception.
            }
            out.flush();
            err.flush();
        }
    }

    private static void parse(EtlModule module, Path script) throws Failure {
        if (!Files.isRegularFile(script)) {
            throw new Failure("cannot read script '" + script + "': file not found");
        }
        boolean parsed;
        try {
            parsed = module.parse(script.toFile());
        } catch (Exception e) {
            throw new Failure("cannot parse script '" + script + "': " + messageOf(e));
        }
        List<ParseProblem> problems = module.getParseProblems();
        if (!parsed || problems.stream().anyMatch(p -> p.getSeverity() == ParseProblem.ERROR)) {
            ParseProblem first = problems.stream().filter(p -> p.getSeverity() == ParseProblem.ERROR)
                    .findFirst().orElse(null);
            String detail = first == null ? "syntax error"
                    : "line " + first.getLine() + ":" + first.getColumn() + ": " + first.getReason();
            throw new Failure("cannot parse script '" + script + "': " + detail);
        }
    }

    private static List<ModelSpec> concat(List<ModelSpec> a, List<ModelSpec> b) {
        List<ModelSpec> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }

    /** A read-only plain XML source, parsed before the run; parse errors name the file. */
    private static PlainXmlModel xmlSource(ModelSpec spec) throws Failure {
        Path path = spec.path();
        if (!Files.isRegularFile(path)) {
            throw new Failure("cannot load '" + path + "': file not found");
        }
        Document document;
        try {
            document = newDocumentBuilder().parse(path.toFile());
        } catch (SAXParseException e) {
            throw new Failure("cannot load '" + path + "': line " + e.getLineNumber() + ":" + e.getColumnNumber()
                    + ": " + messageOf(e));
        } catch (Exception e) {
            throw new Failure("cannot load '" + path + "': " + messageOf(e));
        }
        return xmlModel(spec, document);
    }

    /** An empty plain XML target: the script sets the root element with {@code NAME.root = e}. */
    private static PlainXmlModel xmlTarget(ModelSpec spec) throws Failure {
        try {
            return xmlModel(spec, newDocumentBuilder().newDocument());
        } catch (ParserConfigurationException e) {
            throw new Failure("model '" + spec.name() + "': " + messageOf(e));
        }
    }

    private static PlainXmlModel xmlModel(ModelSpec spec, Document parsed) throws Failure {
        // PlainXmlModel parses with the JDK's default error handler, which prints "[Fatal Error]"
        // to System.err before the ERROR line: the runner parses the document itself instead.
        PlainXmlModel model = new PlainXmlModel() {
            @Override
            protected synchronized void loadModel() {
                // inside this subclass the bare name `document` is the inherited field
                this.document = parsed;
            }
        };
        model.setName(spec.name());
        model.setFile(spec.path().toFile());
        model.setReadOnLoad(true);
        // The runner saves targets itself after a successful run; sources are never stored.
        model.setStoredOnDisposal(false);
        try {
            model.load();
        } catch (EolModelLoadingException e) {
            throw new Failure("cannot load '" + spec.path() + "': " + messageOf(e));
        }
        return model;
    }

    private static DocumentBuilder newDocumentBuilder() throws ParserConfigurationException {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // No DOCTYPE in the chain's XML: refuse it rather than resolve external entities.
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new ErrorHandler() {
            @Override
            public void warning(SAXParseException e) {
                // not an error: a well-formed document still loads
            }

            @Override
            public void error(SAXParseException e) throws SAXException {
                throw e;
            }

            @Override
            public void fatalError(SAXParseException e) throws SAXException {
                throw e;
            }
        });
        return builder;
    }

    /** Serialises a DOM document as indented UTF-8 XML, keeping the children's order. */
    private static void writeXml(Document document, OutputStream bytes) throws Exception {
        if (document.getDocumentElement() == null) {
            throw new IllegalStateException("the script set no root element (use '<model>.root = e')");
        }
        Transformer transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
        transformer.transform(new DOMSource(document), new StreamResult(bytes));
    }

    /** Loads each {@code .ecore} once per run, so sources and targets share the same EClasses. */
    private static List<EPackage> metamodel(Metamodels metamodels, Map<Path, List<EPackage>> loaded, ModelSpec spec)
            throws Metamodels.LoadException {
        Path key = spec.metamodel().toAbsolutePath().normalize();
        List<EPackage> packages = loaded.get(key);
        if (packages == null) {
            packages = withSubpackages(metamodels.loadMetamodel(key));
            loaded.put(key, packages);
        }
        return packages;
    }

    private static List<EPackage> withSubpackages(List<EPackage> roots) {
        List<EPackage> all = new ArrayList<>();
        for (EPackage root : roots) {
            all.add(root);
            all.addAll(withSubpackages(root.getESubpackages()));
        }
        return all;
    }

    private static IModel wrap(ModelSpec spec, Resource resource, List<EPackage> packages) {
        InMemoryEmfModel model = new InMemoryEmfModel(spec.name(), resource, packages);
        // The runner saves targets itself after a successful run; sources are never stored.
        model.setStoredOnDisposal(false);
        return model;
    }

    /** Serialises every target in memory first, then writes the files (no partial target). */
    private static void save(Map<ModelSpec, Serializer> targets) throws Failure {
        Map<Path, byte[]> contents = new LinkedHashMap<>();
        for (Map.Entry<ModelSpec, Serializer> target : targets.entrySet()) {
            Path path = target.getKey().path();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try {
                target.getValue().writeTo(bytes);
            } catch (Exception e) {
                throw new Failure("cannot save '" + path + "': " + messageOf(e));
            }
            contents.put(path, bytes.toByteArray());
        }
        // Write every target to a temporary sibling first, then move each into place, so an I/O
        // error while writing (disk full, permissions) never leaves a truncated target file.
        Map<Path, Path> staged = new LinkedHashMap<>();
        try {
            for (Map.Entry<Path, byte[]> file : contents.entrySet()) {
                Path path = file.getKey().toAbsolutePath();
                try {
                    Files.createDirectories(path.getParent());
                    Path tmp = Files.createTempFile(path.getParent(), "." + path.getFileName(), ".tmp");
                    staged.put(tmp, path);
                    Files.write(tmp, file.getValue());
                } catch (Exception e) {
                    throw new Failure("cannot save '" + file.getKey() + "': " + messageOf(e));
                }
            }
            for (Map.Entry<Path, Path> file : staged.entrySet()) {
                try {
                    move(file.getKey(), file.getValue());
                } catch (Exception e) {
                    throw new Failure("cannot save '" + file.getValue() + "': " + messageOf(e));
                }
            }
        } finally {
            for (Path tmp : staged.keySet()) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (Exception e) {
                    // best effort: a leftover temporary file is not a target file
                }
            }
        }
    }

    private static void move(Path from, Path to) throws java.io.IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private int fail(String message) {
        err.println("ERROR: " + message);
        return FAILED;
    }

    /** The message thrown by the script (or the runtime error's reason), without stack trace. */
    private static String reasonOf(EolRuntimeException e) {
        String reason = e.getReason();
        return reason == null || reason.isBlank() ? messageOf(e) : reason;
    }

    /**
     * The first line of the innermost meaningful message: an {@link EolRuntimeException}'s
     * {@code getMessage()} appends the EOL stack trace ({@code \tat (file@line:col)}) after a line
     * break, which must not reach the {@code ERROR:} line.
     */
    private static String messageOf(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t && (t.getMessage() == null || t.getMessage().isBlank())) {
            t = t.getCause();
        }
        String message = t instanceof EolRuntimeException eol && eol.getReason() != null && !eol.getReason().isBlank()
                ? eol.getReason() : t.getMessage();
        if (message != null) {
            message = message.lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst().orElse("");
        }
        return message == null || message.isBlank() ? t.getClass().getSimpleName() : message;
    }

    /** Writes a target model's content (EMF resource or XML document) to a stream. */
    @FunctionalInterface
    private interface Serializer {
        void writeTo(OutputStream bytes) throws Exception;
    }

    /** A failure detected by the runner itself, reported as {@code ERROR: <message>}. */
    private static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;

        Failure(String message) {
            super(message);
        }
    }
}
