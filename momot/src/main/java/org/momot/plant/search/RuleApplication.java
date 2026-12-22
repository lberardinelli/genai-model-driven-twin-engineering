// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * One rule application of a candidate's sequence, as reported to the user (data-model.md §4
 * {@code RuleApplication}; FR-026, FR-028).
 *
 * <p>{@code rule} is the reported rule name ({@code addTwin}, {@code removeTwin},
 * {@code reassignStep}, {@code swapModel}), not the Henshin rule name. {@code parameters} maps each
 * parameter name to its display value, in the order of data-model.md §4:
 *
 * <ul>
 *   <li>{@code addTwin}: {@code resource}, {@code twin}
 *   <li>{@code removeTwin}: {@code twin}, {@code stepsTo}
 *   <li>{@code reassignStep}: {@code step}, {@code from}, {@code to}
 *   <li>{@code swapModel}: {@code resource}, {@code from}, {@code to} (class names)
 * </ul>
 *
 * <p>Names are those of the canonical model the sequence ends in; a twin added and later removed in
 * the same sequence is shown as {@link #removedTwin(String)}. {@link #toString()} is one line of
 * {@code sequence.txt} (contracts/output-folder.md).
 *
 * @param rule the reported rule name
 * @param parameters parameter name → display value, in the order listed above (copied, unmodifiable)
 */
public record RuleApplication(String rule, Map<String, String> parameters) {

    /** The reported rule names and their parameter names, in order. */
    public static final Map<String, List<String>> PARAMETER_NAMES;

    static {
        Map<String, List<String>> names = new LinkedHashMap<>();
        names.put("addTwin", List.of("resource", "twin"));
        names.put("removeTwin", List.of("twin", "stepsTo"));
        names.put("reassignStep", List.of("step", "from", "to"));
        names.put("swapModel", List.of("resource", "from", "to"));
        PARAMETER_NAMES = Collections.unmodifiableMap(names);
    }

    /**
     * Checks the rule name and the parameter names (exactly those of the rule, in order) and keeps
     * an unmodifiable, ordered copy of the parameters.
     *
     * @throws IllegalArgumentException on an unknown rule or other parameter names or order
     */
    public RuleApplication {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(parameters, "parameters");
        List<String> expected = PARAMETER_NAMES.get(rule);
        if (expected == null) {
            throw new IllegalArgumentException("unknown rule '" + rule + "'");
        }
        List<String> given = new ArrayList<>(parameters.keySet());
        if (!given.equals(expected)) {
            throw new IllegalArgumentException(
                    "rule '" + rule + "': parameters " + given + ", expected " + expected);
        }
        LinkedHashMap<String, String> copy = new LinkedHashMap<>();
        parameters.forEach((k, v) -> copy.put(k, Objects.requireNonNull(v, k)));
        parameters = Collections.unmodifiableMap(copy);
    }

    /** {@code addTwin(resource=<resource>, twin=<twin>)}. */
    public static RuleApplication addTwin(String resource, String twin) {
        return of("addTwin", resource, twin);
    }

    /** {@code removeTwin(twin=<twin>, stepsTo=<stepsTo>)}. */
    public static RuleApplication removeTwin(String twin, String stepsTo) {
        return of("removeTwin", twin, stepsTo);
    }

    /** {@code reassignStep(step=<step>, from=<from>, to=<to>)}. */
    public static RuleApplication reassignStep(String step, String from, String to) {
        return of("reassignStep", step, from, to);
    }

    /** {@code swapModel(resource=<resource>, from=<fromClass>, to=<toClass>)}. */
    public static RuleApplication swapModel(String resource, String fromClass, String toClass) {
        return of("swapModel", resource, fromClass, toClass);
    }

    /**
     * The display value of a twin added and later removed in the same sequence: {@code "<origin
     * name> (removed twin)"}.
     */
    public static String removedTwin(String originName) {
        return originName + " (removed twin)";
    }

    /**
     * The application written as {@code line} by {@link #toString()} (a line of {@code sequence.txt}).
     *
     * @throws IllegalArgumentException if {@code line} is not {@code rule(name=value, …)} with the
     *     parameter names of a reported rule, in order
     */
    public static RuleApplication parse(String line) {
        int open = line.indexOf('(');
        if (open < 0 || !line.endsWith(")")) {
            throw new IllegalArgumentException("not a rule application: '" + line + "'");
        }
        String rule = line.substring(0, open);
        List<String> names = PARAMETER_NAMES.get(rule);
        if (names == null) {
            throw new IllegalArgumentException("unknown rule '" + rule + "' in '" + line + "'");
        }
        String body = line.substring(open + 1, line.length() - 1);
        Map<String, String> params = new LinkedHashMap<>();
        int pos = 0;
        for (int i = 0; i < names.size(); i++) {
            String prefix = (i == 0 ? "" : ", ") + names.get(i) + "=";
            int end = i + 1 < names.size() ? body.indexOf(", " + names.get(i + 1) + "=", pos + prefix.length())
                    : body.length();
            if (!body.startsWith(prefix, pos) || end < 0) {
                throw new IllegalArgumentException("rule '" + rule + "': expected parameters " + names + " in '" + line + "'");
            }
            params.put(names.get(i), body.substring(pos + prefix.length(), end));
            pos = end;
        }
        return new RuleApplication(rule, params);
    }

    private static RuleApplication of(String rule, String... values) {
        List<String> names = PARAMETER_NAMES.get(rule);
        Map<String, String> params = new LinkedHashMap<>();
        for (int i = 0; i < names.size(); i++) {
            params.put(names.get(i), values[i]);
        }
        return new RuleApplication(rule, params);
    }

    /** The {@code sequence.txt} line: {@code rule(name=value, name=value, …)}. */
    @Override
    public String toString() {
        return parameters.entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining(", ", rule + "(", ")"));
    }
}
