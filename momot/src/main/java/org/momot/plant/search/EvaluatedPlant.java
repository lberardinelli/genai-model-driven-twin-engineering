// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import java.util.List;
import java.util.Objects;
import org.momot.plant.evaluate.Scores;

/**
 * A plant evaluated by a run, a row of {@code candidates.csv} (FR-033, contracts/output-folder.md).
 *
 * @param signature the canonical signature of the plant (research.md R-6), its identity
 * @param scores its scores
 * @param firstEvaluation the number, from 1, of the search's evaluation that first produced the plant;
 *     {@link #NOT_SEARCHED} for a plant evaluated outside the search (the start, a front model whose
 *     idle twins were removed after the search)
 * @param sequence the changing rule applications that produced it (FR-028), with the canonical names
 *     of the plant: those of the solution of {@code firstEvaluation}, as in {@code sequence.txt}
 *     (copied, unmodifiable)
 */
public record EvaluatedPlant(String signature, Scores scores, int firstEvaluation, List<RuleApplication> sequence) {

    /** {@link #firstEvaluation()} of a plant the search did not evaluate. */
    public static final int NOT_SEARCHED = 0;

    /** Checks the values and copies the sequence. */
    public EvaluatedPlant {
        Objects.requireNonNull(signature, "signature");
        Objects.requireNonNull(scores, "scores");
        if (firstEvaluation < NOT_SEARCHED) {
            throw new IllegalArgumentException("firstEvaluation < 0: " + firstEvaluation);
        }
        sequence = List.copyOf(sequence);
    }
}
