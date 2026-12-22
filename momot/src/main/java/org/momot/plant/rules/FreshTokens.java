// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.rules;

/**
 * Provisional names and IDs for the elements a rule creates (research.md R-3): the rules of
 * {@code plant.henshin} have no script expressions, so every fresh value is a rule parameter whose
 * value comes from here. The values are provisional; the canonical names of A-6 are given
 * afterwards by the {@code Canonicalizer} (research.md R-6).
 *
 * <p>The counters belong to the instance and start at 1, so two instances give equal sequences
 * (the search stays deterministic, FR-003). Not thread-safe.
 */
public final class FreshTokens {

    /** The fresh values of one twin: {@code twin-<n>} and its interface IDs. */
    public record Twin(String name, String id, String inId, String outId, String execId) {}

    private int twins;
    private int links;

    /** The next twin: name and ID {@code twin-<n>}, interfaces {@code twin-<n>.FlowIn|FlowOut|Exec}. */
    public Twin nextTwin() {
        String token = "twin-" + (++twins);
        return new Twin(token, token, token + ".FlowIn", token + ".FlowOut", token + ".Exec");
    }

    /** The next link name, {@code twin-link-<m>}. */
    public String nextLink() {
        return "twin-link-" + (++links);
    }
}
