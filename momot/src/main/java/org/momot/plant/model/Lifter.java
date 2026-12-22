// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.aml2pmif.runner.Metamodels.LoadException;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;

/**
 * Reads a model as a model with catalogue (spec.md US4, FR-007, FR-008, A-4, data-model.md §1.5 "Lifting").
 *
 * <p>A <b>public-chain model</b> is lifted on a copy: every step's {@code ServiceTime} is renamed
 * {@code Work} (value and unit kept), a copy of the {@value CatalogueModels#CATALOGUE} of the default
 * catalogue ({@value #CATALOGUE_RESOURCE}, FR-006) is added, and every resource refers to the
 * standard class of its kind, the kind being the resource name (A-4):
 * {@code RefBaseSystemUnitPath = "MachineCatalogue/<Kind with spaces as _>_Standard"}. The input
 * is never changed. A <b>model with catalogue</b> is validated and returned as it is (FR-008). A <b>mixed</b> or
 * invalid model is rejected with an {@link IllegalArgumentException} whose message is the cause,
 * naming the element (contracts/optimize-cli.md "input rejected: &lt;cause&gt;").
 */
public final class Lifter {

    /** The default catalogue on the main classpath (copied from {@code src/main/resources/}). */
    public static final String CATALOGUE_RESOURCE = "/catalogue/default-catalogue.aml";

    /** Report of a lifted public-chain model (contracts/optimize-cli.md). */
    public static final String LIFTED = "lifted (default catalogue)";

    /** Report of a model with catalogue used as it is (contracts/optimize-cli.md). */
    public static final String WITH_CATALOGUE = "model with catalogue";

    /**
     * The result of {@link #toCatalogueModel(Resource)}.
     *
     * @param model the model with catalogue: a new resource when lifted (to be discarded by the caller), else the
     *     input itself
     * @param report {@link #LIFTED} or {@link #WITH_CATALOGUE}
     */
    public record Lifted(Resource model, String report) {
    }

    private final CaexModels models;
    private final EObject catalogue;
    /** Kind → name of its standard class, from the default catalogue. */
    private final Map<String, String> standardClasses = new LinkedHashMap<>();

    /**
     * Reads the default catalogue once into the resource set of {@code models}.
     *
     * @throws LoadException if the catalogue cannot be read
     * @throws IllegalStateException if it is not on the classpath as a file
     */
    public Lifter(CaexModels models) throws LoadException {
        this.models = models;
        URL url = Lifter.class.getResource(CATALOGUE_RESOURCE);
        if (url == null || !url.getProtocol().equals("file")) {
            throw new IllegalStateException(CATALOGUE_RESOURCE + " is not on the classpath as a file: " + url
                    + " (build with scripts/check.sh)");
        }
        Resource file;
        try {
            file = models.read(Path.of(url.toURI()));
        } catch (URISyntaxException e) {
            throw new IllegalStateException("bad URL of " + CATALOGUE_RESOURCE + ": " + url, e);
        }
        try {
            catalogue = CatalogueModels.catalogue(file);
            if (catalogue == null) {
                throw new IllegalStateException(CATALOGUE_RESOURCE + " holds no " + CatalogueModels.CATALOGUE);
            }
            for (EObject c : CatalogueModels.list(catalogue, "systemUnitClass")) {
                EObject kind = CatalogueModels.attribute(c, "Kind");
                String name = CatalogueModels.name(c);
                if (kind != null && CatalogueModels.get(kind, "value") instanceof String k
                        && name.equals(k.strip().replace(' ', '_') + "_Standard")) {
                    standardClasses.put(k.strip(), name);
                }
            }
            // Detach the library from its file, which is then dropped from the resource set.
            EcoreUtil.remove(catalogue);
        } finally {
            models.discard(file);
        }
    }

    /**
     * Reads {@code model} as a model with catalogue.
     *
     * @return the lifted copy ({@link #LIFTED}) for a public-chain model, {@code model} itself
     *     ({@link #WITH_CATALOGUE}) for a valid model with catalogue
     * @throws IllegalArgumentException for a mixed model, a resource whose kind is not in the default
     *     catalogue, or an invalid model with catalogue; the message names the first offending element
     */
    public Lifted toCatalogueModel(Resource model) {
        CatalogueModels.Classification c = CatalogueModels.classify(model);
        switch (c.kind()) {
            case MIXED:
                throw new IllegalArgumentException(c.message());
            case CATALOGUE:
                requireValid(CatalogueModels.validate(model));
                return new Lifted(model, WITH_CATALOGUE);
            default:
                return new Lifted(lift(model), LIFTED);
        }
    }

    private Resource lift(Resource model) {
        Map<EObject, String> paths = new LinkedHashMap<>();
        for (EObject r : CatalogueModels.resources(model)) {
            String standard = standardClasses.get(CatalogueModels.name(r).strip());
            if (standard == null) {
                throw new IllegalArgumentException("resource '" + CatalogueModels.name(r) + "': kind not in the default catalogue");
            }
            paths.put(r, CatalogueModels.CATALOGUE + "/" + standard);
        }
        Resource d = models.copy(model);
        try {
            for (EObject step : CatalogueModels.steps(d)) {
                CatalogueModels.set(CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME), "name", CatalogueModels.WORK);
            }
            CatalogueModels.list(CaexModels.caexFile(d), "systemUnitClassLib").add(EcoreUtil.copy(catalogue));
            List<EObject> resources = CatalogueModels.resources(d);
            int i = 0;
            for (String path : paths.values()) {
                EObject r = resources.get(i++);
                CatalogueModels.set(r, "refBaseSystemUnitPath", path);
                // A stale edge would win over the path (CatalogueModels.classOf); the lifted model is unbound.
                r.eUnset(r.eClass().getEStructuralFeature("baseSystemUnit"));
            }
            requireValid(CatalogueModels.validate(d));
            return d;
        } catch (RuntimeException e) {
            models.discard(d);
            throw e;
        }
    }

    private static void requireValid(List<String> errors) {
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(String.join("; ", errors));
        }
    }
}
