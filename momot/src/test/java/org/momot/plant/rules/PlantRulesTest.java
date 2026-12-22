// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.henshin.interpreter.EGraph;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;

/**
 * T012: {@link FreshTokens} and {@link PlantRules} (research.md R-3, contracts/henshin-rules.md
 * "Shared conventions") on the model with catalogue lifted from the public {@code ppu-high-demand.aml}, bound.
 */
class PlantRulesTest {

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

    /** contracts/henshin-rules.md swapModel: the Crane moves from Crane_Standard to Crane_Fast. */
    @Test
    void swapModelMovesTheEdge() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject standard = catalogueClass(d, "Crane_Standard");
        EObject fast = catalogueClass(d, "Crane_Fast");
        assertSame(standard, CatalogueModels.get(crane, "baseSystemUnit"));

        EGraph graph = new EGraphImpl(d);
        assertTrue(rules.apply("swapModel", graph, Map.of("r", crane, "c", standard, "c2", fast)));
        assertSame(fast, CatalogueModels.get(crane, "baseSystemUnit"), "the edge did not move");
    }

    /** swapModel never changes the kind: a Conveyor class is no target for the Crane. */
    @Test
    void swapModelToAnotherKindDoesNotApply() {
        Resource d = boundLiftedPpu();
        EObject crane = resource(d, "Crane");
        EObject standard = catalogueClass(d, "Crane_Standard");
        EObject conveyorFast = catalogueClass(d, "Conveyor_Fast");

        EGraph graph = new EGraphImpl(d);
        assertFalse(rules.apply("swapModel", graph, Map.of("r", crane, "c", standard, "c2", conveyorFast)));
        assertSame(standard, CatalogueModels.get(crane, "baseSystemUnit"), "the edge moved");
    }

    @Test
    void unknownRuleOrParameterIsRejected() {
        Resource d = boundLiftedPpu();
        EGraph graph = new EGraphImpl(d);
        assertThrows(IllegalArgumentException.class, () -> rules.apply("noSuchRule", graph, Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> rules.apply("swapModel", graph, Map.of("noSuchNode", resource(d, "Crane"))));
    }

    /** The constants of contracts/henshin-rules.md "Shared conventions", exactly. */
    @Test
    void constantValuesAreThoseOfTheContract() {
        assertEquals(Map.ofEntries(
                Map.entry("RR_RESOURCE", "PPRRoleClassLib/Resource"),
                Map.entry("SRC_SERVER", "PMIFRoleClassLib/Node/Server"),
                Map.entry("SRC_STEP", "PMIFRoleClassLib/ServiceRequest"),
                Map.entry("FLOW_IN", "FlowIn"),
                Map.entry("FLOW_OUT", "FlowOut"),
                Map.entry("EXEC", "Exec"),
                Map.entry("KIND", "Kind"),
                Map.entry("MARKER", "AddedBySearch"),
                Map.entry("ARC", "PMIFInterfaceClassLib/Arc"),
                Map.entry("CONNECTOR", "PPRInterfaceClassLib/PPRConnector"),
                Map.entry("XS_STRING", "xs:string")), rules.constantValues());
    }

    /** swapModel creates nothing, so it has no fresh parameter. */
    @Test
    void swapModelHasNoFreshValues() {
        assertTrue(rules.freshValues("swapModel").isEmpty());
    }

    /** Two instances give equal sequences; one instance never repeats a token. */
    @Test
    void freshTokensAreDeterministicPerInstance() {
        FreshTokens a = new FreshTokens();
        FreshTokens b = new FreshTokens();
        List<FreshTokens.Twin> fromA = new ArrayList<>();
        List<FreshTokens.Twin> fromB = new ArrayList<>();
        List<String> linksA = new ArrayList<>();
        List<String> linksB = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            fromA.add(a.nextTwin());
            linksA.add(a.nextLink());
            fromB.add(b.nextTwin());
            linksB.add(b.nextLink());
        }
        assertEquals(fromA, fromB);
        assertEquals(linksA, linksB);

        FreshTokens.Twin first = fromA.get(0);
        assertEquals("twin-1", first.name());
        assertEquals("twin-1", first.id());
        assertEquals("twin-1.FlowIn", first.inId());
        assertEquals("twin-1.FlowOut", first.outId());
        assertEquals("twin-1.Exec", first.execId());
        assertNotEquals(fromA.get(0), fromA.get(1));
        assertEquals(3, linksA.stream().distinct().count(), "link names repeat: " + linksA);
    }

    // --- helpers ---------------------------------------------------------------------------------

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
