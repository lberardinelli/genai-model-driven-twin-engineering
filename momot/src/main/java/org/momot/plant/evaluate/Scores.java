// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The scores of one candidate plant (data-model.md §4 {@code Scores}; research.md R-9, R-10).
 *
 * @param cost Σ of the catalogue {@code Cost} of every resource's class, in kEUR (FR-023, A-10)
 * @param maxUtilization the largest station utilization {@code max_k U_k}
 * @param capacity {@code 1 / maxUtilization} (FR-023, FR-025)
 * @param sojourn mean sojourn time weighted by arrival rates, {@code +∞} when some {@code U_k ≥ 1}
 *     (FR-024, A-13)
 * @param sojournPerProduct product → sojourn time, in product document order ({@code +∞} when some
 *     {@code U_k ≥ 1})
 * @param utilization station → {@code U_k}, in PMIF server order
 * @param mostLoaded the station of {@code maxUtilization} (the first one in PMIF order on a tie)
 * @param layoutViolations number of consecutive step pairs without a connector (FR-019)
 * @param utilizationViolation {@code Σ_k max(0, U_k − 0.85)} (FR-020)
 * @param feasible {@code layoutViolations == 0 && utilizationViolation == 0}
 */
public record Scores(
        double cost,
        double maxUtilization,
        double capacity,
        double sojourn,
        Map<String, Double> sojournPerProduct,
        Map<String, Double> utilization,
        String mostLoaded,
        int layoutViolations,
        double utilizationViolation,
        boolean feasible) {

    /** Keeps the order of both maps and makes them unmodifiable. */
    public Scores {
        sojournPerProduct = Collections.unmodifiableMap(new LinkedHashMap<>(sojournPerProduct));
        utilization = Collections.unmodifiableMap(new LinkedHashMap<>(utilization));
    }
}
