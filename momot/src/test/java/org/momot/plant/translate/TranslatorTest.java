// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.translate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.momot.plant.evaluate.JmtMva;
import org.momot.plant.evaluate.PmifTransformer;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;

/**
 * T009: the translator {@code translate.eol} run by {@link Translator} (spec.md US3 scenarios 1, 2,
 * 4; FR-010…FR-013; research.md R-7; data-model.md §2) on in-memory variants of the model with catalogue lifted
 * from the public {@code ppu-high-demand.aml}, and the first half of US4 scenario 2 (the translated
 * lifted PPU has the public model's utilizations).
 */
class TranslatorTest {

    /** Steps of the PPU that run on the Crane. */
    private static final List<String> CRANE_STEPS = List.of("MT_S2", "MT_S4", "PWT_S2", "PBT_S2");

    private static CaexModels models;
    private static Lifter lifter;
    private static Translator translator;
    private static Resource ppu;
    private final List<Resource> created = new ArrayList<>();

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        lifter = new Lifter(models);
        translator = new Translator(models);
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

    /** US3 scenario 2: every resource has speed 1, so ServiceTime = Work; A-5: the rest is kept. */
    @Test
    void speedOneGivesServiceTimeEqualToWork() throws Exception {
        Resource d = lifted();
        Resource snapshot = copy(d);
        Resource t = translate(d);

        assertNotSame(d, t, "the translation is a new model");
        List<EObject> steps = CatalogueModels.steps(t);
        assertEquals(14, steps.size());
        for (EObject step : steps) {
            EObject st = CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME);
            assertNotNull(st, CatalogueModels.name(step) + " has no ServiceTime");
            assertEquals("s", CatalogueModels.get(st, "unit"), CatalogueModels.name(step) + " unit");
            assertEquals("xs:double", CatalogueModels.get(st, "attributeDataType"), CatalogueModels.name(step) + " data type");
            assertEquals(work(step), number(st), 0.0, CatalogueModels.name(step));
            assertEquals(1, count(step, CatalogueModels.SERVICE_TIME), CatalogueModels.name(step) + " has one ServiceTime");
        }
        // A-5: Work, catalogue and class paths are kept.
        assertEquals(CatalogueModels.steps(snapshot).size(), steps.size());
        for (EObject step : CatalogueModels.steps(snapshot)) {
            EObject translated = element(t, CatalogueModels.name(step));
            assertEquals(CatalogueModels.get(CatalogueModels.attribute(step, CatalogueModels.WORK), "value"),
                    CatalogueModels.get(CatalogueModels.attribute(translated, CatalogueModels.WORK), "value"), CatalogueModels.name(step) + " Work");
        }
        assertNotNull(CatalogueModels.catalogue(t));
        assertTrue(EcoreUtil.equals(CatalogueModels.catalogue(snapshot), CatalogueModels.catalogue(t)), "catalogue kept");
        for (EObject r : CatalogueModels.resources(snapshot)) {
            assertEquals(CatalogueModels.get(r, "refBaseSystemUnitPath"),
                    CatalogueModels.get(element(t, CatalogueModels.name(r)), "refBaseSystemUnitPath"), CatalogueModels.name(r) + " path");
        }
        assertUnchanged(snapshot, d);
    }

    /** The Crane on Crane_Fast (speed 1.5 in the default catalogue): its steps run 1.5 times faster. */
    @Test
    void craneOnFastClassDividesItsStepsBySpeed() throws Exception {
        Resource d = lifted();
        CatalogueModels.set(element(d, "Crane"), "refBaseSystemUnitPath", "MachineCatalogue/Crane_Fast");
        Resource t = translate(d);
        for (EObject step : CatalogueModels.steps(t)) {
            double expected = CRANE_STEPS.contains(CatalogueModels.name(step)) ? work(step) / 1.5 : work(step);
            assertEquals(expected, serviceTime(step), 1e-12, CatalogueModels.name(step));
        }
        assertEquals(4.0, serviceTime(element(t, "MT_S2")), 1e-12, "6 / 1.5");
    }

    /** US3 scenario 1: Crane on Crane_Fast with speed 2 and MT_S2.Work = 6 → ServiceTime = 3. */
    @Test
    void scenarioOneSpeedTwo() throws Exception {
        Resource d = lifted();
        CatalogueModels.set(element(d, "Crane"), "refBaseSystemUnitPath", "MachineCatalogue/Crane_Fast");
        CatalogueModels.set(CatalogueModels.attribute(catalogueClass(d, "Crane_Fast"), "Speed"), "value", "2");
        CatalogueModels.set(CatalogueModels.attribute(element(d, "MT_S2"), CatalogueModels.WORK), "value", "6");
        Resource t = translate(d);
        assertEquals(3.0, serviceTime(element(t, "MT_S2")), 0.0);
    }

    /** R-5: a bound model is translated on an unbound copy; the edge wins over a stale path. */
    @Test
    void boundModelIsTranslatedOnAnUnboundCopy() throws Exception {
        Resource d = lifted();
        CatalogueModels.bind(d);
        EObject crane = element(d, "Crane");
        EObject fast = catalogueClass(d, "Crane_Fast");
        CatalogueModels.set(crane, "baseSystemUnit", fast);
        Resource t = translate(d);

        assertSame(fast, CatalogueModels.get(crane, "baseSystemUnit"), "the input keeps its edge");
        assertEquals("MachineCatalogue/Crane_Standard", CatalogueModels.get(crane, "refBaseSystemUnitPath"),
                "the input keeps its path");
        for (EObject r : CatalogueModels.resources(t)) {
            assertNull(CatalogueModels.get(r, "baseSystemUnit"), CatalogueModels.name(r) + " still bound");
        }
        assertEquals("MachineCatalogue/Crane_Fast", CatalogueModels.get(element(t, "Crane"), "refBaseSystemUnitPath"));
        assertEquals(4.0, serviceTime(element(t, "MT_S2")), 1e-12);
    }

    /** R-7: an existing ServiceTime is overwritten, not duplicated. */
    @Test
    void existingServiceTimeIsOverwritten() throws Exception {
        Resource d = lifted();
        Resource once = translate(d);
        CatalogueModels.set(element(once, "Crane"), "refBaseSystemUnitPath", "MachineCatalogue/Crane_Fast");
        EObject st = CatalogueModels.attribute(element(once, "MT_S1"), CatalogueModels.SERVICE_TIME);
        CatalogueModels.set(st, "unit", "min");
        CatalogueModels.set(st, "attributeDataType", "xs:string");
        Resource twice = translate(once);
        for (EObject step : CatalogueModels.steps(twice)) {
            assertEquals(1, count(step, CatalogueModels.SERVICE_TIME), CatalogueModels.name(step));
        }
        assertEquals(4.0, serviceTime(element(twice, "MT_S2")), 1e-12);
        EObject again = CatalogueModels.attribute(element(twice, "MT_S1"), CatalogueModels.SERVICE_TIME);
        assertEquals("s", CatalogueModels.get(again, "unit"));
        assertEquals("xs:double", CatalogueModels.get(again, "attributeDataType"));
    }

    /** The script is parsed once; each run gets a fresh context and gives the same result. */
    @Test
    void translatingTwiceGivesEqualModels() throws Exception {
        Resource d = lifted();
        Resource first = translate(d);
        Resource second = translate(d);
        assertTrue(EcoreUtil.equals(first.getContents(), second.getContents()));
    }

    // --- US3 scenario 4 (FR-013): errors name the element, leave the input unchanged -------------

    @Test
    void stepWithoutWork() {
        assertError("step 'MT_S3': attribute 'Work' is missing",
                d -> EcoreUtil.delete(CatalogueModels.attribute(element(d, "MT_S3"), CatalogueModels.WORK)));
    }

    @Test
    void resourceWithoutClassReference() {
        assertError("resource 'Stamp': no RefBaseSystemUnitPath",
                d -> CatalogueModels.set(element(d, "Stamp"), "refBaseSystemUnitPath", null));
    }

    @Test
    void referenceToAMissingClass() {
        assertError("resource 'Stamp': class 'MachineCatalogue/Stamp_Turbo' not found in MachineCatalogue",
                d -> CatalogueModels.set(element(d, "Stamp"), "refBaseSystemUnitPath", "MachineCatalogue/Stamp_Turbo"));
    }

    @Test
    void classWithSpeedZero() {
        assertError("class 'Crane_Standard': attribute 'Speed' must be > 0",
                d -> CatalogueModels.set(CatalogueModels.attribute(catalogueClass(d, "Crane_Standard"), "Speed"), "value", "0"));
    }

    @Test
    void classWithoutSpeed() {
        assertError("class 'Conveyor_Standard': attribute 'Speed' must be > 0",
                d -> EcoreUtil.delete(CatalogueModels.attribute(catalogueClass(d, "Conveyor_Standard"), "Speed")));
    }

    /** Work and Speed are valid, but Work / Speed underflows to 0: rejected, not written as 0. */
    @Test
    void serviceTimeOutOfRange() {
        assertError("step 'MT_S2': ServiceTime = Work / Speed is out of range", d -> {
            CatalogueModels.set(CatalogueModels.attribute(catalogueClass(d, "Crane_Standard"), "Speed"), "value", "1e300");
            CatalogueModels.set(CatalogueModels.attribute(element(d, "MT_S2"), CatalogueModels.WORK), "value", "1e-300");
        });
    }

    /** US4 scenario 2, first half: the translated lifted PPU has the public model's utilizations. */
    @Test
    void translatedLiftedPpuHasThePublicUtilizations(@TempDir Path work) throws Exception {
        PmifTransformer pmif = new PmifTransformer(models);
        JmtMva jmt = new JmtMva(work);
        JmtMva.Result expected = jmt.solve(pmif.transform(ppu));
        JmtMva.Result actual = jmt.solve(pmif.transform(translate(lifted())));
        assertEquals(List.copyOf(expected.stations().keySet()), List.copyOf(actual.stations().keySet()));
        for (String station : expected.stations().keySet()) {
            assertEquals(expected.utilization(station), actual.utilization(station), 1e-9, station);
        }
    }

    // --- helpers ---------------------------------------------------------------------------------

    private void assertError(String message, Consumer<Resource> change) {
        Resource d = lifted();
        change.accept(d);
        Resource snapshot = copy(d);
        int before = models.metamodels().resourceSet().getResources().size();
        Translator.TranslateException e = assertThrows(Translator.TranslateException.class, () -> translator.translate(d));
        assertEquals(message, e.getMessage());
        assertEquals(before, models.metamodels().resourceSet().getResources().size(), "no copy left behind");
        assertUnchanged(snapshot, d);
    }

    private static void assertUnchanged(Resource snapshot, Resource model) {
        assertTrue(EcoreUtil.equals(snapshot.getContents(), model.getContents()), "the input was changed");
        for (EObject step : CatalogueModels.steps(model)) {
            assertNull(CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME), CatalogueModels.name(step) + " got a ServiceTime");
        }
    }

    private Resource lifted() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        return d;
    }

    private Resource copy(Resource source) {
        Resource c = models.copy(source);
        created.add(c);
        return c;
    }

    private Resource translate(Resource d) throws Translator.TranslateException {
        Resource t = translator.translate(d);
        created.add(t);
        return t;
    }

    private static double work(EObject step) {
        return number(CatalogueModels.attribute(step, CatalogueModels.WORK));
    }

    private static double serviceTime(EObject step) {
        EObject st = CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME);
        assertNotNull(st, CatalogueModels.name(step) + " has no ServiceTime");
        return number(st);
    }

    private static double number(EObject attribute) {
        return Double.parseDouble(((String) CatalogueModels.get(attribute, "value")).strip());
    }

    private static int count(EObject owner, String name) {
        return (int) CatalogueModels.list(owner, "attribute").stream().filter(a -> name.equals(CatalogueModels.name(a))).count();
    }

    private static EObject catalogueClass(Resource d, String name) {
        for (EObject c : CatalogueModels.list(CatalogueModels.catalogue(d), "systemUnitClass")) {
            if (name.equals(CatalogueModels.name(c))) {
                return c;
            }
        }
        throw new AssertionError("no class " + name);
    }

    private static EObject element(Resource m, String name) {
        Map<String, EObject> byName = new LinkedHashMap<>();
        for (var it = CaexModels.caexFile(m).eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalElement")) {
                byName.putIfAbsent(CatalogueModels.name(e), e);
            }
        }
        EObject e = byName.get(name);
        if (e == null) {
            throw new AssertionError("no InternalElement " + name);
        }
        return e;
    }
}
