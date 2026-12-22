// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import java.util.List;

/**
 * The settings of the search (spec.md A-12, research.md R-11, R-16): constants of this class, not
 * command options, except the number of evaluation threads ({@code --threads N}). {@link #DEFAULT}
 * is the budget of the {@code optimize} command; tests pass a smaller one
 * ({@link #withBudget(int, int)}).
 *
 * <p>Fixed for every budget: NSGA-II of MOEA Framework 5.1 through MOMoT's orchestration, objectives
 * {@code maxU} and {@code cost} (both minimized), one constraint (layout + utilization violation),
 * one run, the units of {@link #UNITS}, the variation operators below. The candidates of a
 * generation are evaluated on {@code threads} threads; the result does not depend on their number
 * (R-16).
 *
 * @param solutionLength the maximum number of rule applications of a candidate (MOMoT's placeholder
 *     fills shorter sequences)
 * @param population the population size
 * @param maxEvaluations the number of evaluations after which the search stops
 * @param threads the number of threads that evaluate the candidates of a generation
 */
public record SearchSettings(int solutionLength, int population, int maxEvaluations, int threads) {

    /** The algorithm (R-11). */
    public static final String ALGORITHM = "NSGA-II";

    /** The units of {@code plant.henshin} offered to the search, in this order (R-11). */
    public static final List<String> UNITS = List.of("addTwinOfInput", "addTwinOfTwin",
            "removeTwin", "reassignStepSameClass", "reassignStepOtherClass", "swapModel");

    /** Tournament size of the selection (MOMoT's default for NSGA-II, as in its examples). */
    public static final int TOURNAMENT_SIZE = 2;

    /** Probability of the one-point crossover of two rule sequences. */
    public static final double CROSSOVER_PROBABILITY = 1.0;

    /** Probability that MOMoT's placeholder mutation replaces an application by a placeholder. */
    public static final double PLACEHOLDER_MUTATION_PROBABILITY = 0.15;

    /** Probability that MOMoT's variable mutation replaces an application by a new random one. */
    public static final double VARIABLE_MUTATION_PROBABILITY = 0.10;

    /** The default number of evaluation threads (R-16). */
    public static final int DEFAULT_THREADS = 16;

    /**
     * The budget of research.md R-11: length 8, population 50, 1,000 evaluations (5,000 until
     * 2026-12-20, R-16); 16 threads (R-16).
     */
    public static final SearchSettings DEFAULT = new SearchSettings(8, 50, 1_000, DEFAULT_THREADS);

    /**
     * A JVM system property for tests that run the command as a process ({@code OptimizeScriptIT}),
     * not a command option: {@code <population>,<evaluations>} replaces the budget of
     * {@link #DEFAULT} ({@link #withBudgetOf(String)}). Unset in normal use.
     */
    public static final String BUDGET_PROPERTY = "momot.search.budget";

    /**
     * {@link #DEFAULT}, or {@link #DEFAULT} with the budget {@code <population>,<evaluations>} of
     * {@link #BUDGET_PROPERTY}.
     *
     * @param budget the value of the property, or {@code null} for {@link #DEFAULT}
     * @throws IllegalArgumentException if {@code budget} is not two integers, or not a valid budget
     */
    public static SearchSettings withBudgetOf(String budget) {
        if (budget == null) {
            return DEFAULT;
        }
        String[] parts = budget.split(",", -1);
        if (parts.length == 2) {
            try {
                return DEFAULT.withBudget(Integer.parseInt(parts[0].strip()), Integer.parseInt(parts[1].strip()));
            } catch (NumberFormatException e) {
                // reported below
            }
        }
        throw new IllegalArgumentException(BUDGET_PROPERTY + " is not <population>,<evaluations>: '" + budget + "'");
    }

    /**
     * Checks the values: length, evaluations and threads at least 1, population at least 2.
     *
     * @throws IllegalArgumentException otherwise
     */
    public SearchSettings {
        if (solutionLength < 1 || population < 2 || maxEvaluations < 1 || threads < 1) {
            throw new IllegalArgumentException("bad search settings: length " + solutionLength + ", population "
                    + population + ", evaluations " + maxEvaluations + ", threads " + threads);
        }
    }

    /** Settings with {@link #DEFAULT_THREADS} threads. */
    public SearchSettings(int solutionLength, int population, int maxEvaluations) {
        this(solutionLength, population, maxEvaluations, DEFAULT_THREADS);
    }

    /** These settings with another population and number of evaluations (for tests). */
    public SearchSettings withBudget(int newPopulation, int newMaxEvaluations) {
        return new SearchSettings(solutionLength, newPopulation, newMaxEvaluations, threads);
    }

    /** These settings with another number of evaluation threads. */
    public SearchSettings withThreads(int newThreads) {
        return new SearchSettings(solutionLength, population, maxEvaluations, newThreads);
    }
}
