// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;

/**
 * T034: the cost of a plant from its catalogue ({@link CatalogueCost}, FR-023, A-10), on the public
 * {@code ppu-high-demand.aml} with the default catalogue added (moved from the former
 * {@code AnalyticOracleTest}).
 */
class CatalogueCostTest {

    private static final List<String> RESOURCES =
            List.of("Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp");

    @Test
    void costSumsTheClassOfEveryResource() throws Exception {
        CaexModels models = new CaexModels();
        URL url = CatalogueCostTest.class.getResource("/catalogue/default-catalogue.aml");
        assertNotNull(url);
        Resource catalogue = models.read(Path.of(url.toURI()));
        Resource d = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        try {
            EObject lib = CaexModels.caexFile(catalogue).eContents().stream()
                    .filter(e -> e.eClass().getName().equals("SystemUnitClassLib")).findFirst().orElseThrow();
            list(CaexModels.caexFile(d), "systemUnitClassLib").add(EcoreUtil.copy(lib));
            for (String r : RESOURCES) {
                set(element(d, r), "refBaseSystemUnitPath", "MachineCatalogue/" + r.replace(' ', '_') + "_Standard");
            }
            // 20 + 50 + 40 + 30 + 3 · 10 (data-model.md §1.1, Standard).
            assertEquals(170.0, CatalogueCost.cost(d), 1e-9);

            // A bound edge (R-5) wins over the path: Crane_Fast costs 80.
            EObject fast = list(list(CaexModels.caexFile(d), "systemUnitClassLib").get(0), "systemUnitClass").stream()
                    .filter(c -> "Crane_Fast".equals(get(c, "name"))).findFirst().orElseThrow();
            set(element(d, "Crane"), "baseSystemUnit", fast);
            set(element(d, "Crane"), "refBaseSystemUnitPath", null);
            assertEquals(200.0, CatalogueCost.cost(d), 1e-9);

            set(element(d, "Stamp"), "refBaseSystemUnitPath", "MachineCatalogue/Nothing");
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> CatalogueCost.cost(d));
            assertTrue(error.getMessage().contains("'Stamp'"), error.getMessage());
        } finally {
            models.discard(d);
            models.discard(catalogue);
        }
    }

    private static EObject element(Resource model, String name) {
        for (var it = model.getAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalElement") && name.equals(get(e, "name"))) {
                return e;
            }
        }
        throw new AssertionError("no element " + name);
    }

    private static Object get(EObject e, String feature) {
        return e.eGet(e.eClass().getEStructuralFeature(feature));
    }

    private static void set(EObject e, String feature, Object value) {
        e.eSet(e.eClass().getEStructuralFeature(feature), value);
    }

    @SuppressWarnings("unchecked")
    private static EList<EObject> list(EObject e, String feature) {
        return (EList<EObject>) get(e, feature);
    }
}
