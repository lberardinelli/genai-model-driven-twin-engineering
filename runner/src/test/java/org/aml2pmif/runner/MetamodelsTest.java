// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Loading metamodels and models into one resource set (research R-3, contracts/runner-cli.md). */
class MetamodelsTest {

    private static final Path REPO = Path.of(System.getProperty("repo.root", "..")).toAbsolutePath().normalize();
    private static final Path CAEX = REPO.resolve("inputs/CAEX30.ecore");
    private static final Path TABLE = REPO.resolve("inputs/Table.ecore");
    private static final Path PPU = REPO.resolve("examples/ppu.aml");

    @Test
    void loadsCaexMetamodelAndPpuPlantModel() throws Exception {
        Metamodels mm = new Metamodels();
        List<EPackage> packages = mm.loadMetamodel(CAEX);
        assertEquals(List.of("http://www.dke.de/CAEX/300"),
                packages.stream().map(EPackage::getNsURI).toList());
        assertSame(packages.get(0), mm.resourceSet().getPackageRegistry().getEPackage("http://www.dke.de/CAEX/300"));

        Resource model = mm.loadModel(PPU);
        assertEquals(1, model.getContents().size());
        EObject documentRoot = model.getContents().get(0);
        assertEquals("DocumentRoot", documentRoot.eClass().getName());
        EObject caexFile = (EObject) get(documentRoot, "cAEXFile");
        assertEquals("CAEXFile", caexFile.eClass().getName());
        assertEquals("3.0", get(caexFile, "schemaVersion"));
        assertEquals("ppu.aml", get(caexFile, "fileName"));

        List<?> hierarchies = (List<?>) get(caexFile, "instanceHierarchy");
        assertEquals(1, hierarchies.size());
        List<?> elements = (List<?>) get((EObject) hierarchies.get(0), "internalElement");
        assertTrue(elements.stream().anyMatch(e -> "PPU".equals(get((EObject) e, "name"))),
                "instance hierarchy holds an internal element PPU");

        // Nested classes (PMIFRoleClassLib after Fig. 3): Workload holds OpenWorkload.
        EObject pmifRoles = ((List<?>) get(caexFile, "roleClassLib")).stream().map(EObject.class::cast)
                .filter(l -> "PMIFRoleClassLib".equals(get(l, "name"))).findFirst().orElseThrow();
        EObject workload = ((List<?>) get(pmifRoles, "roleClass")).stream().map(EObject.class::cast)
                .filter(c -> "Workload".equals(get(c, "name"))).findFirst().orElseThrow();
        assertTrue(((List<?>) get(workload, "roleClass")).stream()
                .anyMatch(c -> "OpenWorkload".equals(get((EObject) c, "name"))), "nested role class OpenWorkload");
    }

    @Test
    void registersEveryRootPackageOfTableEcoreWithNonEmptyNsUri() throws Exception {
        Metamodels mm = new Metamodels();
        List<EPackage> packages = mm.loadMetamodel(TABLE);
        assertEquals(List.of("PrimitiveTypes", "Table"), packages.stream().map(EPackage::getName).toList());
        for (EPackage p : packages) {
            assertNotNull(p.getNsURI());
            assertFalse(p.getNsURI().isEmpty(), p.getName());
            assertSame(p, mm.resourceSet().getPackageRegistry().getEPackage(p.getNsURI()));
        }
        assertEquals("Table", packages.get(1).getNsURI());
    }

    @Test
    void tableCellContentHoldsAJavaStringAndRoundTrips(@TempDir Path tmp) throws Exception {
        // PrimitiveTypes!String of Table.ecore has no instanceClassName: in memory it becomes
        // java.lang.String, so Cell.content accepts, saves and reloads a string (research R-3).
        Metamodels mm = new Metamodels();
        EPackage table = mm.loadMetamodel(TABLE).get(1);
        EClass cellClass = (EClass) table.getEClassifier("Cell");
        EAttribute content = (EAttribute) cellClass.getEStructuralFeature("content");
        assertEquals(String.class, content.getEAttributeType().getInstanceClass());

        EObject cell = table.getEFactoryInstance().create(cellClass);
        cell.eSet(content, "0.5040241014954092");
        Path xmi = tmp.resolve("cell.xmi");
        Resource out = mm.createModel(xmi);
        out.getContents().add(cell);
        out.save(null);

        Metamodels reload = new Metamodels();
        reload.loadMetamodel(TABLE);
        EObject loaded = reload.loadModel(xmi).getContents().get(0);
        assertEquals("0.5040241014954092", get(loaded, "content"));
    }

    @Test
    void leavesInputFilesUnchanged() throws Exception {
        byte[] caexBefore = Files.readAllBytes(CAEX);
        byte[] tableBefore = Files.readAllBytes(TABLE);
        Metamodels mm = new Metamodels();
        mm.loadMetamodel(CAEX);
        mm.loadMetamodel(TABLE);
        mm.loadModel(PPU);
        assertArrayEquals(caexBefore, Files.readAllBytes(CAEX));
        assertArrayEquals(tableBefore, Files.readAllBytes(TABLE));
    }

    @Test
    void loadsAttributeTypeLibOfAnUnannotatedClass(@TempDir Path tmp) throws Exception {
        Path aml = tmp.resolve("attrs.aml");
        Files.writeString(aml, """
                <?xml version="1.0" encoding="UTF-8"?>
                <CAEXFile xmlns="http://www.dke.de/CAEX/300" SchemaVersion="3.0" FileName="attrs.aml">
                  <AttributeTypeLib Name="Types">
                    <AttributeType Name="Rate" AttributeDataType="xs:double"/>
                  </AttributeTypeLib>
                </CAEXFile>
                """, StandardCharsets.UTF_8);
        Metamodels mm = new Metamodels();
        mm.loadMetamodel(CAEX);
        EObject caexFile = (EObject) get(mm.loadModel(aml).getContents().get(0), "cAEXFile");
        EObject lib = (EObject) ((List<?>) get(caexFile, "attributeTypeLib")).get(0);
        List<?> types = (List<?>) get(lib, "attributeType");
        assertEquals(1, types.size());
        assertEquals("Rate", get((EObject) types.get(0), "name"));
    }

    @Test
    void malformedModelRaisesErrorNamingTheFile(@TempDir Path tmp) throws Exception {
        Path broken = tmp.resolve("broken.aml");
        Files.writeString(broken, "<?xml version=\"1.0\"?>\n<CAEXFile xmlns=\"http://www.dke.de/CAEX/300\">\n<Oops>\n</CAEXFile>\n",
                StandardCharsets.UTF_8);
        Metamodels mm = new Metamodels();
        mm.loadMetamodel(CAEX);
        Metamodels.LoadException e = assertThrows(Metamodels.LoadException.class, () -> mm.loadModel(broken));
        assertTrue(e.getMessage().contains("broken.aml"), e.getMessage());
        assertTrue(e.getMessage().length() > ("cannot load '" + broken + "': ").length(), e.getMessage());
    }

    @Test
    void malformedMetamodelRaisesErrorNamingTheFile(@TempDir Path tmp) throws IOException {
        Path broken = tmp.resolve("broken.ecore");
        Files.writeString(broken, "<ecore:EPackage xmlns:ecore=\"http://www.eclipse.org/emf/2002/Ecore\"", StandardCharsets.UTF_8);
        Metamodels mm = new Metamodels();
        Metamodels.LoadException e = assertThrows(Metamodels.LoadException.class, () -> mm.loadMetamodel(broken));
        assertTrue(e.getMessage().contains("broken.ecore"), e.getMessage());
    }

    @Test
    void missingFileRaisesErrorNamingTheFile(@TempDir Path tmp) {
        Path missing = tmp.resolve("missing.xmi");
        Metamodels.LoadException e = assertThrows(Metamodels.LoadException.class,
                () -> new Metamodels().loadModel(missing));
        assertTrue(e.getMessage().contains("missing.xmi"), e.getMessage());
    }

    private static Object get(EObject object, String featureName) {
        EStructuralFeature feature = object.eClass().getEStructuralFeature(featureName);
        assertNotNull(feature, object.eClass().getName() + "." + featureName);
        return object.eGet(feature);
    }
}
