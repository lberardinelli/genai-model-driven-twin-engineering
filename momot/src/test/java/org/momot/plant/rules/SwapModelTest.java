// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;

/**
 * T017: {@code swapModel} of {@code plant.henshin} (FR-017, contracts/henshin-rules.md "Guarantees"
 * row {@code SwapModelTest}, spec.md US5 scenario 5), on the model with catalogue lifted from the public
 * {@code ppu-high-demand.aml}, bound.
 */
class SwapModelTest {

    private static final String RULE = "swapModel";

    private static CaexModels models;
    private static Lifter lifter;
    private static Resource ppu;
    private static PlantRules rules;
    private final List<Resource> created = new ArrayList<>();

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        lifter = new Lifter(models);
        ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        rules = new PlantRules(models);
    }

    @AfterAll
    static void close() {
        if (rules != null) {
            rules.close();
        }
        if (models != null && ppu != null) {
            models.discard(ppu);
        }
    }

    @AfterEach
    void discardCreated() {
        created.forEach(models::discard);
        created.clear();
    }

    /**
     * US5 scenario 5: swapModel(Crane, Crane_Standard, Crane_Fast) moves the Crane's edge; no step
     * changes (Work and step links), no other resource changes class, the catalogue is unchanged.
     */
    @Test
    void swapsTheCraneToCraneFastAndTouchesNoStep() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject standard = catalogueClass(d, "Crane_Standard");
        EObject fast = catalogueClass(d, "Crane_Fast");
        Map<String, String> work = work(d);
        List<String> links = describeLinks(d);
        Map<String, String> classes = classes(d);
        List<String> catalogue = describeCatalogue(d);
        assertSame(standard, CatalogueModels.get(crane, "baseSystemUnit"));

        assertTrue(swap(d, crane, standard, fast), RULE + " did not apply");

        assertSame(fast, CatalogueModels.get(crane, "baseSystemUnit"), "the edge did not move");
        Map<String, String> expected = new LinkedHashMap<>(classes);
        expected.put("Crane", "Crane_Fast");
        assertEquals(expected, classes(d));
        assertEquals(work, work(d));
        assertEquals(links, describeLinks(d));
        assertEquals(catalogue, describeCatalogue(d));
        assertEquals(List.of(), CatalogueModels.validate(d));

        // Unbound, the model names the new class by its path.
        CatalogueModels.unbind(d);
        assertEquals("MachineCatalogue/Crane_Fast", CatalogueModels.get(crane, "refBaseSystemUnitPath"));
    }

    /** Swapped back, the Crane is on Crane_Standard again and the model is the lifted PPU again. */
    @Test
    void swapsBack() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject standard = catalogueClass(d, "Crane_Standard");
        EObject fast = catalogueClass(d, "Crane_Fast");
        Map<String, String> classes = classes(d);
        List<String> links = describeLinks(d);

        assertTrue(swap(d, crane, standard, fast));
        // The Crane is no longer on Crane_Standard: the same swap does not match again.
        assertFalse(swap(d, crane, standard, fast));
        assertTrue(swap(d, crane, fast, standard));

        assertSame(standard, CatalogueModels.get(crane, "baseSystemUnit"));
        assertEquals(classes, classes(d));
        assertEquals(links, describeLinks(d));
    }

    /** US5 scenario 5: no match to Conveyor_Fast, nor to any class of another kind, for any resource. */
    @Test
    void doesNotMatchAClassOfAnotherKind() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        Map<String, String> classes = classes(d);

        assertFalse(swap(d, crane, catalogueClass(d, "Crane_Standard"), catalogueClass(d, "Conveyor_Fast")),
                RULE + " moved the Crane to Conveyor_Fast");
        for (EObject r : CatalogueModels.resources(d)) {
            String kind = CatalogueModels.kindOf(r);
            for (EObject c2 : CatalogueModels.list(CatalogueModels.catalogue(d), "systemUnitClass")) {
                if (!kind.equals(kindValue(c2))) {
                    assertFalse(rules.apply(RULE, new EGraphImpl(d), Map.of("r", r, "c2", c2)),
                            RULE + " moved " + CatalogueModels.name(r) + " to " + CatalogueModels.name(c2));
                }
            }
        }
        assertEquals(classes, classes(d));
    }

    /** No match with c = c2 (injective matching), nor from a class the resource is not on. */
    @Test
    void doesNotMatchTheSameClassOrAWrongSource() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject standard = catalogueClass(d, "Crane_Standard");
        EObject fast = catalogueClass(d, "Crane_Fast");
        Map<String, String> classes = classes(d);

        assertFalse(swap(d, crane, standard, standard), RULE + " applied with c = c2");
        assertFalse(swap(d, crane, fast, standard), RULE + " applied from a class the Crane is not on");
        assertEquals(classes, classes(d));
    }

    /** With only the resource bound, the one class of its kind it is not on is the target. */
    @Test
    void findsTheOtherClassOfTheSameKind() {
        Resource d = boundLiftedPpu();
        for (String name : List.of("Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp")) {
            EObject r = resource(d, name);
            assertTrue(rules.apply(RULE, new EGraphImpl(d), Map.of("r", r)), RULE + " did not apply to " + name);
            assertEquals(name.replace(' ', '_') + "_Fast", CatalogueModels.name((EObject) CatalogueModels.get(r, "baseSystemUnit")));
        }
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static boolean swap(Resource d, EObject r, EObject c, EObject c2) {
        return rules.apply(RULE, new EGraphImpl(d), Map.of("r", r, "c", c, "c2", c2));
    }

    /** Resource name → name of the class it is bound to, in document order. */
    private static Map<String, String> classes(Resource d) {
        Map<String, String> found = new LinkedHashMap<>();
        for (EObject r : CatalogueModels.resources(d)) {
            found.put(CatalogueModels.name(r), CatalogueModels.name((EObject) CatalogueModels.get(r, "baseSystemUnit")));
        }
        return found;
    }

    /** Step name → {@code Work} value and unit, in document order. */
    private static Map<String, String> work(Resource d) {
        Map<String, String> found = new LinkedHashMap<>();
        for (EObject s : CatalogueModels.steps(d)) {
            EObject w = CatalogueModels.attribute(s, CatalogueModels.WORK);
            found.put(CatalogueModels.name(s), CatalogueModels.get(w, "value") + " " + CatalogueModels.get(w, "unit"));
        }
        return found;
    }

    /** Every class of the catalogue with every attribute, in document order. */
    private static List<String> describeCatalogue(Resource d) {
        List<String> found = new ArrayList<>();
        for (EObject c : CatalogueModels.list(CatalogueModels.catalogue(d), "systemUnitClass")) {
            StringBuilder line = new StringBuilder(CatalogueModels.name(c));
            for (EObject a : CatalogueModels.list(c, "attribute")) {
                line.append('|').append(CatalogueModels.name(a)).append('=').append(CatalogueModels.get(a, "value"));
            }
            found.add(line.toString());
        }
        return found;
    }

    private static String kindValue(EObject c) {
        return String.valueOf(CatalogueModels.get(CatalogueModels.attribute(c, "Kind"), "value")).strip();
    }

    private static List<String> describeLinks(Resource d) {
        List<String> found = new ArrayList<>();
        CaexModels.caexFile(d).eAllContents().forEachRemaining(e -> {
            if (e.eClass().getName().equals("InternalLink")) {
                found.add(CatalogueModels.name(e) + "|" + CatalogueModels.get(e, "refPartnerSideA") + "|"
                        + CatalogueModels.get(e, "refPartnerSideB"));
            }
        });
        return found;
    }

    private Resource boundLiftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    private static EObject resource(Resource d, String name) {
        for (EObject r : CatalogueModels.resources(d)) {
            if (name.equals(CatalogueModels.name(r))) {
                return r;
            }
        }
        throw new AssertionError("no resource " + name);
    }

    private static EObject catalogueClass(Resource d, String name) {
        for (EObject c : CatalogueModels.list(CatalogueModels.catalogue(d), "systemUnitClass")) {
            if (name.equals(CatalogueModels.name(c))) {
                return c;
            }
        }
        throw new AssertionError("no class " + name);
    }
}
