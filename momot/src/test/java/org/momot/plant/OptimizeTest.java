// SPDX-License-Identifier: Apache-2.0
package org.momot.plant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.evaluate.Evaluator;
import org.momot.plant.evaluate.JmtMva;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Lifter;
import org.momot.plant.rules.PlantRules;
import org.momot.plant.search.FrontBuilder;
import org.momot.plant.search.RuleApplication;
import org.momot.plant.search.SearchSettings;

/**
 * T024: the {@code optimize} pipeline (contracts/optimize-cli.md phases,
 * exit codes and error lines; spec.md edge cases "Input rejected by the public checks", "Resource
 * with no kind in the default catalogue", "No feasible plant found"). Inputs are built in memory from
 * the public {@code ppu-high-demand.aml} and written under {@code target/test-out/optimize/}; the
 * search runs with a very small budget.
 */
class OptimizeTest {

    private static final Path OUT_ROOT = Path.of("target/test-out/optimize");
    /**
     * Three generations of 4: MOEA stops after a whole generation, so a budget of 10 ran 12
     * evaluations too; with 12 the budget is the number of evaluations run (T039, firstEvaluation).
     */
    private static final SearchSettings TINY = SearchSettings.DEFAULT.withBudget(4, 12);

    private static CaexModels models;
    private static Resource ppu;

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
    }

    @AfterAll
    static void discard() {
        if (models != null && ppu != null) {
            models.discard(ppu);
        }
    }

    /** A resource whose kind is not in the default catalogue: rejected while lifting, no search. */
    @Test
    void resourceWithUnknownKindIsRejected() throws Exception {
        Path dir = fresh("robot");
        Path in = variant(dir, m -> set(element(m, "Stamp"), "name", "Robot"));
        Path out = dir.resolve("out");

        Run run = run(in, out);

        assertEquals(1, run.code, run.err);
        assertTrue(run.lines().contains("optimize: input rejected: resource 'Robot': kind not in the default catalogue"),
                run.err);
        assertNoSearch(run, out);
    }

    /** A missing connector between consecutive steps: rejected with the public aml2pmif message. */
    @Test
    void missingConnectorIsRejectedByThePublicChecks() throws Exception {
        Path dir = fresh("connector");
        Path in = variant(dir, m -> EcoreUtil.delete(element(m, "Crane->Conveyor")));
        Path out = dir.resolve("out");

        Run run = run(in, out);

        assertEquals(1, run.code, run.err);
        assertTrue(run.lines().contains("optimize: input rejected by the public checks: workload 'MT': no connector"
                + " from server 'Crane' to server 'Conveyor' between consecutive steps 'MT_S4' and 'MT_S5'"), run.err);
        assertNoSearch(run, out);
    }

    /** The public PPU with a very small budget: phase lines, the start folder, the log, a summary. */
    @Test
    void liftedPpuWritesTheStartAndTheSummary() throws Exception {
        Path dir = fresh("ppu");
        Path in = CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml");
        Path out = dir.resolve("out");

        Run run = run(in, out);
        List<String> lines = run.lines();

        assertEquals("optimize: reading " + in, lines.get(0), run.err);
        assertEquals("optimize: lifted (default catalogue)", lines.get(1), run.err);
        assertEquals("optimize: start: cost 170.0, capacity 1.035, max U 0.966 (Crane), infeasible", lines.get(2),
                run.err);
        assertEquals("optimize: search: NSGA-II, 12 evaluations, seed 42", lines.get(3), run.err);
        assertTrue(lines.get(4).matches("optimize: search done in \\d+\\.\\d s: \\d+ feasible candidates, front of \\d+"),
                lines.get(4));

        Properties start = properties(out.resolve("start/scores.properties"));
        assertEquals("false", start.getProperty("feasible"));
        assertEquals("170.0", start.getProperty("cost"));
        assertEquals("Crane", start.getProperty("mostLoaded"));
        for (String file : List.of("ppu-high-demand-with-catalogue.aml", "ppu-high-demand-optimized.aml",
                "sequence.txt")) {
            assertTrue(Files.isRegularFile(out.resolve("start").resolve(file)), file);
        }
        assertEquals("", Files.readString(out.resolve("start/sequence.txt")));
        assertTrue(Files.isRegularFile(out.resolve("summary.md")));
        assertEquals(run.err, Files.readString(out.resolve("optimize.log"), StandardCharsets.UTF_8),
                "optimize.log holds the lines printed to stderr");
        // T036: JMT ran under <out>/work, deleted once the search has run to its end.
        assertFalse(Files.exists(out.resolve(Optimize.WORK)), "work folder left in " + out);
        // Constitution 1.3.0: the front is not simulated, no confirmation phase, column or file.
        assertTrue(lines.stream().noneMatch(l -> l.startsWith("optimize: confirm")), run.err);
        assertFalse(Files.readString(out.resolve("summary.md")).contains("Confirmed"));

        if (run.code == 0) {
            assertFalse(Files.exists(out.resolve("model-01/confirmation.properties")));
            assertFalse(Files.exists(out.resolve("model-01/chain")));
            assertTrue(lines.get(4).endsWith("front of " + count(out) + ""), lines.get(4));
            assertTrue(count(out) >= 1);
            assertEquals("optimize: done", lines.get(lines.size() - 1));
            Properties first = properties(out.resolve("model-01/scores.properties"));
            assertEquals("true", first.getProperty("feasible"));
        } else {
            assertEquals(1, run.code, run.err);
            assertTrue(lines.get(lines.size() - 1).matches(
                    "optimize: no feasible plant found; best candidate: max U \\d\\.\\d{3} at '.+'"), run.err);
            assertFalse(Files.exists(out.resolve("model-01")));
            assertTrue(Files.readString(out.resolve("summary.md")).contains("No feasible plant found"));
        }
        assertCandidates(out);
    }

    /**
     * T039 (FR-033): {@code candidates.csv} holds one row per distinct plant evaluated, sorted; its
     * {@code front} rows are exactly the written models, with their {@code scores.properties} values,
     * and the sequence of each, shortened as in T038, is that model's {@code sequence.txt}.
     */
    private static void assertCandidates(Path out) throws Exception {
        List<String> text = Files.readAllLines(out.resolve("candidates.csv"), StandardCharsets.UTF_8);
        assertEquals("signature,cost,capacity,maxUtilization,mostLoaded,sojourn,feasible,front,firstEvaluation,sequence",
                text.get(0));
        List<Map<String, String>> rows = new ArrayList<>();
        List<String> header = csv(text.get(0));
        for (String line : text.subList(1, text.size())) {
            List<String> cells = csv(line);
            assertEquals(header.size(), cells.size(), line);
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < header.size(); i++) {
                row.put(header.get(i), cells.get(i));
            }
            rows.add(row);
        }
        assertFalse(rows.isEmpty(), "no candidate");
        assertEquals(rows.size(), rows.stream().map(r -> r.get("signature")).distinct().count(), "rows not distinct");

        Comparator<Map<String, String>> order = Comparator
                .comparingDouble((Map<String, String> r) -> number(r.get("cost")))
                .thenComparing(r -> number(r.get("capacity")), Comparator.reverseOrder())
                .thenComparing(r -> r.get("signature"));
        List<Map<String, String>> sorted = new ArrayList<>(rows);
        sorted.sort(order);
        assertEquals(sorted, rows, "rows not sorted by cost, capacity descending, signature");

        boolean searched = false;
        for (Map<String, String> row : rows) {
            String first = row.get("firstEvaluation");
            if (!first.isEmpty()) {
                searched = true;
                int n = Integer.parseInt(first);
                assertTrue(n >= 1 && n <= TINY.maxEvaluations(), "firstEvaluation " + n);
            }
        }
        assertTrue(searched, "no plant of the search");

        List<String> folders = new ArrayList<>();
        try (Stream<Path> list = Files.list(out)) {
            list.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("model-")).sorted().forEach(folders::add);
        }
        List<Map<String, String>> front = rows.stream().filter(r -> !r.get("front").isEmpty()).toList();
        assertEquals(folders, front.stream().map(r -> r.get("front")).sorted().toList(), "front rows");
        assertFrontIsTheNonDominatedFeasibleRows(rows);

        Resource start = new Lifter(models).toCatalogueModel(ppu).model();
        try (PlantRules rules = new PlantRules(models);
                Evaluator evaluator = new Evaluator(models, new JmtMva(OUT_ROOT.resolve("jmt").toAbsolutePath()))) {
            FrontBuilder builder = new FrontBuilder(models, rules, evaluator);
            for (Map<String, String> row : front) {
                Path folder = out.resolve(row.get("front"));
                Properties scores = properties(folder.resolve("scores.properties"));
                for (String key : List.of("cost", "capacity", "maxUtilization", "mostLoaded", "sojourn", "feasible")) {
                    assertEquals(scores.getProperty(key), row.get(key), row.get("front") + " " + key);
                }
                List<RuleApplication> sequence = new ArrayList<>();
                if (!row.get("sequence").isEmpty()) {
                    for (String application : row.get("sequence").split(" ; ")) {
                        sequence.add(RuleApplication.parse(application));
                    }
                }
                StringBuilder shortened = new StringBuilder();
                builder.shortened(start, sequence).forEach(a -> shortened.append(a).append('\n'));
                assertEquals(Files.readString(folder.resolve("sequence.txt")), shortened.toString(),
                        row.get("front") + " sequence");
            }
        } finally {
            if (start != ppu) {
                models.discard(start);
            }
        }
    }

    /**
     * T040 (FR-034): the {@code front} rows are exactly the feasible rows that no other feasible row
     * dominates on (capacity, cost), plants with the same cost and capacity once.
     */
    private static void assertFrontIsTheNonDominatedFeasibleRows(List<Map<String, String>> rows) {
        List<List<Double>> feasible = rows.stream().filter(r -> r.get("feasible").equals("true"))
                .map(r -> List.of(number(r.get("capacity")), number(r.get("cost")))).toList();
        Set<List<Double>> nonDominated = new HashSet<>();
        for (List<Double> p : feasible) {
            if (feasible.stream().noneMatch(q -> q.get(0) >= p.get(0) && q.get(1) <= p.get(1)
                    && (q.get(0) > p.get(0) || q.get(1) < p.get(1)))) {
                nonDominated.add(p);
            }
        }
        List<List<Double>> front = rows.stream().filter(r -> !r.get("front").isEmpty())
                .map(r -> List.of(number(r.get("capacity")), number(r.get("cost")))).toList();
        assertEquals(front.size(), Set.copyOf(front).size(), "two front rows with the same cost and capacity: " + front);
        assertEquals(nonDominated, Set.copyOf(front), "front rows (capacity, cost) vs the non-dominated feasible rows");
    }

    /** The cells of one CSV line (RFC 4180 quoting, no line break inside a cell). */
    private static List<String> csv(String line) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    private static double number(String text) {
        return text.equals("inf") ? Double.POSITIVE_INFINITY
                : text.equals("-inf") ? Double.NEGATIVE_INFINITY : Double.parseDouble(text);
    }

    // --- helpers ---------------------------------------------------------------------------------

    private record Run(int code, String err) {
        List<String> lines() {
            return err.lines().toList();
        }
    }

    private static Run run(Path in, Path out) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int code;
        try (PrintStream err = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            code = new Optimize().run(in, out, 42L, err, TINY);
        }
        return new Run(code, buffer.toString(StandardCharsets.UTF_8));
    }

    private static void assertNoSearch(Run run, Path out) {
        assertFalse(Files.exists(out.resolve("model-01")), "no front written");
        assertFalse(Files.exists(out.resolve("start")), "nothing written for a rejected input");
        assertTrue(run.lines().stream().noneMatch(l -> l.startsWith("optimize: search")), run.err);
    }

    private static int count(Path out) throws IOException {
        try (Stream<Path> list = Files.list(out)) {
            return (int) list.filter(p -> p.getFileName().toString().startsWith("model-")).count();
        }
    }

    /** Writes a changed copy of the public PPU into {@code dir/in.aml}. */
    private static Path variant(Path dir, Consumer<Resource> change) throws IOException {
        Resource copy = models.copy(ppu);
        try {
            change.accept(copy);
            Path file = dir.resolve("in.aml");
            models.write(copy, file);
            return file;
        } finally {
            models.discard(copy);
        }
    }

    private static EObject element(Resource model, String name) {
        for (var it = model.getAllContents(); it.hasNext();) {
            EObject e = it.next();
            EStructuralFeature f = e.eClass().getEStructuralFeature("name");
            if (f != null && name.equals(e.eGet(f))) {
                return e;
            }
        }
        throw new AssertionError("no element named " + name);
    }

    private static void set(EObject e, String feature, Object value) {
        e.eSet(e.eClass().getEStructuralFeature(feature), value);
    }

    private static Properties properties(Path file) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    private static Path fresh(String name) throws IOException {
        Path dir = OUT_ROOT.resolve(name);
        if (Files.exists(dir)) {
            try (Stream<Path> walk = Files.walk(dir)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            }
        }
        Files.createDirectories(dir);
        return dir;
    }
}
