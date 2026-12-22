// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.output;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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
import org.momot.plant.search.Candidate;
import org.momot.plant.search.RuleApplication;

/**
 * T022: the output folder of contracts/output-folder.md (research.md R-15, FR-009, FR-026, FR-027),
 * written for a start and two front models built from the model with catalogue lifted from the public
 * {@code ppu-high-demand.aml}:
 *
 * <ul>
 *   <li>start: the lifted PPU (cost 170, {@code maxU} 0.966 at Crane, infeasible);
 *   <li>the fast plant: Crane and Conveyor on {@code _Fast} (cost 218);
 *   <li>the twin plant: the fast plant with a working {@code Crane 2} (cost 298).
 * </ul>
 */
class OutputWriterTest {

    private static final Path OUT_ROOT = Path.of("target/test-out/output-writer");
    private static final RuleApplication SWAP_CRANE = RuleApplication.swapModel("Crane", "Crane_Standard", "Crane_Fast");
    private static final RuleApplication SWAP_CONVEYOR =
            RuleApplication.swapModel("Conveyor", "Conveyor_Standard", "Conveyor_Fast");

    private static CaexModels models;
    private static PlantRules rules;
    private static Evaluator evaluator;
    private static final List<Resource> created = new ArrayList<>();
    private static OutputWriter.Model start;
    private static OutputWriter.Model fast;
    private static OutputWriter.Model twin;

    /** The work folder of JMT (T036: never under the current directory). */
    @TempDir
    static Path work;

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        rules = new PlantRules(models);
        evaluator = new Evaluator(models, new JmtMva(work));
        Resource ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        created.add(ppu);
        Lifter lifter = new Lifter(models);

        Resource startGraph = bound(lifter.toCatalogueModel(ppu).model());
        start = model(startGraph, List.of());

        Resource fastGraph = fastPlant(lifter, ppu);
        fast = model(fastGraph, List.of(SWAP_CRANE, SWAP_CONVEYOR));

        Resource twinGraph = fastPlant(lifter, ppu);
        EObject crane2 = addTwin(twinGraph, resource(twinGraph, "Crane"));
        moveStep(twinGraph, "MT_S4", crane2);
        twin = model(twinGraph, List.of(SWAP_CRANE, SWAP_CONVEYOR, RuleApplication.addTwin("Crane", "Crane 2"),
                RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2")));

        assertFalse(start.candidate().scores().feasible());
        assertTrue(fast.candidate().scores().feasible());
        assertTrue(twin.candidate().scores().feasible());
        assertEquals(298.0, twin.candidate().scores().cost(), 1e-9);
    }

    @AfterAll
    static void close() {
        if (evaluator != null) {
            evaluator.close();
        }
        if (rules != null) {
            rules.close();
        }
        if (models != null) {
            created.forEach(models::discard);
        }
    }

    /** FR-009: {@code start/} holds the unbound model with catalogue, its optimized model, scores and an empty sequence. */
    @Test
    void startFolderHoldsTheStartingPoint() throws Exception {
        Path out = fresh("start");
        OutputWriter writer = new OutputWriter(models, out, "ppu-high-demand", "capacity-cost", 42);

        Path dir = writer.writeStart(start);

        assertEquals(out.resolve("start"), dir);
        assertEquals(Set.of("ppu-high-demand-with-catalogue.aml", "ppu-high-demand-optimized.aml", "scores.properties", "sequence.txt"), fileNames(dir));
        assertEquals("", Files.readString(dir.resolve("sequence.txt")));
        Properties p = read(dir.resolve("scores.properties"));
        assertEquals("170.0", p.getProperty("cost"));
        assertEquals("false", p.getProperty("feasible"));
        assertEquals("Crane", p.getProperty("mostLoaded"));
        assertEquals(0.966, Double.parseDouble(p.getProperty("utilization.Crane")), 5e-4);
        assertEquals(0.920, Double.parseDouble(p.getProperty("utilization.Conveyor")), 5e-4);
        assertScores(start.candidate().scores(), p);
        assertWrittenModels(dir, start.candidate());
    }

    /**
     * FR-026: every front model gets its folder, numbered by cost from {@code model-01}, with the exact
     * key set of the contract, numbers via {@code Double.toString} and the rule sequence.
     */
    @Test
    void frontModelsAreNumberedByCostWithTheirFiles() throws Exception {
        Path out = fresh("front");
        OutputWriter writer = new OutputWriter(models, out, "ppu-high-demand", "capacity-cost", 42);

        List<String> names = writer.writeFront(List.of(twin, fast));

        assertEquals(List.of("model-01", "model-02"), names);
        List<OutputWriter.Model> inCostOrder = List.of(fast, twin);
        for (int i = 0; i < names.size(); i++) {
            Path dir = out.resolve(names.get(i));
            Candidate c = inCostOrder.get(i).candidate();
            assertEquals(Set.of("ppu-high-demand-with-catalogue.aml", "ppu-high-demand-optimized.aml", "scores.properties", "sequence.txt"), fileNames(dir));
            assertEquals(c.sequenceText(), Files.readString(dir.resolve("sequence.txt")));
            Properties p = read(dir.resolve("scores.properties"));
            assertScores(c.scores(), p);
            assertEquals("true", p.getProperty("feasible"));
            assertWrittenModels(dir, c);
        }
        assertEquals("""
                swapModel(resource=Crane, from=Crane_Standard, to=Crane_Fast)
                swapModel(resource=Conveyor, from=Conveyor_Standard, to=Conveyor_Fast)
                addTwin(resource=Crane, twin=Crane 2)
                reassignStep(step=MT_S4, from=Crane, to=Crane 2)
                """, Files.readString(out.resolve("model-02/sequence.txt")));
        Properties twinScores = read(out.resolve("model-02/scores.properties"));
        assertNotNull(twinScores.getProperty("utilization.Crane 2"), twinScores.toString());
        assertTrue(List.of(twinScores.getProperty("stations").split(",")).contains("Crane 2"),
                twinScores.getProperty("stations"));
    }

    /** R-15: keys sorted, no comment line, no date; station names with spaces escaped by {@code Properties}. */
    @Test
    void scoresPropertiesAreSortedWithoutComments() throws Exception {
        Path out = fresh("format");
        OutputWriter writer = new OutputWriter(models, out, "ppu-high-demand", "capacity-cost", 7);

        writer.writeStart(start);

        List<String> lines = Files.readAllLines(out.resolve("start/scores.properties"), StandardCharsets.UTF_8);
        List<String> keys = new ArrayList<>();
        for (String line : lines) {
            assertFalse(line.startsWith("#") || line.isBlank(), "comment or blank line: " + line);
            keys.add(line.substring(0, line.indexOf('=')).replace("\\ ", " "));
        }
        List<String> sorted = new ArrayList<>(keys);
        sorted.sort(Comparator.naturalOrder());
        assertEquals(sorted, keys);
        assertTrue(lines.contains("utilization.MT\\ Ramp=" + start.candidate().scores().utilization().get("MT Ramp")),
                lines.toString());
        assertTrue(lines.contains("seed=7"), lines.toString());
    }

    /** contracts/output-folder.md: an infinite sojourn is written {@code inf}. */
    @Test
    void infiniteSojournIsWrittenInf() throws Exception {
        Path out = fresh("inf");
        Candidate c = start.candidate();
        Scores s = c.scores();
        Map<String, Double> perProduct = new java.util.LinkedHashMap<>();
        s.sojournPerProduct().keySet().forEach(k -> perProduct.put(k, Double.POSITIVE_INFINITY));
        Scores saturated = new Scores(s.cost(), 1.2, 1 / 1.2, Double.POSITIVE_INFINITY, perProduct, s.utilization(),
                s.mostLoaded(), 0, 0.5, false);
        OutputWriter writer = new OutputWriter(models, out, "ppu-high-demand", "capacity-cost", 42);

        writer.writeStart(new OutputWriter.Model(new Candidate(c.catalogueModel(), c.signature(), List.of(), saturated),
                start.translated()));

        Properties p = read(out.resolve("start/scores.properties"));
        assertEquals("inf", p.getProperty("sojourn"));
        assertEquals("inf", p.getProperty("sojourn.MT"));
    }

    /**
     * FR-027: one row per model sorted by cost, with cost, capacity, sojourn time, the most loaded
     * station and its utilization; no JMT confirmation columns (constitution 1.3.0).
     */
    @Test
    void summaryHasOneRowPerModelByCost() throws Exception {
        Path out = fresh("summary");
        OutputWriter writer = new OutputWriter(models, out, "ppu-high-demand", "capacity-cost", 42);

        writer.writeSummary("ppu-high-demand.aml", true, start.candidate().scores(), List.of(twin, fast), null);

        String summary = Files.readString(out.resolve("summary.md"));
        assertTrue(summary.startsWith("# Pareto front — profile capacity-cost, seed 42\n"), summary);
        assertTrue(summary.contains("Input: `ppu-high-demand.aml` (lifted). Start: cost 170.0, capacity 1.035, "
                + "max U 0.966 (Crane), infeasible."), summary);
        assertTrue(summary.contains(
                "| Model | Cost | Capacity | Sojourn (s) | Most loaded | U max |\n"
                        + "|---|---:|---:|---:|---|---:|\n"), summary);
        assertFalse(summary.contains("Confirmed"), summary);
        assertFalse(summary.contains("JMT max deviation"), summary);
        List<String> rows = rows(summary);
        assertEquals(2, rows.size(), summary);
        assertTrue(rows.get(0).startsWith("| model-01 | 218.0 | 1.553 | "), rows.get(0));
        assertTrue(rows.get(0).endsWith(" | Crane | 0.644 |"), rows.get(0));
        assertTrue(rows.get(1).startsWith("| model-02 | 298.0 | "), rows.get(1));
        assertFalse(summary.contains("No feasible plant"), summary);
    }

    /** FR-027: the input line names a model with catalogue that was used as is. */
    @Test
    void summaryOfAModelWithCatalogue() throws Exception {
        Path out = fresh("with-catalogue");
        OutputWriter writer = new OutputWriter(models, out, "ppu-high-demand", "capacity-cost", 42);

        writer.writeSummary("plant.aml", false, start.candidate().scores(), List.of(fast, twin), null);

        String summary = Files.readString(out.resolve("summary.md"));
        assertTrue(summary.contains("Input: `plant.aml` (model with catalogue)."), summary);
        assertEquals(2, rows(summary).size(), summary);
    }

    /** Edge case "No feasible plant found": empty table and a line naming the best candidate's station. */
    @Test
    void summaryOfAnEmptyFront() throws Exception {
        Path out = fresh("empty");
        OutputWriter writer = new OutputWriter(models, out, "ppu-high-demand", "capacity-cost", 42);

        writer.writeSummary("ppu-high-demand.aml", true, start.candidate().scores(), List.of(),
                start.candidate().scores());

        String summary = Files.readString(out.resolve("summary.md"));
        assertEquals(List.of(), rows(summary));
        assertTrue(summary.contains("No feasible plant found; best candidate: max U 0.966 at 'Crane'."), summary);
    }

    /** A-14: files of a previous run with the same names are overwritten. */
    @Test
    void filesOfAPreviousRunAreOverwritten() throws Exception {
        Path out = fresh("overwrite");
        Path dir = out.resolve("model-01");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("sequence.txt"), "stale line\nanother stale line\nand a third one\n");
        Files.writeString(dir.resolve("scores.properties"), "stale=1\n");
        Files.writeString(out.resolve("summary.md"), "stale summary that is much longer than nothing at all\n");
        OutputWriter writer = new OutputWriter(models, out, "ppu-high-demand", "capacity-cost", 42);

        writer.writeFront(List.of(fast));
        writer.writeSummary("x.aml", true, start.candidate().scores(), List.of(fast), null);

        assertEquals(fast.candidate().sequenceText(), Files.readString(dir.resolve("sequence.txt")));
        assertNull(read(dir.resolve("scores.properties")).getProperty("stale"));
        assertFalse(Files.readString(out.resolve("summary.md")).contains("stale"));
    }

    /** The file names come from the input file name without {@code .aml}. */
    @Test
    void fileNamesComeFromTheInputStem() {
        assertEquals("ppu-high-demand", OutputWriter.stem(Path.of("../examples/what-if/ppu-high-demand.aml")));
        assertEquals("plant.v2", OutputWriter.stem(Path.of("plant.v2.aml")));
        assertEquals("plant", OutputWriter.stem(Path.of("plant")));
        assertEquals("ppu-with-catalogue.aml", OutputWriter.withCatalogueFile("ppu"));
        assertEquals("ppu-optimized.aml", OutputWriter.optimizedFile("ppu"));
    }

    // --- assertions ------------------------------------------------------------------------------

    /** The exact key set of the contract and every number written with {@code Double.toString}. */
    private static void assertScores(Scores s, Properties p) {
        Set<String> expected = new TreeSet<>(List.of("profile", "seed", "cost", "capacity", "maxUtilization",
                "mostLoaded", "sojourn", "layoutViolations", "utilizationViolation", "feasible", "stations",
                "products"));
        s.sojournPerProduct().keySet().forEach(k -> expected.add("sojourn." + k));
        s.utilization().keySet().forEach(k -> expected.add("utilization." + k));
        assertEquals(expected, new TreeSet<>(p.stringPropertyNames()));

        assertEquals("capacity-cost", p.getProperty("profile"));
        assertEquals(Double.toString(s.cost()), p.getProperty("cost"));
        assertEquals(Double.toString(s.capacity()), p.getProperty("capacity"));
        assertEquals(Double.toString(s.maxUtilization()), p.getProperty("maxUtilization"));
        assertEquals(Double.toString(s.sojourn()), p.getProperty("sojourn"));
        assertEquals(Double.toString(s.utilizationViolation()), p.getProperty("utilizationViolation"));
        assertEquals(Integer.toString(s.layoutViolations()), p.getProperty("layoutViolations"));
        assertEquals(s.mostLoaded(), p.getProperty("mostLoaded"));
        s.utilization().forEach((k, v) -> assertEquals(Double.toString(v), p.getProperty("utilization." + k), k));
        s.sojournPerProduct().forEach((k, v) -> assertEquals(Double.toString(v), p.getProperty("sojourn." + k), k));
        assertEquals(String.join(",", s.utilization().keySet()), p.getProperty("stations"));
        assertEquals(String.join(",", s.sojournPerProduct().keySet()), p.getProperty("products"));
        assertEquals("Stack,Crane", p.getProperty("stations").substring(0, "Stack,Crane".length()));
        assertEquals("MT,PWT,PBT", p.getProperty("products"));
    }

    /**
     * Both {@code .aml} files read back with {@link CaexModels}: no {@code baseSystemUnit} anywhere, the
     * model with catalogue is the candidate's plant, the optimized model has {@code ServiceTime} on every step.
     */
    private static void assertWrittenModels(Path dir, Candidate c) throws Exception {
        for (String file : List.of("ppu-high-demand-with-catalogue.aml", "ppu-high-demand-optimized.aml")) {
            assertFalse(Files.readString(dir.resolve(file)).contains("baseSystemUnit"), file);
            Resource read = models.read(dir.resolve(file));
            try {
                read.getAllContents().forEachRemaining(e -> {
                    if (e.eClass().getName().equals("InternalElement")) {
                        assertNull(CatalogueModels.get(e, "baseSystemUnit"), file + ": " + CatalogueModels.name(e));
                    }
                });
                assertEquals(c.signature(), Canonicalizer.signature(read), file);
                for (EObject step : CatalogueModels.steps(read)) {
                    boolean hasServiceTime = CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME) != null;
                    assertEquals(file.equals("ppu-high-demand-optimized.aml"), hasServiceTime, file + ": " + CatalogueModels.name(step));
                }
            } finally {
                models.discard(read);
            }
        }
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static Path fresh(String name) throws IOException {
        Path out = OUT_ROOT.resolve(name);
        if (Files.exists(out)) {
            try (Stream<Path> walk = Files.walk(out)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            }
        }
        return out;
    }

    private static Set<String> fileNames(Path dir) throws IOException {
        try (Stream<Path> list = Files.list(dir)) {
            return new HashSet<>(list.map(p -> p.getFileName().toString()).toList());
        }
    }

    private static Properties read(Path file) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    /** The table rows of a summary, the header and separator excluded. */
    private static List<String> rows(String summary) {
        return summary.lines().filter(l -> l.startsWith("| model-")).toList();
    }

    private static OutputWriter.Model model(Resource graph, List<RuleApplication> sequence) throws Exception {
        Evaluator.Evaluation e = evaluator.evaluate(graph);
        return new OutputWriter.Model(new Candidate(e.catalogueModel(), e.signature(), sequence, e.scores()), e.translated());
    }

    private static Resource bound(Resource d) {
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    private static Resource fastPlant(Lifter lifter, Resource ppu) {
        Resource d = bound(lifter.toCatalogueModel(ppu).model());
        swapTo(d, "Crane", "Crane_Fast");
        swapTo(d, "Conveyor", "Conveyor_Fast");
        return d;
    }

    private static void swapTo(Resource d, String resource, String className) {
        EObject r = resource(d, resource);
        EObject c = null;
        for (EObject k : CatalogueModels.list(CatalogueModels.catalogue(d), "systemUnitClass")) {
            if (className.equals(CatalogueModels.name(k))) {
                c = k;
            }
        }
        assertNotNull(c, className);
        assertTrue(rules.apply("swapModel", new EGraphImpl(d), Map.of("r", r, "c2", c)), "swapModel " + resource);
    }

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
}
