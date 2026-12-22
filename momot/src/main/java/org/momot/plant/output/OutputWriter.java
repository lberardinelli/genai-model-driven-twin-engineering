// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.output;

import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.TreeMap;
import org.eclipse.emf.ecore.resource.Resource;
import org.momot.plant.evaluate.Scores;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.search.Candidate;
import org.momot.plant.search.EvaluatedPlant;
import org.momot.plant.search.RuleApplication;

/**
 * Writes the output folder of {@code optimize} (contracts/output-folder.md, research.md R-15; FR-009,
 * FR-026, FR-027):
 *
 * <pre>
 *   &lt;out&gt;/start/      &lt;stem&gt;-with-catalogue.aml, &lt;stem&gt;-optimized.aml, scores.properties,
 *                     sequence.txt (empty)
 *   &lt;out&gt;/model-NN/   the same files for each front model, numbered by cost, then max U, from 01
 *   &lt;out&gt;/summary.md  the front as a Markdown table
 *   &lt;out&gt;/candidates.csv  every plant evaluated by the run, one row each (FR-033)
 * </pre>
 *
 * <p>{@code <stem>} is the input file name without {@code .aml} ({@link #stem(Path)}); the model with
 * catalogue is the canonical plant the search found, the optimized model its translation, the input of
 * the public chain.
 *
 * <p>Both {@code .aml} files are written from copies, unbound ({@link CatalogueModels#unbind}: no
 * {@code baseSystemUnit} edge, only {@code RefBaseSystemUnitPath}); the given models are only read.
 * {@code scores.properties} has its keys sorted, no comment line, numbers written with
 * {@link Double#toString(double)} ({@code inf} for an infinite value), and is UTF-8 text read back by
 * {@link Properties#load(java.io.Reader)}. The text files written here are UTF-8 with {@code \n} line
 * ends (the {@code .aml} files keep the line ends of {@link CaexModels#write}), so that two runs with
 * the same seed give byte-identical files (FR-003). Files of a previous run with the same
 * names are overwritten (A-14); other files are left as they are.
 *
 * <p>Not thread-safe (it copies models in the shared resource set of {@link CaexModels}).
 */
public final class OutputWriter {

    /** The folder of the starting point (FR-009). */
    public static final String START = "start";

    /** The summary of the front (FR-027). */
    public static final String SUMMARY = "summary.md";

    /** Suffix of the unbound canonical model with catalogue of a folder: {@code <stem>-with-catalogue.aml}. */
    public static final String WITH_CATALOGUE_SUFFIX = "-with-catalogue.aml";

    /** Suffix of the optimized (translated) model of a folder, the input of the public chain. */
    public static final String OPTIMIZED_SUFFIX = "-optimized.aml";

    private static final String AML = ".aml";

    /** The scores of a folder. */
    public static final String SCORES = "scores.properties";

    /** The rule sequence of a folder, one application per line. */
    public static final String SEQUENCE = "sequence.txt";

    /** Every plant evaluated by the run, one CSV row each (FR-033). */
    public static final String CANDIDATES = "candidates.csv";

    /** Between two rule applications in the {@code sequence} column of {@link #CANDIDATES}. */
    public static final String SEQUENCE_SEPARATOR = " ; ";

    /** Hexadecimal digits of {@link #shortSignature(String)}. */
    public static final int SHORT_SIGNATURE_LENGTH = 12;

    /**
     * Front order (contracts/output-folder.md): cost, then max U, then the canonical signature, so that
     * the numbering does not depend on the order of the given list ({@link #writeFront} and
     * {@link #writeSummary} number the same models alike, FR-003).
     */
    private static final Comparator<Model> FRONT_ORDER = Comparator
            .comparingDouble((Model m) -> m.candidate().scores().cost())
            .thenComparingDouble(m -> m.candidate().scores().maxUtilization())
            .thenComparing(m -> m.candidate().signature());

    /**
     * A model to write: the candidate and its translated model.
     *
     * @param candidate the candidate (canonical model with catalogue, sequence, scores)
     * @param translated the translated canonical model ({@code ServiceTime} on every step)
     */
    public record Model(Candidate candidate, Resource translated) {

        /** Checks that both are present. */
        public Model {
            Objects.requireNonNull(candidate, "candidate");
            Objects.requireNonNull(translated, "translated");
        }
    }

    private final CaexModels models;
    private final Path out;
    private final String stem;
    private final String profile;
    private final long seed;

    /**
     * A writer into {@code out}, created with its parents when a file is written.
     *
     * @param models the models the candidates belong to
     * @param out the output folder
     * @param stem the stem of the {@code .aml} file names, the input file name without {@code .aml}
     *     ({@link #stem(Path)})
     * @param profile the profile of the run ({@code capacity-cost}), written in every scores file
     * @param seed the seed of the run, written in every scores file and in the summary
     */
    public OutputWriter(CaexModels models, Path out, String stem, String profile, long seed) {
        this.models = Objects.requireNonNull(models, "models");
        this.out = Objects.requireNonNull(out, "out");
        this.stem = Objects.requireNonNull(stem, "stem");
        if (stem.isEmpty()) {
            throw new IllegalArgumentException("empty stem");
        }
        this.profile = Objects.requireNonNull(profile, "profile");
        this.seed = seed;
    }

    /** The name of the folder of the {@code number}-th front model, from 1: {@code model-01}, … */
    public static String modelFolder(int number) {
        return String.format(Locale.ROOT, "model-%02d", number);
    }

    /**
     * The stem of the output file names for {@code input}: its file name without a final {@code .aml}
     * ({@code ppu-high-demand.aml} → {@code ppu-high-demand}).
     */
    public static String stem(Path input) {
        String name = String.valueOf(input.getFileName());
        return name.endsWith(AML) && name.length() > AML.length()
                ? name.substring(0, name.length() - AML.length()) : name;
    }

    /** The file name of the model with catalogue for {@code stem}: {@code <stem>-with-catalogue.aml}. */
    public static String withCatalogueFile(String stem) {
        return stem + WITH_CATALOGUE_SUFFIX;
    }

    /** The file name of the optimized model for {@code stem}: {@code <stem>-optimized.aml}. */
    public static String optimizedFile(String stem) {
        return stem + OPTIMIZED_SUFFIX;
    }

    /** Writes the starting point into {@code <out>/start/} (FR-009) and returns that folder. */
    public Path writeStart(Model start) throws IOException {
        return writeModel(START, start);
    }

    /**
     * Writes every front model into {@code <out>/model-NN/}, numbered from 01 in front order (cost,
     * then max U, then signature), and returns the folder names in that order.
     */
    public List<String> writeFront(List<Model> front) throws IOException {
        List<String> names = new ArrayList<>();
        List<Model> ordered = ordered(front);
        for (int i = 0; i < ordered.size(); i++) {
            String name = modelFolder(i + 1);
            writeModel(name, ordered.get(i));
            names.add(name);
        }
        return names;
    }

    /**
     * Writes {@code <out>/summary.md} (FR-027): the start line, then one row per front model in front
     * order, named as {@link #writeFront} names them; when the front is empty, the table has no row and
     * a line names the most loaded station of the best candidate (edge case "No feasible plant found").
     *
     * @param input the input file as the user gave it
     * @param lifted whether the input was lifted (otherwise it was a model with catalogue)
     * @param start the scores of the starting point
     * @param front the front models (in any order)
     * @param best the scores of the best candidate when the front is empty ({@code null}: the start's)
     */
    public void writeSummary(String input, boolean lifted, Scores start, List<Model> front, Scores best)
            throws IOException {
        StringBuilder md = new StringBuilder();
        md.append("# Pareto front — profile ").append(profile).append(", seed ").append(seed).append("\n\n");
        md.append("Input: `").append(input).append("` (").append(lifted ? "lifted" : "model with catalogue").append("). ")
                .append("Start: cost ").append(start.cost())
                .append(", capacity ").append(fixed(start.capacity(), 3))
                .append(", max U ").append(fixed(start.maxUtilization(), 3))
                .append(" (").append(start.mostLoaded()).append("), ")
                .append(start.feasible() ? "feasible" : "infeasible").append(".\n\n");
        md.append("| Model | Cost | Capacity | Sojourn (s) | Most loaded | U max |\n");
        md.append("|---|---:|---:|---:|---|---:|\n");
        List<Model> ordered = ordered(front);
        for (int i = 0; i < ordered.size(); i++) {
            String name = modelFolder(i + 1);
            Scores s = ordered.get(i).candidate().scores();
            md.append("| ").append(name)
                    .append(" | ").append(s.cost())
                    .append(" | ").append(fixed(s.capacity(), 3))
                    .append(" | ").append(fixed(s.sojourn(), 1))
                    .append(" | ").append(cell(s.mostLoaded()))
                    .append(" | ").append(fixed(s.maxUtilization(), 3))
                    .append(" |\n");
        }
        if (ordered.isEmpty()) {
            Scores b = best == null ? start : best;
            md.append("\nNo feasible plant found; best candidate: max U ").append(fixed(b.maxUtilization(), 3))
                    .append(" at '").append(b.mostLoaded()).append("'.\n");
        }
        write(out.resolve(SUMMARY), md.toString());
    }

    /**
     * Writes {@code <out>/candidates.csv} (FR-033, contracts/output-folder.md): a header, then one row
     * per distinct plant of {@code plants} (by signature, the first given kept), sorted by cost, then
     * capacity descending, then signature. A plant of {@code front} has in column {@code front} the
     * folder {@link #writeFront} gives it.
     *
     * @param plants the evaluated plants (the start, the plants of the search, the front models)
     * @param front the front models (in any order)
     */
    public void writeCandidates(Collection<EvaluatedPlant> plants, List<Model> front) throws IOException {
        Map<String, String> folders = new HashMap<>();
        List<Model> ordered = ordered(front);
        for (int i = 0; i < ordered.size(); i++) {
            folders.put(ordered.get(i).candidate().signature(), modelFolder(i + 1));
        }
        Map<String, EvaluatedPlant> distinct = new LinkedHashMap<>();
        plants.forEach(p -> distinct.putIfAbsent(p.signature(), p));
        List<EvaluatedPlant> rows = new ArrayList<>(distinct.values());
        rows.sort(Comparator.comparingDouble((EvaluatedPlant p) -> p.scores().cost())
                .thenComparing(Comparator.comparingDouble((EvaluatedPlant p) -> p.scores().capacity()).reversed())
                .thenComparing(p -> shortSignature(p.signature()))
                .thenComparing(EvaluatedPlant::signature));

        StringBuilder csv = new StringBuilder(
                "signature,cost,capacity,maxUtilization,mostLoaded,sojourn,feasible,front,firstEvaluation,sequence\n");
        for (EvaluatedPlant p : rows) {
            Scores s = p.scores();
            List<String> applications = p.sequence().stream().map(RuleApplication::toString).toList();
            csv.append(shortSignature(p.signature()))
                    .append(',').append(number(s.cost()))
                    .append(',').append(number(s.capacity()))
                    .append(',').append(number(s.maxUtilization()))
                    .append(',').append(csvCell(s.mostLoaded(), false))
                    .append(',').append(number(s.sojourn()))
                    .append(',').append(s.feasible())
                    .append(',').append(folders.getOrDefault(p.signature(), ""))
                    .append(',').append(p.firstEvaluation() == EvaluatedPlant.NOT_SEARCHED ? ""
                            : Integer.toString(p.firstEvaluation()))
                    .append(',').append(csvCell(String.join(SEQUENCE_SEPARATOR, applications), true))
                    .append('\n');
        }
        write(out.resolve(CANDIDATES), csv.toString());
    }

    /**
     * The {@code signature} column of {@code candidates.csv}: the first {@value #SHORT_SIGNATURE_LENGTH}
     * hexadecimal digits of the SHA-256 of the canonical signature (UTF-8).
     */
    public static String shortSignature(String signature) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(signature.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash).substring(0, SHORT_SIGNATURE_LENGTH);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("no SHA-256 in this JVM", e);
        }
    }

    /** The text of {@code scores.properties} for {@code scores} (contracts/output-folder.md). */
    public String scoresText(Scores scores) {
        Map<String, String> p = new TreeMap<>();
        p.put("profile", profile);
        p.put("seed", Long.toString(seed));
        p.put("cost", number(scores.cost()));
        p.put("capacity", number(scores.capacity()));
        p.put("maxUtilization", number(scores.maxUtilization()));
        p.put("mostLoaded", scores.mostLoaded());
        p.put("sojourn", number(scores.sojourn()));
        scores.sojournPerProduct().forEach((product, v) -> p.put("sojourn." + product, number(v)));
        scores.utilization().forEach((station, u) -> p.put("utilization." + station, number(u)));
        p.put("layoutViolations", Integer.toString(scores.layoutViolations()));
        p.put("utilizationViolation", number(scores.utilizationViolation()));
        p.put("feasible", Boolean.toString(scores.feasible()));
        p.put("stations", String.join(",", scores.utilization().keySet()));
        p.put("products", String.join(",", scores.sojournPerProduct().keySet()));
        return properties(p);
    }

    /**
     * Sorted {@code key=value} lines, each escaped as {@link Properties#store(java.io.Writer, String)}
     * escapes it, without the comment and date lines {@code store} adds, ended by {@code \n}.
     */
    public static String properties(Map<String, String> entries) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> e : new TreeMap<>(entries).entrySet()) {
            Properties one = new Properties();
            one.setProperty(e.getKey(), e.getValue());
            StringWriter w = new StringWriter();
            try {
                one.store(w, null);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
            w.toString().lines().filter(l -> !l.startsWith("#")).forEach(l -> text.append(l).append('\n'));
        }
        return text.toString();
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Path writeModel(String folder, Model model) throws IOException {
        Path dir = out.resolve(folder);
        Files.createDirectories(dir);
        Candidate c = model.candidate();
        writeUnbound(c.catalogueModel(), dir.resolve(withCatalogueFile(stem)));
        writeUnbound(model.translated(), dir.resolve(optimizedFile(stem)));
        write(dir.resolve(SCORES), scoresText(c.scores()));
        write(dir.resolve(SEQUENCE), c.sequenceText());
        return dir;
    }

    /** Writes an unbound copy of {@code model}, which is only read. */
    private void writeUnbound(Resource model, Path file) throws IOException {
        Resource copy = models.copy(model);
        try {
            CatalogueModels.unbind(copy);
            models.write(copy, file);
        } finally {
            models.discard(copy);
        }
    }

    private static void write(Path file, String text) throws IOException {
        if (file.getParent() != null) {
            Files.createDirectories(file.getParent());
        }
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static List<Model> ordered(List<Model> front) {
        List<Model> ordered = new ArrayList<>(front);
        ordered.sort(FRONT_ORDER);
        return ordered;
    }

    /**
     * {@code text} as one CSV cell (RFC 4180): in double quotes, inner quotes doubled, when
     * {@code always} or when it holds a comma, a quote or a line break.
     */
    private static String csvCell(String text, boolean always) {
        String value = String.valueOf(text);
        boolean quote = always || value.contains(",") || value.contains("\"") || value.contains("\n")
                || value.contains("\r");
        return quote ? "\"" + value.replace("\"", "\"\"") + "\"" : value;
    }

    /** {@code text} as one Markdown table cell: {@code |} escaped, line breaks turned into spaces. */
    private static String cell(String text) {
        return String.valueOf(text).replace("|", "\\|").replaceAll("\\R", " ");
    }

    /** {@link Double#toString(double)}, {@code inf} for an infinite value. */
    private static String number(double value) {
        return Double.isInfinite(value) ? (value > 0 ? "inf" : "-inf") : Double.toString(value);
    }

    /** {@code value} with {@code decimals} decimals, {@code inf} for an infinite value. */
    private static String fixed(double value, int decimals) {
        return Double.isInfinite(value) ? (value > 0 ? "inf" : "-inf")
                : String.format(Locale.ROOT, "%." + decimals + "f", value);
    }
}
