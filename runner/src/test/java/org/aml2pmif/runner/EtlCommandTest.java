// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/** The {@code etl} sub-command for {@code emf} and {@code xml} models (contracts/runner-cli.md §etl, research R-3). */
class EtlCommandTest {

    private static final Path REPO = Path.of(System.getProperty("repo.root", "..")).toAbsolutePath().normalize();
    private static final Path FIXTURES = REPO.resolve("tests/fixtures/runner");
    private static final Path ECORE = FIXTURES.resolve("library.ecore");
    private static final Path LIBRARY = FIXTURES.resolve("library.xmi");

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private EtlCommand command;

    @BeforeEach
    void setUp() {
        command = new EtlCommand(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @Test
    void copiesAnEmfModelIntoAnEmfTarget(@TempDir Path tmp) throws Exception {
        byte[] sourceBefore = Files.readAllBytes(LIBRARY);
        Path target = tmp.resolve("copy.xmi");

        int code = command.run(FIXTURES.resolve("copy.etl"), List.of(source()), List.of(target(target)), Map.of());

        assertEquals(0, code, stderr());
        assertArrayEquals(sourceBefore, Files.readAllBytes(LIBRARY), "source is read-only");
        EObject library = loadLibrary(target);
        assertEquals("City", get(library, "name"));
        List<?> books = (List<?>) get(library, "books");
        assertEquals(2, books.size());
        assertEquals("Queueing Systems", get((EObject) books.get(0), "title"));
        assertEquals(417, get((EObject) books.get(0), "pages"));
        assertEquals("Model-Driven Engineering", get((EObject) books.get(1), "title"));
        assertEquals(182, get((EObject) books.get(1), "pages"));
    }

    @Test
    void injectsParamsAsGlobalStringsAndForwardsPrintln(@TempDir Path tmp) throws Exception {
        Path target = tmp.resolve("param.xmi");

        int code = command.run(FIXTURES.resolve("param.etl"), List.of(), List.of(target(target)),
                Map.of("seed", "42", "label", "Params"));

        assertEquals(0, code, stderr());
        assertTrue(stdout().contains("seed=42"), stdout());
        assertTrue(stderr().contains("WARNING: label is Params"), stderr());
        EObject library = loadLibrary(target);
        assertEquals("Params", get(library, "name"));
        EObject book = (EObject) ((List<?>) get(library, "books")).get(0);
        assertEquals("42", get(book, "title"));
        assertEquals(42, get(book, "pages"));
    }

    @Test
    void throwInTheScriptExitsOneWithTheMessageAndWritesNoTarget(@TempDir Path tmp) {
        Path target = tmp.resolve("rejected.xmi");

        int code = command.run(FIXTURES.resolve("throw.etl"), List.of(source()), List.of(target(target)), Map.of());

        assertEquals(1, code);
        String firstLine = stderr().lines().findFirst().orElse("");
        assertEquals("ERROR: library 'City' rejected", firstLine, stderr());
        assertFalse(stderr().contains("\tat "), "no stack trace: " + stderr());
        assertFalse(Files.exists(target), "no partial target file");
    }

    @Test
    void missingSourceExitsOneNamingTheFile(@TempDir Path tmp) {
        Path missing = tmp.resolve("missing.xmi");
        Path target = tmp.resolve("copy.xmi");

        int code = command.run(FIXTURES.resolve("copy.etl"),
                List.of(ModelSpec.parse("SRC=emf," + missing + "," + ECORE)), List.of(target(target)), Map.of());

        assertEquals(1, code);
        assertTrue(stderr().startsWith("ERROR: "), stderr());
        assertTrue(stderr().contains("missing.xmi"), stderr());
        assertFalse(Files.exists(target));
    }

    @Test
    void scriptParseErrorExitsOneNamingTheScript(@TempDir Path tmp) throws Exception {
        Path script = tmp.resolve("broken.etl");
        Files.writeString(script, "rule Broken transform s : SRC!Library {\n", StandardCharsets.UTF_8);
        Path target = tmp.resolve("copy.xmi");

        int code = command.run(script, List.of(source()), List.of(target(target)), Map.of());

        assertEquals(1, code);
        assertTrue(stderr().startsWith("ERROR: "), stderr());
        assertTrue(stderr().contains("broken.etl"), stderr());
        assertFalse(Files.exists(target));
    }

    @Test
    void targetOverwritingASourceExitsOneAndLeavesTheSourceUnchanged() throws Exception {
        byte[] sourceBefore = Files.readAllBytes(LIBRARY);

        int code = command.run(FIXTURES.resolve("copy.etl"), List.of(source()), List.of(target(LIBRARY)), Map.of());

        assertEquals(1, code);
        assertTrue(stderr().startsWith("ERROR: "), stderr());
        assertArrayEquals(sourceBefore, Files.readAllBytes(LIBRARY));
    }

    @Test
    void twoTargetsOnTheSameFileExitOne(@TempDir Path tmp) {
        Path target = tmp.resolve("copy.xmi");

        int code = command.run(FIXTURES.resolve("copy.etl"), List.of(source()),
                List.of(target(target), ModelSpec.parse("TGT2=emf," + target + "," + ECORE)), Map.of());

        assertEquals(1, code);
        assertTrue(stderr().startsWith("ERROR: "), stderr());
        assertFalse(Files.exists(target));
    }

    @Test
    void targetNamedAsASourceExitsOne(@TempDir Path tmp) {
        Path target = tmp.resolve("copy.xmi");

        int code = command.run(FIXTURES.resolve("copy.etl"), List.of(source()),
                List.of(ModelSpec.parse("SRC=emf," + target + "," + ECORE)), Map.of());

        assertEquals(1, code);
        assertTrue(stderr().startsWith("ERROR: duplicate model name 'SRC'"), stderr());
        assertFalse(Files.exists(target));
    }

    @Test
    void runtimeErrorReportsOneLineWithoutEolStackTrace(@TempDir Path tmp) throws Exception {
        Path script = tmp.resolve("npe.etl");
        Files.writeString(script, "pre {\n  var x = null;\n  x.foo();\n}\n", StandardCharsets.UTF_8);

        int code = command.run(script, List.of(source()), List.of(target(tmp.resolve("o.xmi"))), Map.of());

        assertEquals(1, code);
        assertEquals(1, stderr().lines().count(), stderr());
        assertTrue(stderr().startsWith("ERROR: "), stderr());
    }

    @Test
    void successfulRunLeavesNoTemporaryFiles(@TempDir Path tmp) throws Exception {
        int code = command.run(FIXTURES.resolve("copy.etl"), List.of(source()),
                List.of(target(tmp.resolve("copy.xmi"))), Map.of());

        assertEquals(0, code, stderr());
        try (var files = Files.list(tmp)) {
            assertEquals(List.of(tmp.resolve("copy.xmi")), files.toList());
        }
    }

    @Test
    void createsAPlainXmlTargetWithOrderedChildrenAttributesAndText(@TempDir Path tmp) throws Exception {
        Path target = tmp.resolve("library.xml");

        int code = command.run(FIXTURES.resolve("emf2xml.etl"), List.of(source()),
                List.of(ModelSpec.parse("TGT=xml," + target)), Map.of());

        assertEquals(0, code, stderr());
        Element root = parseXml(target).getDocumentElement();
        assertEquals("library", root.getTagName());
        assertEquals("City", root.getAttribute("name"));
        List<Element> children = childElements(root);
        assertEquals(List.of("header", "book", "book", "footer"),
                children.stream().map(Element::getTagName).toList(), "child order as appended");
        assertEquals("Catalogue of City", children.get(0).getTextContent());
        assertEquals("Queueing Systems", children.get(1).getTextContent());
        assertEquals("417", children.get(1).getAttribute("pages"));
        assertEquals("Model-Driven Engineering", children.get(2).getTextContent());
        assertEquals("182", children.get(2).getAttribute("pages"));
        assertEquals("2", children.get(3).getAttribute("count"));
        try (var files = Files.list(tmp)) {
            assertEquals(List.of(target), files.toList(), "no temporary files left");
        }
    }

    @Test
    void readsAPlainXmlSourceIntoAnEmfTarget(@TempDir Path tmp) throws Exception {
        Path xml = FIXTURES.resolve("library.xml");
        byte[] sourceBefore = Files.readAllBytes(xml);
        Path target = tmp.resolve("library.xmi");

        int code = command.run(FIXTURES.resolve("xml2emf.etl"), List.of(ModelSpec.parse("SRC=xml," + xml)),
                List.of(target(target)), Map.of());

        assertEquals(0, code, stderr());
        assertArrayEquals(sourceBefore, Files.readAllBytes(xml), "source is read-only");
        EObject library = loadLibrary(target);
        assertEquals("Branch", get(library, "name"));
        List<?> books = (List<?>) get(library, "books");
        assertEquals(3, books.size());
        assertEquals("Performance Evaluation", get((EObject) books.get(0), "title"));
        assertEquals(305, get((EObject) books.get(0), "pages"));
        assertEquals("Petri Nets", get((EObject) books.get(1), "title"));
        assertEquals(96, get((EObject) books.get(1), "pages"));
        assertEquals("Simulation", get((EObject) books.get(2), "title"));
        assertEquals(640, get((EObject) books.get(2), "pages"));
    }

    @Test
    void malformedXmlSourceExitsOneNamingTheFile(@TempDir Path tmp) throws Exception {
        Path xml = tmp.resolve("broken.xml");
        Files.writeString(xml, "<library name=\"x\"><book></library>", StandardCharsets.UTF_8);
        Path target = tmp.resolve("library.xmi");

        int code = command.run(FIXTURES.resolve("xml2emf.etl"), List.of(ModelSpec.parse("SRC=xml," + xml)),
                List.of(target(target)), Map.of());

        assertEquals(1, code);
        assertEquals(1, stderr().lines().count(), stderr());
        assertTrue(stderr().startsWith("ERROR: "), stderr());
        assertTrue(stderr().contains("broken.xml"), stderr());
        assertFalse(Files.exists(target));
    }

    @Test
    void missingXmlSourceExitsOneNamingTheFile(@TempDir Path tmp) {
        Path target = tmp.resolve("library.xmi");

        int code = command.run(FIXTURES.resolve("xml2emf.etl"),
                List.of(ModelSpec.parse("SRC=xml," + tmp.resolve("absent.xml"))), List.of(target(target)), Map.of());

        assertEquals(1, code);
        assertTrue(stderr().startsWith("ERROR: "), stderr());
        assertTrue(stderr().contains("absent.xml"), stderr());
        assertFalse(Files.exists(target));
    }

    @Test
    void failingRunWritesNoXmlTarget(@TempDir Path tmp) throws Exception {
        Path script = tmp.resolve("fail.etl");
        Files.writeString(script, "rule R transform s : SRC!Library to t : TGT!t_library {\n"
                + "  t.a_name = s.name;\n  throw \"no xml\";\n}\n", StandardCharsets.UTF_8);
        Path target = tmp.resolve("out.xml");

        int code = command.run(script, List.of(source()), List.of(ModelSpec.parse("TGT=xml," + target)), Map.of());

        assertEquals(1, code);
        assertEquals("ERROR: no xml", stderr().lines().findFirst().orElse(""), stderr());
        assertFalse(Files.exists(target));
    }

    private static Document parseXml(Path file) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile());
    }

    private static List<Element> childElements(Element parent) {
        List<Element> children = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            if (nodes.item(i) instanceof Element e) {
                children.add(e);
            }
        }
        return children;
    }

    private static ModelSpec source() {
        return ModelSpec.parse("SRC=emf," + LIBRARY + "," + ECORE);
    }

    private static ModelSpec target(Path path) {
        return ModelSpec.parse("TGT=emf," + path + "," + ECORE);
    }

    private static EObject loadLibrary(Path xmi) throws Exception {
        Metamodels mm = new Metamodels();
        mm.loadMetamodel(ECORE);
        Resource resource = mm.loadModel(xmi);
        assertEquals(1, resource.getContents().size());
        return resource.getContents().get(0);
    }

    private static Object get(EObject object, String featureName) {
        EStructuralFeature feature = object.eClass().getEStructuralFeature(featureName);
        return object.eGet(feature);
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }
}
