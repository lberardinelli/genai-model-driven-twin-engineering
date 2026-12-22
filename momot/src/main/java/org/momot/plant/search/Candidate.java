// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import java.util.List;
import java.util.Objects;
import org.eclipse.emf.ecore.resource.Resource;
import org.momot.plant.evaluate.Scores;

/**
 * A candidate plant (data-model.md §4 {@code Candidate}): a front member or the start model.
 *
 * @param catalogueModel the canonical model with catalogue (unbound for saving)
 * @param signature the canonical text of the plant (research.md R-6), its identity
 * @param sequence the rule applications that lead from the start to this plant, only those that
 *     changed the model (FR-028); empty for the start (copied, unmodifiable)
 * @param scores the scores of the plant
 */
public record Candidate(Resource catalogueModel, String signature, List<RuleApplication> sequence, Scores scores) {

    /** Copies the sequence into an unmodifiable list. */
    public Candidate {
        Objects.requireNonNull(catalogueModel, "catalogueModel");
        Objects.requireNonNull(signature, "signature");
        Objects.requireNonNull(scores, "scores");
        sequence = List.copyOf(sequence);
    }

    /**
     * The content of {@code sequence.txt} (contracts/output-folder.md): one {@link RuleApplication}
     * per line, each ended by {@code \n}; the empty string for an empty sequence.
     */
    public String sequenceText() {
        StringBuilder text = new StringBuilder();
        for (RuleApplication application : sequence) {
            text.append(application).append('\n');
        }
        return text.toString();
    }
}
