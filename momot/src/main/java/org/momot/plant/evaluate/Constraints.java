// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;

/**
 * The two constraints of the search and their violation measures (research.md R-10).
 *
 * <ul>
 *   <li><b>Layout coherence</b> (FR-019): for every product, two consecutive steps of its process run
 *       on resources joined by a layout link {@code first.FlowOut → second.FlowIn}. Checked in Java on
 *       the model with catalogue, before translation, because the public checks throw on the first missing
 *       connector.
 *   <li><b>Utilization</b> (FR-020): every station has {@code U ≤ }{@value #UTILIZATION_LIMIT}.
 * </ul>
 *
 * <p>A product is an element with the PMIF role {@code OpenWorkload}; its process is the element with
 * the PMIF role {@code Process} linked to it; its steps are the children of the process with the role
 * {@value CatalogueModels#STEP_ROLE}, in document order; the resource of a step is the resource linked to it
 * (as in the public {@code aml2pmif-checks.eol}). A step without a resource leaves its pairs without a
 * link, so they count as violations.
 */
public final class Constraints {

    /** Upper bound of every station utilization (FR-020). */
    public static final double UTILIZATION_LIMIT = 0.85;

    private Constraints() {
    }

    /**
     * The number of consecutive step pairs, over every product, whose resources lack a
     * {@code FlowOut → FlowIn} link (FR-019, data-model.md §4 {@code Scores.layoutViolations}).
     * Works on a bound or unbound model with catalogue; does not change it.
     */
    public static int layoutViolations(Resource model) {
        Map<String, EObject> owners = new HashMap<>();
        List<EObject> links = new ArrayList<>();
        List<EObject> elements = new ArrayList<>();
        for (EObject hierarchy : CatalogueModels.list(CaexModels.caexFile(model), "instanceHierarchy")) {
            for (var it = hierarchy.eAllContents(); it.hasNext();) {
                EObject e = it.next();
                String type = e.eClass().getName();
                if (type.equals("InternalElement")) {
                    elements.add(e);
                } else if (type.equals("InternalLink")) {
                    links.add(e);
                } else if (e.eContainingFeature().getName().equals("externalInterface")
                        && e.eContainer().eClass().getName().equals("InternalElement")) {
                    // CAEX30.ecore types externalInterface as InterfaceClass: test the feature, not the class.
                    Object id = CatalogueModels.get(e, "iD");
                    if (id instanceof String s) {
                        owners.putIfAbsent(s, e.eContainer());
                    }
                }
            }
        }
        Set<EObject> resources = new HashSet<>(CatalogueModels.resources(model));

        // Layout links resource → resource, and the elements linked to each element.
        Set<List<EObject>> layout = new HashSet<>();
        Map<EObject, List<EObject>> linked = new HashMap<>();
        for (EObject link : links) {
            String sideA = (String) CatalogueModels.get(link, "refPartnerSideA");
            String sideB = (String) CatalogueModels.get(link, "refPartnerSideB");
            EObject a = sideA == null ? null : owners.get(sideA);
            EObject b = sideB == null ? null : owners.get(sideB);
            if (a == null || b == null) {
                continue;
            }
            linked.computeIfAbsent(a, k -> new ArrayList<>()).add(b);
            linked.computeIfAbsent(b, k -> new ArrayList<>()).add(a);
            if (resources.contains(a) && resources.contains(b) && isInterface(a, sideA, "FlowOut")
                    && isInterface(b, sideB, "FlowIn")) {
                layout.add(List.of(a, b));
            }
        }

        int violations = 0;
        for (EObject product : elements.stream().filter(e -> hasPmifRole(e, "OpenWorkload")).toList()) {
            EObject process = first(linked.getOrDefault(product, List.of()), e -> hasPmifRole(e, "Process"));
            if (process == null) {
                continue;
            }
            List<EObject> sequence = CatalogueModels.list(process, "internalElement").stream()
                    // As the public steps(): any role path ending in ServiceRequest, either list.
                    .filter(e -> hasPmifRole(e, "ServiceRequest"))
                    .toList();
            for (int i = 0; i + 1 < sequence.size(); i++) {
                EObject from = first(linked.getOrDefault(sequence.get(i), List.of()), resources::contains);
                EObject to = first(linked.getOrDefault(sequence.get(i + 1), List.of()), resources::contains);
                if (from == null || to == null || !layout.contains(List.of(from, to))) {
                    violations++;
                }
            }
        }
        return violations;
    }

    /**
     * {@code Σ_k max(0, U_k − }{@value #UTILIZATION_LIMIT}{@code )} over the stations (FR-020,
     * data-model.md §4 {@code Scores.utilizationViolation}); 0 when every station is within the limit.
     */
    public static double utilizationViolation(Map<?, Double> utilization) {
        double violation = 0;
        for (double u : utilization.values()) {
            violation += Math.max(0, u - UTILIZATION_LIMIT);
        }
        return violation;
    }

    /** Whether the interface of {@code element} with ID {@code id} is named {@code name}. */
    private static boolean isInterface(EObject element, String id, String name) {
        for (EObject i : CatalogueModels.list(element, "externalInterface")) {
            if (id.equals(CatalogueModels.get(i, "iD"))) {
                return name.equals(CatalogueModels.name(i));
            }
        }
        return false;
    }

    /** Whether some role path of the element starts with {@code PMIFRoleClassLib/} and ends with {@code role}. */
    private static boolean hasPmifRole(EObject element, String role) {
        List<Object> paths = new ArrayList<>();
        CatalogueModels.list(element, "roleRequirements").forEach(r -> paths.add(CatalogueModels.get(r, "refBaseRoleClassPath")));
        CatalogueModels.list(element, "supportedRoleClass").forEach(r -> paths.add(CatalogueModels.get(r, "refRoleClassPath")));
        for (Object p : paths) {
            if (p instanceof String s && s.startsWith("PMIFRoleClassLib/") && s.substring(s.lastIndexOf('/') + 1).equals(role)) {
                return true;
            }
        }
        return false;
    }

    private static EObject first(List<EObject> elements, Predicate<EObject> test) {
        for (EObject e : elements) {
            if (test.test(e)) {
                return e;
            }
        }
        return null;
    }
}
