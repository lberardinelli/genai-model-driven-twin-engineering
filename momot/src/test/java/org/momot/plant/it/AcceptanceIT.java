// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.momot.plant.Optimize;
import org.momot.plant.evaluate.JmtMva;
import org.momot.plant.evaluate.PmifTransformer;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.output.OutputWriter;
import org.momot.plant.search.RuleApplication;
import org.momot.plant.search.SearchSettings;

/**
 * T030: the acceptance check of the spec (constitution "Acceptance Criterion"; SC-001…SC-003, SC-005,
 * SC-007, SC-008; US1 scenarios 1–5 and 7). Listed in {@code scripts/long-tests.txt}: it runs only with
 * {@code FULL=1 scripts/check.sh} (one full search takes about half an hour, research.md R-11).
 *
 * <p>Runs {@code optimize} with {@link SearchSettings#DEFAULT}, seed 42, on the public
 * {@code ppu-high-demand.aml} into {@code target/it/acceptance/}, then checks the written folder
 * from its files only:
 *
 * <ul>
 *   <li>exit 0; the start has the README case 1 numbers (Crane 0.966, Conveyor 0.920, cost 170.0)
 *       and is infeasible;
 *   <li>a front of at least one model, each with its four files (US1 scenario 1, SC-001);
 *   <li>every station of every model at {@code U ≤ 0.85}, the stations of kind Crane and Conveyor
 *       (twins included) among them, and layout coherence re-checked here with an own loop over the
 *       products and links of the model with catalogue (US1 scenarios 2–3, SC-002);
 *   <li>cost, capacity {@code > 1/0.85}, weighted and per-product sojourn present, and no model
 *       dominated by another on (capacity, cost) (US1 scenario 4, SC-003);
 *   <li>utilizations recomputed from each optimized model with the public {@code aml2pmif.etl}
 *       ({@link PmifTransformer}), the JMVA writer and a new JMT run ({@link JmtMva}): equal to the
 *       reported ones to 1e-9 (US1 scenario 5; Principle IX: no own formula);
 *   <li>{@code ServiceTime = Work / Speed} on every step of every optimized model (SC-007);
 *   <li>at least one sequence other than a single {@code swapModel} of the Crane (US1 scenario 7,
 *       SC-005); no {@code addTwin} whose twin a later {@code removeTwin} removes (FR-028);
 *   <li>{@code candidates.csv} exists and its {@code front} rows are exactly the written models, with
 *       their costs (FR-033), and they are its non-dominated feasible rows on (capacity, cost)
 *       (FR-034);
 *   <li>the whole run within 60 minutes (SC-008): the search time of {@code optimize.log} and the
 *       time of the whole call measured here.
 * </ul>
 */
class AcceptanceIT {

    private static final long SEED = 42L;
    private static final double LIMIT = 0.85;
    private static final double TOLERANCE = 1e-9;
    private static final double MAX_SECONDS = 3600;
    private static final Pattern SEARCH_DONE = Pattern.compile("^optimize: search done in ([0-9.]+) s", Pattern.MULTILINE);

    private static CaexModels models;
    private static Path out;
    private static String stem;
    private static int exit;
    private static String lines;
    private static double seconds;

    @TempDir
    static Path jmtWork;

    @BeforeAll
    static void runOptimize() throws Exception {
        models = new CaexModels();
        Path repoRoot = CaexModels.repoRoot();
        Path in = repoRoot.resolve("examples/what-if/ppu-high-demand.aml");
        out = repoRoot.resolve("momot/target/it/acceptance").toAbsolutePath().normalize();
        stem = OutputWriter.stem(in);
        deleteRecursively(out);

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        long began = System.nanoTime();
        try (PrintStream err = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            exit = new Optimize().run(in, out, SEED, err, SearchSettings.DEFAULT);
        }
        seconds = (System.nanoTime() - began) / 1e9;
        lines = buffer.toString(StandardCharsets.UTF_8);
        System.out.printf("AcceptanceIT: optimize took %.1f s%n%s", seconds, lines);
    }

    @AfterAll
    static void release() {
        models = null;
    }

    /** US1 scenario 1, SC-001: exit 0 and a front of at least one model with its four files. */
    @Test
    void exitsZeroWithAFrontOfCompleteModels() throws IOException {
        assertEquals(0, exit, "optimize exit code; lines:\n" + lines);
        List<Path> front = frontModels();
        assertFalse(front.isEmpty(), "the front is empty");
        for (Path model : front) {
            for (String file : List.of(OutputWriter.withCatalogueFile(stem), OutputWriter.optimizedFile(stem),
                    OutputWriter.SCORES, OutputWriter.SEQUENCE)) {
                assertTrue(Files.isRegularFile(model.resolve(file)), "no " + file + " in " + model.getFileName());
            }
        }
        assertFalse(Files.exists(out.resolve(Optimize.WORK)), "the work folder was not deleted");
    }

    /** The start is the README case 1 model: Crane 0.966, Conveyor 0.920, cost 170.0, infeasible. */
    @Test
    void startHasTheNumbersOfTheWhatIf() throws IOException {
        Properties start = scores(out.resolve(OutputWriter.START));
        assertEquals(0.966, round3(number(start, "utilization.Crane")), "start: utilization.Crane");
        assertEquals(0.920, round3(number(start, "utilization.Conveyor")), "start: utilization.Conveyor");
        assertEquals("170.0", start.getProperty("cost"), "start: cost");
        assertEquals("false", start.getProperty("feasible"), "start: feasible");
    }

    /**
     * US1 scenarios 2–3, SC-002: every station at U ≤ 0.85 (the stations of kind Crane and Conveyor,
     * twins included, are among them) and every model layout-coherent.
     */
    @Test
    void everyStationIsWithinTheLimitAndEveryModelIsLayoutCoherent() throws Exception {
        for (Path model : nonEmptyFront()) {
            String name = model.getFileName().toString();
            Properties s = scores(model);
            assertEquals("true", s.getProperty("feasible"), name + ": feasible");
            Map<String, Double> utilization = utilizations(s);
            assertEquals(stations(s), utilization.keySet(), name + ": stations and utilization keys");
            utilization.forEach((station, u) -> assertTrue(u <= LIMIT, name + ": U of " + station + " = " + u));

            Resource m = models.read(model.resolve(OutputWriter.withCatalogueFile(stem)));
            try {
                int cranes = 0;
                int conveyors = 0;
                for (EObject resource : CatalogueModels.resources(m)) {
                    String kind = CatalogueModels.kindOf(resource);
                    String station = CatalogueModels.name(resource);
                    if (kind.equals("Crane") || kind.equals("Conveyor")) {
                        Double u = utilization.get(station);
                        assertNotNull(u, name + ": no utilization of the " + kind + " station '" + station + "'");
                        assertTrue(u <= LIMIT, name + ": " + kind + " station '" + station + "' at U = " + u);
                        if (kind.equals("Crane")) {
                            cranes++;
                        } else {
                            conveyors++;
                        }
                    }
                }
                assertTrue(cranes >= 1 && conveyors >= 1, name + ": a Crane and a Conveyor station");
                assertLayoutCoherent(m, name);
            } finally {
                models.discard(m);
            }
        }
    }

    /**
     * US1 scenario 4, SC-003: cost, capacity > 1/0.85, weighted and per-product sojourn present; no
     * model dominated by another on (capacity, cost).
     */
    @Test
    void everyModelHasItsScoresAndNoneIsDominated() throws IOException {
        Map<String, double[]> points = new LinkedHashMap<>();
        for (Path model : nonEmptyFront()) {
            String name = model.getFileName().toString();
            Properties s = scores(model);
            double cost = number(s, "cost");
            double capacity = number(s, "capacity");
            assertTrue(Double.isFinite(cost) && cost > 0, name + ": cost " + cost);
            assertTrue(capacity > 1 / LIMIT, name + ": capacity " + capacity + " not > 1/0.85");
            double sojourn = number(s, "sojourn");
            assertTrue(Double.isFinite(sojourn) && sojourn > 0, name + ": sojourn " + sojourn);
            String products = s.getProperty("products");
            assertNotNull(products, name + ": no products key");
            List<String> productNames = List.of(products.split(","));
            assertEquals(Set.of("MT", "PWT", "PBT"), Set.copyOf(productNames), name + ": products");
            for (String product : productNames) {
                double t = number(s, "sojourn." + product);
                assertTrue(Double.isFinite(t) && t > 0, name + ": sojourn." + product + " " + t);
            }
            points.put(name, new double[] {capacity, cost});
        }
        for (Map.Entry<String, double[]> a : points.entrySet()) {
            for (Map.Entry<String, double[]> b : points.entrySet()) {
                if (a.getKey().equals(b.getKey())) {
                    continue;
                }
                double[] p = a.getValue();
                double[] q = b.getValue();
                boolean dominates = q[0] >= p[0] && q[1] <= p[1] && (q[0] > p[0] || q[1] < p[1]);
                assertFalse(dominates, b.getKey() + " dominates " + a.getKey() + " on (capacity, cost)");
            }
        }
    }

    /**
     * US1 scenario 5 (Principle IX): the utilizations recomputed from each optimized model with the
     * public transformation and a new JMT run equal the reported ones to 1e-9.
     */
    @Test
    void utilizationsRecomputedWithJmtMatchTheReportedOnes() throws Exception {
        PmifTransformer transformer = new PmifTransformer(models);
        JmtMva jmt = new JmtMva(jmtWork.toAbsolutePath());
        for (Path model : nonEmptyFront()) {
            String name = model.getFileName().toString();
            Map<String, Double> reported = utilizations(scores(model));
            Resource m = models.read(model.resolve(OutputWriter.optimizedFile(stem)));
            try {
                EObject network = transformer.transform(m);
                JmtMva.Result result = jmt.solve(network);
                assertFalse(result.saturated(), name + ": JMT saturated");
                assertEquals(reported.keySet(), result.stations().keySet(), name + ": stations of JMT's result");
                for (Map.Entry<String, Double> e : reported.entrySet()) {
                    assertEquals(result.utilization(e.getKey()), e.getValue(), TOLERANCE,
                            name + ": utilization of " + e.getKey());
                }
            } finally {
                models.discard(m);
            }
        }
    }

    /** SC-007: every step of every optimized model has {@code ServiceTime = Work / Speed}. */
    @Test
    void everyStepHasServiceTimeWorkOverSpeed() throws Exception {
        for (Path model : nonEmptyFront()) {
            String name = model.getFileName().toString();
            Resource m = models.read(model.resolve(OutputWriter.optimizedFile(stem)));
            try {
                List<EObject> steps = CatalogueModels.steps(m);
                assertEquals(14, steps.size(), name + ": steps");
                Map<String, EObject> owners = interfaceOwners(m);
                Map<String, String> links = links(m);
                EObject catalogue = CatalogueModels.catalogue(m);
                assertNotNull(catalogue, name + ": no MachineCatalogue");
                for (EObject step : steps) {
                    String s = name + " " + CatalogueModels.name(step);
                    double work = value(CatalogueModels.attribute(step, CatalogueModels.WORK), s + ".Work");
                    double serviceTime = value(CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME),
                            s + ".ServiceTime");
                    EObject resource = resourceOf(step, owners, links);
                    double speed = value(CatalogueModels.attribute(classOf(resource, catalogue), "Speed"), s + " Speed");
                    assertEquals(work / speed, serviceTime, TOLERANCE, s + ": ServiceTime = Work / Speed");
                }
            } finally {
                models.discard(m);
            }
        }
    }

    /**
     * US1 scenario 7, SC-005: some model is not the what-if's "faster Crane only"; FR-028: no
     * {@code addTwin} whose twin a later {@code removeTwin} removes.
     */
    @Test
    void sequencesGoBeyondTheWhatIfAndHoldNoUndoneTwin() throws IOException {
        boolean beyondWhatIf = false;
        for (Path model : nonEmptyFront()) {
            String name = model.getFileName().toString();
            List<RuleApplication> sequence = Files.readAllLines(model.resolve(OutputWriter.SEQUENCE), StandardCharsets.UTF_8)
                    .stream().filter(l -> !l.isBlank()).map(RuleApplication::parse).toList();
            assertFalse(sequence.isEmpty(), name + ": empty sequence (the start is infeasible)");
            boolean craneSwapOnly = sequence.size() == 1 && sequence.get(0).rule().equals("swapModel")
                    && sequence.get(0).parameters().get("resource").equals("Crane");
            beyondWhatIf |= !craneSwapOnly;
            for (int i = 0; i < sequence.size(); i++) {
                if (!sequence.get(i).rule().equals("addTwin")) {
                    continue;
                }
                String twin = sequence.get(i).parameters().get("twin");
                for (int j = i + 1; j < sequence.size(); j++) {
                    RuleApplication later = sequence.get(j);
                    assertFalse(later.rule().equals("removeTwin") && later.parameters().get("twin").equals(twin),
                            name + ": " + sequence.get(i) + " is undone by " + later);
                }
            }
        }
        assertTrue(beyondWhatIf, "every model of the front is a single swapModel of the Crane (SC-005)");
    }

    /** FR-033: {@code candidates.csv} exists and its {@code front} rows are the written models. */
    @Test
    void candidatesListTheFrontModels() throws IOException {
        Path csv = out.resolve(OutputWriter.CANDIDATES);
        assertTrue(Files.isRegularFile(csv), "no " + OutputWriter.CANDIDATES);
        List<String> rows = Files.readAllLines(csv, StandardCharsets.UTF_8);
        assertFalse(rows.isEmpty(), "empty " + OutputWriter.CANDIDATES);
        List<String> header = csvCells(rows.get(0));
        int front = header.indexOf("front");
        int cost = header.indexOf("cost");
        int capacity = header.indexOf("capacity");
        int feasible = header.indexOf("feasible");
        assertTrue(front >= 0 && cost >= 0 && capacity >= 0 && feasible >= 0, "header: " + rows.get(0));
        Map<String, String> frontCosts = new TreeMap<>();
        List<List<Double>> feasiblePoints = new ArrayList<>();
        List<List<Double>> frontPoints = new ArrayList<>();
        for (String row : rows.subList(1, rows.size())) {
            List<String> cells = csvCells(row);
            assertEquals(header.size(), cells.size(), "cells of row " + row);
            List<Double> point = List.of(csvNumber(cells.get(capacity)), csvNumber(cells.get(cost)));
            if (cells.get(feasible).equals("true")) {
                feasiblePoints.add(point);
            }
            if (!cells.get(front).isEmpty()) {
                assertTrue(frontCosts.put(cells.get(front), cells.get(cost)) == null, "two rows of " + cells.get(front));
                frontPoints.add(point);
            }
        }
        Map<String, String> written = new TreeMap<>();
        for (Path model : nonEmptyFront()) {
            written.put(model.getFileName().toString(), scores(model).getProperty("cost"));
        }
        assertEquals(written, frontCosts, "front rows of " + OutputWriter.CANDIDATES + " (folder → cost)");

        // T040 (FR-034): the front rows are the feasible rows no other feasible row dominates on
        // (capacity, cost), plants with the same cost and capacity once.
        Set<List<Double>> nonDominated = new HashSet<>();
        for (List<Double> p : feasiblePoints) {
            if (feasiblePoints.stream().noneMatch(q -> q.get(0) >= p.get(0) && q.get(1) <= p.get(1)
                    && (q.get(0) > p.get(0) || q.get(1) < p.get(1)))) {
                nonDominated.add(p);
            }
        }
        assertEquals(frontPoints.size(), Set.copyOf(frontPoints).size(), "two front rows with the same cost and capacity");
        assertEquals(nonDominated, Set.copyOf(frontPoints),
                "front rows of " + OutputWriter.CANDIDATES + " vs its non-dominated feasible rows (capacity, cost)");
    }

    /** SC-008: the whole run within 60 minutes (search time from optimize.log, whole call measured). */
    @Test
    void wholeRunWithinAnHour() throws IOException {
        String log = Files.readString(out.resolve(Optimize.LOG), StandardCharsets.UTF_8);
        Matcher m = SEARCH_DONE.matcher(log);
        assertTrue(m.find(), "no 'search done in' line in " + Optimize.LOG + ":\n" + log);
        double search = Double.parseDouble(m.group(1));
        System.out.printf("AcceptanceIT: search %.1f s, whole optimize run %.1f s%n", search, seconds);
        assertTrue(search <= MAX_SECONDS, "search took " + search + " s");
        assertTrue(seconds <= MAX_SECONDS, "optimize took " + seconds + " s");
    }

    // --- layout coherence, own loop ------------------------------------------------------------

    /**
     * For every product (role {@code OpenWorkload}), its process (linked to it, role {@code Process}),
     * and every two consecutive steps of that process: the resources linked to them are joined by a
     * link from the first's {@code FlowOut} to the second's {@code FlowIn}.
     */
    private static void assertLayoutCoherent(Resource m, String name) {
        List<EObject> elements = internalElements(m);
        Map<String, EObject> owners = interfaceOwners(m);
        Map<String, String> interfaceNames = new HashMap<>();
        for (EObject e : elements) {
            for (EObject iface : CatalogueModels.list(e, "externalInterface")) {
                Object id = CatalogueModels.get(iface, "iD");
                if (id != null) {
                    interfaceNames.put(id.toString(), CatalogueModels.name(iface));
                }
            }
        }
        List<String[]> pairs = new ArrayList<>();
        for (var it = CaexModels.caexFile(m).eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalLink")) {
                Object a = CatalogueModels.get(e, "refPartnerSideA");
                Object b = CatalogueModels.get(e, "refPartnerSideB");
                if (a != null && b != null) {
                    pairs.add(new String[] {a.toString(), b.toString()});
                }
            }
        }
        Set<EObject> resources = Set.copyOf(CatalogueModels.resources(m));

        int products = 0;
        for (EObject product : elements) {
            if (!hasRole(product, "PMIFRoleClassLib/Workload/OpenWorkload")) {
                continue;
            }
            products++;
            String productName = CatalogueModels.name(product);
            EObject process = linkedTo(product, pairs, owners, e -> hasRole(e, "PMIFRoleClassLib/Process"));
            assertNotNull(process, name + ": product " + productName + " has no process");
            List<EObject> steps = CatalogueModels.list(process, "internalElement").stream()
                    .filter(e -> hasRole(e, CatalogueModels.STEP_ROLE)).toList();
            assertFalse(steps.isEmpty(), name + ": process of " + productName + " has no step");
            for (int i = 0; i + 1 < steps.size(); i++) {
                EObject from = linkedTo(steps.get(i), pairs, owners, resources::contains);
                EObject to = linkedTo(steps.get(i + 1), pairs, owners, resources::contains);
                String what = name + ": " + CatalogueModels.name(steps.get(i)) + " -> "
                        + CatalogueModels.name(steps.get(i + 1));
                assertNotNull(from, what + ": first step has no resource");
                assertNotNull(to, what + ": second step has no resource");
                boolean joined = false;
                for (String[] p : pairs) {
                    joined |= owners.get(p[0]) == from && "FlowOut".equals(interfaceNames.get(p[0]))
                            && owners.get(p[1]) == to && "FlowIn".equals(interfaceNames.get(p[1]));
                }
                assertTrue(joined, what + ": no link " + CatalogueModels.name(from) + ".FlowOut -> "
                        + CatalogueModels.name(to) + ".FlowIn");
            }
        }
        assertEquals(3, products, name + ": products");
    }

    /** The first element, on the other side of a link of {@code element}, that passes {@code test}. */
    private static EObject linkedTo(EObject element, List<String[]> pairs, Map<String, EObject> owners,
            java.util.function.Predicate<EObject> test) {
        for (String[] p : pairs) {
            EObject a = owners.get(p[0]);
            EObject b = owners.get(p[1]);
            if (a == element && b != null && test.test(b)) {
                return b;
            }
            if (b == element && a != null && test.test(a)) {
                return a;
            }
        }
        return null;
    }

    private static boolean hasRole(EObject element, String path) {
        for (EObject r : CatalogueModels.list(element, "supportedRoleClass")) {
            if (path.equals(CatalogueModels.get(r, "refRoleClassPath"))) {
                return true;
            }
        }
        return false;
    }

    // --- SC-007 helpers -------------------------------------------------------------------------

    /** Interface ID → the instance-hierarchy element owning that external interface. */
    private static Map<String, EObject> interfaceOwners(Resource m) {
        Map<String, EObject> owners = new HashMap<>();
        for (EObject e : internalElements(m)) {
            for (EObject iface : CatalogueModels.list(e, "externalInterface")) {
                Object id = CatalogueModels.get(iface, "iD");
                if (id != null) {
                    owners.putIfAbsent(id.toString(), e);
                }
            }
        }
        return owners;
    }

    /** RefPartnerSideA → RefPartnerSideB of every InternalLink of the model. */
    private static Map<String, String> links(Resource m) {
        Map<String, String> links = new HashMap<>();
        for (var it = CaexModels.caexFile(m).eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalLink")) {
                Object a = CatalogueModels.get(e, "refPartnerSideA");
                Object b = CatalogueModels.get(e, "refPartnerSideB");
                if (a != null && b != null) {
                    links.putIfAbsent(a.toString(), b.toString());
                }
            }
        }
        return links;
    }

    /** The resource on side B of the link whose side A is the step's interface {@code Resource}. */
    private static EObject resourceOf(EObject step, Map<String, EObject> owners, Map<String, String> links) {
        String name = CatalogueModels.name(step);
        EObject iface = CatalogueModels.list(step, "externalInterface").stream()
                .filter(i -> "Resource".equals(CatalogueModels.name(i)))
                .findFirst()
                .orElseThrow(() -> new AssertionError(name + " has no interface Resource"));
        String sideB = links.get(String.valueOf(CatalogueModels.get(iface, "iD")));
        EObject resource = sideB == null ? null : owners.get(sideB);
        if (resource == null) {
            throw new AssertionError(name + " is linked to no resource");
        }
        return resource;
    }

    /** The MachineCatalogue class named by the resource's RefBaseSystemUnitPath. */
    private static EObject classOf(EObject resource, EObject catalogue) {
        Object path = CatalogueModels.get(resource, "refBaseSystemUnitPath");
        for (EObject c : CatalogueModels.list(catalogue, "systemUnitClass")) {
            if ((CatalogueModels.CATALOGUE + "/" + CatalogueModels.name(c)).equals(path)) {
                return c;
            }
        }
        throw new AssertionError("resource '" + CatalogueModels.name(resource) + "': no class " + path);
    }

    private static double value(EObject attribute, String what) {
        assertNotNull(attribute, what + " is missing");
        if (!(CatalogueModels.get(attribute, "value") instanceof String text)) {
            throw new AssertionError(what + " has no value");
        }
        try {
            return Double.parseDouble(text.strip());
        } catch (NumberFormatException e) {
            throw new AssertionError(what + " is not a number: '" + text + "'", e);
        }
    }

    private static List<EObject> internalElements(Resource m) {
        List<EObject> found = new ArrayList<>();
        for (EObject hierarchy : CatalogueModels.list(CaexModels.caexFile(m), "instanceHierarchy")) {
            for (var it = hierarchy.eAllContents(); it.hasNext();) {
                EObject e = it.next();
                if (e.eClass().getName().equals("InternalElement")) {
                    found.add(e);
                }
            }
        }
        return found;
    }

    // --- output folder helpers -----------------------------------------------------------------

    /** The {@code model-NN} folders, sorted; fails when there is none (the check needs a front). */
    private static List<Path> nonEmptyFront() throws IOException {
        List<Path> front = frontModels();
        if (front.isEmpty()) {
            fail("the front is empty (exit " + exit + "); lines:\n" + lines);
        }
        return front;
    }

    private static List<Path> frontModels() throws IOException {
        if (!Files.isDirectory(out)) {
            return List.of();
        }
        try (Stream<Path> paths = Files.list(out)) {
            return paths.filter(Files::isDirectory)
                    .filter(p -> p.getFileName().toString().matches("model-\\d{2,}"))
                    .sorted()
                    .toList();
        }
    }

    private static Properties scores(Path folder) throws IOException {
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(folder.resolve(OutputWriter.SCORES), StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    /** Station → utilization from the {@code utilization.<station>} keys. */
    private static Map<String, Double> utilizations(Properties s) {
        Map<String, Double> u = new TreeMap<>();
        for (String key : s.stringPropertyNames()) {
            if (key.startsWith("utilization.")) {
                u.put(key.substring("utilization.".length()), number(s, key));
            }
        }
        return u;
    }

    /** The stations of the {@code stations} key, sorted. */
    private static Set<String> stations(Properties s) {
        String text = s.getProperty("stations");
        assertNotNull(text, "no stations key");
        return new TreeSet<>(List.of(text.split(",")));
    }

    private static double number(Properties p, String key) {
        String text = p.getProperty(key);
        assertNotNull(text, "no key " + key);
        if (text.equals("inf")) {
            return Double.POSITIVE_INFINITY;
        }
        return Double.parseDouble(text);
    }

    /** A number cell of {@code candidates.csv}: {@code inf} and {@code -inf} for the infinities. */
    private static double csvNumber(String text) {
        return text.equals("inf") ? Double.POSITIVE_INFINITY
                : text.equals("-inf") ? Double.NEGATIVE_INFINITY : Double.parseDouble(text);
    }

    private static double round3(double value) {
        return Math.round(value * 1000) / 1000.0;
    }

    /** The cells of one CSV line (RFC 4180, no line break inside a cell). */
    private static List<String> csvCells(String line) {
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

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
