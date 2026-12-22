// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;

/**
 * T016: {@code reassignStepSameClass} and {@code reassignStepOtherClass} of {@code plant.henshin}
 * (FR-016, contracts/henshin-rules.md "Guarantees" row {@code ReassignStepTest}, spec.md US5
 * scenario 4), on the model with catalogue lifted from the public {@code ppu-high-demand.aml}, bound.
 */
class ReassignStepTest {

    private static final String SAME = "reassignStepSameClass";
    private static final String OTHER = "reassignStepOtherClass";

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

    /**
     * US5 scenario 4: reassignStep(MT_S4, Crane, Crane 2) links MT_S4 to the twin only; only side B
     * of MT_S4's link changes, every other link is as before.
     */
    @Test
    void movesTheStepToTheTwinOfTheCrane() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject twin = addTwin(d, crane);
        Canonicalizer.canonicalize(d);
        assertEquals("Crane 2", CatalogueModels.name(twin));
        EObject link = stepLink(d, "MT_S4");
        List<String> before = describeLinks(d);
        String expected = describe(link).replace("|" + execId(crane), "|" + execId(twin));

        assertTrue(apply(SAME, d, "MT_S4", crane, twin), SAME + " did not apply");

        assertEquals(execId(twin), sideB(link));
        assertEquals(List.of(CatalogueModels.name(link)), stepsOn(d, twin));
        List<String> after = describeLinks(d);
        assertEquals(before.size(), after.size());
        for (int i = 0; i < before.size(); i++) {
            String want = before.get(i).startsWith(CatalogueModels.name(link) + "|") ? expected : before.get(i);
            assertEquals(want, after.get(i), "link " + i);
        }
        // Not applied again with the step already on the twin; back to the Crane it applies.
        assertFalse(apply(SAME, d, "MT_S4", crane, twin));
        assertTrue(apply(SAME, d, "MT_S4", twin, crane));
        assertEquals(before, describeLinks(d));
    }

    /** US5 scenario 4: no reassignment between resources of different kinds (Crane → Stamp). */
    @Test
    void doesNotMatchAResourceOfAnotherKind() {
        Resource d = boundLiftedPpu();
        List<String> before = describeLinks(d);
        EObject crane = resource(d, "Crane");
        EObject stamp = resource(d, "Stamp");

        for (String rule : List.of(SAME, OTHER)) {
            assertFalse(apply(rule, d, "MT_S4", crane, stamp), rule + " moved MT_S4 to the Stamp");
            // Every resource of the input model has its own kind: MT_S4 has nowhere to go.
            assertFalse(rules.apply(rule, new EGraphImpl(d), Map.of("s", step(d, "MT_S4"))),
                    rule + " found a target for MT_S4 without a twin");
        }
        // With a twin of the Crane, the Stamp is still no target.
        addTwin(d, crane);
        List<String> withTwin = describeLinks(d);
        for (String rule : List.of(SAME, OTHER)) {
            assertFalse(apply(rule, d, "MT_S4", crane, stamp), rule + " moved MT_S4 to the Stamp");
        }
        assertEquals(withTwin, describeLinks(d));
        assertEquals(before.size() + 4, withTwin.size());
    }

    /** No match with r = r' (injective matching), nor from a resource the step is not on. */
    @Test
    void doesNotMatchTheSameResourceOrAWrongSource() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject twin = addTwin(d, crane);
        List<String> before = describeLinks(d);

        for (String rule : List.of(SAME, OTHER)) {
            assertFalse(apply(rule, d, "MT_S4", crane, crane), rule + " applied with r = r'");
            assertFalse(apply(rule, d, "MT_S4", twin, twin), rule + " applied with r = r'");
            assertFalse(apply(rule, d, "MT_S4", twin, crane), rule + " applied from a resource MT_S4 is not on");
        }
        // Same class: the other-class rule does not apply.
        assertFalse(apply(OTHER, d, "MT_S4", crane, twin), OTHER + " applied between resources of one class");
        assertEquals(before, describeLinks(d));
    }

    /**
     * Works after swapModel of the twin to Crane_Fast: other class, same kind. Then only the
     * other-class rule applies.
     */
    @Test
    void movesTheStepAfterSwapModelOfTheTwin() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject twin = addTwin(d, crane);
        EObject fast = catalogueClass(d, "Crane_Fast");
        assertTrue(rules.apply("swapModel", new EGraphImpl(d), Map.of("r", twin, "c2", fast)), "swapModel did not apply");
        assertEquals(fast, CatalogueModels.get(twin, "baseSystemUnit"));
        assertEquals(catalogueClass(d, "Crane_Standard"), CatalogueModels.get(crane, "baseSystemUnit"));
        EObject link = stepLink(d, "MT_S4");
        List<String> before = describeLinks(d);

        assertFalse(apply(SAME, d, "MT_S4", crane, twin), SAME + " applied between different classes");
        // Classes differ here, so only the wrong source can stop the other-class rule.
        assertFalse(apply(OTHER, d, "MT_S4", twin, crane), OTHER + " applied from a resource MT_S4 is not on");
        assertEquals(before, describeLinks(d));
        assertTrue(apply(OTHER, d, "MT_S4", crane, twin), OTHER + " did not apply");

        assertEquals(execId(twin), sideB(link));
        assertEquals(List.of(CatalogueModels.name(link)), stepsOn(d, twin));
        assertEquals(fast, CatalogueModels.get(twin, "baseSystemUnit"));
        assertTrue(apply(OTHER, d, "MT_S4", twin, crane));
        assertEquals(before, describeLinks(d));
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static boolean apply(String rule, Resource d, String step, EObject r, EObject r2) {
        return rules.apply(rule, new EGraphImpl(d), Map.of("s", step(d, step), "r", r, "r2", r2));
    }

    /** Applies addTwinOfInput to {@code r} and returns the one resource it created. */
    private static EObject addTwin(Resource d, EObject r) {
        Set<EObject> before = new HashSet<>(CatalogueModels.resources(d));
        assertTrue(rules.apply("addTwinOfInput", new EGraphImpl(d), Map.of("r", r)),
                "addTwinOfInput did not apply to " + CatalogueModels.name(r));
        List<EObject> added = new ArrayList<>(CatalogueModels.resources(d));
        added.removeAll(before);
        assertEquals(1, added.size());
        return added.get(0);
    }

    private static EObject step(Resource d, String name) {
        for (EObject s : CatalogueModels.steps(d)) {
            if (name.equals(CatalogueModels.name(s))) {
                return s;
            }
        }
        throw new AssertionError("no step " + name);
    }

    /** The one link whose side A is the {@code Resource} interface of {@code step}. */
    private static EObject stepLink(Resource d, String step) {
        Object res = CatalogueModels.get(iface(step(d, step), "Resource"), "iD");
        EObject found = null;
        for (EObject l : links(d)) {
            if (res.equals(sideA(l))) {
                assertTrue(found == null, "two links from " + step);
                found = l;
            }
        }
        assertTrue(found != null, "no link from " + step);
        return found;
    }

    /** The links whose side B is {@code r}'s Exec, by name. */
    private static List<String> stepsOn(Resource d, EObject r) {
        Object exec = execId(r);
        List<String> found = new ArrayList<>();
        for (EObject l : links(d)) {
            if (exec.equals(sideB(l))) {
                found.add(CatalogueModels.name(l));
            }
        }
        return found;
    }

    private static EObject catalogueClass(Resource d, String name) {
        for (EObject c : CatalogueModels.list(CatalogueModels.catalogue(d), "systemUnitClass")) {
            if (name.equals(CatalogueModels.name(c))) {
                return c;
            }
        }
        throw new AssertionError("no class " + name);
    }

    private Resource boundLiftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    private static String execId(EObject r) {
        return (String) CatalogueModels.get(iface(r, "Exec"), "iD");
    }

    private static EObject iface(EObject element, String name) {
        for (EObject i : CatalogueModels.list(element, "externalInterface")) {
            if (name.equals(CatalogueModels.name(i))) {
                return i;
            }
        }
        throw new AssertionError(CatalogueModels.name(element) + " has no interface " + name);
    }

    private static String describe(EObject l) {
        return CatalogueModels.name(l) + "|" + sideA(l) + "|" + sideB(l);
    }

    private static List<String> describeLinks(Resource d) {
        List<String> found = new ArrayList<>();
        links(d).forEach(l -> found.add(describe(l)));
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

    private static String sideA(EObject link) {
        return (String) CatalogueModels.get(link, "refPartnerSideA");
    }

    private static String sideB(EObject link) {
        return (String) CatalogueModels.get(link, "refPartnerSideB");
    }

    private static EObject resource(Resource d, String name) {
        for (EObject r : CatalogueModels.resources(d)) {
            if (name.equals(CatalogueModels.name(r))) {
                return r;
            }
        }
        throw new AssertionError("no resource " + name);
    }
}
