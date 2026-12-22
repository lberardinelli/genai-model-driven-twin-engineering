// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * T007: classification, validation and binding of models with catalogue (data-model.md §1.5, research.md R-5,
 * R-6). Every case is built in memory from the public {@code ppu-high-demand.aml} and the default
 * catalogue of T005.
 */
class CatalogueModelsTest {

    private static CaexModels models;
    private static Resource ppu;
    private static Resource catalogue;
    private final List<Resource> copies = new ArrayList<>();

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        URL url = CatalogueModelsTest.class.getResource("/catalogue/default-catalogue.aml");
        assertNotNull(url, "default-catalogue.aml is not on the main classpath");
        catalogue = models.read(Path.of(url.toURI()));
    }

    @AfterAll
    static void discardAll() {
        if (models != null) {
            for (Resource r : new Resource[] {ppu, catalogue}) {
                if (r != null) {
                    models.discard(r);
                }
            }
        }
    }

    @AfterEach
    void discardCopies() {
        copies.forEach(models::discard);
        copies.clear();
    }

    // --- classify -------------------------------------------------------------------------------

    @Test
    void publicModelIsPublic() {
        CatalogueModels.Classification c = CatalogueModels.classify(ppu);
        assertEquals(CatalogueModels.ModelKind.PUBLIC, c.kind());
        assertNull(c.offendingElement());
        assertTrue(CatalogueModels.validate(ppu).size() > 0, "a public model is not a valid model with catalogue");
    }

    @Test
    void modelWithCatalogueIsClassifiedAndValid() {
        Resource d = catalogueModel();
        CatalogueModels.Classification c = CatalogueModels.classify(d);
        assertEquals(CatalogueModels.ModelKind.CATALOGUE, c.kind(), c.message());
        assertNull(c.offendingElement());
        assertEquals(List.of(), CatalogueModels.validate(d));
    }

    @Test
    void oneStepWithWorkInAPublicModelIsMixedNamingThatStep() {
        Resource m = copy(ppu);
        rename(attribute(element(m, "MT_S3"), "ServiceTime"), "Work");
        CatalogueModels.Classification c = CatalogueModels.classify(m);
        assertEquals(CatalogueModels.ModelKind.MIXED, c.kind());
        assertEquals("MT_S3", c.offendingElement());
        assertTrue(c.message().contains("'MT_S3'"), c.message());
    }

    @Test
    void oneStepWithServiceTimeInAModelWithCatalogueIsMixedNamingThatStep() {
        Resource m = catalogueModel();
        rename(attribute(element(m, "PWT_S2"), "Work"), "ServiceTime");
        CatalogueModels.Classification c = CatalogueModels.classify(m);
        assertEquals(CatalogueModels.ModelKind.MIXED, c.kind());
        assertEquals("PWT_S2", c.offendingElement());
        assertTrue(c.message().contains("'PWT_S2'"), c.message());
    }

    @Test
    void workWithoutCatalogueIsMixedNamingTheFirstStep() {
        Resource m = catalogueModel();
        EObject file = CaexModels.caexFile(m);
        CatalogueModels.list(file, "systemUnitClassLib").clear();
        CatalogueModels.Classification c = CatalogueModels.classify(m);
        assertEquals(CatalogueModels.ModelKind.MIXED, c.kind());
        assertEquals("MT_S1", c.offendingElement());
        assertTrue(c.message().contains("MachineCatalogue"), c.message());
    }

    // --- validate -------------------------------------------------------------------------------

    @Test
    void badPathNamesTheResource() {
        Resource m = catalogueModel();
        CatalogueModels.set(element(m, "Crane"), "refBaseSystemUnitPath", "MachineCatalogue/Crane_Turbo");
        assertEquals(List.of("resource 'Crane': class 'MachineCatalogue/Crane_Turbo' not found in MachineCatalogue"),
                CatalogueModels.validate(m));
    }

    @Test
    void missingPathNamesTheResource() {
        Resource m = catalogueModel();
        CatalogueModels.set(element(m, "Stamp"), "refBaseSystemUnitPath", null);
        assertEquals(List.of("resource 'Stamp': no RefBaseSystemUnitPath"), CatalogueModels.validate(m));
    }

    @Test
    void zeroSpeedNamesTheClass() {
        Resource m = catalogueModel();
        CatalogueModels.set(attribute(catalogueClass(m, "Crane_Fast"), "Speed"), "value", "0");
        assertEquals(List.of("class 'Crane_Fast': attribute 'Speed' must be > 0"), CatalogueModels.validate(m));
    }

    @Test
    void negativeCostAndMissingKindNameTheClass() {
        Resource m = catalogueModel();
        CatalogueModels.set(attribute(catalogueClass(m, "Stamp_Fast"), "Cost"), "value", "-1");
        CatalogueModels.list(catalogueClass(m, "Stack_Fast"), "attribute").remove(attribute(catalogueClass(m, "Stack_Fast"), "Kind"));
        List<String> errors = CatalogueModels.validate(m);
        assertTrue(errors.contains("class 'Stamp_Fast': attribute 'Cost' must be >= 0"), errors.toString());
        assertTrue(errors.contains("class 'Stack_Fast': attribute 'Kind' is missing or empty"), errors.toString());
        assertEquals(2, errors.size(), errors.toString());
    }

    @Test
    void markerOnAnInputResourceNamesTheResource() {
        Resource m = catalogueModel();
        EObject stamp = element(m, "Stamp");
        addAttribute(stamp, CatalogueModels.MARKER, "IE_Stamp");
        assertTrue(CatalogueModels.isTwin(stamp));
        assertFalse(CatalogueModels.isTwin(element(m, "Crane")));
        assertEquals(List.of("resource 'Stamp': attribute 'AddedBySearch' on an input resource"), CatalogueModels.validate(m));
    }

    @Test
    void stepErrorsNameTheStep() {
        Resource m = catalogueModel();
        CatalogueModels.set(attribute(element(m, "MT_S2"), "Work"), "value", "0");
        CatalogueModels.list(element(m, "PBT_S4"), "attribute").clear();
        addAttribute(element(m, "PWT_S1"), "ServiceTime", "4");
        List<String> errors = CatalogueModels.validate(m);
        assertEquals(List.of(
                "step 'MT_S2': attribute 'Work' must be > 0",
                "step 'PWT_S1': attribute 'ServiceTime' not allowed in a model with catalogue",
                "step 'PBT_S4': attribute 'Work' is missing"), errors);
    }

    @Test
    void twoCataloguesAreAnError() {
        Resource m = catalogueModel();
        EObject file = CaexModels.caexFile(m);
        CatalogueModels.list(file, "systemUnitClassLib").add(EcoreUtil.copy(CatalogueModels.catalogue(m)));
        assertTrue(CatalogueModels.validate(m).contains("model: 2 libraries 'MachineCatalogue', expected exactly one"),
                CatalogueModels.validate(m).toString());
    }

    // --- helpers, bind and unbind ----------------------------------------------------------------

    @Test
    void resourcesAndStepsInDocumentOrder() {
        List<String> resources = CatalogueModels.resources(ppu).stream().map(CatalogueModels::name).toList();
        assertEquals(List.of("Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"), resources);
        List<String> steps = CatalogueModels.steps(ppu).stream().map(CatalogueModels::name).toList();
        assertEquals(14, steps.size());
        assertEquals("MT_S1", steps.get(0));
        assertEquals("PBT_S4", steps.get(13));
    }

    @Test
    void bindUnbindRoundTrip() {
        Resource m = catalogueModel();
        CatalogueModels.bind(m);
        for (EObject r : CatalogueModels.resources(m)) {
            EObject c = (EObject) CatalogueModels.get(r, "baseSystemUnit");
            assertNotNull(c, CatalogueModels.name(r) + " not bound");
            assertEquals(CatalogueModels.get(r, "refBaseSystemUnitPath"), "MachineCatalogue/" + CatalogueModels.name(c));
        }
        EObject crane = element(m, "Crane");
        EObject mtRamp = element(m, "MT Ramp");
        assertEquals("Crane", CatalogueModels.kindOf(crane));
        assertEquals("MT Ramp", CatalogueModels.kindOf(mtRamp));
        assertEquals(List.of(), CatalogueModels.validate(m), "a bound model with catalogue is valid");

        // What swapModel does: move the edge, leaving the stale path.
        CatalogueModels.set(crane, "baseSystemUnit", catalogueClass(m, "Crane_Fast"));
        assertEquals("Crane", CatalogueModels.kindOf(crane));

        CatalogueModels.unbind(m);
        for (EObject r : CatalogueModels.resources(m)) {
            assertFalse(r.eIsSet(r.eClass().getEStructuralFeature("baseSystemUnit")), CatalogueModels.name(r) + " still bound");
        }
        assertEquals("MachineCatalogue/Crane_Fast", CatalogueModels.get(crane, "refBaseSystemUnitPath"));
        assertEquals("MachineCatalogue/Stack_Standard", CatalogueModels.get(element(m, "Stack"), "refBaseSystemUnitPath"));
        assertEquals("Crane", CatalogueModels.kindOf(crane), "kind from the path once unbound");
        assertEquals(List.of(), CatalogueModels.validate(m));

        CatalogueModels.bind(m);
        assertSame(catalogueClass(m, "Crane_Fast"), CatalogueModels.get(crane, "baseSystemUnit"));
    }

    @Test
    void bindNamesAResourceWithABadPath() {
        Resource m = catalogueModel();
        CatalogueModels.set(element(m, "Conveyor"), "refBaseSystemUnitPath", "MachineCatalogue/Belt");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> CatalogueModels.bind(m));
        assertEquals("resource 'Conveyor': class 'MachineCatalogue/Belt' not found in MachineCatalogue", e.getMessage());
        for (EObject r : CatalogueModels.resources(m)) {
            assertNull(CatalogueModels.get(r, "baseSystemUnit"), CatalogueModels.name(r) + " bound by a failed bind");
        }
    }

    // --- building the cases ---------------------------------------------------------------------

    /** The PPU as a model with catalogue, built by hand: Work for ServiceTime, the default catalogue, _Standard classes. */
    private Resource catalogueModel() {
        Resource m = copy(ppu);
        for (EObject step : CatalogueModels.steps(m)) {
            rename(attribute(step, "ServiceTime"), "Work");
        }
        EObject lib = EcoreUtil.copy(CatalogueModels.list(CaexModels.caexFile(catalogue), "systemUnitClassLib").get(0));
        CatalogueModels.list(CaexModels.caexFile(m), "systemUnitClassLib").add(lib);
        for (EObject r : CatalogueModels.resources(m)) {
            CatalogueModels.set(r, "refBaseSystemUnitPath", "MachineCatalogue/" + CatalogueModels.name(r).replace(' ', '_') + "_Standard");
        }
        return m;
    }

    private Resource copy(Resource source) {
        Resource c = models.copy(source);
        copies.add(c);
        return c;
    }

    private static EObject element(Resource m, String name) {
        for (var it = CaexModels.caexFile(m).eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalElement") && name.equals(CatalogueModels.name(e))) {
                return e;
            }
        }
        throw new AssertionError("no InternalElement " + name);
    }

    private static EObject catalogueClass(Resource m, String name) {
        for (EObject c : CatalogueModels.list(CatalogueModels.catalogue(m), "systemUnitClass")) {
            if (name.equals(CatalogueModels.name(c))) {
                return c;
            }
        }
        throw new AssertionError("no class " + name);
    }

    private static EObject attribute(EObject owner, String name) {
        EObject a = CatalogueModels.attribute(owner, name);
        assertNotNull(a, CatalogueModels.name(owner) + " has no attribute " + name);
        return a;
    }

    private static void rename(EObject e, String name) {
        CatalogueModels.set(e, "name", name);
    }

    private static void addAttribute(EObject owner, String name, String value) {
        EObject a = EcoreUtil.create((EClass) models.caexPackage().getEClassifier("Attribute"));
        CatalogueModels.set(a, "name", name);
        CatalogueModels.set(a, "attributeDataType", "xs:string");
        CatalogueModels.set(a, "value", value);
        CatalogueModels.list(owner, "attribute").add(a);
    }
}
