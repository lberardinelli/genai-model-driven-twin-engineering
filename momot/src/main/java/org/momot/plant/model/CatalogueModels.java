// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;

/**
 * Models with catalogue: classification, validation and binding of resources to their catalogue class
 * (data-model.md §1.5, research.md R-5, R-6).
 *
 * <p>A <b>model with catalogue</b> has one {@code SystemUnitClassLib} {@value #CATALOGUE}; each resource names
 * its class with {@code RefBaseSystemUnitPath="MachineCatalogue/<Class>"}; each step has
 * {@code Work} and no {@code ServiceTime} (data-model.md §1.1–§1.3). A <b>public-chain model</b> has
 * no catalogue and every step has {@code ServiceTime} and no {@code Work}. Anything else is
 * <b>mixed</b> (spec.md edge case "Mixed input").
 *
 * <p>In memory the rules match the CAEX edge {@code InternalElement.baseSystemUnit}, not the path
 * (R-5): {@link #bind(Resource)} sets the edge from the path, {@link #unbind(Resource)} writes the
 * path from the edge and clears the edge, so no {@code .aml} written carries the edge.
 *
 * <p>Resources and steps are those of the instance hierarchies, in document order. Elements are read
 * reflectively (features by name), as everywhere in this project.
 */
public final class CatalogueModels {

    /** Name of the library of machine classes (data-model.md §1.1). */
    public static final String CATALOGUE = "MachineCatalogue";

    /** Attribute marking a twin, valued with the ID of its input resource (A-7, R-6). */
    public static final String MARKER = "AddedBySearch";

    /** Attribute of a step in a model with catalogue (data-model.md §1.3). */
    public static final String WORK = "Work";

    /** Attribute of a step in a public-chain or translated model (data-model.md §1.3). */
    public static final String SERVICE_TIME = "ServiceTime";

    /** Role requirement of a resource (data-model.md §1.2). */
    public static final String RESOURCE_ROLE = "PPRRoleClassLib/Resource";

    /** Supported role class of a step (data-model.md §1.3). */
    public static final String STEP_ROLE = "PMIFRoleClassLib/ServiceRequest";

    /** The kind of a model (data-model.md §1.5). */
    public enum ModelKind {
        /** A model of the public chain, to be lifted (FR-007). */
        PUBLIC,
        /** A model with catalogue. */
        CATALOGUE,
        /** Neither: rejected, naming the first offending element. */
        MIXED
    }

    /**
     * The result of {@link #classify(Resource)}.
     *
     * @param kind the kind of the model
     * @param offendingElement for {@link ModelKind#MIXED}, the name of the first offending element;
     *     otherwise {@code null}
     * @param message for {@link ModelKind#MIXED}, the error naming that element; otherwise {@code null}
     */
    public record Classification(ModelKind kind, String offendingElement, String message) {
    }

    private CatalogueModels() {
    }

    // --- classification and validation ----------------------------------------------------------

    /**
     * Classifies a model (data-model.md §1.5). With a {@value #CATALOGUE} the model must be a model with catalogue
     * and the first step without {@code Work} or with {@code ServiceTime} is offending; without one
     * it must be a public-chain model and the first step with {@code Work} or without
     * {@code ServiceTime} is offending.
     */
    public static Classification classify(Resource model) {
        boolean hasCatalogue = !catalogues(CaexModels.caexFile(model)).isEmpty();
        for (EObject step : steps(model)) {
            boolean work = attribute(step, WORK) != null;
            boolean serviceTime = attribute(step, SERVICE_TIME) != null;
            String problem = null;
            if (hasCatalogue && serviceTime) {
                problem = "has '" + SERVICE_TIME + "' but the model has a " + CATALOGUE;
            } else if (hasCatalogue && !work) {
                problem = "has no '" + WORK + "' but the model has a " + CATALOGUE;
            } else if (!hasCatalogue && work) {
                problem = "has '" + WORK + "' but the model has no " + CATALOGUE;
            } else if (!hasCatalogue && !serviceTime) {
                problem = "has neither '" + WORK + "' nor '" + SERVICE_TIME + "'";
            }
            if (problem != null) {
                return new Classification(ModelKind.MIXED, name(step),
                        "mixed model: step '" + name(step) + "' " + problem);
            }
        }
        return new Classification(hasCatalogue ? ModelKind.CATALOGUE : ModelKind.PUBLIC, null, null);
    }

    /**
     * Validates a model with catalogue, bound or not (data-model.md §1.1–§1.3, §1.5): exactly one
     * {@value #CATALOGUE}; every class has a unique non-empty {@code Name}, a non-empty {@code Kind},
     * {@code Speed > 0} and {@code Cost >= 0}; every resource has a class (its edge, else its
     * {@code RefBaseSystemUnitPath}) in the catalogue and no {@value #MARKER}; every step has
     * {@code Work > 0} and no {@code ServiceTime}.
     *
     * @return the errors, each naming its element, in that order; empty when the model is valid
     */
    public static List<String> validate(Resource model) {
        List<String> errors = new ArrayList<>();
        List<EObject> libs = catalogues(CaexModels.caexFile(model));
        if (libs.size() != 1) {
            errors.add("model: " + libs.size() + " libraries '" + CATALOGUE + "', expected exactly one");
        }
        if (!libs.isEmpty()) {
            EObject lib = libs.get(0);
            validateClasses(lib, errors);
            for (EObject resource : resources(model)) {
                try {
                    classOf(resource, lib);
                } catch (IllegalArgumentException e) {
                    errors.add(e.getMessage());
                }
            }
        }
        for (EObject resource : resources(model)) {
            if (isTwin(resource)) {
                errors.add("resource '" + name(resource) + "': attribute '" + MARKER + "' on an input resource");
            }
        }
        for (EObject step : steps(model)) {
            EObject work = attribute(step, WORK);
            if (work == null) {
                errors.add("step '" + name(step) + "': attribute '" + WORK + "' is missing");
            } else if (!(number(work) > 0)) {
                errors.add("step '" + name(step) + "': attribute '" + WORK + "' must be > 0");
            }
            if (attribute(step, SERVICE_TIME) != null) {
                errors.add("step '" + name(step) + "': attribute '" + SERVICE_TIME + "' not allowed in a model with catalogue");
            }
        }
        return errors;
    }

    private static void validateClasses(EObject lib, List<String> errors) {
        Set<String> names = new HashSet<>();
        for (EObject c : list(lib, "systemUnitClass")) {
            String n = name(c);
            if (n.isBlank()) {
                errors.add("class in " + CATALOGUE + ": no Name");
            } else if (!names.add(n)) {
                errors.add("class '" + n + "': duplicate Name in " + CATALOGUE);
            }
            EObject kind = attribute(c, "Kind");
            if (kind == null || value(kind).isBlank()) {
                errors.add("class '" + n + "': attribute 'Kind' is missing or empty");
            }
            EObject speed = attribute(c, "Speed");
            if (speed == null || !(number(speed) > 0)) {
                errors.add("class '" + n + "': attribute 'Speed' must be > 0");
            }
            EObject cost = attribute(c, "Cost");
            if (cost == null) {
                errors.add("class '" + n + "': attribute 'Cost' is missing");
            } else if (!(number(cost) >= 0)) {
                errors.add("class '" + n + "': attribute 'Cost' must be >= 0");
            }
        }
    }

    // --- binding (R-5) ---------------------------------------------------------------------------

    /**
     * Sets {@code baseSystemUnit} of every unbound resource to the class its
     * {@code RefBaseSystemUnitPath} names. Resources already bound keep their edge (after a
     * {@code swapModel} the path is stale, the edge is not).
     *
     * @throws IllegalArgumentException naming the resource, if a path is missing or names no class
     *     of the {@value #CATALOGUE}, or if the model has no catalogue; the model is then unchanged
     *     (the edge is not transient, so a half-bound model would write it to an {@code .aml})
     */
    public static void bind(Resource model) {
        EObject lib = catalogue(model);
        if (lib == null) {
            throw new IllegalArgumentException("model: no library '" + CATALOGUE + "'");
        }
        Map<EObject, EObject> classes = new LinkedHashMap<>();
        for (EObject resource : resources(model)) {
            if (get(resource, "baseSystemUnit") == null) {
                classes.put(resource, classByPath(resource, lib));
            }
        }
        classes.forEach((resource, c) -> set(resource, "baseSystemUnit", c));
    }

    /**
     * For every element of the instance hierarchies bound to a class, writes
     * {@code RefBaseSystemUnitPath = "<lib>/<class>"} from the edge and clears the edge.
     */
    public static void unbind(Resource model) {
        for (EObject element : internalElements(model)) {
            EStructuralFeature edge = feature(element, "baseSystemUnit");
            if (element.eGet(edge) instanceof EObject c) {
                set(element, "refBaseSystemUnitPath", pathOf(c));
                element.eUnset(edge);
            }
        }
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** The resources (role requirement {@value #RESOURCE_ROLE}) of the instance hierarchies. */
    public static List<EObject> resources(Resource model) {
        List<EObject> found = new ArrayList<>();
        for (EObject e : internalElements(model)) {
            for (EObject requirement : list(e, "roleRequirements")) {
                if (RESOURCE_ROLE.equals(get(requirement, "refBaseRoleClassPath"))) {
                    found.add(e);
                    break;
                }
            }
        }
        return found;
    }

    /** The steps (supported role class {@value #STEP_ROLE}) of the instance hierarchies. */
    public static List<EObject> steps(Resource model) {
        List<EObject> found = new ArrayList<>();
        for (EObject e : internalElements(model)) {
            for (EObject role : list(e, "supportedRoleClass")) {
                if (STEP_ROLE.equals(get(role, "refRoleClassPath"))) {
                    found.add(e);
                    break;
                }
            }
        }
        return found;
    }

    /**
     * The kind of a resource: the {@code Kind} of its class, its edge when bound, else the class its
     * {@code RefBaseSystemUnitPath} names in the {@value #CATALOGUE} of its model.
     *
     * @throws IllegalArgumentException naming the resource or class, if it has no class or the class
     *     no {@code Kind}
     */
    public static String kindOf(EObject resource) {
        EObject c = classOf(resource, catalogueOf(resource));
        EObject kind = attribute(c, "Kind");
        if (kind == null || value(kind).isBlank()) {
            throw new IllegalArgumentException("class '" + name(c) + "': attribute 'Kind' is missing or empty");
        }
        return value(kind);
    }

    /** Whether a resource carries the twin marker {@value #MARKER} (A-7). */
    public static boolean isTwin(EObject resource) {
        return attribute(resource, MARKER) != null;
    }

    /** The first {@value #CATALOGUE} of a model, or {@code null}. */
    public static EObject catalogue(Resource model) {
        List<EObject> libs = catalogues(CaexModels.caexFile(model));
        return libs.isEmpty() ? null : libs.get(0);
    }

    /** The first attribute named {@code name} of a CAEX element, or {@code null}. */
    public static EObject attribute(EObject owner, String name) {
        for (EObject a : list(owner, "attribute")) {
            if (name.equals(name(a))) {
                return a;
            }
        }
        return null;
    }

    /** The {@code Name} of a CAEX element, {@code ""} when unset. */
    public static String name(EObject e) {
        Object n = get(e, "name");
        return n == null ? "" : n.toString();
    }

    /** The value of a feature, by name. */
    public static Object get(EObject e, String feature) {
        return e.eGet(feature(e, feature));
    }

    /** Sets a feature, by name. */
    public static void set(EObject e, String feature, Object value) {
        e.eSet(feature(e, feature), value);
    }

    /** A many-valued feature, by name. */
    @SuppressWarnings("unchecked")
    public static List<EObject> list(EObject e, String feature) {
        return (List<EObject>) get(e, feature);
    }

    private static EStructuralFeature feature(EObject e, String name) {
        EStructuralFeature f = e.eClass().getEStructuralFeature(name);
        if (f == null) {
            throw new IllegalArgumentException(e.eClass().getName() + " has no feature " + name);
        }
        return f;
    }

    /** Every InternalElement of the instance hierarchies, in document order. */
    private static List<EObject> internalElements(Resource model) {
        List<EObject> found = new ArrayList<>();
        for (EObject hierarchy : list(CaexModels.caexFile(model), "instanceHierarchy")) {
            for (var it = hierarchy.eAllContents(); it.hasNext();) {
                EObject e = it.next();
                if (e.eClass().getName().equals("InternalElement")) {
                    found.add(e);
                }
            }
        }
        return found;
    }

    private static List<EObject> catalogues(EObject file) {
        List<EObject> found = new ArrayList<>();
        for (EObject lib : list(file, "systemUnitClassLib")) {
            if (CATALOGUE.equals(name(lib))) {
                found.add(lib);
            }
        }
        return found;
    }

    /** The first catalogue of the model holding {@code element}, or {@code null}. */
    private static EObject catalogueOf(EObject element) {
        EObject e = element;
        while (e != null && !e.eClass().getName().equals("CAEXFile")) {
            e = e.eContainer();
        }
        if (e == null) {
            return null;
        }
        List<EObject> libs = catalogues(e);
        return libs.isEmpty() ? null : libs.get(0);
    }

    /** The class of a resource: its edge when bound (which must be in {@code lib}), else its path. */
    private static EObject classOf(EObject resource, EObject lib) {
        if (get(resource, "baseSystemUnit") instanceof EObject bound) {
            if (lib == null || bound.eContainer() != lib) {
                throw new IllegalArgumentException("resource '" + name(resource) + "': class '" + name(bound)
                        + "' not found in " + CATALOGUE);
            }
            return bound;
        }
        return classByPath(resource, lib);
    }

    private static EObject classByPath(EObject resource, EObject lib) {
        Object path = get(resource, "refBaseSystemUnitPath");
        if (!(path instanceof String p) || p.isBlank()) {
            throw new IllegalArgumentException("resource '" + name(resource) + "': no RefBaseSystemUnitPath");
        }
        if (lib != null && p.startsWith(CATALOGUE + "/")) {
            String className = p.substring(CATALOGUE.length() + 1);
            for (EObject c : list(lib, "systemUnitClass")) {
                if (className.equals(name(c))) {
                    return c;
                }
            }
        }
        throw new IllegalArgumentException("resource '" + name(resource) + "': class '" + p + "' not found in "
                + CATALOGUE);
    }

    private static String pathOf(EObject unitClass) {
        EObject container = unitClass.eContainer();
        return container == null ? name(unitClass) : name(container) + "/" + name(unitClass);
    }

    private static String value(EObject attribute) {
        Object v = get(attribute, "value");
        return v == null ? "" : v.toString().strip();
    }

    /** The numeric value of an attribute; NaN when it is not a finite number. */
    private static double number(EObject attribute) {
        try {
            double d = Double.parseDouble(value(attribute));
            return Double.isFinite(d) ? d : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
