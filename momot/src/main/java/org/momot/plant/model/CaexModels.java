// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.aml2pmif.runner.Metamodels;
import org.aml2pmif.runner.Metamodels.LoadException;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.ecore.xmi.XMLResource;
import org.eclipse.emf.henshin.model.Module;
import org.eclipse.emf.henshin.model.resource.HenshinResourceSet;

/**
 * Access to CAEX 3.0 models, the PMIF metamodel and the Henshin rules, all on one set of
 * {@link EPackage} instances (research.md R-4).
 *
 * <p>It wraps the public {@link Metamodels} of the public runner, reused in place (Principle III):
 * one instance loads {@code inputs/CAEX30.ecore} and {@code metamodels/pmif.ecore} of the
 * repository root once, with the public in-memory completions, and reads and writes {@code .aml}
 * files with ExtendedMetaData. The repository root is the system property {@code momot.repo.root}
 * (set by the POM for the tests and by the launchers for {@code java}), never a hard-coded path.
 *
 * <p>The Henshin module {@code plant.henshin} is read from the <b>main classpath</b>, as the resource
 * {@value #RULES_RESOURCE}: the POM declares {@code src/main/henshin/} as a resource folder, so the
 * file is copied to {@code target/classes/}, which the tests and the launchers
 * ({@code -cp target/classes:...}) both have on their classpath, whatever the caller's directory.
 *
 * <p>Not thread-safe: one instance per thread.
 */
public final class CaexModels {

    /** Namespace of CAEX 3.0, the {@code nsURI} under which the CAEX package is registered. */
    public static final String CAEX_NS = "http://www.dke.de/CAEX/300";

    /** The Henshin module on the main classpath (copied from {@code src/main/henshin/}). */
    public static final String RULES_RESOURCE = "/plant.henshin";

    /** System property naming the repository root, i.e. the folder holding the public chain. */
    public static final String REPO_ROOT_PROPERTY = "momot.repo.root";

    private static final AtomicLong COPIES = new AtomicLong();

    private final Metamodels metamodels = new Metamodels();
    private final List<EPackage> caexPackages;
    private final List<EPackage> pmifPackages;
    private final EPackage caexPackage;
    private HenshinResourceSet henshinResourceSet;
    private Module rules;

    /** Loads both metamodels from the repository root of {@link #repoRoot()}. */
    public CaexModels() throws LoadException {
        this(repoRoot());
    }

    /** Loads {@code inputs/CAEX30.ecore} and {@code metamodels/pmif.ecore} of {@code repoRoot}. */
    public CaexModels(Path repoRoot) throws LoadException {
        caexPackages = withSubpackages(metamodels.loadMetamodel(repoRoot.resolve("inputs/CAEX30.ecore")));
        pmifPackages = withSubpackages(metamodels.loadMetamodel(repoRoot.resolve("metamodels/pmif.ecore")));
        caexPackage = metamodels.resourceSet().getPackageRegistry().getEPackage(CAEX_NS);
        if (caexPackage == null) {
            throw new IllegalStateException("CAEX30.ecore holds no package " + CAEX_NS);
        }
    }

    /**
     * The repository root, from the system property {@value #REPO_ROOT_PROPERTY}.
     *
     * @throws IllegalStateException if the property is not set
     */
    public static Path repoRoot() {
        String root = System.getProperty(REPO_ROOT_PROPERTY);
        if (root == null || root.isBlank()) {
            throw new IllegalStateException("system property " + REPO_ROOT_PROPERTY + " is not set");
        }
        return Path.of(root).toAbsolutePath().normalize();
    }

    /** The public {@link Metamodels}, whose resource set holds every model read or copied here. */
    public Metamodels metamodels() {
        return metamodels;
    }

    /** The CAEX 3.0 package (nsURI {@value #CAEX_NS}). */
    public EPackage caexPackage() {
        return caexPackage;
    }

    /** The packages of {@code CAEX30.ecore} with their sub-packages (for Epsilon models). */
    public List<EPackage> caexPackages() {
        return caexPackages;
    }

    /** The packages of {@code pmif.ecore} with their sub-packages (for Epsilon models). */
    public List<EPackage> pmifPackages() {
        return pmifPackages;
    }

    /**
     * Reads an {@code .aml} file into the shared resource set.
     *
     * @throws LoadException if the file is missing or cannot be parsed (the message names the file)
     */
    public Resource read(Path aml) throws LoadException {
        return metamodels.loadModel(aml);
    }

    /**
     * Writes a model to an {@code .aml} file (parent folders created), as CAEX 3.0 XML with
     * ExtendedMetaData. The model keeps its own URI and resource: only the file is written.
     */
    public void write(Resource model, Path aml) throws IOException {
        Path file = aml.toAbsolutePath().normalize();
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        // A resource of the .aml factory, used only for its save options (ExtendedMetaData bound to
        // the shared registry); it is never added to the resource set. The factory is looked up by
        // the extension aml, not by the target's name, so that any file name gets CAEX 3.0 XML.
        URI target = URI.createFileURI(file.toString());
        Resource.Factory amlFactory = (Resource.Factory) metamodels.resourceSet().getResourceFactoryRegistry()
                .getExtensionToFactoryMap().get("aml");
        XMLResource format = (XMLResource) amlFactory.createResource(target);
        Map<Object, Object> options = new HashMap<>(format.getDefaultSaveOptions());
        boolean written = false;
        try (OutputStream out = Files.newOutputStream(file)) {
            model.save(out, options);
            written = true;
        } finally {
            if (!written) {
                // No truncated or half-written .aml is left behind for a later read.
                Files.deleteIfExists(file);
            }
        }
    }

    /**
     * A deep copy of {@code model} in a fresh {@code .aml} resource of the shared resource set, with
     * a URI of its own ({@code memory:/copy-<n>.aml}). Every reference between objects of the model
     * points, in the copy, to the copied object. Call {@link #discard(Resource)} when it is no
     * longer needed.
     */
    public Resource copy(Resource model) {
        return copy(model.getContents());
    }

    /**
     * A deep copy of {@code roots} (the contents of a model, for example the roots of a Henshin
     * {@code EGraph} built on one) in a fresh {@code .aml} resource, as {@link #copy(Resource)}.
     */
    public Resource copy(Collection<? extends EObject> roots) {
        URI uri = URI.createURI("memory:/copy-" + COPIES.incrementAndGet() + ".aml");
        Resource copy = metamodels.resourceSet().createResource(uri);
        Collection<? extends EObject> contents = EcoreUtil.copyAll(roots);
        copy.getContents().addAll(contents);
        return copy;
    }

    /** Removes a model read or copied here from the shared resource set. */
    public void discard(Resource model) {
        ResourceSet resourceSet = model.getResourceSet();
        if (resourceSet != null) {
            resourceSet.getResources().remove(model);
        }
    }

    /** The {@code CAEXFile} of a model read from an {@code .aml} file (child of the document root). */
    public static EObject caexFile(Resource model) {
        if (model.getContents().isEmpty()) {
            throw new IllegalArgumentException("empty model " + model.getURI());
        }
        EObject root = model.getContents().get(0);
        if (root.eClass().getName().equals("CAEXFile")) {
            return root;
        }
        for (EObject child : root.eContents()) {
            if (child.eClass().getName().equals("CAEXFile")) {
                return child;
            }
        }
        throw new IllegalArgumentException("no CAEXFile in " + model.getURI());
    }

    /** A {@link HenshinResourceSet} whose package registry holds the CAEX package of this instance. */
    public HenshinResourceSet henshinResourceSet() {
        if (henshinResourceSet == null) {
            henshinResourceSet = new HenshinResourceSet();
            for (EPackage p : caexPackages) {
                henshinResourceSet.getPackageRegistry().put(p.getNsURI(), p);
            }
        }
        return henshinResourceSet;
    }

    /**
     * The module {@code plant.henshin}, loaded once from the main classpath
     * ({@value #RULES_RESOURCE}) into {@link #henshinResourceSet()}.
     *
     * @throws IllegalStateException if the resource is not on the classpath
     */
    public Module loadRules() {
        if (rules == null) {
            URL url = CaexModels.class.getResource(RULES_RESOURCE);
            if (url == null) {
                throw new IllegalStateException(RULES_RESOURCE + " is not on the classpath (build with scripts/check.sh)");
            }
            URI uri;
            try {
                uri = url.getProtocol().equals("file")
                        ? URI.createFileURI(Path.of(url.toURI()).toString())
                        : URI.createURI(url.toString());
            } catch (URISyntaxException e) {
                throw new IllegalStateException("bad URL of " + RULES_RESOURCE + ": " + url, e);
            }
            rules = henshinResourceSet().getModule(uri, false);
            if (rules == null) {
                throw new IllegalStateException("no Henshin module in " + url);
            }
        }
        return rules;
    }

    private static List<EPackage> withSubpackages(List<EPackage> roots) {
        List<EPackage> all = new ArrayList<>();
        for (EPackage root : roots) {
            all.add(root);
            all.addAll(withSubpackages(root.getESubpackages()));
        }
        return List.copyOf(all);
    }
}
