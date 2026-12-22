// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.momot.plant.model.CaexModels;
import org.w3c.dom.Document;

/**
 * T033: {@link JmtMva} runs {@code jmt.commandline.Jmt mva} of the JMT jar under {@code inputs/} and
 * reads its result (research.md R-16, Principle IX): the two-class example of R-16, the same model
 * saturated, a malformed model, and the JMVA model {@link JmvaWriter} writes for the public
 * {@code ppu-high-demand.aml}.
 */
class JmtMvaTest {

    private static final double EPS = 1e-6;

    /** The work folder of JMT (T036: never under the current directory). */
    @TempDir
    Path work;

    private JmtMva jmt;

    @BeforeEach
    void newJmt() {
        jmt = new JmtMva(work, CaexModels.repoRoot().resolve(JmtMva.JAR));
    }

    /** T036: a relative work folder would depend on the directory the command starts in. */
    @Test
    void relativeWorkFolderIsRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new JmtMva(Path.of("target", "jmt-mva")));
        assertTrue(e.getMessage().contains("absolute"), e.getMessage());
        assertEquals(work, jmt.workDir());
    }

    /** T036: every run works under the work folder; solved and saturated runs leave nothing there. */
    @Test
    void solvedAndSaturatedRunsLeaveTheWorkFolderEmpty() throws Exception {
        jmt.solve(f -> twoClasses(0.05, f));
        jmt.solve(f -> twoClasses(0.2, f));
        try (Stream<Path> left = Files.list(work)) {
            assertEquals(List.of(), left.toList(), "folders left in the work folder");
        }
    }

    /**
     * R-16: open classes MT and PWT; Crane: MT service 6, visits 2, PWT service 4, visits 1; Stamp:
     * MT service 5, visits 1, PWT not served.
     */
    private static Document twoClasses(double mtRate, double factor) {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <model xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance" xsi:noNamespaceSchemaLocation="JMTmodel.xsd">
                  <parameters>
                    <classes number="2">
                      <openclass name="MT" rate="%s"/>
                      <openclass name="PWT" rate="%s"/>
                    </classes>
                    <stations number="2">
                      <listation name="Crane" servers="1">
                        <servicetimes>
                          <servicetime customerclass="MT">6.0</servicetime>
                          <servicetime customerclass="PWT">4.0</servicetime>
                        </servicetimes>
                        <visits>
                          <visit customerclass="MT">2.0</visit>
                          <visit customerclass="PWT">1.0</visit>
                        </visits>
                      </listation>
                      <listation name="Stamp" servers="1">
                        <servicetimes>
                          <servicetime customerclass="MT">5.0</servicetime>
                          <servicetime customerclass="PWT">0.0</servicetime>
                        </servicetimes>
                        <visits>
                          <visit customerclass="MT">1.0</visit>
                          <visit customerclass="PWT">0.0</visit>
                        </visits>
                      </listation>
                    </stations>
                    <ReferenceStation number="2">
                      <Class name="MT" refStation="Crane"/>
                      <Class name="PWT" refStation="Crane"/>
                    </ReferenceStation>
                  </parameters>
                  <algParams>
                    <algType name="MVA" tolerance="1.0E-7"/>
                    <compareAlgs value="false"/>
                  </algParams>
                </model>
                """.formatted(Double.toString(mtRate * factor), Double.toString(0.03 * factor));
        return parse(xml);
    }

    @Test
    void solvesTheTwoClassExampleOfR16() throws Exception {
        JmtMva.Result result = jmt.solve(f -> twoClasses(0.05, f));
        assertFalse(result.saturated());
        assertEquals(1.0, result.scale());
        assertEquals(List.of("Crane", "Stamp"), List.copyOf(result.stations().keySet()));
        Map<String, JmtMva.Measures> crane = result.stations().get("Crane");
        assertEquals(List.of("MT", "PWT"), List.copyOf(crane.keySet()));
        assertEquals(0.6, crane.get("MT").utilization(), EPS);
        assertEquals(0.12, crane.get("PWT").utilization(), EPS);
        assertEquals(0.72, result.utilization("Crane"), EPS);
        assertEquals(12 / 0.28, crane.get("MT").residenceTime(), 1e-3, "residence MT 42.857…");
        assertEquals(4 / 0.28, crane.get("PWT").residenceTime(), 1e-3, "residence PWT 14.286…");
        assertEquals(0.1, crane.get("MT").throughput(), EPS, "rate 0.05 times 2 visits");
        assertEquals(0.03, crane.get("PWT").throughput(), EPS);
        Map<String, JmtMva.Measures> stamp = result.stations().get("Stamp");
        assertEquals(0.25, stamp.get("MT").utilization(), EPS);
        assertEquals(5 / 0.75, stamp.get("MT").residenceTime(), 1e-3);
        assertEquals(0.0, stamp.get("PWT").utilization(), EPS);
    }

    @Test
    void saturatedNetworkIsSolvedWithScaledRatesAndReportsInfiniteTimes() throws Exception {
        // MT rate 0.2: Crane U = 0.2 * 2 * 6 + 0.03 * 4 = 2.52, Stamp U = 1.0; solved with the rates / 4.
        JmtMva.Result result = jmt.solve(f -> twoClasses(0.2, f));
        assertTrue(result.saturated());
        assertEquals(4.0, result.scale());
        Map<String, JmtMva.Measures> crane = result.stations().get("Crane");
        assertEquals(2.4, crane.get("MT").utilization(), EPS);
        assertEquals(0.12, crane.get("PWT").utilization(), EPS);
        assertEquals(2.52, result.utilization("Crane"), EPS);
        assertEquals(1.0, result.utilization("Stamp"), EPS);
        for (Map<String, JmtMva.Measures> classes : result.stations().values()) {
            for (JmtMva.Measures m : classes.values()) {
                assertEquals(Double.POSITIVE_INFINITY, m.residenceTime());
                assertTrue(Double.isNaN(m.throughput()));
            }
        }
    }

    @Test
    void malformedModelIsAnErrorWithJmtsOutput() throws Exception {
        List<Double> factors = new ArrayList<>();
        // The two-class model with the MT rate "fast": not a number.
        Document malformed = twoClasses(0.05, 1.0);
        ((org.w3c.dom.Element) malformed.getElementsByTagName("openclass").item(0)).setAttribute("rate", "fast");
        JmtMva.JmtException error;
        try {
            JmtMva.Result result = jmt.solve(f -> {
                factors.add(f);
                return malformed;
            });
            throw new AssertionError("JMT solved a malformed model: " + result);
        } catch (JmtMva.JmtException e) {
            error = e;
        }
        assertTrue(error.getMessage().startsWith("JMT mva "), error.getMessage());
        assertFalse(error.getMessage().endsWith("model.jmva"), "JMT's output is in the message: " + error.getMessage());
        assertEquals(List.of(1.0), factors, "a malformed model is not rerun with scaled rates");
        // T036: the folder of the failed run is kept, under the work folder, and named in the error.
        try (Stream<Path> left = Files.list(work)) {
            List<Path> folders = left.toList();
            assertEquals(1, folders.size(), "folders in the work folder: " + folders);
            assertTrue(error.getMessage().contains(folders.get(0).toString()), error.getMessage());
        }
    }

    @Test
    void solvesTheModelJmvaWriterWritesForPpuHighDemand() throws Exception {
        CaexModels models = new CaexModels();
        Resource ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        try {
            EObject network = new PmifTransformer(models).transform(ppu);
            JmtMva.Result result = jmt.solve(network);
            assertFalse(result.saturated());
            assertEquals(Set.of("Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"),
                    result.stations().keySet());
            // Crane: 6 * (0.046 * 2 + 0.0345 + 0.0345) = 0.966 (README case 1).
            assertEquals(0.966, result.utilization("Crane"), EPS);
            assertEquals(0.92, result.utilization("Conveyor"), EPS);
            assertEquals(0.46, result.utilization("Stamp"), EPS);
        } finally {
            models.discard(ppu);
        }
    }

    private static Document parse(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml.strip().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
