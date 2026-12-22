// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.validation.SchemaFactory;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * T032: {@link JmvaWriter} on the PMIF model of the public {@code examples/what-if/ppu-high-demand.aml}
 * (case 1 of {@code examples/what-if/README.md}): the file validates against {@code JMTmodel.xsd}
 * of the JMT jar and carries the rates, service times and visits of that model (research.md R-16).
 */
class JmvaWriterTest {

    private static final Path OUT = Path.of("target/test-out/jmva-writer").toAbsolutePath();

    /** The six schemas of the jar: {@code JMTmodel.xsd} includes {@code Archive.xsd}, which includes the others. */
    private static final List<String> SCHEMAS = List.of("SIMmodeldefinition.xsd", "Archive.xsd", "JModelGUI.xsd",
            "Results.xsd", "SIMmodeloutput.xsd", "JMTmodel.xsd");

    /** ppu-high-demand.aml: class → arrival rate, in document order. */
    private static final Map<String, String> RATES = new LinkedHashMap<>();

    /**
     * ppu-high-demand.aml: station (PMIF server order) → per class (MT, PWT, PBT) service time and
     * visits; MT runs Stack 4, Crane 6, Stamp 10, Crane 6, Conveyor 8, MT Ramp 10; PWT and PBT run
     * Stack 4, Crane 6, Conveyor 8, their ramp 10.
     */
    private static final Map<String, String[][]> STATIONS = new LinkedHashMap<>();

    static {
        RATES.put("MT", "0.046");
        RATES.put("PWT", "0.0345");
        RATES.put("PBT", "0.0345");
        STATIONS.put("Stack", new String[][] {{"4.0", "1.0"}, {"4.0", "1.0"}, {"4.0", "1.0"}});
        STATIONS.put("Crane", new String[][] {{"6.0", "2.0"}, {"6.0", "1.0"}, {"6.0", "1.0"}});
        STATIONS.put("Stamp", new String[][] {{"10.0", "1.0"}, {"0.0", "0.0"}, {"0.0", "0.0"}});
        STATIONS.put("Conveyor", new String[][] {{"8.0", "1.0"}, {"8.0", "1.0"}, {"8.0", "1.0"}});
        STATIONS.put("MT Ramp", new String[][] {{"10.0", "1.0"}, {"0.0", "0.0"}, {"0.0", "0.0"}});
        STATIONS.put("PWT Ramp", new String[][] {{"0.0", "0.0"}, {"10.0", "1.0"}, {"0.0", "0.0"}});
        STATIONS.put("PBT Ramp", new String[][] {{"0.0", "0.0"}, {"0.0", "0.0"}, {"10.0", "1.0"}});
    }

    private static CaexModels models;
    private static Resource ppu;
    private static EObject network;

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        network = new PmifTransformer(models).transform(ppu);
    }

    @AfterAll
    static void discard() {
        if (models != null && ppu != null) {
            models.discard(ppu);
        }
    }

    @Test
    void writtenFileValidatesAgainstTheSchemaOfTheJmtJar() throws Exception {
        Path file = OUT.resolve("ppu-high-demand.jmva");
        Files.deleteIfExists(file);
        JmvaWriter.write(network, 1.0, file);
        Document doc = parse(file);

        // JMT 1.5.0 writes and reads ReferenceStation and algParams, but its JMTmodel.xsd does not
        // declare them: they are checked below, the rest is validated against the schema.
        Element root = doc.getDocumentElement();
        Element reference = only(only(root, "parameters"), "ReferenceStation");
        Element algParams = only(root, "algParams");
        reference.getParentNode().removeChild(reference);
        root.removeChild(algParams);
        SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI).newSchema(schemas().resolve("JMTmodel.xsd").toFile())
                .newValidator().validate(new DOMSource(doc));
    }

    @Test
    void carriesTheValuesOfTheReadmeCase1Model() throws Exception {
        Path file = OUT.resolve("values.jmva");
        JmvaWriter.write(network, 1.0, file);
        Element root = parse(file).getDocumentElement();
        assertEquals("model", root.getTagName());
        Element parameters = only(root, "parameters");

        Element classes = only(parameters, "classes");
        assertEquals("3", classes.getAttribute("number"));
        Map<String, String> rates = new LinkedHashMap<>();
        for (Element c : children(classes)) {
            assertEquals("openclass", c.getTagName());
            rates.put(c.getAttribute("name"), c.getAttribute("rate"));
        }
        assertEquals(RATES, rates, "open classes in PMIF order");

        Element stations = only(parameters, "stations");
        assertEquals("7", stations.getAttribute("number"));
        List<String> names = new ArrayList<>();
        for (Element station : children(stations)) {
            String name = station.getAttribute("name");
            names.add(name);
            assertEquals("listation", station.getTagName(), name);
            assertEquals("1", station.getAttribute("servers"), name);
            List<Element> times = children(only(station, "servicetimes"));
            List<Element> visits = children(only(station, "visits"));
            String[][] expected = STATIONS.get(name);
            List<String> classNames = List.copyOf(RATES.keySet());
            assertEquals(3, times.size(), name);
            assertEquals(3, visits.size(), name);
            for (int i = 0; i < 3; i++) {
                assertEquals("servicetime", times.get(i).getTagName());
                assertEquals(classNames.get(i), times.get(i).getAttribute("customerclass"), name);
                assertEquals(expected[i][0], times.get(i).getTextContent(), name + " " + classNames.get(i) + " time");
                assertEquals("visit", visits.get(i).getTagName());
                assertEquals(classNames.get(i), visits.get(i).getAttribute("customerclass"), name);
                assertEquals(expected[i][1], visits.get(i).getTextContent(), name + " " + classNames.get(i) + " visits");
            }
        }
        assertEquals(List.copyOf(STATIONS.keySet()), names, "stations in PMIF server order");

        Element reference = only(parameters, "ReferenceStation");
        assertEquals("3", reference.getAttribute("number"));
        Map<String, String> refStations = new LinkedHashMap<>();
        for (Element c : children(reference)) {
            assertEquals("Class", c.getTagName());
            refStations.put(c.getAttribute("name"), c.getAttribute("refStation"));
        }
        assertEquals(Map.of("MT", "Stack", "PWT", "Stack", "PBT", "Stack"), refStations, "first station of each class");
        assertEquals(List.copyOf(RATES.keySet()), List.copyOf(refStations.keySet()));

        Element algParams = only(root, "algParams");
        Element algType = only(algParams, "algType");
        assertEquals("MVA", algType.getAttribute("name"));
        assertEquals("1.0E-7", algType.getAttribute("tolerance"));
        assertEquals("false", only(algParams, "compareAlgs").getAttribute("value"));
    }

    @Test
    void rateFactorScalesOnlyTheArrivalRates() throws Exception {
        Element halved = JmvaWriter.document(network, 0.5).getDocumentElement();
        Element parameters = only(halved, "parameters");
        List<String> rates = new ArrayList<>();
        for (Element c : children(only(parameters, "classes"))) {
            rates.add(c.getAttribute("rate"));
        }
        assertEquals(List.of("0.023", "0.01725", "0.01725"), rates);
        Element crane = children(only(parameters, "stations")).get(1);
        assertEquals("Crane", crane.getAttribute("name"));
        assertEquals("6.0", children(only(crane, "servicetimes")).get(0).getTextContent());
        assertEquals("2.0", children(only(crane, "visits")).get(0).getTextContent());

        for (double factor : new double[] {0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> JmvaWriter.document(network, factor), "factor " + factor);
        }
    }

    @Test
    void writingTwiceGivesTheSameBytes() throws Exception {
        assertArrayEquals(bytes(network), bytes(new PmifTransformer(models).transform(ppu)));
    }

    @Test
    void rejectsModelsJmvaCannotHold() {
        EObject noTransit = EcoreUtil.copy(network);
        list(list(noTransit, "workloads").get(1), "transits").clear();
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> JmvaWriter.document(noTransit));
        assertEquals("workload 'PWT' has no first transit to a server", error.getMessage());

        EObject twoNames = EcoreUtil.copy(network);
        EObject stamp = servers(twoNames).get(2);
        stamp.eSet(stamp.eClass().getEStructuralFeature("name"), "Crane");
        error = assertThrows(IllegalArgumentException.class, () -> JmvaWriter.document(twoNames));
        assertEquals("two servers are named 'Crane'", error.getMessage());

        EObject noServer = EcoreUtil.copy(network);
        list(noServer, "serviceRequests").clear();
        list(noServer, "nodes").removeIf(n -> n.eClass().getName().equals("Server"));
        error = assertThrows(IllegalArgumentException.class, () -> JmvaWriter.document(noServer));
        assertEquals("PMIF model has no server", error.getMessage());

        EObject negative = EcoreUtil.copy(network);
        EObject request = list(negative, "serviceRequests").get(0);
        request.eSet(request.eClass().getEStructuralFeature("serviceTime"), -1.0);
        error = assertThrows(IllegalArgumentException.class, () -> JmvaWriter.document(negative));
        assertTrue(error.getMessage().contains("serviceTime"), error.getMessage());
    }

    private static byte[] bytes(EObject pmif) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        JmvaWriter.write(JmvaWriter.document(pmif), out);
        return out.toByteArray();
    }

    /** The six schemas, extracted from the JMT jar under {@code inputs/} (read only) into {@code target/}. */
    private static Path schemas() throws Exception {
        Path dir = OUT.resolve("xsd");
        Files.createDirectories(dir);
        try (ZipFile jar = new ZipFile(CaexModels.repoRoot().resolve("inputs/JMT-singlejar-1.5.0.jar").toFile())) {
            for (String name : SCHEMAS) {
                ZipEntry entry = jar.getEntry("jmt/common/xml/" + name);
                assertTrue(entry != null, name + " not in the JMT jar");
                try (InputStream in = jar.getInputStream(entry)) {
                    Files.copy(in, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        return dir;
    }

    private static Document parse(Path file) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(file.toFile());
    }

    private static List<Element> children(Element parent) {
        List<Element> found = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                found.add(e);
            }
        }
        return found;
    }

    private static Element only(Element parent, String tag) {
        List<Element> found = children(parent).stream().filter(e -> e.getTagName().equals(tag)).toList();
        assertEquals(1, found.size(), "<" + tag + "> in <" + parent.getTagName() + ">");
        return found.get(0);
    }

    private static List<EObject> servers(EObject pmif) {
        return list(pmif, "nodes").stream().filter(n -> n.eClass().getName().equals("Server")).toList();
    }

    @SuppressWarnings("unchecked")
    private static EList<EObject> list(EObject e, String feature) {
        return (EList<EObject>) e.eGet(e.eClass().getEStructuralFeature(feature));
    }
}
