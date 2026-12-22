// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;
import org.momot.plant.rules.PlantRules;

/**
 * T020, T034: the evaluation of a candidate plant (data-model.md "State of a candidate", research.md
 * R-10, R-11, R-16), with JMT mva (Principle IX), on the model with catalogue lifted from the public
 * {@code ppu-high-demand.aml}; variants are built in memory with the rules of {@code plant.henshin}.
 */
class EvaluatorTest {

    /** examples/what-if/README.md, case 1, analytic: station → utilization, PMIF server order. */
    private static final Map<String, Double> README_CASE_1 = new LinkedHashMap<>();

    static {
        README_CASE_1.put("Stack", 0.460);
        README_CASE_1.put("Crane", 0.966);
        README_CASE_1.put("Stamp", 0.460);
        README_CASE_1.put("Conveyor", 0.920);
        README_CASE_1.put("MT Ramp", 0.460);
        README_CASE_1.put("PWT Ramp", 0.345);
        README_CASE_1.put("PBT Ramp", 0.345);
    }

    private static CaexModels models;
    private static Lifter lifter;
    private static Resource ppu;
    private static PlantRules rules;
    private final List<Resource> created = new ArrayList<>();
    private Evaluator evaluator;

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

    /** The work folder of JMT (T036: never under the current directory). */
    @TempDir
    Path work;

    @BeforeEach
    void newEvaluator() {
        evaluator = new Evaluator(models, new JmtMva(work));
    }

    @AfterEach
    void discardCreated() {
        if (evaluator != null) {
            evaluator.close();
        }
        created.forEach(models::discard);
        created.clear();
    }

    /** US4 scenario 2: the lifted PPU scores as the public model, costs 170 kEUR and is infeasible. */
    @Test
    void liftedPpuGivesTheReadmeUtilizations() throws Exception {
        Resource d = boundLiftedPpu();
        Evaluator.Evaluation e = evaluator.evaluate(d);
        Scores s = e.scores();

        assertEquals(List.copyOf(README_CASE_1.keySet()), List.copyOf(s.utilization().keySet()));
        for (Map.Entry<String, Double> station : README_CASE_1.entrySet()) {
            assertEquals(station.getValue(), s.utilization().get(station.getKey()), 0.0005, station.getKey());
        }
        assertEquals("Crane", s.mostLoaded());
        assertEquals(0.966, s.maxUtilization(), 0.0005);
        assertEquals(1 / s.maxUtilization(), s.capacity(), 1e-12);
        assertEquals(170.0, s.cost(), 1e-9);
        assertEquals(0, s.layoutViolations());
        assertEquals((s.utilization().get("Crane") - 0.85) + (s.utilization().get("Conveyor") - 0.85),
                s.utilizationViolation(), 1e-12);
        assertFalse(s.feasible());

        // The canonical model with catalogue is a copy, unbound; the translated model carries ServiceTime.
        assertNotSame(d, e.catalogueModel());
        assertNotNull(e.translated());
        for (EObject r : CatalogueModels.resources(e.catalogueModel())) {
            assertNull(CatalogueModels.get(r, "baseSystemUnit"), CatalogueModels.name(r) + " is still bound");
        }
        for (EObject step : CatalogueModels.steps(e.translated())) {
            assertNotNull(CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME), CatalogueModels.name(step));
        }
        assertEquals(Canonicalizer.signature(e.catalogueModel()), e.signature());
        // The input is unchanged: still bound, no ServiceTime.
        assertNotNull(CatalogueModels.get(resource(d, "Crane"), "baseSystemUnit"));
        for (EObject step : CatalogueModels.steps(d)) {
            assertNull(CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME), CatalogueModels.name(step));
        }
    }

    /**
     * Crane and Conveyor on {@code _Fast}, as JMT mva computes it: Crane 0.966 / 1.5 = 0.644,
     * Conveyor 0.920 / 1.5 ≈ 0.613, cost 170 + 30 + 18 = 218, feasible.
     */
    @Test
    void craneAndConveyorFastIsFeasible() throws Exception {
        Resource d = boundLiftedPpu();
        swapToFast(d, "Crane");
        swapToFast(d, "Conveyor");
        Scores s = evaluator.evaluate(d).scores();

        assertEquals(0.644, s.utilization().get("Crane"), 0.0005);
        assertEquals(0.613, s.utilization().get("Conveyor"), 0.0005);
        assertEquals(218.0, s.cost(), 1e-9);
        assertEquals(0, s.layoutViolations());
        assertEquals(0.0, s.utilizationViolation());
        assertTrue(s.feasible());
    }

    /**
     * Principle IX: every measure is JMT's. JMT mva run here on the PMIF of the translated model gives
     * the reported utilizations (summed over classes) and sojourn times (residence times summed over
     * stations), and the mean sojourn is weighted by the arrival rates.
     */
    @Test
    void scoresAreThoseOfJmt() throws Exception {
        Resource d = boundLiftedPpu();
        swapToFast(d, "Crane");
        swapToFast(d, "Conveyor");
        Evaluator.Evaluation e = evaluator.evaluate(d);
        Scores s = e.scores();

        EObject network = new PmifTransformer(models).transform(e.translated());
        JmtMva.Result jmt = new JmtMva(work).solve(network);
        assertFalse(jmt.saturated());
        assertEquals(List.of("Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"),
                List.copyOf(s.utilization().keySet()), "stations in PMIF server order");
        for (String station : s.utilization().keySet()) {
            assertEquals(jmt.utilization(station), s.utilization().get(station), 1e-12, station);
        }
        assertEquals(List.of("MT", "PWT", "PBT"), List.copyOf(s.sojournPerProduct().keySet()), "products in PMIF order");
        Map<String, Double> rates = JmvaWriter.arrivalRates(network);
        double weighted = 0;
        double total = 0;
        for (Map.Entry<String, Double> product : rates.entrySet()) {
            double residence = 0;
            for (Map<String, JmtMva.Measures> classes : jmt.stations().values()) {
                residence += classes.get(product.getKey()).residenceTime();
            }
            assertEquals(residence, s.sojournPerProduct().get(product.getKey()), 1e-9, product.getKey());
            weighted += product.getValue() * residence;
            total += product.getValue();
        }
        assertEquals(weighted / total, s.sojourn(), 1e-9);
        assertTrue(Double.isFinite(s.sojourn()) && s.sojourn() > 0);
        assertEquals(s.utilization().get("Crane"), s.maxUtilization());
        assertEquals("Crane", s.mostLoaded());
    }

    /**
     * A Crane of speed 0.8 saturates it (U = 0.966 / 0.8 ≈ 1.208): JMT solves it with scaled rates,
     * the utilization is reported in full, every sojourn time is +∞, infeasible.
     */
    @Test
    void saturatedPlantHasInfiniteSojournAndFullUtilization() throws Exception {
        Resource d = boundLiftedPpu();
        CatalogueModels.set(CatalogueModels.attribute(catalogueClass(d, "Crane_Standard"), "Speed"), "value", "0.8");
        Scores s = evaluator.evaluate(d).scores();

        assertEquals(0.966 / 0.8, s.utilization().get("Crane"), 0.0005);
        assertEquals("Crane", s.mostLoaded());
        assertEquals(1 / s.maxUtilization(), s.capacity(), 1e-12);
        assertEquals(Double.POSITIVE_INFINITY, s.sojourn());
        for (double t : s.sojournPerProduct().values()) {
            assertEquals(Double.POSITIVE_INFINITY, t);
        }
        assertEquals((s.utilization().get("Crane") - 0.85) + (s.utilization().get("Conveyor") - 0.85),
                s.utilizationViolation(), 1e-9);
        assertFalse(s.feasible());
    }

    /** An equal plant, reached another way, hits the cache: one transformation, the same evaluation. */
    @Test
    void equalPlantHitsTheCache() throws Exception {
        Resource first = boundLiftedPpu();
        Evaluator.Evaluation e1 = evaluator.evaluate(first);
        assertEquals(1, evaluator.transformations());
        assertEquals(0, evaluator.cacheHits());

        // The Crane swapped to Crane_Fast and back: the same plant.
        Resource second = boundLiftedPpu();
        swapToFast(second, "Crane");
        EObject crane = resource(second, "Crane");
        assertTrue(rules.apply("swapModel", new EGraphImpl(second),
                Map.of("r", crane, "c2", catalogueClass(second, "Crane_Standard"))));
        Evaluator.Evaluation e2 = evaluator.evaluate(second);

        assertSame(e1, e2);
        assertEquals(1, evaluator.transformations());
        assertEquals(1, evaluator.cacheHits());

        // A different plant is evaluated.
        swapToFast(second, "Crane");
        Evaluator.Evaluation e3 = evaluator.evaluate(second);
        assertNotSame(e1, e3);
        assertNotEquals(e1.signature(), e3.signature());
        assertEquals(2, evaluator.transformations());
    }

    /**
     * R-10: a layout-incoherent plant is not transformed: no translated model, {@code maxU} the large
     * finite value, cost computed, infeasible.
     */
    @Test
    void layoutIncoherentPlantIsNotTransformed() throws Exception {
        Resource d = boundLiftedPpu();
        moveStep(d, "MT_S6", resource(d, "Stack"));
        Evaluator.Evaluation e = evaluator.evaluate(d);
        Scores s = e.scores();

        assertNull(e.translated());
        assertEquals(0, evaluator.transformations());
        assertEquals(1, s.layoutViolations());
        assertEquals(Evaluator.INCOHERENT_MAX_UTILIZATION, s.maxUtilization());
        assertTrue(Double.isFinite(s.maxUtilization()));
        assertEquals(1 / Evaluator.INCOHERENT_MAX_UTILIZATION, s.capacity());
        assertEquals(170.0, s.cost(), 1e-9);
        assertFalse(s.feasible());
        assertTrue(s.utilization().isEmpty());
    }

    /**
     * The twin added by the rules gets its canonical name in the evaluated copy, not in the input;
     * Crane and its twin share the Crane's former load.
     */
    @Test
    void twinIsCanonicalizedInTheCopyOnly() throws Exception {
        Resource d = boundLiftedPpu();
        EObject twin = addTwin(d, resource(d, "Crane"));
        String provisional = CatalogueModels.name(twin);
        moveStep(d, "MT_S4", twin);
        Evaluator.Evaluation e = evaluator.evaluate(d);
        Scores s = e.scores();

        assertEquals(provisional, CatalogueModels.name(twin), "the input was renamed");
        assertTrue(CatalogueModels.resources(e.catalogueModel()).stream().anyMatch(r -> "Crane 2".equals(CatalogueModels.name(r))));
        assertTrue(e.signature().contains("resource Crane 2 : Crane_Standard"), e.signature());
        assertTrue(e.signature().contains("step MT_S4 -> Crane 2"), e.signature());
        assertEquals(0, s.layoutViolations());
        assertTrue(s.utilization().containsKey("Crane 2"), s.utilization().toString());
        assertTrue(s.utilization().get("Crane 2") > 0);
        assertEquals(0.966, s.utilization().get("Crane") + s.utilization().get("Crane 2"), 0.0005);
        assertEquals(220.0, s.cost(), 1e-9, "170 + a second Crane_Standard");
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Resource boundLiftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    private static void swapToFast(Resource d, String resource) {
        EObject r = resource(d, resource);
        EObject fast = catalogueClass(d, resource.replace(' ', '_') + "_Fast");
        assertTrue(rules.apply("swapModel", new EGraphImpl(d), Map.of("r", r, "c2", fast)), "swapModel " + resource);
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
        assertNotNull(s, "no step " + step);
        Object sideA = CatalogueModels.get(iface(s, "Resource"), "iD");
        EObject link = null;
        for (var it = CaexModels.caexFile(d).eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalLink") && sideA.equals(CatalogueModels.get(e, "refPartnerSideA"))) {
                link = e;
            }
        }
        assertNotNull(link, "no link from " + step);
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

    private static EObject catalogueClass(Resource d, String name) {
        for (EObject c : CatalogueModels.list(CatalogueModels.catalogue(d), "systemUnitClass")) {
            if (name.equals(CatalogueModels.name(c))) {
                return c;
            }
        }
        throw new AssertionError("no class " + name);
    }
}
