// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;

/**
 * T015: {@code removeTwin} of {@code plant.henshin} (FR-015, contracts/henshin-rules.md "Guarantees"
 * row {@code RemoveTwinTest}, spec.md US5 scenarios 2 and 3), on the model with catalogue lifted from the public
 * {@code ppu-high-demand.aml}, bound. Steps are moved to a twin in Java here; {@code reassignStep}
 * comes in T016.
 */
class RemoveTwinTest {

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
     * US5 scenario 2: the twin of the Crane runs MT_S4; after removeTwin the twin, its interfaces and
     * its links are gone, MT_S4 is on the Crane again, and the model is the lifted PPU again.
     */
    @Test
    void removeTwinOfTheCraneMovesItsStepBack() {
        Resource d = boundLiftedPpu();
        List<String> linksOfInput = describeLinks(d);
        List<String> resourcesOfInput = names(CatalogueModels.resources(d));
        EObject crane = resource(d, "Crane");
        EObject twin = addTwin(d, "addTwinOfInput", crane);
        Canonicalizer.canonicalize(d);
        moveStep(d, "MT_S4", twin);
        assertEquals(List.of(stepLinkName(d, "MT_S4")), stepsOn(d, twin));
        Set<String> twinIds = interfaceIds(twin);

        assertTrue(rules.apply("removeTwin", new EGraphImpl(d), Map.of("t", twin)), "removeTwin did not apply");

        // The twin, its interfaces and its links are gone.
        assertEquals(resourcesOfInput, names(CatalogueModels.resources(d)));
        assertTrue(twin.eContainer() == null, "the twin is still in the model");
        for (EObject e : allContents(d)) {
            assertFalse(twinIds.contains(CatalogueModels.get(e, "iD")), "an interface of the twin is left: " + CatalogueModels.get(e, "iD"));
        }
        for (EObject l : links(d)) {
            assertFalse(twinIds.contains(sideA(l)) || twinIds.contains(sideB(l)), "a link of the twin is left: " + CatalogueModels.name(l));
        }
        // MT_S4 is on the Crane again; every other link is as in the input.
        assertEquals(CatalogueModels.get(iface(crane, "Exec"), "iD"), sideB(stepLink(d, "MT_S4")));
        assertEquals(linksOfInput, describeLinks(d));
        assertEquals(List.of(), CatalogueModels.validate(d));
    }

    /** US5 scenario 2 with two steps of two products: both go back to the Crane. */
    @Test
    void everyStepOfTheTwinGoesBack() {
        Resource d = boundLiftedPpu();
        List<String> linksOfInput = describeLinks(d);
        EObject crane = resource(d, "Crane");
        EObject twin = addTwin(d, "addTwinOfInput", crane);
        moveStep(d, "MT_S4", twin);
        moveStep(d, "PWT_S2", twin);
        assertEquals(2, stepsOn(d, twin).size());

        assertTrue(rules.apply("removeTwin", new EGraphImpl(d), Map.of("t", twin)));

        Object craneExec = CatalogueModels.get(iface(crane, "Exec"), "iD");
        assertEquals(craneExec, sideB(stepLink(d, "MT_S4")));
        assertEquals(craneExec, sideB(stepLink(d, "PWT_S2")));
        assertEquals(linksOfInput, describeLinks(d));
        assertEquals(List.of(), CatalogueModels.validate(d));
    }

    /** A twin of a twin goes back to the input resource; the other twin keeps its links. */
    @Test
    void removeTwinOfATwin() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject first = addTwin(d, "addTwinOfInput", crane);
        EObject second = addTwin(d, "addTwinOfTwin", first);
        Canonicalizer.canonicalize(d);
        assertEquals("Crane 3", CatalogueModels.name(second));
        moveStep(d, "MT_S4", second);
        List<String> linksOfFirst = linksTouching(d, first);

        assertTrue(rules.apply("removeTwin", new EGraphImpl(d), Map.of("t", second)));

        assertFalse(CatalogueModels.resources(d).contains(second));
        assertTrue(CatalogueModels.resources(d).contains(first));
        assertEquals(CatalogueModels.get(iface(crane, "Exec"), "iD"), sideB(stepLink(d, "MT_S4")));
        assertEquals(linksOfFirst, linksTouching(d, first));
        assertEquals(4, linksOfFirst.size());
    }

    /** US5 scenario 3: removeTwin never applies to a resource of the input model. */
    @Test
    void doesNotMatchAnInputResource() {
        Resource d = boundLiftedPpu();
        List<String> linksOfInput = describeLinks(d);
        int resources = CatalogueModels.resources(d).size();

        // No twin at all: no match anywhere.
        assertFalse(rules.apply("removeTwin", new EGraphImpl(d), Map.of()));
        // With a twin: still no match on the Crane itself.
        EObject crane = resource(d, "Crane");
        addTwin(d, "addTwinOfInput", crane);
        List<String> linksWithTwin = describeLinks(d);
        for (EObject r : CatalogueModels.resources(d)) {
            if (!CatalogueModels.isTwin(r)) {
                assertFalse(rules.apply("removeTwin", new EGraphImpl(d), Map.of("t", r)),
                        "removeTwin applied to the input resource " + CatalogueModels.name(r));
            }
        }
        assertEquals(resources + 1, CatalogueModels.resources(d).size());
        assertEquals(linksWithTwin, describeLinks(d));
        assertEquals(linksOfInput.size() + 4, linksWithTwin.size());
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** Applies {@code rule} to {@code r} and returns the one resource it created. */
    private static EObject addTwin(Resource d, String rule, EObject r) {
        Set<EObject> before = new HashSet<>(CatalogueModels.resources(d));
        assertTrue(rules.apply(rule, new EGraphImpl(d), Map.of("r", r)), rule + " did not apply to " + CatalogueModels.name(r));
        List<EObject> added = new ArrayList<>(CatalogueModels.resources(d));
        added.removeAll(before);
        assertEquals(1, added.size(), "resources created: " + names(added));
        return added.get(0);
    }

    /** Sets side B of the step's resource link to {@code r}'s Exec (what reassignStep will do). */
    private static void moveStep(Resource d, String step, EObject r) {
        CatalogueModels.set(stepLink(d, step), "refPartnerSideB", CatalogueModels.get(iface(r, "Exec"), "iD"));
    }

    /** The link whose side A is the {@code Resource} interface of {@code step}. */
    private static EObject stepLink(Resource d, String step) {
        EObject s = null;
        for (EObject e : CatalogueModels.steps(d)) {
            if (step.equals(CatalogueModels.name(e))) {
                s = e;
            }
        }
        assertTrue(s != null, "no step " + step);
        Object res = CatalogueModels.get(iface(s, "Resource"), "iD");
        EObject found = null;
        for (EObject l : links(d)) {
            if (res.equals(sideA(l))) {
                assertTrue(found == null, "two links from " + step);
                found = l;
            }
        }
        assertTrue(found != null, "no link from " + step);
        return found;
    }

    private static String stepLinkName(Resource d, String step) {
        return CatalogueModels.name(stepLink(d, step));
    }

    /** The links whose side B is {@code r}'s Exec, by name. */
    private static List<String> stepsOn(Resource d, EObject r) {
        Object exec = CatalogueModels.get(iface(r, "Exec"), "iD");
        List<String> found = new ArrayList<>();
        for (EObject l : links(d)) {
            if (exec.equals(sideB(l))) {
                found.add(CatalogueModels.name(l));
            }
        }
        return found;
    }

    /** The links with a side on an interface of {@code r}, described. */
    private static List<String> linksTouching(Resource d, EObject r) {
        Set<String> ids = interfaceIds(r);
        List<String> found = new ArrayList<>();
        for (EObject l : links(d)) {
            if (ids.contains(sideA(l)) || ids.contains(sideB(l))) {
                found.add(CatalogueModels.name(l) + "|" + sideA(l) + "|" + sideB(l));
            }
        }
        return found;
    }

    private static Set<String> interfaceIds(EObject r) {
        Set<String> ids = new HashSet<>();
        for (EObject i : CatalogueModels.list(r, "externalInterface")) {
            ids.add((String) CatalogueModels.get(i, "iD"));
        }
        return ids;
    }

    private Resource boundLiftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    private static EObject iface(EObject element, String name) {
        for (EObject i : CatalogueModels.list(element, "externalInterface")) {
            if (name.equals(CatalogueModels.name(i))) {
                return i;
            }
        }
        throw new AssertionError(CatalogueModels.name(element) + " has no interface " + name);
    }

    private static List<String> describeLinks(Resource d) {
        List<String> found = new ArrayList<>();
        for (EObject l : links(d)) {
            found.add(CatalogueModels.name(l) + "|" + sideA(l) + "|" + sideB(l));
        }
        return found;
    }

    private static List<EObject> links(Resource d) {
        List<EObject> found = new ArrayList<>();
        for (EObject e : allContents(d)) {
            if (e.eClass().getName().equals("InternalLink")) {
                found.add(e);
            }
        }
        return found;
    }

    private static List<EObject> allContents(Resource d) {
        List<EObject> found = new ArrayList<>();
        CaexModels.caexFile(d).eAllContents().forEachRemaining(e -> {
            if (e.eClass().getEStructuralFeature("iD") != null || e.eClass().getName().equals("InternalLink")) {
                found.add(e);
            }
        });
        return found;
    }

    private static String sideA(EObject link) {
        return (String) CatalogueModels.get(link, "refPartnerSideA");
    }

    private static String sideB(EObject link) {
        return (String) CatalogueModels.get(link, "refPartnerSideB");
    }

    private static List<String> names(List<EObject> elements) {
        List<String> found = new ArrayList<>();
        elements.forEach(e -> found.add(CatalogueModels.name(e)));
        return found;
    }

    private static EObject resource(Resource d, String name) {
        for (EObject r : CatalogueModels.resources(d)) {
            if (name.equals(CatalogueModels.name(r))) {
                return r;
            }
        }
        throw new AssertionError("no resource " + name);
    }
}
