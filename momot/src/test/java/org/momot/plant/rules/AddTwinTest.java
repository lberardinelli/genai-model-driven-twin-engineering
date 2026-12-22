// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.momot.plant.evaluate.JmtMva;
import org.momot.plant.evaluate.PmifTransformer;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;
import org.momot.plant.translate.Translator;

/**
 * T014: {@code addTwinOfInput} and {@code addTwinOfTwin} of {@code plant.henshin}, reported as
 * {@code addTwin} (FR-014, contracts/henshin-rules.md "Guarantees" rows {@code AddTwinTest}, spec.md
 * US5 scenario 1, research.md R-16), on the model with catalogue lifted from the public
 * {@code ppu-high-demand.aml}, bound.
 */
class AddTwinTest {

    private static final String RR_RESOURCE = "PPRRoleClassLib/Resource";
    private static final String SRC_SERVER = "PMIFRoleClassLib/Node/Server";
    private static final String ARC = "PMIFInterfaceClassLib/Arc";
    private static final String CONNECTOR = "PPRInterfaceClassLib/PPRConnector";

    private static CaexModels models;
    private static Lifter lifter;
    private static Resource ppu;
    private static PlantRules rules;
    private final List<Resource> created = new ArrayList<>();

    /** The work folder of JMT (T036: never under the current directory). */
    @TempDir
    Path work;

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

    /** US5 scenario 1: the twin of the Crane, its interfaces, roles, marker and layout links. */
    @Test
    void addTwinOfTheCrane() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        List<String> linksBefore = describeLinks(d);

        EObject twin = addTwin(d, "addTwinOfInput", crane);

        // Same parent, same class, the roles of a resource.
        assertSame(crane.eContainer(), twin.eContainer(), "the twin is not next to the Crane");
        assertSame(CatalogueModels.get(crane, "baseSystemUnit"), CatalogueModels.get(twin, "baseSystemUnit"), "class differs");
        assertEquals(List.of(RR_RESOURCE), strings(CatalogueModels.list(twin, "roleRequirements"), "refBaseRoleClassPath"));
        assertEquals(List.of(SRC_SERVER), strings(CatalogueModels.list(twin, "supportedRoleClass"), "refRoleClassPath"));

        // Own interfaces with new IDs, none shared with any other element.
        assertEquals(Set.of("FlowIn", "FlowOut", "Exec"), new HashSet<>(names(CatalogueModels.list(twin, "externalInterface"))));
        assertEquals(3, CatalogueModels.list(twin, "externalInterface").size());
        assertEquals(ARC, CatalogueModels.get(iface(twin, "FlowIn"), "refBaseClassPath"));
        assertEquals(ARC, CatalogueModels.get(iface(twin, "FlowOut"), "refBaseClassPath"));
        assertEquals(CONNECTOR, CatalogueModels.get(iface(twin, "Exec"), "refBaseClassPath"));
        Set<String> otherIds = new HashSet<>();
        for (EObject e : allContents(d)) {
            if (e != twin && e.eContainer() != twin && CatalogueModels.get(e, "iD") instanceof String id) {
                otherIds.add(id);
            }
        }
        for (EObject i : CatalogueModels.list(twin, "externalInterface")) {
            assertFalse(otherIds.contains((String) CatalogueModels.get(i, "iD")), "interface ID reused: " + CatalogueModels.get(i, "iD"));
        }
        assertFalse(otherIds.contains((String) CatalogueModels.get(twin, "iD")), "twin ID reused");
        assertFalse(CatalogueModels.resources(d).stream().filter(r -> r != twin)
                .anyMatch(r -> CatalogueModels.name(r).equals(CatalogueModels.name(twin))), "twin name not unique");

        // Marker valued with the Crane's ID; the Crane stays an input resource.
        EObject marker = CatalogueModels.attribute(twin, CatalogueModels.MARKER);
        assertNotNull(marker, "no marker");
        assertEquals("IE_Crane", CatalogueModels.get(marker, "value"));
        assertEquals("xs:string", String.valueOf(CatalogueModels.get(marker, "attributeDataType")));
        assertFalse(CatalogueModels.isTwin(crane));

        // Links Stack->t, Stamp->t, t->Stamp, t->Conveyor; no step on the twin; old links unchanged.
        assertEquals(Set.of("Stack->t", "Stamp->t"), partners(d, twin, "t"));
        assertEquals(new TreeSet<>(Set.of("Stack->Crane", "Stamp->Crane", "Crane->Stamp", "Crane->Conveyor")),
                layoutOf(d, crane));
        assertEquals(new TreeSet<>(Set.of("Stack->t", "Stamp->t", "t->Stamp", "t->Conveyor")), layoutOf(d, twin, "t"));
        assertTrue(stepsOn(d, twin).isEmpty(), "steps on the twin: " + stepsOn(d, twin));
        List<String> linksAfter = describeLinks(d);
        assertEquals(linksBefore.size() + 4, linksAfter.size());
        assertTrue(linksAfter.containsAll(linksBefore), "an existing link changed");

        // Canonical form: Crane 2, with the public link names.
        Canonicalizer.canonicalize(d);
        assertEquals("Crane 2", CatalogueModels.name(twin));
        assertEquals("IE_Crane_2", CatalogueModels.get(twin, "iD"));
        Set<String> names = new HashSet<>(names(links(d)));
        assertTrue(names.containsAll(Set.of("Stack->Crane 2", "Stamp->Crane 2", "Crane 2->Stamp", "Crane 2->Conveyor")),
                "canonical link names: " + names);
        assertEquals(List.of(), CatalogueModels.validate(withoutTwins(d)), "the input part is no longer a valid model with catalogue");
    }

    /**
     * research.md R-16: the idle twin translates, passes the public aml2pmif.etl, and JMT mva solves
     * the network with its U = 0.
     */
    @Test
    void idleTwinPassesThePublicTransformation() throws Exception {
        Resource d = boundLiftedPpu();
        Map<String, Double> before = utilizations(d);
        addTwin(d, "addTwinOfInput", resource(d, "Crane"));
        Canonicalizer.canonicalize(d);

        Map<String, Double> after = utilizations(d);

        assertEquals(0.0, after.get("Crane 2"), "the idle twin is loaded: " + after);
        before.forEach((station, u) ->
                assertEquals(u, after.get(station), 1e-9, "utilization of " + station + " changed"));
        assertEquals(before.size() + 1, after.size());
    }

    /** Twin of a twin: the Crane's links, marker IE_Crane, named Crane 3. */
    @Test
    void addTwinOfATwin() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject first = addTwin(d, "addTwinOfInput", crane);
        Canonicalizer.canonicalize(d);
        assertEquals("Crane 2", CatalogueModels.name(first));

        EObject second = addTwin(d, "addTwinOfTwin", first);

        assertSame(CatalogueModels.get(crane, "baseSystemUnit"), CatalogueModels.get(second, "baseSystemUnit"));
        assertEquals("IE_Crane", CatalogueModels.get(CatalogueModels.attribute(second, CatalogueModels.MARKER), "value"));
        assertEquals(new TreeSet<>(Set.of("Stack->t", "Stamp->t", "t->Stamp", "t->Conveyor")), layoutOf(d, second, "t"));
        assertTrue(stepsOn(d, second).isEmpty());
        // The first twin keeps its links.
        assertEquals(new TreeSet<>(Set.of("Stack->t", "Stamp->t", "t->Stamp", "t->Conveyor")), layoutOf(d, first, "t"));

        Canonicalizer.canonicalize(d);
        assertEquals("Crane 2", CatalogueModels.name(first));
        assertEquals("Crane 3", CatalogueModels.name(second));
        assertEquals("IE_Crane_3", CatalogueModels.get(second, "iD"));
    }

    /** addTwinOfInput needs an input resource, addTwinOfTwin a twin (research.md R-3, R-6). */
    @Test
    void eachRuleMatchesOnlyItsKindOfResource() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        int resources = CatalogueModels.resources(d).size();
        assertFalse(rules.apply("addTwinOfTwin", new EGraphImpl(d), Map.of("r", crane)));
        assertEquals(resources, CatalogueModels.resources(d).size());

        EObject twin = addTwin(d, "addTwinOfInput", crane);
        assertFalse(rules.apply("addTwinOfInput", new EGraphImpl(d), Map.of("r", twin)));
        assertEquals(resources + 1, CatalogueModels.resources(d).size());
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

    /** Station → utilization, as JMT mva computes it on the PMIF of the translated model. */
    private Map<String, Double> utilizations(Resource d) throws Exception {
        Translator translator = new Translator(models);
        Resource translated = translator.translate(d);
        created.add(translated);
        JmtMva.Result result = new JmtMva(work).solve(new PmifTransformer(models).transform(translated));
        Map<String, Double> utilization = new LinkedHashMap<>();
        result.stations().keySet().forEach(station -> utilization.put(station, result.utilization(station)));
        return utilization;
    }

    private Resource boundLiftedPpu() {
        Resource d = lifter.toCatalogueModel(ppu).model();
        created.add(d);
        CatalogueModels.bind(d);
        return d;
    }

    /** A copy of {@code d} (bound like {@code d}) without its twins and their links, for CatalogueModels.validate. */
    private Resource withoutTwins(Resource d) {
        Resource copy = models.copy(d);
        created.add(copy);
        for (EObject r : CatalogueModels.resources(copy)) {
            if (CatalogueModels.isTwin(r)) {
                Set<String> ids = new HashSet<>();
                for (EObject i : CatalogueModels.list(r, "externalInterface")) {
                    ids.add((String) CatalogueModels.get(i, "iD"));
                }
                for (EObject l : links(copy)) {
                    if (ids.contains(sideA(l)) || ids.contains(sideB(l))) {
                        EcoreUtil.delete(l);
                    }
                }
                EcoreUtil.delete(r, true);
            }
        }
        return copy;
    }

    /**
     * The layout links touching {@code r} as {@code "<owner A>-><owner B>"}, {@code r} written as
     * {@code alias} (its own name when none).
     */
    private static Set<String> layoutOf(Resource d, EObject r, String... alias) {
        String self = alias.length > 0 ? alias[0] : CatalogueModels.name(r);
        Set<String> found = new TreeSet<>();
        for (EObject l : links(d)) {
            EObject a = owner(d, sideA(l));
            EObject b = owner(d, sideB(l));
            if ((a == r || b == r) && "FlowOut".equals(ifaceName(d, sideA(l))) && "FlowIn".equals(ifaceName(d, sideB(l)))) {
                found.add((a == r ? self : CatalogueModels.name(a)) + "->" + (b == r ? self : CatalogueModels.name(b)));
            }
        }
        return found;
    }

    /** The links into {@code r}'s FlowIn, as {@code "<owner A>-><alias>"}. */
    private static Set<String> partners(Resource d, EObject r, String alias) {
        Set<String> found = new HashSet<>();
        String in = (String) CatalogueModels.get(iface(r, "FlowIn"), "iD");
        for (EObject l : links(d)) {
            if (in.equals(sideB(l))) {
                found.add(CatalogueModels.name(owner(d, sideA(l))) + "->" + alias);
            }
        }
        return found;
    }

    /** The links whose side B is {@code r}'s Exec, by name. */
    private static List<String> stepsOn(Resource d, EObject r) {
        String exec = (String) CatalogueModels.get(iface(r, "Exec"), "iD");
        List<String> found = new ArrayList<>();
        for (EObject l : links(d)) {
            if (exec.equals(sideB(l))) {
                found.add(CatalogueModels.name(l));
            }
        }
        return found;
    }

    private static EObject owner(Resource d, String interfaceId) {
        EObject i = ifaceById(d, interfaceId);
        return i == null ? null : i.eContainer();
    }

    private static String ifaceName(Resource d, String interfaceId) {
        EObject i = ifaceById(d, interfaceId);
        return i == null ? null : CatalogueModels.name(i);
    }

    private static EObject ifaceById(Resource d, String interfaceId) {
        EObject found = null;
        for (EObject e : allContents(d)) {
            if (e.eContainingFeature() != null && e.eContainingFeature().getName().equals("externalInterface")
                    && e.eContainer().eClass().getName().equals("InternalElement")
                    && interfaceId.equals(CatalogueModels.get(e, "iD"))) {
                assertTrue(found == null, "two interfaces with ID " + interfaceId);
                found = e;
            }
        }
        return found;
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

    private static List<String> strings(List<EObject> elements, String feature) {
        List<String> found = new ArrayList<>();
        elements.forEach(e -> found.add(String.valueOf(CatalogueModels.get(e, feature))));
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
