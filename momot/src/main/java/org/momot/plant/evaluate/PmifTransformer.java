// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.epsilon.common.parse.problem.ParseProblem;
import org.eclipse.epsilon.emc.emf.InMemoryEmfModel;
import org.eclipse.epsilon.eol.exceptions.EolRuntimeException;
import org.eclipse.epsilon.etl.EtlModule;
import org.eclipse.epsilon.etl.execute.context.EtlContext;
import org.momot.plant.model.CaexModels;

/**
 * Runs the public {@code transformations/aml2pmif.etl}, read in place from the repository root
 * (Principle III), on a CAEX model in memory (research.md R-8, FR-022).
 *
 * <p>The script is parsed from its file, so that its {@code import "aml2pmif-checks.eol"} resolves
 * next to it. Each {@link #transform(Resource)} runs it with a fresh {@link EtlContext} on two
 * {@link InMemoryEmfModel}s: {@code CAEX} (the given model, never stored) and {@code PMIF} (an empty
 * resource typed by {@code metamodels/pmif.ecore}, never saved). The script's output and warnings
 * (the {@code WARNING:} lines) go to a buffer, not to the console.
 *
 * <p><b>One parsed module per run</b>, the fallback of research.md R-8: in Epsilon 2.9.0 a parsed
 * {@link EtlModule} run a second time, even with a fresh {@link EtlContext} and with Epsilon's
 * caching off, leaves the objects of the second run outside its {@code QueuingNetworkModel} (found
 * by the determinism test of T006). The constructor parses the script once only to fail fast on a
 * missing or broken file.
 *
 * <p>Both Epsilon models are created with {@code expand} and {@code caching} off. With
 * {@code expand} on, {@code X.all} would span every resource of the shared resource set (other
 * candidates, copies, the catalogue). With {@code caching} on, Epsilon 2.9.0 answered
 * {@code X.all} of a new model with objects of an earlier model of the same resource set (found by
 * T006: a copy saw the {@code CAEXFile} of its source and failed with "Property 'schemaVersion' not
 * found").
 *
 * <p>Not thread-safe: each run adds a resource to the resource set of the {@link CaexModels} it is
 * given, so threads need an instance each, on a {@link CaexModels} each.
 */
public final class PmifTransformer {

    /** The public transformation rejected the model; the message is the public one, as is. */
    public static final class TransformException extends Exception {
        private static final long serialVersionUID = 1L;

        TransformException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final AtomicLong RUNS = new AtomicLong();

    private final CaexModels models;
    private final Path script;
    private String lastOutput = "";

    /**
     * Parses {@code transformations/aml2pmif.etl} of {@link CaexModels#repoRoot()}.
     *
     * @throws IllegalStateException if the script is missing or does not parse
     */
    public PmifTransformer(CaexModels models) {
        this(models, CaexModels.repoRoot().resolve("transformations/aml2pmif.etl"));
    }

    /**
     * Checks that the given ETL script exists and parses.
     *
     * @throws IllegalStateException if the script is missing or does not parse
     */
    public PmifTransformer(CaexModels models, Path script) {
        this.models = models;
        this.script = script.toAbsolutePath().normalize();
        parse();
    }

    /** A new module parsed from {@link #script}. */
    private EtlModule parse() {
        if (!Files.isRegularFile(script)) {
            throw new IllegalStateException("cannot read script '" + script + "': file not found");
        }
        EtlModule module = new EtlModule();
        boolean parsed;
        try {
            parsed = module.parse(script.toFile());
        } catch (Exception e) {
            throw new IllegalStateException("cannot parse script '" + script + "': " + e.getMessage(), e);
        }
        for (ParseProblem problem : module.getParseProblems()) {
            if (problem.getSeverity() == ParseProblem.ERROR) {
                throw new IllegalStateException("cannot parse script '" + script + "': line " + problem.getLine()
                        + ":" + problem.getColumn() + ": " + problem.getReason());
            }
        }
        if (!parsed) {
            throw new IllegalStateException("cannot parse script '" + script + "'");
        }
        return module;
    }

    /**
     * Transforms a CAEX model (a translated model or a model of the public chain) to PMIF. The CAEX
     * model is only read.
     *
     * @return the {@code QueuingNetworkModel}, in a resource of its own outside every resource set
     * @throws TransformException if the public checks or rules reject the model; the message is the
     *     public one (for a {@code throw} of the script, its first line)
     */
    public EObject transform(Resource caex) throws TransformException {
        EtlModule module = parse();
        Resource pmif = models.metamodels().resourceSet()
                .createResource(URI.createURI("memory:/pmif-" + RUNS.incrementAndGet() + ".xmi"));
        InMemoryEmfModel caexModel = model("CAEX", caex, models.caexPackages());
        InMemoryEmfModel pmifModel = model("PMIF", pmif, models.pmifPackages());

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream messages = new PrintStream(buffer, true, StandardCharsets.UTF_8);
        EtlContext context = new EtlContext();
        context.setOutputStream(messages);
        context.setWarningStream(messages);
        context.setErrorStream(messages);
        context.getModelRepository().addModel(caexModel);
        context.getModelRepository().addModel(pmifModel);
        // Also gives the imported aml2pmif-checks.eol the new context (EolModule.setContext).
        module.setContext(context);
        try {
            module.execute();
        } catch (EolRuntimeException e) {
            throw new TransformException(reasonOf(e), e);
        } finally {
            // The PMIF resource is in the shared set only while Epsilon fills it: models of earlier
            // runs must not pile up there.
            models.metamodels().resourceSet().getResources().remove(pmif);
            messages.flush();
            lastOutput = buffer.toString(StandardCharsets.UTF_8);
        }
        if (pmif.getContents().size() != 1) {
            throw new IllegalStateException(script + " produced " + pmif.getContents().size()
                    + " PMIF roots instead of one");
        }
        return pmif.getContents().get(0);
    }

    /** What the last run printed (output and {@code WARNING:} lines), empty if nothing. */
    public String lastOutput() {
        return lastOutput;
    }

    private static InMemoryEmfModel model(String name, Resource resource, List<EPackage> packages) {
        InMemoryEmfModel model = new InMemoryEmfModel(name, resource, packages);
        model.setStoredOnDisposal(false);
        model.setExpand(false);
        model.setCachingEnabled(false);
        return model;
    }

    /**
     * The first line of the message thrown by the script, or of the runtime error's reason, without
     * the EOL stack trace (as the public runner reports it).
     */
    private static String reasonOf(EolRuntimeException e) {
        String reason = e.getReason();
        if (reason == null || reason.isBlank()) {
            reason = e.getMessage();
        }
        if (reason == null) {
            return e.getClass().getSimpleName();
        }
        return reason.lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst()
                .orElse(e.getClass().getSimpleName());
    }
}
