// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;
import org.momot.plant.rules.PlantRules;

/**
 * T018: the two constraints of the search (FR-019, FR-020, research.md R-10) on the
 * model with catalogue lifted from the public {@code ppu-high-demand.aml}; variants are built in memory.
 */
class ConstraintsTest {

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

    /** FR-019: every consecutive step pair of the lifted PPU has its connector. */
    @Test
    void liftedPpuIsLayoutCoherent() {
        assertEquals(0, Constraints.layoutViolations(liftedPpu()));
    }

    /** FR-019: MT_S6 moved from MT Ramp to Stack: no link Conveyor → Stack after MT_S5. */
    @Test
    void stepOnAResourceWithoutTheLinkIsOneViolation() {
        Resource d = liftedPpu();
        moveStep(d, "MT_S6", resource(d, "Stack"));
        assertEquals(1, Constraints.layoutViolations(d));
    }

    /** FR-019: both pairs around a step count (MT_S3 on MT Ramp, between two Crane steps). */
    @Test
    void everyMissingPairCounts() {
        Resource d = liftedPpu();
        moveStep(d, "MT_S3", resource(d, "MT Ramp"));
        assertEquals(2, Constraints.layoutViolations(d), "Crane → MT Ramp and MT Ramp → Crane are both missing");
    }

    /** FR-019: a twin of the Crane, with the Crane's links copied by addTwin, running MT_S4. */
    @Test
    void twinWithCopiedLinksAndAMovedStepIsCoherent() {
        Resource d = liftedPpu();
        CatalogueModels.bind(d);
        EObject twin = addTwin(d, resource(d, "Crane"));
        moveStep(d, "MT_S4", twin);
        assertEquals(0, Constraints.layoutViolations(d));
        // The twin has no link to the Stack's successor chain beyond the Crane's: MT_S1 on it breaks it.
        moveStep(d, "MT_S1", twin);
        assertEquals(1, Constraints.layoutViolations(d), "no link twin → Crane before MT_S2");
    }

    /** FR-020: README case 1 has Crane 0.966 and Conveyor 0.920 above 0.85, every other station below. */
    @Test
    void utilizationViolationOfReadmeCase1() {
        Map<String, Double> u = new LinkedHashMap<>();
        u.put("Stack", 0.460);
        u.put("Crane", 0.966);
        u.put("Stamp", 0.460);
        u.put("Conveyor", 0.920);
        u.put("MT Ramp", 0.460);
        u.put("PWT Ramp", 0.345);
        u.put("PBT Ramp", 0.345);
        assertEquals((0.966 - 0.85) + (0.920 - 0.85), Constraints.utilizationViolation(u), 1e-12);
    }

    /** FR-020: at or below the limit there is no violation. */
    @Test
    void noUtilizationViolationAtTheLimit() {
        assertEquals(0.0, Constraints.utilizationViolation(Map.of("Crane", 0.85, "Stack", 0.2)));
        assertEquals(0.0, Constraints.utilizationViolation(Map.of()));
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Resource liftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        return d;
    }

    /** Applies addTwinOfInput to {@code r} and returns the one resource it created. */
    private static EObject addTwin(Resource d, EObject r) {
        Set<EObject> before = new HashSet<>(CatalogueModels.resources(d));
        assertTrue(rules.apply("addTwinOfInput", new EGraphImpl(d), Map.of("r", r)), "addTwinOfInput did not apply");
        List<EObject> added = new ArrayList<>(CatalogueModels.resources(d));
        added.removeAll(before);
        assertEquals(1, added.size());
        return added.get(0);
    }

    /** Sets side B of the step's resource link to {@code r}'s Exec (what reassignStep does). */
    private static void moveStep(Resource d, String step, EObject r) {
        EObject s = null;
        for (EObject e : CatalogueModels.steps(d)) {
            if (step.equals(CatalogueModels.name(e))) {
                s = e;
            }
        }
        assertTrue(s != null, "no step " + step);
        Object sideA = CatalogueModels.get(iface(s, "Resource"), "iD");
        EObject link = null;
        for (var it = CaexModels.caexFile(d).eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalLink") && sideA.equals(CatalogueModels.get(e, "refPartnerSideA"))) {
                link = e;
            }
        }
        assertTrue(link != null, "no link from " + step);
        CatalogueModels.set(link, "refPartnerSideB", CatalogueModels.get(iface(r, "Exec"), "iD"));
    }

    private static EObject iface(EObject element, String name) {
        for (EObject i : CatalogueModels.list(element, "externalInterface")) {
            if (name.equals(CatalogueModels.name(i))) {
                return i;
            }
        }
        throw new AssertionError(CatalogueModels.name(element) + " has no interface " + name);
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
