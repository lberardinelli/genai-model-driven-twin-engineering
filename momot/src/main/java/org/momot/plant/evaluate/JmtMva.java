// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.DoubleFunction;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.eclipse.emf.ecore.EObject;
import org.momot.plant.model.CaexModels;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Runs JMT's analytic solver, {@code jmt.commandline.Jmt mva} of JMT 1.5.0, on a JMVA model and reads
 * its result (research.md R-16, Principle IX).
 *
 * <p>Each run works in a fresh folder under the work folder given to the constructor (there is no
 * default: nothing is written under the current directory; {@code Optimize} uses
 * {@code <out>/work/jmt-mva}, tests a {@code @TempDir}): the model is written there as
 * {@code model.jmva}, JMT is started as
 *
 * <pre>
 *   java -Djava.awt.headless=true -Djava.io.tmpdir=&lt;folder&gt;/tmp -Duser.home=&lt;folder&gt;/home
 *        -cp &lt;JMT jar&gt; jmt.commandline.Jmt mva &lt;folder&gt;/model.jmva
 * </pre>
 *
 * <p>(timeout {@value #TIMEOUT_SECONDS} s) and {@code model.jmva-result.jmva} is read: per station and
 * class, the measures {@code Utilization}, {@code Throughput} and {@code Residence time}. The folder is
 * deleted after a solved or a saturated run and kept after any other failure (its path is in the
 * error).
 *
 * <p><b>Saturation.</b> JMT does not solve a saturated open network: it exits without a result and
 * asks to decrease the arrival rates or the service demands. Then the model is rebuilt with every
 * arrival rate divided by 2, 4, 8, … (at most 2^{@value #MAX_HALVINGS}) until JMT solves it, and
 * JMT's utilizations are multiplied by the same factor. This is exact: visits and service times do not
 * depend on the arrival rates, so a utilization is proportional to them. Times are not scaled: in a
 * saturated result every residence time is {@code +∞} and every throughput {@code NaN} (the offered
 * load is not carried). Any other failure is a {@link JmtException} with JMT's output.
 *
 * <p>Stateless and thread-safe: concurrent runs use distinct folders.
 */
public final class JmtMva {

    /** The JMT jar, relative to the repository root. */
    public static final String JAR = "inputs/JMT-singlejar-1.5.0.jar";

    /** Longest run of JMT, in seconds. */
    public static final int TIMEOUT_SECONDS = 60;

    /** Arrival rates are divided by at most 2 to this power before a saturated network is an error. */
    public static final int MAX_HALVINGS = 20;

    /** Measure names in a JMVA result. */
    static final String UTILIZATION = "Utilization";
    static final String THROUGHPUT = "Throughput";
    static final String RESIDENCE_TIME = "Residence time";

    /** Words of JMT's message for a saturated open network ("… decrease arrival rates or service demands"). */
    private static final List<String> SATURATION_WORDS = List.of("decrease arrival rates", "saturat");

    /**
     * The measures of one class at one station.
     *
     * @param utilization JMT's utilization, multiplied back by the scale factor in a saturated result
     * @param throughput JMT's throughput, {@code NaN} in a saturated result
     * @param residenceTime JMT's residence time (time spent at the station over all visits),
     *     {@code +∞} in a saturated result
     */
    public record Measures(double utilization, double throughput, double residenceTime) {
    }

    /**
     * The result of JMT mva on a model.
     *
     * @param stations station → class → measures, in the order of JMT's result
     * @param saturated whether JMT solved the model only with the arrival rates scaled down
     * @param scale the factor the arrival rates were divided by for the solved run (1 if not saturated,
     *     else 2, 4, …)
     */
    public record Result(Map<String, Map<String, Measures>> stations, boolean saturated, double scale) {

        /** Keeps an unmodifiable copy of the stations. */
        public Result {
            Map<String, Map<String, Measures>> copy = new LinkedHashMap<>();
            stations.forEach((station, classes) -> copy.put(station, Collections.unmodifiableMap(new LinkedHashMap<>(classes))));
            stations = Collections.unmodifiableMap(copy);
        }

        /** The utilization of a station summed over its classes. */
        public double utilization(String station) {
            Map<String, Measures> classes = stations.get(station);
            if (classes == null) {
                throw new IllegalArgumentException("no station '" + station + "' in the JMT result");
            }
            double sum = 0;
            for (Measures m : classes.values()) {
                sum += m.utilization();
            }
            return sum;
        }
    }

    /** JMT could not be run, timed out, failed on the model, or wrote a result that cannot be read. */
    public static final class JmtException extends Exception {
        private static final long serialVersionUID = 1L;

        JmtException(String message) {
            super(message);
        }

        JmtException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final Path workDir;
    private final Path jar;

    /** Runs in fresh folders under {@code workDir} with the JMT jar of {@link CaexModels#repoRoot()}. */
    public JmtMva(Path workDir) {
        this(workDir, CaexModels.repoRoot().resolve(JAR));
    }

    /**
     * Runs in fresh folders under {@code workDir} with the JMT jar {@code jar}.
     *
     * @param workDir the work folder, an absolute path (created on the first run if missing): a
     *     relative one would depend on the directory the command starts in
     * @throws IllegalArgumentException if {@code workDir} is relative
     */
    public JmtMva(Path workDir, Path jar) {
        if (!workDir.isAbsolute()) {
            throw new IllegalArgumentException("the JMT work folder must be absolute: " + workDir);
        }
        this.workDir = workDir.normalize();
        this.jar = jar.toAbsolutePath();
    }

    /** The work folder, under which each run creates its own folder. */
    public Path workDir() {
        return workDir;
    }

    /** Solves the JMVA model that {@link JmvaWriter} writes for a PMIF {@code QueuingNetworkModel}. */
    public Result solve(EObject network) throws JmtException {
        return solve(rateFactor -> JmvaWriter.document(network, rateFactor));
    }

    /**
     * Solves a JMVA model.
     *
     * @param model the JMVA document with every arrival rate multiplied by the given factor (1, then
     *     1/2, 1/4, … for a saturated network)
     */
    public Result solve(DoubleFunction<Document> model) throws JmtException {
        Run run = run(model.apply(1.0));
        if (run.result() != null) {
            return new Result(run.result(), false, 1.0);
        }
        if (!run.saturated()) {
            throw run.failure();
        }
        double scale = 1;
        for (int halvings = 1; halvings <= MAX_HALVINGS; halvings++) {
            scale *= 2;
            run = run(model.apply(1 / scale));
            if (run.result() != null) {
                return new Result(saturated(run.result(), scale), true, scale);
            }
            if (!run.saturated()) {
                throw run.failure();
            }
        }
        throw new JmtException("JMT mva: the network is still saturated with the arrival rates divided by 2^"
                + MAX_HALVINGS + "; last run (its folder is deleted): " + run.failure().getMessage());
    }

    /** A solved run has a result; a failed one a failure and whether JMT reported saturation. */
    private record Run(Map<String, Map<String, Measures>> result, boolean saturated, JmtException failure) {
    }

    private static Map<String, Map<String, Measures>> saturated(Map<String, Map<String, Measures>> result, double scale) {
        Map<String, Map<String, Measures>> scaled = new LinkedHashMap<>();
        result.forEach((station, classes) -> {
            Map<String, Measures> c = new LinkedHashMap<>();
            classes.forEach((name, m) -> c.put(name,
                    new Measures(m.utilization() * scale, Double.NaN, Double.POSITIVE_INFINITY)));
            scaled.put(station, c);
        });
        return scaled;
    }

    private Run run(Document model) throws JmtException {
        Path folder;
        try {
            Files.createDirectories(workDir);
            folder = Files.createTempDirectory(workDir, "mva-");
            Files.createDirectories(folder.resolve("tmp"));
            Files.createDirectories(folder.resolve("home"));
        } catch (IOException e) {
            throw new JmtException("JMT mva: cannot create a folder under " + workDir + ": " + e.getMessage(), e);
        }
        Path file = folder.resolve("model.jmva");
        Path resultFile = folder.resolve("model.jmva-result.jmva");
        Path stdout = folder.resolve("stdout.txt");
        Path stderr = folder.resolve("stderr.txt");
        try (OutputStream out = Files.newOutputStream(file)) {
            JmvaWriter.write(model, out);
        } catch (IOException e) {
            throw new JmtException("JMT mva: cannot write " + file + ": " + e.getMessage(), e);
        }

        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder builder = new ProcessBuilder(java, "-Djava.awt.headless=true",
                "-Djava.io.tmpdir=" + folder.resolve("tmp"), "-Duser.home=" + folder.resolve("home"),
                "-cp", jar.toString(), "jmt.commandline.Jmt", "mva", file.toString())
                .directory(folder.toFile())
                .redirectOutput(stdout.toFile())
                .redirectError(stderr.toFile());
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new JmtException("JMT mva: cannot start " + java + ": " + e.getMessage(), e);
        }
        int exit;
        try {
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
                throw new JmtException("JMT mva timed out after " + TIMEOUT_SECONDS + " s on " + file);
            }
            exit = process.exitValue();
        } catch (InterruptedException e) {
            // Do not leave the child JVM running when the caller (e.g. a cancelled pool task) is interrupted.
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new JmtException("JMT mva interrupted on " + file, e);
        }

        String err = read(stderr);
        String out = read(stdout);
        if (Files.isRegularFile(resultFile)) {
            Map<String, Map<String, Measures>> result = parse(resultFile, exit, err);
            delete(folder);
            return new Run(result, false, null);
        }
        String said = (err + "\n" + out).toLowerCase(Locale.ROOT);
        boolean saturated = exit != 0 && SATURATION_WORDS.stream().anyMatch(said::contains);
        if (saturated) {
            delete(folder); // expected, and rerun with scaled rates: keep only folders of real failures
        }
        String message = err.isBlank() ? out.strip() : err.strip();
        return new Run(null, saturated, new JmtException("JMT mva exited " + exit + " without a result on " + file
                + (message.isEmpty() ? "" : ": " + message)));
    }

    /** Station → class → measures of a JMVA result whose {@code solutions} are {@code ok}. */
    static Map<String, Map<String, Measures>> parse(Path resultFile, int exit, String stderr) throws JmtException {
        Document doc;
        try {
            doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(resultFile.toFile());
        } catch (Exception e) {
            throw new JmtException("JMT mva: cannot read " + resultFile + ": " + e.getMessage(), e);
        }
        NodeList solutions = doc.getElementsByTagName("solutions");
        if (solutions.getLength() != 1) {
            throw new JmtException("JMT mva: " + resultFile + " holds " + solutions.getLength() + " <solutions> (exit "
                    + exit + (stderr.isBlank() ? "" : ": " + stderr.strip()) + ")");
        }
        Element solution = (Element) solutions.item(0);
        if (!"true".equals(solution.getAttribute("ok"))) {
            throw new JmtException("JMT mva: " + resultFile + " has solutions ok='" + solution.getAttribute("ok")
                    + "' (exit " + exit + (stderr.isBlank() ? "" : ": " + stderr.strip()) + ")");
        }
        Map<String, Map<String, Measures>> stations = new LinkedHashMap<>();
        NodeList stationResults = solution.getElementsByTagName("stationresults");
        for (int i = 0; i < stationResults.getLength(); i++) {
            Element station = (Element) stationResults.item(i);
            String stationName = station.getAttribute("station");
            Map<String, Measures> classes = new LinkedHashMap<>();
            for (Element classResult : children(station, "classresults")) {
                String className = classResult.getAttribute("customerclass");
                Map<String, Double> values = new LinkedHashMap<>();
                for (Element measure : children(classResult, "measure")) {
                    values.put(measure.getAttribute("measureType"), number(measure, resultFile));
                }
                classes.put(className, new Measures(measure(values, UTILIZATION, stationName, className, resultFile),
                        measure(values, THROUGHPUT, stationName, className, resultFile),
                        measure(values, RESIDENCE_TIME, stationName, className, resultFile)));
            }
            if (stations.put(stationName, classes) != null) {
                throw new JmtException("JMT mva: " + resultFile + " has two results for station '" + stationName + "'");
            }
        }
        if (stations.isEmpty()) {
            throw new JmtException("JMT mva: " + resultFile + " has no <stationresults>");
        }
        return stations;
    }

    private static double measure(Map<String, Double> values, String type, String station, String customerClass,
            Path resultFile) throws JmtException {
        Double value = values.get(type);
        if (value == null) {
            throw new JmtException("JMT mva: " + resultFile + " has no '" + type + "' for class '" + customerClass
                    + "' at station '" + station + "'");
        }
        return value;
    }

    private static double number(Element measure, Path resultFile) throws JmtException {
        String text = measure.getAttribute("meanValue");
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException e) {
            throw new JmtException("JMT mva: " + resultFile + ": meanValue '" + text + "' of '"
                    + measure.getAttribute("measureType") + "' is not a number", e);
        }
    }

    private static List<Element> children(Element parent, String tag) {
        List<Element> found = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && e.getTagName().equals(tag)) {
                found.add(e);
            }
        }
        return found;
    }

    private static String read(Path file) {
        try {
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    private static void delete(Path folder) {
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            // A folder left behind in the work folder does no harm (Optimize deletes the work folder).
        }
    }
}
