// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * T036: {@link SearchSettings#withBudgetOf(String)}, the value of the test-only property
 * {@link SearchSettings#BUDGET_PROPERTY} ({@code OptimizeScriptIT} runs the script with a tiny budget);
 * T041: the full budget of research.md R-11.
 */
class SearchSettingsTest {

    @Test
    void fullSettingsAreLength8Population50And1000Evaluations() {
        assertEquals(8, SearchSettings.DEFAULT.solutionLength());
        assertEquals(50, SearchSettings.DEFAULT.population());
        assertEquals(1_000, SearchSettings.DEFAULT.maxEvaluations());
        assertEquals(SearchSettings.DEFAULT_THREADS, SearchSettings.DEFAULT.threads());
    }

    @Test
    void unsetPropertyIsTheDefault() {
        assertSame(SearchSettings.DEFAULT, SearchSettings.withBudgetOf(null));
    }

    @Test
    void populationAndEvaluationsReplaceTheDefaultBudget() {
        SearchSettings s = SearchSettings.withBudgetOf("4, 10");
        assertEquals(SearchSettings.DEFAULT.withBudget(4, 10), s);
        assertEquals(SearchSettings.DEFAULT.solutionLength(), s.solutionLength());
        assertEquals(SearchSettings.DEFAULT_THREADS, s.threads());
    }

    @Test
    void malformedOrInvalidBudgetIsRejected() {
        for (String bad : new String[] {"", "4", "4,10,2", "four,10", "1,10", "4,0"}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> SearchSettings.withBudgetOf(bad), bad);
            assertTrue(e.getMessage().contains("search settings") || e.getMessage().contains(SearchSettings.BUDGET_PROPERTY),
                    e.getMessage());
        }
    }
}
