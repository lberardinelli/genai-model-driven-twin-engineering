// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;

/**
 * The public {@code aml2pmif.etl} run in the JVM by {@link PmifTransformer} (research.md R-8) on the
 * public {@code ppu-high-demand.aml} (moved from the former {@code AnalyticOracleTest}, T034).
 */
class PmifTransformerTest {

    private static CaexModels models;
    private static PmifTransformer transformer;
    private static Resource ppu;

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        transformer = new PmifTransformer(models);
        ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
    }

    @AfterAll
    static void discard() {
        if (models != null && ppu != null) {
            models.discard(ppu);
        }
    }

    @Test
    void transformerRunTwiceGivesEqualResults() throws Exception {
        EObject first = transformer.transform(ppu);
        EObject second = transformer.transform(ppu);
        assertTrue(first != second, "each run builds a fresh PMIF model");
        assertTrue(EcoreUtil.equals(first, second), "the two PMIF models differ");
        assertEquals(List.of("Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"),
                JmvaWriter.serverNames(second), "no node of the first run leaks into the second");
        assertEquals(List.of("MT", "PWT", "PBT"), List.copyOf(JmvaWriter.arrivalRates(second).keySet()));
    }

    @Test
    void removedConnectorRaisesThePublicMessage() {
        Resource copy = models.copy(ppu);
        try {
            EObject link = null;
            for (var it = copy.getAllContents(); it.hasNext();) {
                EObject e = it.next();
                if (e.eClass().getName().equals("InternalLink")
                        && "Crane->Conveyor".equals(e.eGet(e.eClass().getEStructuralFeature("name")))) {
                    link = e;
                }
            }
            EcoreUtil.delete(link);
            PmifTransformer.TransformException error =
                    assertThrows(PmifTransformer.TransformException.class, () -> transformer.transform(copy));
            assertEquals("workload 'MT': no connector from server 'Crane' to server 'Conveyor' between consecutive"
                    + " steps 'MT_S4' and 'MT_S5'", error.getMessage());
        } finally {
            models.discard(copy);
        }
    }
}
