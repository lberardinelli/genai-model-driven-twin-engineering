// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.momot.plant.evaluate.Evaluator;
import org.momot.plant.evaluate.JmtMva;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;

/**
 * T023: the MOMoT search of research.md R-11 on the model with catalogue lifted from the public
 * {@code ppu-high-demand.aml}, with a reduced budget (population 10, 200 evaluations).
 *
 * <p>The two runs share one {@link Evaluator}: its cache only answers equal plants with equal
 * scores, so it cannot change what the search does, and the second run costs little (an uncached
 * evaluation runs the public {@code aml2pmif.etl}, about 1 s, and JMT mva, research.md R-16). The
 * scores are JMT's (T034): the lifted PPU has Crane U 0.966, see {@code EvaluatorTest}.
 */
class CapacityCostProblemTest {

    private static final SearchSettings REDUCED = SearchSettings.DEFAULT.withBudget(10, 200);
    private static final long SEED = 42;

    private static CaexModels models;
    private static Resource lifted;
    private static Evaluator evaluator;

    /** The work folder of JMT (T036: never under the current directory). */
    @TempDir
    static Path work;

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        Resource ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        lifted = new Lifter(models).toCatalogueModel(ppu).model();
        models.discard(ppu);
        evaluator = new Evaluator(models, new JmtMva(work));
    }

    @AfterAll
    static void close() {
        if (evaluator != null) {
            evaluator.close();
        }
        if (lifted != null) {
            models.discard(lifted);
        }
    }

    @Test
    void defaultSettingsAreThoseOfResearchR11() {
        SearchSettings s = SearchSettings.DEFAULT;
        assertEquals("NSGA-II", SearchSettings.ALGORITHM);
        assertEquals(8, s.solutionLength());
        assertEquals(50, s.population());
        assertEquals(1_000, s.maxEvaluations()); // 5,000 until 2026-12-20 (T041, research.md R-16)
        assertEquals(16, s.threads());
        assertEquals(List.of("addTwinOfInput", "addTwinOfTwin", "removeTwin", "reassignStepSameClass",
                "reassignStepOtherClass", "swapModel"), SearchSettings.UNITS);
        assertEquals(new SearchSettings(8, 10, 200), REDUCED);
    }

    /**
     * A reduced search ends with a non-empty population of sequences of at most 8 applications, and
     * a second run with the same seed gives the same plants with the same sequences, in order.
     */
    @Test
    void reducedSearchIsDeterministic() throws Exception {
        String before = Canonicalizer.signature(lifted);
        CapacityCostProblem problem = new CapacityCostProblem(models, evaluator, REDUCED);

        List<FrontBuilder.Member> first = problem.search(lifted, SEED);
        List<FrontBuilder.Member> second = List.of();
        try {
            List<String> firstRun = describe(first);
            int afterFirst = evaluator.transformations();
            second = problem.search(lifted, SEED);
            List<String> secondRun = describe(second);

            assertFalse(first.isEmpty(), "the search ended with an empty population");
            assertEquals(REDUCED.population(), first.size());
            for (FrontBuilder.Member m : first) {
                assertTrue(m.sequence().size() <= REDUCED.solutionLength(), "sequence too long: " + m.sequence());
                for (RuleApplication a : m.sequence()) {
                    assertNotNull(a, "a placeholder was reported: " + m.sequence());
                }
                // The plant is the one its own sequence builds from the start: no application of
                // another candidate leaked into it.
                long added = m.sequence().stream().filter(a -> a.rule().equals("addTwin")).count();
                long removed = m.sequence().stream().filter(a -> a.rule().equals("removeTwin")).count();
                long twins = CatalogueModels.resources(m.graph()).stream().filter(CatalogueModels::isTwin).count();
                assertEquals(added - removed, twins, "twins of " + m.sequence());
                assertEquals(CatalogueModels.resources(lifted).size() + twins, CatalogueModels.resources(m.graph()).size());
            }
            assertTrue(first.stream().anyMatch(m -> !m.sequence().isEmpty()), "no member changed the plant");
            // MOMoT takes the first match it is given: the matches must come in a seeded random
            // order, or every application would touch the same resource.
            Set<String> touched = new TreeSet<>();
            first.forEach(m -> m.sequence().stream().filter(a -> !a.rule().equals("removeTwin"))
                    .forEach(a -> touched.add(origin(a.parameters().get(a.rule().equals("reassignStep") ? "from" : "resource")))));
            assertTrue(touched.size() >= 3, "the search touched only " + touched);
            assertEquals(firstRun, secondRun);
            assertEquals(before, Canonicalizer.signature(lifted), "the search changed its input");
            assertTrue(CatalogueModels.resources(lifted).stream().allMatch(r -> CatalogueModels.get(r, "baseSystemUnit") == null),
                    "the search bound its input");
            System.out.println("CapacityCostProblemTest: transformations " + afterFirst + " + "
                    + (evaluator.transformations() - afterFirst) + ", cache hits " + evaluator.cacheHits());
            firstRun.forEach(line -> System.out.println("CapacityCostProblemTest: " + line.replace('\n', ' ')));
        } finally {
            first.forEach(m -> models.discard(m.graph()));
            second.forEach(m -> models.discard(m.graph()));
        }
    }

    /**
     * A member's sequence uses the canonical names of its own plant: replaying a twin's addTwin
     * gives a name that the canonical plant has, or the removed-twin form.
     */
    @Test
    void sequencesUseTheCanonicalNamesOfTheirPlant() throws Exception {
        CapacityCostProblem problem = new CapacityCostProblem(models, evaluator, REDUCED);
        List<FrontBuilder.Member> population = problem.search(lifted, SEED);
        try {
            for (FrontBuilder.Member m : population) {
                Resource canonical = models.copy(m.graph());
                try {
                    Canonicalizer.canonicalize(canonical);
                    List<String> names = new ArrayList<>();
                    CatalogueModels.resources(canonical).forEach(r -> names.add(CatalogueModels.name(r)));
                    for (RuleApplication a : m.sequence()) {
                        for (String p : List.of("resource", "twin", "from", "to", "stepsTo")) {
                            String value = a.parameters().get(p);
                            if (value == null || a.rule().equals("swapModel") && !p.equals("resource")) {
                                continue;
                            }
                            assertTrue(names.contains(value) || value.endsWith(" (removed twin)"),
                                    "'" + value + "' of " + a + " is not a resource of " + names);
                        }
                    }
                } finally {
                    models.discard(canonical);
                }
            }
        } finally {
            population.forEach(m -> models.discard(m.graph()));
        }
    }

    /** The input resource a displayed resource name stands for ({@code "Crane 2"} → {@code "Crane"}). */
    private static String origin(String name) {
        return name.replace(" (removed twin)", "").replaceAll(" \\d+$", "");
    }

    /** One line per member: the plant's signature and its sequence. */
    private static List<String> describe(List<FrontBuilder.Member> population) {
        List<String> lines = new ArrayList<>();
        for (FrontBuilder.Member m : population) {
            Resource canonical = models.copy(m.graph());
            try {
                Canonicalizer.canonicalize(canonical);
                lines.add(m.sequence() + "\n" + Canonicalizer.signature(canonical));
            } finally {
                models.discard(canonical);
            }
        }
        return lines;
    }
}
