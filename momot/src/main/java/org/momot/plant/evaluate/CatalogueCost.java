// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.momot.plant.model.CaexModels;

/**
 * The cost of a plant (FR-023, A-10), read from the catalogue of its model with catalogue. Not a
 * performance measure: those come from JMT ({@link JmtMva}, Principle IX).
 */
public final class CatalogueCost {

    /** The library holding the machine classes (data-model.md §1.1). */
    private static final String CATALOGUE = "MachineCatalogue";

    /** Role path of a resource (data-model.md §1.2). */
    private static final String RESOURCE_ROLE = "PPRRoleClassLib/Resource";

    private CatalogueCost() {
    }

    /**
     * The cost of a model with catalogue: Σ of the {@code Cost} of the class of every resource of its
     * instance hierarchies (FR-023, A-10; twins included). A resource's class is its
     * {@code baseSystemUnit} when bound (R-5), else the class its {@code RefBaseSystemUnitPath}
     * ({@code MachineCatalogue/<Class>}) names.
     *
     * @throws IllegalArgumentException naming the resource or class, if a resource has no class or
     *     a class has no numeric {@code Cost}
     */
    public static double cost(Resource catalogueModel) {
        EObject file = CaexModels.caexFile(catalogueModel);
        Map<String, EObject> classes = new HashMap<>();
        for (EObject lib : list(file, "systemUnitClassLib")) {
            if (CATALOGUE.equals(name(lib))) {
                for (EObject c : list(lib, "systemUnitClass")) {
                    classes.putIfAbsent(CATALOGUE + "/" + name(c), c);
                }
            }
        }
        double total = 0;
        for (EObject resource : resources(file)) {
            total += classCost(classOf(resource, classes));
        }
        return total;
    }

    private static List<EObject> resources(EObject file) {
        List<EObject> found = new ArrayList<>();
        for (EObject hierarchy : list(file, "instanceHierarchy")) {
            for (var it = hierarchy.eAllContents(); it.hasNext();) {
                EObject e = it.next();
                if (e.eClass().getName().equals("InternalElement") && isResource(e)) {
                    found.add(e);
                }
            }
        }
        return found;
    }

    private static boolean isResource(EObject element) {
        for (EObject requirement : list(element, "roleRequirements")) {
            if (RESOURCE_ROLE.equals(get(requirement, "refBaseRoleClassPath"))) {
                return true;
            }
        }
        return false;
    }

    private static EObject classOf(EObject resource, Map<String, EObject> classes) {
        Object bound = get(resource, "baseSystemUnit");
        if (bound instanceof EObject c) {
            return c;
        }
        Object path = get(resource, "refBaseSystemUnitPath");
        if (!(path instanceof String p) || p.isBlank()) {
            throw new IllegalArgumentException("resource '" + name(resource) + "': no RefBaseSystemUnitPath");
        }
        EObject c = classes.get(p);
        if (c == null) {
            throw new IllegalArgumentException("resource '" + name(resource) + "': class '" + p
                    + "' not found in " + CATALOGUE);
        }
        return c;
    }

    private static double classCost(EObject unitClass) {
        for (EObject attribute : list(unitClass, "attribute")) {
            if ("Cost".equals(name(attribute))) {
                Object value = get(attribute, "value");
                try {
                    double cost = Double.parseDouble(String.valueOf(value).strip());
                    if (Double.isFinite(cost) && cost >= 0) {
                        return cost;
                    }
                } catch (NumberFormatException e) {
                    // reported below
                }
                throw new IllegalArgumentException("class '" + name(unitClass) + "': attribute 'Cost' is not a number"
                        + " >= 0: '" + value + "'");
            }
        }
        throw new IllegalArgumentException("class '" + name(unitClass) + "': attribute 'Cost' is missing");
    }

    private static String name(EObject e) {
        Object name = get(e, "name");
        return name == null ? "" : name.toString();
    }

    private static Object get(EObject e, String feature) {
        EStructuralFeature f = e.eClass().getEStructuralFeature(feature);
        if (f == null) {
            throw new IllegalArgumentException(e.eClass().getName() + " has no feature " + feature);
        }
        return e.eGet(f);
    }

    @SuppressWarnings("unchecked")
    private static List<EObject> list(EObject e, String feature) {
        return (List<EObject>) get(e, feature);
    }
}
