// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.ecore.resource.impl.ResourceImpl;
import org.junit.jupiter.api.Test;
import org.momot.plant.evaluate.Scores;

/**
 * {@link RuleApplication} and {@link Candidate} (data-model.md §4; contracts/output-folder.md
 * {@code sequence.txt}).
 */
class RuleApplicationTest {

    @Test
    void toStringGivesTheSequenceLinesOfTheContract() {
        assertEquals("addTwin(resource=Crane, twin=Crane 2)",
                RuleApplication.addTwin("Crane", "Crane 2").toString());
        assertEquals("reassignStep(step=MT_S4, from=Crane, to=Crane 2)",
                RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2").toString());
        assertEquals("swapModel(resource=Conveyor, from=Conveyor_Standard, to=Conveyor_Fast)",
                RuleApplication.swapModel("Conveyor", "Conveyor_Standard", "Conveyor_Fast").toString());
        assertEquals("removeTwin(twin=Crane 3, stepsTo=Crane)",
                RuleApplication.removeTwin("Crane 3", "Crane").toString());
    }

    @Test
    void parameterOrderIsTheOrderOfTheDataModel() {
        assertEquals(List.of("resource", "twin"),
                new ArrayList<>(RuleApplication.addTwin("Crane", "Crane 2").parameters().keySet()));
        assertEquals(List.of("twin", "stepsTo"),
                new ArrayList<>(RuleApplication.removeTwin("Crane 2", "Crane").parameters().keySet()));
        assertEquals(List.of("step", "from", "to"),
                new ArrayList<>(RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2")
                        .parameters().keySet()));
        assertEquals(List.of("resource", "from", "to"),
                new ArrayList<>(RuleApplication.swapModel("Crane", "Crane_Standard", "Crane_Fast")
                        .parameters().keySet()));
    }

    @Test
    void canonicalConstructorKeepsTheGivenOrderAndRejectsOtherNames() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("step", "PBT_S2");
        params.put("from", "Conveyor");
        params.put("to", "Conveyor 2");
        RuleApplication app = new RuleApplication("reassignStep", params);
        params.put("to", "changed");
        assertEquals("reassignStep(step=PBT_S2, from=Conveyor, to=Conveyor 2)", app.toString());
        assertThrows(UnsupportedOperationException.class, () -> app.parameters().put("x", "y"));

        Map<String, String> reversed = new LinkedHashMap<>();
        reversed.put("to", "Conveyor 2");
        reversed.put("from", "Conveyor");
        reversed.put("step", "PBT_S2");
        assertThrows(IllegalArgumentException.class, () -> new RuleApplication("reassignStep", reversed));
        assertThrows(IllegalArgumentException.class,
                () -> new RuleApplication("addTwinOfInput", Map.of("resource", "Crane")));
    }

    @Test
    void aRemovedTwinIsShownWithItsOriginName() {
        assertEquals("Crane (removed twin)", RuleApplication.removedTwin("Crane"));
        assertEquals("addTwin(resource=Crane, twin=Crane (removed twin))",
                RuleApplication.addTwin("Crane", RuleApplication.removedTwin("Crane")).toString());
        assertEquals("removeTwin(twin=Crane (removed twin), stepsTo=Crane)",
                RuleApplication.removeTwin(RuleApplication.removedTwin("Crane"), "Crane").toString());
    }

    @Test
    void candidateWritesItsSequenceOneApplicationPerLine() {
        Scores scores = new Scores(170.0, 0.966, 1 / 0.966, Double.POSITIVE_INFINITY,
                Map.of(), Map.of("Crane", 0.966), "Crane", 0, 0.116, false);
        List<RuleApplication> seq = new ArrayList<>(List.of(
                RuleApplication.addTwin("Crane", "Crane 2"),
                RuleApplication.reassignStep("MT_S4", "Crane", "Crane 2")));
        Candidate c = new Candidate(new ResourceImpl(), "sig", seq, scores);
        seq.clear();
        assertEquals(2, c.sequence().size());
        assertThrows(UnsupportedOperationException.class, () -> c.sequence().clear());
        assertEquals("addTwin(resource=Crane, twin=Crane 2)\n"
                + "reassignStep(step=MT_S4, from=Crane, to=Crane 2)\n", c.sequenceText());

        Candidate start = new Candidate(new ResourceImpl(), "sig", List.of(), scores);
        assertTrue(start.sequence().isEmpty());
        assertEquals("", start.sequenceText());
    }
}
