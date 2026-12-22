// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * T008: lifting a model of the public chain to a model with catalogue (FR-007, FR-008, A-4, data-model.md §1.5
 * "Lifting"; spec.md US4 scenarios 1 and 3). Every case is built in memory from the public
 * {@code ppu-high-demand.aml}.
 */
class LifterTest {

    private static CaexModels models;
    private static Lifter lifter;
    private static Resource ppu;
    private final List<Resource> created = new ArrayList<>();

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        lifter = new Lifter(models);
        ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
    }

    @AfterAll
    static void discardAll() {
        if (models != null && ppu != null) {
            models.discard(ppu);
        }
    }

    @AfterEach
    void discardCreated() {
        created.forEach(models::discard);
        created.clear();
    }

    /** US4 scenario 1: Work = former ServiceTime, default catalogue, every resource on its _Standard class. */
    @Test
    void liftsThePublicPpu() {
        Map<String, String[]> serviceTimes = new LinkedHashMap<>();
        for (EObject step : CatalogueModels.steps(ppu)) {
            EObject st = CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME);
            serviceTimes.put(CatalogueModels.name(step),
                    new String[] {(String) CatalogueModels.get(st, "value"), (String) CatalogueModels.get(st, "unit")});
        }

        Lifter.Lifted lifted = lift(ppu);
        Resource d = lifted.model();
        assertEquals(Lifter.LIFTED, lifted.report());
        assertNotSame(ppu, d, "a public model is lifted on a copy");
        assertEquals(CatalogueModels.ModelKind.CATALOGUE, CatalogueModels.classify(d).kind(), CatalogueModels.classify(d).message());
        assertEquals(List.of(), CatalogueModels.validate(d), "the lifted model is a valid model with catalogue");

        List<EObject> steps = CatalogueModels.steps(d);
        assertEquals(14, steps.size());
        for (EObject step : steps) {
            EObject work = CatalogueModels.attribute(step, CatalogueModels.WORK);
            assertNotNull(work, CatalogueModels.name(step) + " has no Work");
            assertNull(CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME), CatalogueModels.name(step) + " kept ServiceTime");
            String[] former = serviceTimes.get(CatalogueModels.name(step));
            assertEquals(former[0], CatalogueModels.get(work, "value"), CatalogueModels.name(step) + " Work value");
            assertEquals(former[1], CatalogueModels.get(work, "unit"), CatalogueModels.name(step) + " Work unit");
        }

        EObject lib = CatalogueModels.catalogue(d);
        assertNotNull(lib, "no MachineCatalogue");
        assertEquals(14, CatalogueModels.list(lib, "systemUnitClass").size());

        Map<String, String> paths = new LinkedHashMap<>();
        for (EObject r : CatalogueModels.resources(d)) {
            paths.put(CatalogueModels.name(r), (String) CatalogueModels.get(r, "refBaseSystemUnitPath"));
            assertEquals(CatalogueModels.name(r), CatalogueModels.kindOf(r), "kind = resource name (A-4)");
        }
        assertEquals(Map.of(
                "Stack", "MachineCatalogue/Stack_Standard",
                "Crane", "MachineCatalogue/Crane_Standard",
                "Stamp", "MachineCatalogue/Stamp_Standard",
                "Conveyor", "MachineCatalogue/Conveyor_Standard",
                "MT Ramp", "MachineCatalogue/MT_Ramp_Standard",
                "PWT Ramp", "MachineCatalogue/PWT_Ramp_Standard",
                "PBT Ramp", "MachineCatalogue/PBT_Ramp_Standard"), paths);
    }

    @Test
    void liftingLeavesTheInputUnchanged() {
        lift(ppu);
        assertEquals(CatalogueModels.ModelKind.PUBLIC, CatalogueModels.classify(ppu).kind());
        assertNull(CatalogueModels.catalogue(ppu));
        for (EObject step : CatalogueModels.steps(ppu)) {
            assertNotNull(CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME));
            assertNull(CatalogueModels.attribute(step, CatalogueModels.WORK));
        }
    }

    /** US4 scenario 3 (FR-008): a model with catalogue is used as it is, catalogue included. */
    @Test
    void aModelWithCatalogueIsUsedAsItIs() {
        Resource d = lift(ppu).model();
        EObject lib = CatalogueModels.catalogue(d);
        Lifter.Lifted again = lifter.toCatalogueModel(d);
        assertEquals(Lifter.WITH_CATALOGUE, again.report());
        assertSame(d, again.model());
        assertSame(lib, CatalogueModels.catalogue(d));
    }

    @Test
    void anInvalidModelWithCatalogueIsRejectedNamingTheElement() {
        Resource d = lift(ppu).model();
        CatalogueModels.set(element(d, "Stamp"), "refBaseSystemUnitPath", "MachineCatalogue/Stamp_Turbo");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> lifter.toCatalogueModel(d));
        assertEquals("resource 'Stamp': class 'MachineCatalogue/Stamp_Turbo' not found in MachineCatalogue",
                e.getMessage());
    }

    /** A-4: a resource whose name is no kind of the default catalogue. */
    @Test
    void aResourceOfUnknownKindIsRejected() {
        Resource m = copy(ppu);
        CatalogueModels.set(element(m, "Stamp"), "name", "Robot");
        int before = models.metamodels().resourceSet().getResources().size();
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> lifter.toCatalogueModel(m));
        assertEquals("resource 'Robot': kind not in the default catalogue", e.getMessage());
        assertEquals(before, models.metamodels().resourceSet().getResources().size(), "no copy left behind");
    }

    @Test
    void aMixedModelIsRejectedNamingTheFirstOffendingElement() {
        Resource m = copy(ppu);
        CatalogueModels.set(CatalogueModels.attribute(element(m, "PWT_S2"), CatalogueModels.SERVICE_TIME), "name", CatalogueModels.WORK);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> lifter.toCatalogueModel(m));
        assertTrue(e.getMessage().contains("'PWT_S2'"), e.getMessage());
        assertTrue(e.getMessage().startsWith("mixed model"), e.getMessage());
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Lifter.Lifted lift(Resource source) {
        Lifter.Lifted lifted = lifter.toCatalogueModel(source);
        if (lifted.model() != source) {
            created.add(lifted.model());
        }
        return lifted;
    }

    private Resource copy(Resource source) {
        Resource c = models.copy(source);
        created.add(c);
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
}
