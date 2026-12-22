// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * T013: {@link Canonicalizer} (spec.md A-6, research.md R-6, data-model.md §1.2) on the model with catalogue
 * lifted from the public {@code ppu-high-demand.aml}, bound, with twins built by hand in Java as
 * {@code addTwin} builds them: a copy of the resource with provisional names {@code twin-<n>}, the
 * marker {@value CatalogueModels#MARKER} valued with the origin's ID, and a copy of every layout link.
 */
class CanonicalizerTest {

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
    static void close() {
        if (models != null && ppu != null) {
            models.discard(ppu);
        }
    }

    @AfterEach
    void discardCreated() {
        created.forEach(models::discard);
        created.clear();
    }

    /** A twin of the Crane and a twin of that twin become Crane 2 and Crane 3 (A-6). */
    @Test
    void twinsGetCanonicalNamesIdsAndLinks() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject t1 = addTwin(crane, "IE_Crane", "twin-7", "twin-link-");
        EObject t2 = addTwin(t1, "IE_Crane", "twin-8", "twin-link-x");
        moveStep(d, "MT_S4", t1);
        Map<EObject, String> untouched = linksTouchingNoTwin(d);

        Map<String, String> renamings = Canonicalizer.canonicalize(d);

        assertEquals(Map.of("twin-7", "Crane 2", "twin-8", "Crane 3"), renamings);
        assertEquals("Crane 2", CatalogueModels.name(t1));
        assertEquals("IE_Crane_2", CatalogueModels.get(t1, "iD"));
        assertEquals("Crane_2.FlowIn", interfaceId(t1, "FlowIn"));
        assertEquals("Crane_2.FlowOut", interfaceId(t1, "FlowOut"));
        assertEquals("Crane_2.Exec", interfaceId(t1, "Exec"));
        assertEquals("Crane 3", CatalogueModels.name(t2));
        assertEquals("IE_Crane_3", CatalogueModels.get(t2, "iD"));
        assertEquals("Crane_3.Exec", interfaceId(t2, "Exec"));
        // The marker keeps the input resource's ID.
        assertEquals("IE_Crane", CatalogueModels.get(CatalogueModels.attribute(t2, CatalogueModels.MARKER), "value"));

        assertLink(d, "Stack->Crane 2", "Stack.FlowOut", "Crane_2.FlowIn");
        assertLink(d, "Stamp->Crane 2", "Stamp.FlowOut", "Crane_2.FlowIn");
        assertLink(d, "Crane 2->Stamp", "Crane_2.FlowOut", "Stamp.FlowIn");
        assertLink(d, "Crane 2->Conveyor", "Crane_2.FlowOut", "Conveyor.FlowIn");
        assertLink(d, "Stack->Crane 3", "Stack.FlowOut", "Crane_3.FlowIn");
        assertLink(d, "Crane 3->Conveyor", "Crane_3.FlowOut", "Conveyor.FlowIn");
        assertLink(d, "MT_S4-Crane 2", "MT_S4.Resource", "Crane_2.Exec");
        for (EObject link : links(d)) {
            assertFalse(CatalogueModels.name(link).startsWith("twin-"), "provisional link name left: " + CatalogueModels.name(link));
            assertFalse(sideA(link).startsWith("twin-") || sideB(link).startsWith("twin-"),
                    "provisional side left on " + CatalogueModels.name(link));
        }

        // Input resources and the links touching no twin are untouched.
        assertEquals("IE_Crane", CatalogueModels.get(crane, "iD"));
        assertEquals("Crane", CatalogueModels.name(crane));
        assertEquals("Crane.FlowIn", interfaceId(crane, "FlowIn"));
        untouched.forEach((link, before) -> assertEquals(before, describe(link)));
    }

    /** The same plant built with other provisional tokens has the same canonical form and signature. */
    @Test
    void equalPlantsWithDifferentTokensHaveEqualSignatures() {
        Resource d1 = boundLiftedPpu();
        EObject a1 = addTwin(resource(d1, "Crane"), "IE_Crane", "twin-7", "twin-link-");
        addTwin(a1, "IE_Crane", "twin-8", "twin-link-y");
        moveStep(d1, "MT_S4", a1);

        Resource d2 = boundLiftedPpu();
        EObject a2 = addTwin(resource(d2, "Crane"), "IE_Crane", "twin-41", "other-");
        addTwin(a2, "IE_Crane", "twin-99", "other-z");
        moveStep(d2, "MT_S4", a2);

        Canonicalizer.canonicalize(d1);
        Canonicalizer.canonicalize(d2);
        String s1 = Canonicalizer.signature(d1);
        assertEquals(s1, Canonicalizer.signature(d2));
        assertFalse(s1.contains("twin-"), s1);
        assertTrue(s1.contains("resource Crane 2 : Crane_Standard"), s1);
        assertTrue(s1.contains("step MT_S4 -> Crane 2"), s1);
        assertTrue(s1.contains("layout Crane 3 -> Stamp"), s1);
    }

    /** A different step assignment is a different plant. */
    @Test
    void differentStepAssignmentGivesDifferentSignatures() {
        Resource d1 = boundLiftedPpu();
        EObject t1 = addTwin(resource(d1, "Crane"), "IE_Crane", "twin-1", "twin-link-");
        moveStep(d1, "MT_S4", t1);

        Resource d2 = boundLiftedPpu();
        EObject t2 = addTwin(resource(d2, "Crane"), "IE_Crane", "twin-1", "twin-link-");
        moveStep(d2, "MT_S2", t2);

        Canonicalizer.canonicalize(d1);
        Canonicalizer.canonicalize(d2);
        assertNotEquals(Canonicalizer.signature(d1), Canonicalizer.signature(d2));
    }

    /** A different class is a different plant. */
    @Test
    void differentClassGivesDifferentSignatures() {
        Resource d1 = boundLiftedPpu();
        Resource d2 = boundLiftedPpu();
        CatalogueModels.set(resource(d2, "Crane"), "baseSystemUnit", catalogueClass(d2, "Crane_Fast"));
        assertNotEquals(Canonicalizer.signature(d1), Canonicalizer.signature(d2));
        assertTrue(Canonicalizer.signature(d2).contains("resource Crane : Crane_Fast"));
    }

    /** The lifted PPU has no twin: nothing is renamed; the signature lists resources, steps, layout. */
    @Test
    void modelWithoutTwinsIsUnchanged() {
        Resource d = boundLiftedPpu();
        Map<EObject, String> before = linksTouchingNoTwin(d);
        String signature = Canonicalizer.signature(d);

        assertTrue(Canonicalizer.canonicalize(d).isEmpty());
        before.forEach((link, text) -> assertEquals(text, describe(link)));
        assertEquals(signature, Canonicalizer.signature(d));

        List<String> lines = List.of(signature.split("\n"));
        assertEquals(7, lines.stream().filter(l -> l.startsWith("resource ")).count(), signature);
        assertEquals(14, lines.stream().filter(l -> l.startsWith("step ")).count(), signature);
        assertEquals(7, lines.stream().filter(l -> l.startsWith("layout ")).count(), signature);
        assertTrue(lines.contains("resource MT Ramp : MT_Ramp_Standard"), signature);
        assertTrue(lines.contains("step MT_S4 -> Crane"), signature);
        assertTrue(lines.contains("layout Conveyor -> MT Ramp"), signature);

        // Bound or not, the same plant.
        Resource unbound = models.copy(d);
        created.add(unbound);
        CatalogueModels.unbind(unbound);
        assertEquals(signature, Canonicalizer.signature(unbound));
    }

    /** n is the first number not taken by an input resource; spaces become _ in IDs. */
    @Test
    void firstFreeNumberAndSpacesInIds() {
        Resource d = boundLiftedPpu();
        CatalogueModels.set(resource(d, "Stamp"), "name", "MT Ramp 2");
        EObject twin = addTwin(resource(d, "MT Ramp"), "IE_MT_Ramp", "twin-3", "twin-link-");

        Canonicalizer.canonicalize(d);

        assertEquals("MT Ramp 3", CatalogueModels.name(twin));
        assertEquals("IE_MT_Ramp_3", CatalogueModels.get(twin, "iD"));
        assertEquals("MT_Ramp_3.FlowIn", interfaceId(twin, "FlowIn"));
        assertLink(d, "Conveyor->MT Ramp 3", "Conveyor.FlowOut", "MT_Ramp_3.FlowIn");
    }

    /** A number whose ID an input already holds is not free, even when the names differ. */
    @Test
    void numberWhoseIdsAreTakenIsSkipped() {
        Resource d = boundLiftedPpu();
        EObject stamp = resource(d, "Stamp");
        CatalogueModels.set(stamp, "name", "Crane_2");
        CatalogueModels.set(stamp, "iD", "IE_Crane_2");
        EObject twin = addTwin(resource(d, "Crane"), "IE_Crane", "twin-3", "twin-link-");

        Canonicalizer.canonicalize(d);

        assertEquals("Crane 3", CatalogueModels.name(twin));
        assertEquals("IE_Crane_3", CatalogueModels.get(twin, "iD"));
        assertEquals("IE_Crane_2", CatalogueModels.get(stamp, "iD"));
    }

    /** An unknown origin is rejected before any twin is renamed. */
    @Test
    void twinWithoutOriginIsRejected() {
        Resource d = boundLiftedPpu();
        EObject good = addTwin(resource(d, "Crane"), "IE_Crane", "twin-4", "twin-link-");
        addTwin(resource(d, "Crane"), "IE_Nowhere", "twin-5", "twin-link-y");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Canonicalizer.canonicalize(d));
        assertTrue(e.getMessage().contains("twin-5") && e.getMessage().contains("IE_Nowhere"), e.getMessage());
        assertEquals("twin-4", CatalogueModels.name(good));
        assertEquals("twin-4", CatalogueModels.get(good, "iD"));
    }

    // --- building twins by hand ------------------------------------------------------------------

    /**
     * Adds, under the parent of {@code source}, a twin as {@code addTwin} would: a copy of
     * {@code source} (same class edge, roles, interfaces) named and identified {@code token}, its
     * interfaces {@code token.<name>}, the marker valued {@code originId}, and for every layout link
     * {@code x->source} a link {@code x->twin}, for every {@code source->y} a link {@code twin->y},
     * named {@code linkPrefix<m>}. No step link.
     */
    private static EObject addTwin(EObject source, String originId, String token, String linkPrefix) {
        EObject parent = source.eContainer();
        EObject twin = EcoreUtil.copy(source);
        CatalogueModels.set(twin, "name", token);
        CatalogueModels.set(twin, "iD", token);
        for (EObject iface : CatalogueModels.list(twin, "externalInterface")) {
            CatalogueModels.set(iface, "iD", token + "." + CatalogueModels.name(iface));
        }
        EObject marker = CatalogueModels.attribute(twin, CatalogueModels.MARKER);
        if (marker == null) {
            EClass attributeClass = ((EReference) twin.eClass().getEStructuralFeature("attribute")).getEReferenceType();
            marker = EcoreUtil.create(attributeClass);
            CatalogueModels.set(marker, "name", CatalogueModels.MARKER);
            EAttribute type = (EAttribute) attributeClass.getEStructuralFeature("attributeDataType");
            marker.eSet(type, EcoreUtil.createFromString(type.getEAttributeType(), "xs:string"));
            CatalogueModels.list(twin, "attribute").add(marker);
        }
        CatalogueModels.set(marker, "value", originId);
        CatalogueModels.list(parent, "internalElement").add(twin);

        String sourceIn = interfaceId(source, "FlowIn");
        String sourceOut = interfaceId(source, "FlowOut");
        List<EObject> linkList = CatalogueModels.list(parent, "internalLink");
        int m = 0;
        for (EObject link : List.copyOf(linkList)) {
            boolean in = sourceIn.equals(sideB(link));
            boolean out = sourceOut.equals(sideA(link));
            if (in || out) {
                EObject copy = EcoreUtil.copy(link);
                CatalogueModels.set(copy, "name", linkPrefix + (++m));
                if (in) {
                    CatalogueModels.set(copy, "refPartnerSideB", interfaceId(twin, "FlowIn"));
                } else {
                    CatalogueModels.set(copy, "refPartnerSideA", interfaceId(twin, "FlowOut"));
                }
                linkList.add(copy);
            }
        }
        return twin;
    }

    /** Moves the step link of {@code step} to the Exec of {@code to}, as {@code reassignStep} does. */
    private static void moveStep(Resource d, String step, EObject to) {
        for (EObject link : links(d)) {
            if ((step + ".Resource").equals(sideA(link))) {
                CatalogueModels.set(link, "refPartnerSideB", interfaceId(to, "Exec"));
                return;
            }
        }
        throw new AssertionError("no link of step " + step);
    }

    // --- helpers ---------------------------------------------------------------------------------

    private Resource boundLiftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    private static Map<EObject, String> linksTouchingNoTwin(Resource d) {
        Map<EObject, String> found = new IdentityHashMap<>();
        for (EObject link : links(d)) {
            if (!sideA(link).startsWith("twin-") && !sideB(link).startsWith("twin-")) {
                found.put(link, describe(link));
            }
        }
        return found;
    }

    private static void assertLink(Resource d, String name, String a, String b) {
        EObject found = null;
        for (EObject link : links(d)) {
            if (name.equals(CatalogueModels.name(link))) {
                assertTrue(found == null, "two links named " + name);
                found = link;
            }
        }
        assertNotNull(found, "no link " + name);
        assertEquals(a + " " + b, sideA(found) + " " + sideB(found), "sides of " + name);
    }

    private static List<EObject> links(Resource d) {
        List<EObject> found = new ArrayList<>();
        CaexModels.caexFile(d).eAllContents().forEachRemaining(e -> {
            if (e.eClass().getName().equals("InternalLink")) {
                found.add(e);
            }
        });
        return found;
    }

    private static String describe(EObject link) {
        return CatalogueModels.name(link) + "|" + sideA(link) + "|" + sideB(link);
    }

    private static String sideA(EObject link) {
        return (String) CatalogueModels.get(link, "refPartnerSideA");
    }

    private static String sideB(EObject link) {
        return (String) CatalogueModels.get(link, "refPartnerSideB");
    }

    private static String interfaceId(EObject element, String name) {
        for (EObject iface : CatalogueModels.list(element, "externalInterface")) {
            if (name.equals(CatalogueModels.name(iface))) {
                return (String) CatalogueModels.get(iface, "iD");
            }
        }
        throw new AssertionError(CatalogueModels.name(element) + " has no interface " + name);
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
