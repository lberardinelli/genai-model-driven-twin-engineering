// SPDX-License-Identifier: Apache-2.0
package org.momot.plant;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.aml2pmif.runner.Metamodels.LoadException;
import org.eclipse.emf.ecore.resource.Resource;
import org.momot.plant.evaluate.Evaluator;
import org.momot.plant.evaluate.JmtMva;
import org.momot.plant.evaluate.PmifTransformer;
import org.momot.plant.evaluate.Scores;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Lifter;
import org.momot.plant.output.OutputWriter;
import org.momot.plant.rules.PlantRules;
import org.momot.plant.search.Candidate;
import org.momot.plant.search.CapacityCostProblem;
import org.momot.plant.search.EvaluatedPlant;
import org.momot.plant.search.FrontBuilder;
import org.momot.plant.search.SearchSettings;
import org.momot.plant.translate.Translator;

/**
 * The {@code optimize} pipeline of the profile capacity vs cost (contracts/optimize-cli.md; spec.md
 * US1, FR-001…FR-003, FR-007…FR-009, FR-019…FR-028):
 *
 * <pre>
 *   read &lt;plant.aml&gt; → {@link Lifter} (lifted or model with catalogue)
 *     → public checks on the start: {@link Translator} + {@link PmifTransformer} (aml2pmif.etl)
 *     → {@link Evaluator} scores of the start
 *     → {@link CapacityCostProblem} search, every plant first met offered to a {@link FrontBuilder.Archive}
 *     → {@link FrontBuilder} on the start and the archived plants (FR-034)
 *     → {@link OutputWriter}: start/, model-NN/, summary.md, candidates.csv
 * </pre>
 *
 * <p>Each phase prints one line of the contract to the given stream and to
 * {@code <out>/optimize.log} (overwritten by each run).
 *
 * <p>Nothing is written outside {@code <out>}, whatever the current directory: JMT runs in
 * {@code <out>/work/jmt-mva} ({@link #WORK}), deleted once the search has run to its end.
 *
 * <p>Exit codes: 0 a front of at least one model was written; 1 the input was rejected (reading,
 * lifting, validation of the model with catalogue, translator: {@code optimize: input rejected: <cause>}; public
 * transformation: {@code optimize: input rejected by the public checks: <message>}; nothing but the
 * log is written and no search starts), or no feasible plant was found (start and summary written,
 * {@code optimize: no feasible plant found; best candidate: max U <u> at '<station>'}), or the output
 * cannot be written. Usage errors (exit 2) are the CLI's ({@code cli.Main}). The front is not
 * simulated: JMT's analytic solution, used by every evaluation, is final (constitution 1.3.0,
 * Principle IX).
 *
 * <p>Not thread-safe: one run at a time per instance (each run has its own models).
 */
public final class Optimize {

    /** The only profile (FR-002). */
    public static final String PROFILE = "capacity-cost";

    /** The log of a run in its output folder. */
    public static final String LOG = "optimize.log";

    /**
     * The work folder of a run in its output folder: JMT's runs go under {@code work/jmt-mva}
     * ({@link #JMT_WORK}); deleted when the search has run to its end, kept after a failure.
     */
    public static final String WORK = "work";

    /** The work folder of {@link JmtMva}, under {@link #WORK}. */
    static final String JMT_WORK = "jmt-mva";

    /** The default seed (A-12). */
    public static final long DEFAULT_SEED = 42L;

    /**
     * Runs the search with the budget of {@link SearchSettings#DEFAULT}.
     *
     * @param in the input plant model (a public-chain model or a model with catalogue)
     * @param out the output folder, created with its parents if missing
     * @param seed the seed of the search
     * @param err the stream of the phase and error lines
     * @return the exit code (see the class comment)
     */
    public int run(Path in, Path out, long seed, PrintStream err) {
        return run(in, out, seed, err, SearchSettings.DEFAULT);
    }

    /**
     * {@link #run(Path, Path, long, PrintStream)} with other settings: another number of evaluation
     * threads ({@code --threads}), or another budget (for tests).
     */
    public int run(Path in, Path out, long seed, PrintStream err, SearchSettings settings) {
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");
        Objects.requireNonNull(settings, "settings");
        Log log;
        try {
            log = new Log(out, err);
        } catch (IOException e) {
            err.println("optimize: cannot write '" + out + "': " + e.getMessage());
            return 1;
        }
        try {
            return pipeline(in, out, seed, settings, log);
        } catch (IOException e) {
            log.line("optimize: cannot write '" + out + "': " + messageOf(e));
            return 1;
        } catch (RuntimeException e) {
            // A defect (e.g. the search's IllegalStateException, a missing script): still exit 1 with a
            // line in the log, as the contract's exit codes require.
            log.line("optimize: internal error: " + messageOf(e));
            return 1;
        } finally {
            log.close();
        }
    }

    private static int pipeline(Path in, Path out, long seed, SearchSettings settings, Log log) throws IOException {
        log.line("optimize: reading " + in);
        CaexModels models;
        Lifter lifter;
        try {
            models = new CaexModels();
            lifter = new Lifter(models);
        } catch (LoadException | RuntimeException e) {
            log.line("optimize: cannot load the metamodels or the default catalogue: " + messageOf(e));
            return 1;
        }

        Resource input;
        try {
            input = models.read(in);
        } catch (LoadException e) {
            log.line("optimize: input rejected: " + messageOf(e));
            return 1;
        }
        Resource catalogueModel = null;
        Resource checked = null;
        try {
            Lifter.Lifted lifted;
            try {
                lifted = lifter.toCatalogueModel(input);
            } catch (IllegalArgumentException e) {
                log.line("optimize: input rejected: " + messageOf(e));
                return 1;
            }
            catalogueModel = lifted.model();
            log.line("optimize: " + lifted.report());

            // Public checks on the start (data-model.md §1.5): translated and run through aml2pmif.etl.
            try {
                checked = new Translator(models).translate(catalogueModel);
            } catch (Translator.TranslateException e) {
                log.line("optimize: input rejected: " + messageOf(e));
                return 1;
            }
            try {
                new PmifTransformer(models).transform(checked);
            } catch (PmifTransformer.TransformException e) {
                log.line("optimize: input rejected by the public checks: " + messageOf(e));
                return 1;
            }

            Path work = out.toAbsolutePath().normalize().resolve(WORK);
            int code;
            try (Evaluator evaluator = new Evaluator(models, new JmtMva(work.resolve(JMT_WORK)));
                    PlantRules rules = new PlantRules(models)) {
                code = search(in, out, seed, settings, log, models, evaluator, rules, catalogueModel, checked,
                        lifted.report().equals(Lifter.LIFTED));
            } catch (Evaluator.EvaluationException e) {
                // The start passed the public checks and the rules keep them (FR-018): a defect.
                log.line("optimize: a candidate was rejected by the public checks: " + messageOf(e));
                return 1;
            }
            // The search ran to its end: its work folder goes (after a failure it stays, with the
            // folders of the failed JMT runs that the error names).
            deleteWork(work, log);
            return code;
        } finally {
            if (checked != null) {
                models.discard(checked);
            }
            if (catalogueModel != null && catalogueModel != input) {
                models.discard(catalogueModel);
            }
            models.discard(input);
        }
    }

    private static int search(Path in, Path out, long seed, SearchSettings settings, Log log, CaexModels models,
            Evaluator evaluator, PlantRules rules, Resource catalogueModel, Resource checked, boolean lifted)
            throws IOException, Evaluator.EvaluationException {
        Evaluator.Evaluation startEvaluation = evaluator.evaluate(catalogueModel);
        Scores start = startEvaluation.scores();
        log.line("optimize: start: cost " + start.cost() + ", capacity " + fixed(start.capacity())
                + ", max U " + fixed(start.maxUtilization()) + " (" + start.mostLoaded() + "), "
                + (start.feasible() ? "feasible" : "infeasible"));

        log.line("optimize: search: " + SearchSettings.ALGORITHM + ", " + settings.maxEvaluations()
                + " evaluations, seed " + seed);
        long began = System.nanoTime();
        CapacityCostProblem problem = new CapacityCostProblem(models, evaluator, settings);
        try (FrontBuilder.Archive archive = new FrontBuilder.Archive(models)) {
            // FR-034: the front comes from every plant evaluated (the archive), not from the final
            // population, which is not needed.
            problem.search(catalogueModel, seed, archive).forEach(m -> models.discard(m.graph()));

            // FR-033: every plant evaluated, the start first (the empty sequence leads to it).
            Map<String, EvaluatedPlant> evaluated = new LinkedHashMap<>();
            evaluated.put(startEvaluation.signature(),
                    new EvaluatedPlant(startEvaluation.signature(), start, EvaluatedPlant.NOT_SEARCHED, List.of()));
            problem.evaluated().forEach(p -> evaluated.putIfAbsent(p.signature(), p));

            int feasible = 0;
            Scores best = null;
            for (EvaluatedPlant p : evaluated.values()) {
                if (p.scores().feasible()) {
                    feasible++;
                }
                if (best == null || BEST.compare(p.scores(), best) < 0) {
                    best = p.scores();
                }
            }
            // The start first: of plants with the same cost and maxU, the first met is kept. The
            // archived plants carry the sequence of the solution that first produced them, as in
            // candidates.csv, so that the front's sequence.txt is that sequence, shortened.
            List<FrontBuilder.Member> members = new ArrayList<>();
            members.add(FrontBuilder.Member.start(catalogueModel));
            members.addAll(archive.members());
            FrontBuilder builder = new FrontBuilder(models, rules, evaluator);
            List<Candidate> front = new ArrayList<>();
            for (Candidate c : builder.build(catalogueModel, members)) {
                EvaluatedPlant row = evaluated.get(c.signature());
                if (row == null) {
                    // A front model whose idle twins were removed after the search was evaluated then.
                    evaluated.put(c.signature(),
                            new EvaluatedPlant(c.signature(), c.scores(), EvaluatedPlant.NOT_SEARCHED, c.sequence()));
                    front.add(c);
                } else {
                    // A pruned front model the search also met (or the start): its sequence.txt is the
                    // sequence of its candidates.csv row, shortened, not the one of the pruned member.
                    front.add(new Candidate(c.catalogueModel(), c.signature(),
                            builder.shortened(catalogueModel, row.sequence()), c.scores()));
                }
            }
            double seconds = (System.nanoTime() - began) / 1e9;
            log.line(String.format(Locale.ROOT, "optimize: search done in %.1f s: %d feasible candidates, front of %d",
                    seconds, feasible, front.size()));

            OutputWriter writer = new OutputWriter(models, out, OutputWriter.stem(in), PROFILE, seed);
            Candidate startCandidate = new Candidate(startEvaluation.catalogueModel(), startEvaluation.signature(), List.of(),
                    start);
            Resource startTranslated = startEvaluation.translated() != null ? startEvaluation.translated() : checked;
            writer.writeStart(new OutputWriter.Model(startCandidate, startTranslated));
            List<OutputWriter.Model> written = new ArrayList<>();
            for (Candidate c : front) {
                written.add(new OutputWriter.Model(c, evaluator.evaluate(c.catalogueModel()).translated()));
            }
            writer.writeFront(written);
            writer.writeSummary(in.toString(), lifted, start, written, best);
            writer.writeCandidates(evaluated.values(), written);

            if (front.isEmpty()) {
                log.line(String.format(Locale.ROOT, "optimize: no feasible plant found; best candidate: max U %.3f at '%s'",
                        best.maxUtilization(), best.mostLoaded()));
                return 1;
            }
            log.line("optimize: done");
            return 0;
        }
    }

    /**
     * The best of infeasible candidates: fewest layout violations, then smallest utilization
     * violation, then smallest {@code maxU}, then lowest cost.
     */
    private static final Comparator<Scores> BEST = Comparator.comparingInt(Scores::layoutViolations)
            .thenComparingDouble(Scores::utilizationViolation)
            .thenComparingDouble(Scores::maxUtilization)
            .thenComparingDouble(Scores::cost);

    /** Deletes {@code work} and everything under it; a failure is logged and leaves the exit code. */
    private static void deleteWork(Path work, Log log) {
        if (!Files.exists(work)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(work)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException | UncheckedIOException e) {
            log.line("optimize: cannot delete the work folder '" + work + "': " + messageOf(e));
        }
    }

    private static String fixed(double value) {
        return Double.isInfinite(value) ? (value > 0 ? "inf" : "-inf") : String.format(Locale.ROOT, "%.3f", value);
    }

    private static String messageOf(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.toString() : message;
    }

    /** The phase and error lines: to the given stream and to {@code <out>/optimize.log}. */
    private static final class Log implements AutoCloseable {
        private final PrintStream err;
        private final BufferedWriter file;

        Log(Path out, PrintStream err) throws IOException {
            this.err = err;
            Files.createDirectories(out);
            this.file = Files.newBufferedWriter(out.resolve(LOG), StandardCharsets.UTF_8);
        }

        void line(String text) {
            err.println(text);
            try {
                file.write(text);
                file.write('\n');
                file.flush();
            } catch (IOException e) {
                err.println("optimize: cannot write the log: " + e.getMessage());
            }
        }

        @Override
        public void close() {
            try {
                file.close();
            } catch (IOException e) {
                err.println("optimize: cannot write the log: " + e.getMessage());
            }
        }
    }
}
