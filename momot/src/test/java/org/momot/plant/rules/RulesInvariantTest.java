// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.eclipse.emf.henshin.model.Rule;
import org.eclipse.emf.henshin.model.Unit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;

/**
 * T017: no rule of {@code plant.henshin} touches {@code Work}, products, processes, step order or
 * arrival rates (FR-018, contracts/henshin-rules.md "Guarantees" row {@code RulesInvariantTest}).
 * One match of every rule is applied to the lifted, bound PPU (after an {@code addTwin} where the
 * rule needs a twin), and a text dump of those elements is compared before and after each
 * application.
 */
class RulesInvariantTest {

    private static CaexModels models;
    private static Lifter lifter;
    private static Resource ppu;
    private static PlantRules rules;
    private final List<Resource> created = new ArrayList<>();

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        lifter = new Lifter(models);
        ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        rules = new PlantRules(models);
    }

    @AfterAll
    static void close() {
        if (rules != null) {
            rules.close();
        }
        if (models != null && ppu != null) {
            models.discard(ppu);
        }
    }

    @AfterEach
    void discardCreated() {
        created.forEach(models::discard);
        created.clear();
    }

    /** The scenarios below cover every rule of the module, so a new rule needs a scenario here. */
    @Test
    void everyRuleOfTheModuleIsCovered() {
        Set<String> inModule = new TreeSet<>();
        for (Unit u : rules.module().getUnits()) {
            if (u instanceof Rule) {
                inModule.add(u.getName());
            }
        }
        assertEquals(new TreeSet<>(Set.of("addTwinOfInput", "addTwinOfTwin", "removeTwin", "reassignStepSameClass",
                "reassignStepOtherClass", "swapModel")), inModule);
    }

    @Test
    void swapModel() {
        Invariant d = new Invariant(boundLiftedPpu());
        d.apply("swapModel", Map.of());
    }

    @Test
    void addTwinOfInput() {
        Invariant d = new Invariant(boundLiftedPpu());
        d.apply("addTwinOfInput", Map.of());
        assertEquals(1, twins(d.model).size());
    }

    @Test
    void addTwinOfTwin() {
        Invariant d = new Invariant(boundLiftedPpu());
        d.apply("addTwinOfInput", Map.of("r", resource(d.model, "Crane")));
        d.apply("addTwinOfTwin", Map.of());
        assertEquals(2, twins(d.model).size());
    }

    @Test
    void reassignStepSameClass() {
        Invariant d = new Invariant(boundLiftedPpu());
        d.apply("addTwinOfInput", Map.of("r", resource(d.model, "Crane")));
        d.apply("reassignStepSameClass", Map.of());
    }

    @Test
    void reassignStepOtherClass() {
        Invariant d = new Invariant(boundLiftedPpu());
        d.apply("addTwinOfInput", Map.of("r", resource(d.model, "Crane")));
        EObject twin = twins(d.model).get(0);
        d.apply("swapModel", Map.of("r", twin));
        d.apply("reassignStepOtherClass", Map.of());
    }

    /** removeTwin of a twin that runs a step: the step goes back, nothing else of FR-018 moves. */
    @Test
    void removeTwin() {
        Invariant d = new Invariant(boundLiftedPpu());
        d.apply("addTwinOfInput", Map.of("r", resource(d.model, "Crane")));
        EObject twin = twins(d.model).get(0);
        d.apply("reassignStepSameClass", Map.of("r", resource(d.model, "Crane"), "r2", twin));
        d.apply("removeTwin", Map.of());
        assertEquals(List.of(), twins(d.model));
    }

    /** A longer sequence of every rule, each applied once to its first match, in turn. */
    @Test
    void aSequenceOfEveryRule() {
        Invariant d = new Invariant(boundLiftedPpu());
        d.apply("addTwinOfInput", Map.of());
        d.apply("addTwinOfTwin", Map.of());
        d.apply("reassignStepSameClass", Map.of());
        d.apply("swapModel", Map.of("r", twins(d.model).get(1)));
        d.apply("reassignStepOtherClass", Map.of());
        d.apply("swapModel", Map.of());
        d.apply("removeTwin", Map.of());
        d.apply("removeTwin", Map.of());
        assertEquals(List.of(), twins(d.model));
    }

    // --- the invariant ---------------------------------------------------------------------------

    /** A model and the dump of FR-018 taken when it was lifted; checked after every application. */
    private static final class Invariant {
        final Resource model;
        final String dump;

        Invariant(Resource model) {
            this.model = model;
            this.dump = dump(model);
        }

        void apply(String rule, Map<String, Object> boundNodes) {
            assertTrue(rules.apply(rule, new EGraphImpl(model), boundNodes), rule + " did not apply");
            assertEquals(dump, dump(model), rule + " changed what FR-018 keeps");
        }
    }

    /**
     * A text dump of what FR-018 keeps: every product with its attributes (arrival rate) and
     * interfaces, every process with its interfaces and its steps in document order (step order),
     * each with its attributes ({@code Work}) and interfaces, and the product–process links. Every
     * step must keep exactly one resource link and no {@code ServiceTime}.
     */
    private static String dump(Resource d) {
        StringBuilder out = new StringBuilder();
        Set<Object> productInterfaces = new HashSet<>();
        for (EObject e : allInternalElements(d)) {
            if (hasRole(e, "PPRRoleClassLib/Product")) {
                out.append("product ");
                element(e, out, "");
                CatalogueModels.list(e, "externalInterface").forEach(i -> productInterfaces.add(CatalogueModels.get(i, "iD")));
            } else if (hasRole(e, "PPRRoleClassLib/Process")) {
                out.append("process ");
                element(e, out, "");
                for (EObject child : CatalogueModels.list(e, "internalElement")) {
                    out.append("  step ");
                    element(child, out, "  ");
                }
            }
        }
        for (EObject l : links(d)) {
            if (productInterfaces.contains(CatalogueModels.get(l, "refPartnerSideA"))) {
                out.append("link ").append(CatalogueModels.name(l)).append('|').append(CatalogueModels.get(l, "refPartnerSideA"))
                        .append('|').append(CatalogueModels.get(l, "refPartnerSideB")).append('\n');
            }
        }
        for (EObject s : CatalogueModels.steps(d)) {
            assertTrue(CatalogueModels.attribute(s, CatalogueModels.SERVICE_TIME) == null, CatalogueModels.name(s) + " has a ServiceTime");
            Set<Object> ids = new HashSet<>();
            CatalogueModels.list(s, "externalInterface").forEach(i -> ids.add(CatalogueModels.get(i, "iD")));
            long resourceLinks = links(d).stream().filter(l -> ids.contains(CatalogueModels.get(l, "refPartnerSideA"))).count();
            assertEquals(1, resourceLinks, CatalogueModels.name(s) + " resource links");
        }
        assertTrue(out.indexOf("product ") >= 0 && out.indexOf("step ") >= 0, "nothing to compare:\n" + out);
        return out.toString();
    }

    private static void element(EObject e, StringBuilder out, String indent) {
        out.append(CatalogueModels.name(e)).append(" id=").append(CatalogueModels.get(e, "iD")).append('\n');
        for (EObject a : CatalogueModels.list(e, "attribute")) {
            out.append(indent).append("  attribute ").append(CatalogueModels.name(a)).append('=').append(CatalogueModels.get(a, "value"))
                    .append(" unit=").append(CatalogueModels.get(a, "unit"))
                    .append(" type=").append(CatalogueModels.get(a, "attributeDataType")).append('\n');
        }
        for (EObject i : CatalogueModels.list(e, "externalInterface")) {
            out.append(indent).append("  interface ").append(CatalogueModels.name(i)).append(" id=").append(CatalogueModels.get(i, "iD"))
                    .append('\n');
        }
    }

    private static boolean hasRole(EObject e, String path) {
        for (EObject rr : CatalogueModels.list(e, "roleRequirements")) {
            if (path.equals(CatalogueModels.get(rr, "refBaseRoleClassPath"))) {
                return true;
            }
        }
        return false;
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Resource boundLiftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    private static List<EObject> twins(Resource d) {
        return CatalogueModels.resources(d).stream().filter(CatalogueModels::isTwin).toList();
    }

    private static EObject resource(Resource d, String name) {
        for (EObject r : CatalogueModels.resources(d)) {
            if (name.equals(CatalogueModels.name(r))) {
                return r;
            }
        }
        throw new AssertionError("no resource " + name);
    }

    private static List<EObject> allInternalElements(Resource d) {
        List<EObject> found = new ArrayList<>();
        CaexModels.caexFile(d).eAllContents().forEachRemaining(e -> {
            if (e.eClass().getName().equals("InternalElement")) {
                found.add(e);
            }
        });
        return found;
    }

    private static List<EObject> links(Resource d) {
        List<EObject> found = new ArrayList<>();
        CaexModels.caexFile(d).eAllContents().forEachRemaining(e -> {
            if (e.eClass().getName().equals("InternalLink")) {
                found.add(e);
            }
        });
        return found;
    }
}
