// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.momot.plant.evaluate.Evaluator;
import org.momot.plant.evaluate.JmtMva;
import org.momot.plant.evaluate.Scores;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;
import org.momot.plant.rules.PlantRules;

/**
 * T021: the front of research.md R-12 (FR-021, FR-028, A-9), with candidates built by applying the
 * rules of {@code plant.henshin} to the model with catalogue lifted from the public {@code ppu-high-demand.aml}.
 *
 * <p>The base feasible plant is the lifted PPU with Crane and Conveyor on {@code _Fast}: cost 218,
 * {@code maxU} 0.644 (Crane).
 */
class FrontBuilderTest {

    private static final RuleApplication SWAP_CRANE = RuleApplication.swapModel("Crane", "Crane_Standard", "Crane_Fast");
    private static final RuleApplication SWAP_CONVEYOR =
            RuleApplication.swapModel("Conveyor", "Conveyor_Standard", "Conveyor_Fast");

    private static CaexModels models;
    private static Lifter lifter;
    private static Resource ppu;
    private static PlantRules rules;
    private final List<Resource> created = new ArrayList<>();
    private Evaluator evaluator;
    private FrontBuilder builder;
    /** The start of every sequence: the lifted PPU (unbound, as the search gets it). */
    private Resource start;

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
    void newBuilder() {
        evaluator = new Evaluator(models, new JmtMva(work));
        builder = new FrontBuilder(models, rules, evaluator);
        start = lifter.toCatalogueModel(ppu).model();
        created.add(start);
    }

    @AfterEach
    void discardCreated() {
        if (evaluator != null) {
            evaluator.close();
        }
        created.forEach(models::discard);
        created.clear();
    }

    /** FR-021: the infeasible start and a layout-incoherent plant are dropped; nothing is left. */
    @Test
    void infeasibleCandidatesAreDropped() throws Exception {
        Resource infeasibleStart = boundLiftedPpu();
        Resource incoherent = fastPlant();
        moveStep(incoherent, "MT_S6", resource(incoherent, "Stack"));

        List<Candidate> front = builder.build(start, List.of(
                FrontBuilder.Member.start(infeasibleStart),
                new FrontBuilder.Member(List.of(SWAP_CRANE, SWAP_CONVEYOR), incoherent)));

        assertEquals(List.of(), front);
    }

    /** Edge case "Input already feasible": a feasible start is in the front with the empty sequence. */
    @Test
    void feasibleStartIsACandidateWithTheEmptySequence() throws Exception {
        List<Candidate> front = builder.build(start, List.of(FrontBuilder.Member.start(fastPlant())));

        assertEquals(1, front.size());
        assertEquals(List.of(), front.get(0).sequence());
        assertEquals("", front.get(0).sequenceText());
        assertEquals(218.0, front.get(0).scores().cost(), 1e-9);
    }

    /**
     * A-9: an idle {@code Crane 2} is pruned: the front plant has no twin, a lower cost and the same
     * {@code maxU}; its {@code addTwin} and the {@code removeTwin} of the pruning change nothing, so
     * the written sequence has neither (FR-028, T038).
     */
    @Test
    void idleTwinIsPruned() throws Exception {
        Resource withIdle = fastPlant();
        addTwin(withIdle, resource(withIdle, "Crane"));
        Scores unpruned = evaluator.evaluate(withIdle).scores();
        assertTrue(unpruned.feasible());
        List<String> graphBefore = resourceNames(withIdle);

        List<Candidate> front = builder.build(start, List.of(new FrontBuilder.Member(
                List.of(SWAP_CRANE, SWAP_CONVEYOR, RuleApplication.addTwin("Crane", "Crane 2")), withIdle)));

        assertEquals(1, front.size());
        Candidate c = front.get(0);
        assertEquals(298.0, unpruned.cost(), 1e-9, "218 + a second Crane_Fast");
        assertEquals(218.0, c.scores().cost(), 1e-9);
        assertTrue(c.scores().cost() < unpruned.cost());
        assertEquals(unpruned.maxUtilization(), c.scores().maxUtilization(), 1e-12);
        assertTrue(CatalogueModels.resources(c.catalogueModel()).stream().noneMatch(CatalogueModels::isTwin), resourceNames(c.catalogueModel()).toString());
        assertEquals(Canonicalizer.signature(c.catalogueModel()), c.signature());
        assertEquals("""
                swapModel(resource=Crane, from=Crane_Standard, to=Crane_Fast)
                swapModel(resource=Conveyor, from=Conveyor_Standard, to=Conveyor_Fast)
                """, c.sequenceText());
        // The given graph is only read.
        assertEquals(graphBefore, resourceNames(withIdle));
    }

    /**
     * Pruning the idle {@code Crane 2} renumbers the working {@code Crane 3} to {@code Crane 2}, in
     * the model and in the sequence; the idle twin's {@code addTwin} and {@code removeTwin} are not
     * written (FR-028, T038).
     */
    @Test
    void pruningRenumbersTheRemainingTwins() throws Exception {
        Resource d = fastPlant();
        EObject crane = resource(d, "Crane");
        addTwin(d, crane);
        EObject working = addTwin(d, crane);
        moveStep(d, "MT_S4", working);

        List<Candidate> front = builder.build(start, List.of(new FrontBuilder.Member(List.of(
                SWAP_CRANE, SWAP_CONVEYOR,
                RuleApplication.addTwin("Crane", "Crane 2"),
                RuleApplication.addTwin("Crane", "Crane 3"),
                RuleApplication.reassignStep("MT_S4", "Crane", "Crane 3")), d)));

        assertEquals(1, front.size());
        Candidate c = front.get(0);
        assertEquals(298.0, c.scores().cost(), 1e-9);
        List<String> names = resourceNames(c.catalogueModel());
        assertTrue(names.contains("Crane 2"), names.toString());
        assertFalse(names.contains("Crane 3"), names.toString());
        assertTrue(c.signature().contains("step MT_S4 -> Crane 2"), c.signature());
        assertEquals("""
                swapModel(resource=Crane, from=Crane_Standard, to=Crane_Fast)
                swapModel(resource=Conveyor, from=Conveyor_Standard, to=Conveyor_Fast)
                addTwin(resource=Crane, twin=Crane 2)
                reassignStep(step=MT_S4, from=Crane, to=Crane 2)
                """, c.sequenceText());
    }

    /**
     * T038 (FR-028): a sequence where two added twins are later removed is written as the two
     * {@code swapModel} only (the full search of {@code ppu-high-demand.aml}, seed 42, wrote such a
     * {@code model-01}).
     */
    @Test
    void twinsAddedAndRemovedAreNotWritten() throws Exception {
        Resource d = fastPlant();
        EObject stampTwin = addTwin(d, resource(d, "Stamp"));
        EObject craneTwin = addTwin(d, resource(d, "Crane"));
        removeTwin(d, stampTwin);
        removeTwin(d, craneTwin);
        String stampRemoved = RuleApplication.removedTwin("Stamp");
        String craneRemoved = RuleApplication.removedTwin("Crane");

        List<Candidate> front = builder.build(start, List.of(new FrontBuilder.Member(List.of(
                SWAP_CRANE, SWAP_CONVEYOR,
                RuleApplication.addTwin("Stamp", stampRemoved),
                RuleApplication.addTwin("Crane", craneRemoved),
                RuleApplication.removeTwin(stampRemoved, "Stamp"),
                RuleApplication.removeTwin(craneRemoved, "Crane")), d)));

        assertEquals(1, front.size());
        assertEquals(List.of(SWAP_CRANE, SWAP_CONVEYOR), front.get(0).sequence());
        assertEquals(218.0, front.get(0).scores().cost(), 1e-9);
    }

    /**
     * T038: a twin that carried a step while it existed is dropped too: its {@code addTwin}, the
     * {@code reassignStep} to it and its {@code removeTwin} (which moves the step back) together
     * change nothing.
     */
    @Test
    void twinThatWorkedAndWasRemovedIsNotWritten() throws Exception {
        Resource d = fastPlant();
        EObject twin = addTwin(d, resource(d, "Crane"));
        moveStep(d, "MT_S4", twin);
        removeTwin(d, twin);
        String removed = RuleApplication.removedTwin("Crane");

        List<Candidate> front = builder.build(start, List.of(new FrontBuilder.Member(List.of(
                SWAP_CRANE,
                RuleApplication.addTwin("Crane", removed),
                RuleApplication.reassignStep("MT_S4", "Crane", removed),
                SWAP_CONVEYOR,
                RuleApplication.removeTwin(removed, "Crane")), d)));

        assertEquals(1, front.size());
        assertEquals(List.of(SWAP_CRANE, SWAP_CONVEYOR), front.get(0).sequence());
    }

    /**
     * T038: a twin made from a twin that is later removed is written as a twin of the input, and
     * the removed twin is not written.
     */
    @Test
    void twinOfARemovedTwinIsWrittenAsATwinOfTheInput() throws Exception {
        Resource d = fastPlant();
        EObject first = addTwin(d, resource(d, "Crane"));
        Set<EObject> before = new HashSet<>(CatalogueModels.resources(d));
        assertTrue(rules.apply("addTwinOfTwin", new EGraphImpl(d), Map.of("r", first)), "addTwinOfTwin did not apply");
        List<EObject> added = new ArrayList<>(CatalogueModels.resources(d));
        added.removeAll(before);
        assertEquals(1, added.size());
        removeTwin(d, first);
        moveStep(d, "MT_S4", added.get(0));
        String removed = RuleApplication.removedTwin("Crane");

        List<Candidate> front = builder.build(start, List.of(new FrontBuilder.Member(List.of(
                SWAP_CRANE, SWAP_CONVEYOR,
                RuleApplication.addTwin("Crane", removed),
                RuleApplication.addTwin(removed, "Crane 2"),
                RuleApplication.removeTwin(removed, "Crane"),
                RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2")), d)));

        assertEquals(1, front.size());
        assertEquals(List.of(SWAP_CRANE, SWAP_CONVEYOR,
                RuleApplication.addTwin("Crane", "Crane 2"), RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2")),
                front.get(0).sequence());
    }

    /** T038: a sequence whose twin stays (it runs a step) is written unchanged. */
    @Test
    void sequenceWhoseTwinStaysIsUnchanged() throws Exception {
        Resource d = fastPlant();
        EObject crane2 = addTwin(d, resource(d, "Crane"));
        moveStep(d, "MT_S4", crane2);
        List<RuleApplication> sequence = List.of(SWAP_CRANE, SWAP_CONVEYOR,
                RuleApplication.addTwin("Crane", "Crane 2"), RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2"));

        List<Candidate> front = builder.build(start, List.of(new FrontBuilder.Member(sequence, d)));

        assertEquals(1, front.size());
        assertEquals(sequence, front.get(0).sequence());
    }

    /**
     * T038: the names of a sequence resolve to the twins it added: of two removed twins of the same
     * origin, a later application names the latest one still present.
     */
    @Test
    void twinReferencesResolveToTheLatestTwinOfThatName() {
        String removed = RuleApplication.removedTwin("Crane");
        List<Map<String, Integer>> references = FrontBuilder.twinReferences(List.of(
                RuleApplication.addTwin("Crane", removed),
                RuleApplication.addTwin("Crane", "Crane 2"),
                RuleApplication.addTwin("Crane", removed),
                RuleApplication.reassignStep("MT_S4", "Crane", removed),
                RuleApplication.removeTwin(removed, "Crane"),
                RuleApplication.reassignStep("MT_S5", "Crane 2", removed),
                RuleApplication.addTwin("Crane 2", "Crane 3"),
                RuleApplication.removeTwin(removed, "Crane")));

        assertEquals(List.of(Map.of(), Map.of(), Map.of(), Map.of("to", 2), Map.of("twin", 2),
                Map.of("from", 1, "to", 0), Map.of("resource", 1), Map.of("twin", 0)), references);
    }

    /** FR-028: the same plant reached twice is written once, with the shorter sequence. */
    @Test
    void duplicatesAreWrittenOnce() throws Exception {
        Resource longWay = boundLiftedPpu();
        swapTo(longWay, "Crane", "Crane_Fast");
        swapTo(longWay, "Crane", "Crane_Standard");
        swapTo(longWay, "Crane", "Crane_Fast");
        swapTo(longWay, "Conveyor", "Conveyor_Fast");
        List<RuleApplication> longSequence = List.of(SWAP_CRANE,
                RuleApplication.swapModel("Crane", "Crane_Fast", "Crane_Standard"), SWAP_CRANE, SWAP_CONVEYOR);

        List<Candidate> front = builder.build(start, List.of(
                new FrontBuilder.Member(longSequence, longWay),
                new FrontBuilder.Member(List.of(SWAP_CRANE, SWAP_CONVEYOR), fastPlant())));

        assertEquals(1, front.size());
        assertEquals(List.of(SWAP_CRANE, SWAP_CONVEYOR), front.get(0).sequence());
    }

    /**
     * FR-028: placeholders and no-op applications are dropped; an application whose effect is later
     * undone is kept (it changed the model when applied).
     */
    @Test
    void placeholdersAndNoOpsAreDropped() throws Exception {
        RuleApplication undone = RuleApplication.swapModel("Stack", "Stack_Standard", "Stack_Fast");
        RuleApplication back = RuleApplication.swapModel("Stack", "Stack_Fast", "Stack_Standard");
        List<RuleApplication> sequence = Arrays.asList(null, SWAP_CRANE,
                RuleApplication.reassignStep("MT_S4", "Crane", "Crane"), undone, null, back,
                RuleApplication.swapModel("Crane", "Crane_Fast", "Crane_Fast"), SWAP_CONVEYOR, null);

        List<Candidate> front = builder.build(start, List.of(new FrontBuilder.Member(sequence, fastPlant())));

        assertEquals(1, front.size());
        assertEquals(List.of(SWAP_CRANE, undone, back, SWAP_CONVEYOR), front.get(0).sequence());
    }

    /**
     * A plant dominated on ({@code maxU}, cost) is dropped; the front is sorted by cost. The fast
     * plant (218, 0.644) dominates the same plant with {@code Stack_Fast} (230, same {@code maxU});
     * a working Crane twin (298, lower {@code maxU}) is not dominated and comes second.
     */
    @Test
    void dominatedPlantIsDroppedAndFrontIsSortedByCost() throws Exception {
        Resource fast = fastPlant();
        Resource dominated = fastPlant();
        swapTo(dominated, "Stack", "Stack_Fast");
        Resource twin = fastPlant();
        EObject crane2 = addTwin(twin, resource(twin, "Crane"));
        moveStep(twin, "MT_S4", crane2);

        Scores fastScores = evaluator.evaluate(fast).scores();
        Scores dominatedScores = evaluator.evaluate(dominated).scores();
        Scores twinScores = evaluator.evaluate(twin).scores();
        assertEquals(230.0, dominatedScores.cost(), 1e-9);
        assertEquals(fastScores.maxUtilization(), dominatedScores.maxUtilization(), 1e-12);
        assertTrue(twinScores.feasible());
        assertTrue(twinScores.maxUtilization() < fastScores.maxUtilization(), twinScores.toString());
        assertTrue(twinScores.cost() > fastScores.cost());

        List<RuleApplication> twinSequence = List.of(SWAP_CRANE, SWAP_CONVEYOR,
                RuleApplication.addTwin("Crane", "Crane 2"), RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2"));
        List<Candidate> front = builder.build(start, List.of(
                new FrontBuilder.Member(twinSequence, twin),
                new FrontBuilder.Member(List.of(SWAP_CRANE, SWAP_CONVEYOR,
                        RuleApplication.swapModel("Stack", "Stack_Standard", "Stack_Fast")), dominated),
                new FrontBuilder.Member(List.of(SWAP_CRANE, SWAP_CONVEYOR), fast)));

        assertEquals(2, front.size());
        assertEquals(218.0, front.get(0).scores().cost(), 1e-9);
        assertEquals(List.of(SWAP_CRANE, SWAP_CONVEYOR), front.get(0).sequence());
        assertEquals(298.0, front.get(1).scores().cost(), 1e-9);
        assertEquals(twinSequence, front.get(1).sequence());
        for (Candidate c : front) {
            assertTrue(c.scores().feasible());
        }
    }

    /**
     * T040 (FR-034): a non-dominated feasible plant that the search met but that left its final
     * population is still in the front, since the front is built from every plant evaluated (the
     * {@link FrontBuilder.Archive}). The working Crane twin (298, lower {@code maxU}) is met first,
     * then the fast plant (218); the plant with {@code Stack_Fast} (230, dominated), an idle twin of
     * the Crane (298 before its pruning, 218 after: the fast plant, met earlier, is kept) and the
     * infeasible start are not kept. The final population holds only the fast and the dominated plant.
     */
    @Test
    void nonDominatedPlantNoLongerInThePopulationIsInTheFront() throws Exception {
        Resource twin = fastPlant();
        moveStep(twin, "MT_S4", addTwin(twin, resource(twin, "Crane")));
        Resource fast = fastPlant();
        Resource dominated = fastPlant();
        swapTo(dominated, "Stack", "Stack_Fast");
        Resource idle = fastPlant();
        addTwin(idle, resource(idle, "Crane"));
        Resource infeasible = boundLiftedPpu();
        List<RuleApplication> twinSequence = List.of(SWAP_CRANE, SWAP_CONVEYOR,
                RuleApplication.addTwin("Crane", "Crane 2"), RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2"));
        List<RuleApplication> fastSequence = List.of(SWAP_CRANE, SWAP_CONVEYOR);
        List<RuleApplication> dominatedSequence = List.of(SWAP_CRANE, SWAP_CONVEYOR,
                RuleApplication.swapModel("Stack", "Stack_Standard", "Stack_Fast"));
        List<RuleApplication> idleSequence = List.of(SWAP_CRANE, SWAP_CONVEYOR, RuleApplication.addTwin("Crane", "Crane 2"));

        List<Candidate> fromPopulation = builder.build(start, List.of(
                new FrontBuilder.Member(dominatedSequence, dominated), new FrontBuilder.Member(fastSequence, fast)));
        assertEquals(1, fromPopulation.size(), "the final population alone loses the twin plant");

        try (FrontBuilder.Archive archive = new FrontBuilder.Archive(models)) {
            assertTrue(archive.offer(twinSequence, twin, evaluator.evaluate(twin).scores()));
            assertTrue(archive.offer(fastSequence, fast, evaluator.evaluate(fast).scores()));
            assertFalse(archive.offer(dominatedSequence, dominated, evaluator.evaluate(dominated).scores()));
            assertFalse(archive.offer(idleSequence, idle, evaluator.evaluate(idle).scores()),
                    "once pruned, the idle twin's plant has the cost and maxU of the fast plant, met first");
            assertFalse(archive.offer(List.of(), infeasible, evaluator.evaluate(infeasible).scores()));
            assertEquals(List.of(twinSequence, fastSequence), archive.members().stream().map(FrontBuilder.Member::sequence).toList());

            List<Candidate> front = builder.build(start, archive.members());

            assertEquals(2, front.size());
            assertEquals(218.0, front.get(0).scores().cost(), 1e-9);
            assertEquals(fastSequence, front.get(0).sequence());
            assertEquals(298.0, front.get(1).scores().cost(), 1e-9);
            assertEquals(twinSequence, front.get(1).sequence());
        }
    }

    /**
     * T040 (FR-034): a plant met later that dominates archived ones replaces them, their graphs are
     * discarded; the given graphs are only read.
     */
    @Test
    void archiveDropsThePlantsALaterPlantDominates() throws Exception {
        Resource dominated = fastPlant();
        swapTo(dominated, "Stack", "Stack_Fast");
        Resource fast = fastPlant();
        List<String> before = resourceNames(dominated);

        try (FrontBuilder.Archive archive = new FrontBuilder.Archive(models)) {
            assertTrue(archive.offer(List.of(SWAP_CRANE), dominated, evaluator.evaluate(dominated).scores()));
            assertTrue(archive.offer(List.of(SWAP_CONVEYOR), fast, evaluator.evaluate(fast).scores()));

            assertEquals(1, archive.members().size());
            assertEquals(List.of(SWAP_CONVEYOR), archive.members().get(0).sequence());
            assertEquals(Canonicalizer.signature(fast), Canonicalizer.signature(archive.members().get(0).graph()));
        }
        assertEquals(before, resourceNames(dominated));
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Resource boundLiftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    /** The lifted PPU, bound, with Crane and Conveyor on {@code _Fast}: feasible, cost 218. */
    private Resource fastPlant() {
        Resource d = boundLiftedPpu();
        swapTo(d, "Crane", "Crane_Fast");
        swapTo(d, "Conveyor", "Conveyor_Fast");
        return d;
    }

    private static void swapTo(Resource d, String resource, String className) {
        EObject r = resource(d, resource);
        assertTrue(rules.apply("swapModel", new EGraphImpl(d), Map.of("r", r, "c2", catalogueClass(d, className))),
                "swapModel " + resource + " to " + className);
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

    private static void removeTwin(Resource d, EObject twin) {
        assertTrue(rules.apply("removeTwin", new EGraphImpl(d), Map.of("t", twin)), "removeTwin did not apply");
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

    private static List<String> resourceNames(Resource d) {
        List<String> names = new ArrayList<>();
        CatalogueModels.resources(d).forEach(r -> names.add(CatalogueModels.name(r)));
        return names;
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
