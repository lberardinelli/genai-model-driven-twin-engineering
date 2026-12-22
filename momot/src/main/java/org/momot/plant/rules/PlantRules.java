// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.eclipse.emf.henshin.interpreter.EGraph;
import org.eclipse.emf.henshin.interpreter.Engine;
import org.eclipse.emf.henshin.interpreter.RuleApplication;
import org.eclipse.emf.henshin.interpreter.impl.EngineImpl;
import org.eclipse.emf.henshin.interpreter.impl.RuleApplicationImpl;
import org.eclipse.emf.henshin.model.Module;
import org.eclipse.emf.henshin.model.Parameter;
import org.eclipse.emf.henshin.model.Rule;
import org.eclipse.emf.henshin.model.Unit;
import org.momot.plant.model.CaexModels;

/**
 * The rules of {@code plant.henshin} (contracts/henshin-rules.md) and the values of
 * their non-node parameters (research.md R-3).
 *
 * <p>The rules use only parameters as attribute values. The <b>constant</b> parameters of
 * contracts/henshin-rules.md "Shared conventions" have the same value in every application
 * ({@link #constantValues()}); the <b>fresh</b> parameters ({@code tName}, {@code tId},
 * {@code inId}, {@code outId}, {@code execId}, {@code lName}) get new provisional values from a
 * {@link FreshTokens} of this instance at every application ({@link #freshValues(String)}). Both
 * maps serve the MOMoT search too, which supplies them as its own parameter values.
 *
 * <p>{@link #apply} runs one rule with the Henshin interpreter, deterministic matching. Close the
 * instance to stop the interpreter. Not thread-safe.
 */
public final class PlantRules implements AutoCloseable {

    /** Constant parameters, contracts/henshin-rules.md "Shared conventions". */
    private static final Map<String, String> CONSTANTS = constants();

    /** Names of the fresh parameters, contracts/henshin-rules.md "Shared conventions". */
    public static final Set<String> FRESH = Set.of("tName", "tId", "inId", "outId", "execId", "lName");

    private final Module module;
    private final FreshTokens tokens = new FreshTokens();
    private final Engine engine = new EngineImpl();

    /** Loads {@code plant.henshin} through {@link CaexModels#loadRules()}. */
    public PlantRules(CaexModels models) {
        this.module = models.loadRules();
        // Henshin otherwise shuffles candidate matches with an unseeded Random (FR-003).
        engine.getOptions().put(Engine.OPTION_DETERMINISTIC, Boolean.TRUE);
    }

    /** The Henshin module. */
    public Module module() {
        return module;
    }

    /**
     * The rule named {@code ruleName}.
     *
     * @throws IllegalArgumentException if the module has no such rule
     */
    public Rule rule(String ruleName) {
        Unit unit = module.getUnit(ruleName);
        if (!(unit instanceof Rule rule)) {
            throw new IllegalArgumentException("plant.henshin has no rule '" + ruleName + "'");
        }
        return rule;
    }

    /** The constant parameter values, by parameter name (the same for every rule). */
    public Map<String, String> constantValues() {
        return CONSTANTS;
    }

    /**
     * New provisional values for the fresh parameters of a rule (its multi-rules included): one
     * twin token for {@code tName}, {@code tId}, {@code inId}, {@code outId}, {@code execId}, one link
     * name for {@code lName}. Empty for a rule that creates nothing. Every call advances the tokens.
     *
     * @throws IllegalArgumentException if the module has no such rule
     */
    public Map<String, Object> freshValues(String ruleName) {
        Set<String> names = parameterNames(rule(ruleName));
        names.retainAll(FRESH);
        Map<String, Object> values = new LinkedHashMap<>();
        if (names.isEmpty()) {
            return values;
        }
        // Advance a counter only when the rule uses it, so twin and link numbers stay dense.
        FreshTokens.Twin twin = names.stream().anyMatch(n -> !n.equals("lName")) ? tokens.nextTwin() : null;
        String link = names.contains("lName") ? tokens.nextLink() : null;
        for (String name : names) {
            values.put(name, switch (name) {
                case "tName" -> twin.name();
                case "tId" -> twin.id();
                case "inId" -> twin.inId();
                case "outId" -> twin.outId();
                case "execId" -> twin.execId();
                case "lName" -> link;
                default -> throw new IllegalStateException("unknown fresh parameter " + name);
            });
        }
        return values;
    }

    /**
     * Applies a rule once on {@code graph}, with the constants, new fresh values and the nodes of
     * {@code boundNodes} (by parameter name; the other node parameters are left to the match).
     *
     * @return whether the rule found a match and was applied
     * @throws IllegalArgumentException if the module has no such rule or the rule no such parameter
     */
    public boolean apply(String ruleName, EGraph graph, Map<String, Object> boundNodes) {
        Rule rule = rule(ruleName);
        for (String name : boundNodes.keySet()) {
            if (rule.getParameter(name) == null) {
                throw new IllegalArgumentException("rule '" + ruleName + "' has no parameter '" + name + "'");
            }
        }
        // The application is of the kernel rule: only kernel parameters take a value here, and a
        // multi-rule gets it through its parameter of the same name.
        RuleApplication application = new RuleApplicationImpl(engine, graph, rule, null);
        for (Map.Entry<String, String> constant : CONSTANTS.entrySet()) {
            if (rule.getParameter(constant.getKey()) != null) {
                application.setParameterValue(constant.getKey(), constant.getValue());
            }
        }
        freshValues(ruleName).forEach((name, value) -> {
            if (rule.getParameter(name) != null) {
                application.setParameterValue(name, value);
            }
        });
        boundNodes.forEach(application::setParameterValue);
        return application.execute(null);
    }

    /** Stops the Henshin interpreter's workers. */
    @Override
    public void close() {
        engine.shutdown();
    }

    /** Parameter names of a rule and of its multi-rules, in declaration order. */
    private static Set<String> parameterNames(Rule rule) {
        Set<String> names = new LinkedHashSet<>();
        List<Rule> pending = new ArrayList<>(List.of(rule));
        while (!pending.isEmpty()) {
            Rule r = pending.remove(0);
            for (Parameter p : r.getParameters()) {
                names.add(p.getName());
            }
            pending.addAll(r.getMultiRules());
        }
        return names;
    }

    private static Map<String, String> constants() {
        Map<String, String> c = new LinkedHashMap<>();
        c.put("RR_RESOURCE", "PPRRoleClassLib/Resource");
        c.put("SRC_SERVER", "PMIFRoleClassLib/Node/Server");
        c.put("SRC_STEP", "PMIFRoleClassLib/ServiceRequest");
        c.put("FLOW_IN", "FlowIn");
        c.put("FLOW_OUT", "FlowOut");
        c.put("EXEC", "Exec");
        c.put("KIND", "Kind");
        c.put("MARKER", "AddedBySearch");
        c.put("ARC", "PMIFInterfaceClassLib/Arc");
        c.put("CONNECTOR", "PPRInterfaceClassLib/PPRConnector");
        c.put("XS_STRING", "xs:string");
        return Collections.unmodifiableMap(c);
    }
}
