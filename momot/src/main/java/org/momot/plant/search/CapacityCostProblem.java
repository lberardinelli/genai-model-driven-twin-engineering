// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import at.ac.tuwien.big.moea.problem.solution.variable.IPlaceholderVariable;
import at.ac.tuwien.big.moea.search.algorithm.EvolutionaryAlgorithmFactory;
import at.ac.tuwien.big.moea.search.algorithm.provider.IRegisteredAlgorithm;
import at.ac.tuwien.big.moea.search.fitness.dimension.IFitnessDimension.FunctionType;
import at.ac.tuwien.big.momot.ModuleManager;
import at.ac.tuwien.big.momot.TransformationSearchOrchestration;
import at.ac.tuwien.big.momot.problem.solution.TransformationSolution;
import at.ac.tuwien.big.momot.problem.solution.variable.ITransformationVariable;
import at.ac.tuwien.big.momot.problem.unit.parameter.IParameterValue;
import at.ac.tuwien.big.momot.problem.unit.parameter.comparator.IEObjectEqualityHelper;
import at.ac.tuwien.big.momot.problem.unit.parameter.fix.FixValue;
import at.ac.tuwien.big.momot.search.algorithm.operator.mutation.TransformationPlaceholderMutation;
import at.ac.tuwien.big.momot.search.algorithm.operator.mutation.TransformationVariableMutation;
import at.ac.tuwien.big.momot.search.engine.MomotEngine;
import at.ac.tuwien.big.momot.search.fitness.EGraphMultiDimensionalFitnessFunction;
import at.ac.tuwien.big.momot.search.fitness.IEGraphMultiDimensionalFitnessFunction;
import at.ac.tuwien.big.momot.search.fitness.dimension.AbstractEGraphFitnessDimension;
import at.ac.tuwien.big.momot.search.solution.repair.TransformationPlaceholderRepairer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.henshin.interpreter.EGraph;
import org.eclipse.emf.henshin.interpreter.Match;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.eclipse.emf.henshin.model.Module;
import org.eclipse.emf.henshin.model.Parameter;
import org.eclipse.emf.henshin.model.Rule;
import org.eclipse.emf.henshin.model.Unit;
import org.moeaframework.algorithm.NSGAII;
import org.moeaframework.core.PRNG;
import org.moeaframework.core.Solution;
import org.moeaframework.core.operator.OnePointCrossover;
import org.moeaframework.core.selection.TournamentSelection;
import org.momot.plant.evaluate.Evaluator;
import org.momot.plant.evaluate.Scores;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.rules.PlantRules;

/**
 * The MOMoT search of the profile capacity vs cost (research.md R-11; FR-001,
 * FR-003, FR-019…FR-023, FR-028).
 *
 * <p>A MOMoT {@link TransformationSearchOrchestration} on a bound copy of the model with catalogue, with the units
 * of {@link SearchSettings#UNITS} of {@code plant.henshin}. Their constant parameters
 * get MOMoT {@link FixValue}s, their fresh parameters new provisional tokens of a {@link PlantRules}
 * at every application (research.md R-3); node parameters are left to the match. Two objectives,
 * both minimized, and one constraint come from the {@link Evaluator} of the resulting graph:
 * {@code maxU} and {@code cost} (FR-023), and {@code layoutViolations + utilizationViolation}
 * (FR-019, FR-020; 0 = feasible, R-10). NSGA-II (MOEA Framework 5.1) with MOMoT's operators and the
 * budget of {@link SearchSettings}. The plants of a generation are scored on
 * {@link SearchSettings#threads()} threads, each with an {@link Evaluator} of its own
 * ({@link ParallelScoring}, {@code generationWise}, research.md R-16).
 *
 * <p><b>Determinism</b> (FR-003, R-11): the seed is set on MOEA's {@link PRNG}, from which MOMoT draws
 * its unit and parameter choices and MOEA its operators; Henshin enumerates matches
 * deterministically and the order MOMoT picks from is drawn from the same PRNG
 * ({@link InGraphOrchestration}); each search uses its own {@link PlantRules}, so its tokens start
 * at 1; collections are ordered. MOMoT re-binds node parameters across graph copies by ID
 * ({@link SameElement}). The algorithm the orchestration registered is run directly, not
 * through MOMoT's {@code SearchExperiment} (R-11: its instrumenter fails on EMF objects).
 *
 * <p><b>Result</b>: the final population, in population order, as {@link FrontBuilder.Member}s: the
 * resulting graph (a new resource of {@code models}, bound; the caller discards it with
 * {@link CaexModels#discard(Resource)}) and the rule applications that changed the model (FR-028:
 * placeholders and applications that found no match are left out), with the names of the
 * canonical model of that graph: a twin by its canonical name, a twin added and removed in the
 * sequence as {@link RuleApplication#removedTwin(String)}. The front is not built from it but from
 * every plant evaluated (FR-034): {@link #search(Resource, long, FrontBuilder.Archive)} offers each
 * plant, when first met, to a {@link FrontBuilder.Archive}.
 *
 * <p><b>Threads</b>: everything that draws from the {@link PRNG} runs on the calling thread in
 * population order; the other threads only score plants (a function of the plant), and the scores
 * are assigned in population order. The result does not depend on the number of threads.
 *
 * <p>Not thread-safe: one search at a time per instance (the evaluator and MOEA's {@link PRNG} are
 * shared).
 */
public final class CapacityCostProblem {

    /** Henshin unit → reported rule name (data-model.md §3). */
    private static final Map<String, String> REPORTED = Map.of(
            "addTwinOfInput", "addTwin",
            "addTwinOfTwin", "addTwin",
            "removeTwin", "removeTwin",
            "reassignStepSameClass", "reassignStep",
            "reassignStepOtherClass", "reassignStep",
            "swapModel", "swapModel");

    /** The parameters of each reported rule whose value is a resource name. */
    private static final Map<String, Set<String>> RESOURCE_PARAMETERS = Map.of(
            "addTwin", Set.of("resource", "twin"),
            "removeTwin", Set.of("twin", "stepsTo"),
            "reassignStep", Set.of("from", "to"),
            "swapModel", Set.of("resource"));

    private final CaexModels models;
    private final Evaluator evaluator;
    private final SearchSettings settings;
    private final Map<String, EvaluatedPlant> evaluated = new LinkedHashMap<>();
    /** The archive of the running search, or {@code null}. */
    private FrontBuilder.Archive archive;

    /**
     * A search on the models of {@code models}.
     *
     * @param models the models the model with catalogue belongs to
     * @param evaluator the evaluator of the calling thread: scores plants the pool did not (most
     *     plants are scored by the pool's own evaluators, so its cache holds few of them)
     * @param settings the budget and threads; {@link SearchSettings#DEFAULT} for the {@code optimize}
     *     command
     */
    public CapacityCostProblem(CaexModels models, Evaluator evaluator, SearchSettings settings) {
        this.models = Objects.requireNonNull(models, "models");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    /**
     * Runs the search on {@code catalogueModel}, which is only read.
     *
     * @param catalogueModel a valid model with catalogue (lifted or given; bound or not)
     * @param seed the seed of every random choice of the search
     * @return the final population (see the class comment)
     * @throws IllegalStateException if the translator or the public transformation rejects a
     *     layout-coherent candidate (the rules keep the public checks satisfied, FR-018, so this is a
     *     defect, not a search outcome)
     */
    public List<FrontBuilder.Member> search(Resource catalogueModel, long seed) {
        return search(catalogueModel, seed, null);
    }

    /**
     * {@link #search(Resource, long)}, offering to {@code archive} every plant first met (FR-034):
     * its changing applications as in {@link #evaluated()}, its graph and its scores. The archive
     * does not change what the search does.
     *
     * @param catalogueModel a valid model with catalogue (lifted or given; bound or not; only read)
     * @param seed the seed of every random choice of the search
     * @param archive the archive of the plants that can be in the front, or {@code null}
     * @return the final population (see the class comment)
     */
    public List<FrontBuilder.Member> search(Resource catalogueModel, long seed, FrontBuilder.Archive archive) {
        this.archive = archive;
        try {
            return run(catalogueModel, seed);
        } finally {
            this.archive = null;
        }
    }

    private List<FrontBuilder.Member> run(Resource catalogueModel, long seed) {
        Resource start = models.copy(catalogueModel);
        CatalogueModels.bind(start);
        String startSignature = Canonicalizer.signature(start);
        try (PlantRules rules = new PlantRules(models);
                ParallelScoring parallel = new ParallelScoring(models, evaluator, settings.threads())) {
            ModuleManager manager = moduleManager(rules);
            PRNG.setSeed(seed);
            TransformationSearchOrchestration orchestration =
                    new InGraphOrchestration(manager, new EGraphImpl(start), settings.solutionLength());
            orchestration.setDeterministic(true);
            orchestration.setEqualityHelper(new SameElement());
            Scoring scoring = new Scoring(parallel);
            orchestration.setFitnessFunction(fitness(scoring));

            EvolutionaryAlgorithmFactory<TransformationSolution> moea =
                    orchestration.createEvolutionaryAlgorithmFactory(settings.population());
            TournamentSelection selection = new TournamentSelection(SearchSettings.TOURNAMENT_SIZE);
            IRegisteredAlgorithm<NSGAII> nsga2 = moea.createNSGAII(selection,
                    new OnePointCrossover(SearchSettings.CROSSOVER_PROBABILITY),
                    new TransformationPlaceholderMutation(SearchSettings.PLACEHOLDER_MUTATION_PROBABILITY),
                    new TransformationVariableMutation(orchestration.getSearchHelper(),
                            SearchSettings.VARIABLE_MUTATION_PROBABILITY));
            orchestration.addAlgorithm(SearchSettings.ALGORITHM, nsga2);
            evaluated.clear();
            NSGAII algorithm = generationWise(nsga2.createAlgorithm(), selection, scoring);
            algorithm.run(settings.maxEvaluations());
            if (!startSignature.equals(Canonicalizer.signature(start))) {
                throw new IllegalStateException("the search changed its start graph");
            }

            List<FrontBuilder.Member> members = new ArrayList<>();
            boolean done = false;
            try {
                for (Solution solution : algorithm.getPopulation()) {
                    members.add(member((TransformationSolution) solution));
                }
                done = true;
                return members;
            } finally {
                if (!done) {
                    members.forEach(m -> models.discard(m.graph()));
                }
            }
        } finally {
            models.discard(start);
        }
    }

    /**
     * Every distinct plant the last {@link #search} evaluated (FR-033), in the order first met: its
     * signature, scores (from the search's cache, not evaluated again), the number of the evaluation
     * that first produced it (from 1; with the population size it gives the generation) and the
     * changing applications of that solution, with the canonical names of the plant. Empty before
     * the first search.
     */
    public List<EvaluatedPlant> evaluated() {
        return List.copyOf(evaluated.values());
    }

    // --- MOMoT set-up ----------------------------------------------------------------------------

    /** The units of {@link SearchSettings#UNITS} with the constant and fresh parameter values. */
    private static ModuleManager moduleManager(PlantRules rules) {
        Module module = rules.module();
        ModuleManager manager = new ModuleManager();
        manager.addModule(module);
        for (Unit unit : List.copyOf(module.getUnits())) {
            if (!SearchSettings.UNITS.contains(unit.getName())) {
                manager.removeUnit(unit);
            }
        }
        FreshSource fresh = new FreshSource(rules);
        for (String unitName : SearchSettings.UNITS) {
            Unit unit = module.getUnit(unitName);
            if (unit == null) {
                throw new IllegalStateException("plant.henshin has no unit '" + unitName + "'");
            }
            for (Parameter p : unit.getParameters()) {
                String constant = rules.constantValues().get(p.getName());
                IParameterValue<?> value = constant != null ? new FixValue<>(constant)
                        : PlantRules.FRESH.contains(p.getName()) ? new FreshValue(fresh, unitName, p.getName())
                        : null;
                if (value != null && !manager.setParameterValue(p, value)) {
                    throw new IllegalStateException("MOMoT does not take a value for " + unitName + "." + p.getName());
                }
            }
        }
        return manager;
    }

    /**
     * MOMoT's orchestration with an engine that (1) finds no match when a node bound before
     * matching is not in the graph being transformed and (2) returns the matches in a random order
     * drawn from MOEA's seeded {@link PRNG}.
     *
     * <p>(2): MOMoT's {@code SearchHelper} picks a random unit, then takes the <em>first</em> match.
     * Henshin's matcher either shuffles its candidates with an unseeded {@code Random} (not
     * reproducible, FR-003) or, deterministic, always gives the same first match (the same resource
     * and step every time: the search would never reach most of the plant). Here Henshin enumerates
     * every match deterministically and the seeded PRNG orders them.
     *
     * <p>(1):
     * <p>After a crossover, an application can name a node its new sequence never creates (a twin
     * added by an application left in the other parent): {@link SameElement} finds nothing in the
     * copy, the node stays the one of another graph, and Henshin would apply the rule there, changing
     * another candidate's graph. Here the application fails instead, as an application without a
     * match does, and MOMoT's repairer turns it into a placeholder.
     */
    private static final class InGraphOrchestration extends TransformationSearchOrchestration {

        /**
         * No match, as Henshin's own match iterator reports it: {@code hasNext()} false and
         * {@code next()} {@code null} (its {@code RuleApplicationImpl} calls {@code next()} directly).
         */
        private static final Iterable<Match> NO_MATCH = () -> new Iterator<>() {
            @Override
            public boolean hasNext() {
                return false;
            }

            @Override
            public Match next() {
                return null;
            }
        };

        InGraphOrchestration(ModuleManager manager, EGraph graph, int solutionLength) {
            super(manager, graph, solutionLength);
        }

        @Override
        protected MomotEngine createEngine() {
            return new MomotEngine(true, getGlobalJavaImports().toArray(new String[0])) {
                @Override
                public Iterable<Match> findMatches(Rule rule, EGraph graph, Match partialMatch) {
                    if (partialMatch != null) {
                        for (EObject target : partialMatch.getNodeTargets()) {
                            if (!graph.contains(target)) {
                                return NO_MATCH;
                            }
                        }
                    }
                    List<Match> matches = new ArrayList<>();
                    super.findMatches(rule, graph, partialMatch).forEach(matches::add);
                    if (matches.isEmpty()) {
                        return NO_MATCH;
                    }
                    PRNG.shuffle(matches);
                    return matches;
                }
            };
        }
    }

    /**
     * The same element in another copy of the plant: same class and same {@code ID} (resources and
     * steps, the node parameters {@code r}, {@code r2}, {@code t}, {@code s}), or, for an element
     * without {@code ID} (the catalogue classes {@code c}, {@code c2}), same name in a container of
     * the same name.
     *
     * <p>MOMoT re-executes a solution on a fresh copy of the start graph and re-binds each node
     * parameter to the element of the copy its helper calls equal. Its default helper is identity,
     * which finds nothing in a copy: the application then ran on the nodes of the graph it was first
     * matched in, changing that graph instead of the copy.
     */
    private static final class SameElement implements IEObjectEqualityHelper {
        @Override
        public boolean equals(EObject a, EObject b) {
            if (a == b) {
                return true;
            }
            if (a == null || b == null || a.eClass() != b.eClass()) {
                return false;
            }
            Object id = feature(a, "iD");
            if (id != null) {
                return id.equals(feature(b, "iD"));
            }
            Object name = feature(a, "name");
            return name != null && name.equals(feature(b, "name")) && a.eContainer() != null
                    && b.eContainer() != null
                    && Objects.equals(feature(a.eContainer(), "name"), feature(b.eContainer(), "name"));
        }

        private static Object feature(EObject e, String name) {
            EStructuralFeature f = e.eClass().getEStructuralFeature(name);
            return f == null ? null : e.eGet(f);
        }
    }

    /**
     * The NSGA-II of MOMoT's registered algorithm ({@code registered}: its problem, population,
     * archive, variation and initialization, and {@code selection}, which MOMoT was given), except
     * that a generation is evaluated in three passes (research.md R-16):
     *
     * <ol>
     *   <li>on the search thread, in population order, MOMoT evaluates each solution (repair,
     *       execution of its sequence on a copy of the start graph) while {@link Scoring} only
     *       requests the scores of its plant, giving placeholder values;
     *   <li>{@link ParallelScoring#computeRequested()} scores the requested plants on the pool;
     *   <li>on the search thread, in population order, MOEA evaluates each solution again (counted
     *       towards the budget), now with the scores of its plant.
     * </ol>
     *
     * <p>Everything that draws from MOEA's {@link PRNG} (MOMoT's execution, the match order of
     * {@link InGraphOrchestration}) stays on the search thread, in population order; only the
     * evaluation of plants, a function of the plant, runs on other threads. So the search does the
     * same with any number of threads. A plant that the third pass reaches without a score (its
     * sequence re-executed to another plant) is scored there, on the search thread.
     */
    private static NSGAII generationWise(NSGAII registered, TournamentSelection selection, Scoring scoring) {
        return new NSGAII(registered.getProblem(), registered.getInitialPopulationSize(), registered.getPopulation(),
                registered.getArchive(), selection, registered.getVariation(), registered.getInitialization()) {
            @Override
            public void evaluateAll(Iterable<Solution> solutions) {
                List<Solution> generation = new ArrayList<>();
                solutions.forEach(generation::add);
                scoring.requestOnly(true);
                try {
                    for (Solution s : generation) {
                        getProblem().evaluate(s);
                    }
                } finally {
                    scoring.requestOnly(false);
                }
                scoring.computeRequested();
                try {
                    for (Solution s : generation) {
                        scoring.evaluation(getNumberOfEvaluations() + 1);
                        evaluate(s);
                    }
                } finally {
                    scoring.evaluation(EvaluatedPlant.NOT_SEARCHED);
                }
            }
        };
    }

    /** Objectives {@code maxU} and {@code cost}, constraint layout + utilization violation. */
    private static IEGraphMultiDimensionalFitnessFunction fitness(Scoring scoring) {
        IEGraphMultiDimensionalFitnessFunction fitness = new EGraphMultiDimensionalFitnessFunction();
        fitness.addObjective(dimension("maxU", scoring, Scores::maxUtilization));
        fitness.addObjective(dimension("cost", scoring, Scores::cost));
        fitness.addConstraint(dimension("violation", scoring,
                s -> s.layoutViolations() + s.utilizationViolation()));
        fitness.setSolutionRepairer(new TransformationPlaceholderRepairer());
        return fitness;
    }

    private static AbstractEGraphFitnessDimension dimension(String name, Scoring scoring,
            ToDoubleFunction<Scores> value) {
        return new AbstractEGraphFitnessDimension(name, FunctionType.Minimum) {
            @Override
            protected double internalEvaluate(TransformationSolution solution) {
                Scores scores = scoring.scores(solution);
                // While only requesting (first pass of generationWise) the value is a placeholder,
                // overwritten by the third pass before MOEA reads it.
                return scores == null ? 0.0 : value.applyAsDouble(scores);
            }
        };
    }

    /**
     * The scores of a solution's resulting graph, from {@link ParallelScoring}. The dimensions of one
     * solution are evaluated one after the other on the same graph, so the last graph's scores are
     * kept.
     *
     * <p>During a counted evaluation ({@link #evaluation(int)}), a plant met for the first time is
     * recorded in {@link CapacityCostProblem#evaluated} with the number of that evaluation and the
     * changing applications of its solution (FR-033).
     */
    private final class Scoring {
        private final ParallelScoring parallel;
        private boolean requestOnly;
        private int evaluation = EvaluatedPlant.NOT_SEARCHED;
        private EGraph lastGraph;
        private Scores lastScores;

        Scoring(ParallelScoring parallel) {
            this.parallel = parallel;
        }

        /**
         * The number, from 1, of the evaluation MOEA counts next; {@link EvaluatedPlant#NOT_SEARCHED}
         * outside the counted pass.
         */
        void evaluation(int number) {
            evaluation = number;
        }

        /** While on, {@link #scores} requests the plant's scores and returns {@code null}. */
        void requestOnly(boolean on) {
            requestOnly = on;
            lastGraph = null;
            lastScores = null;
        }

        void computeRequested() {
            parallel.computeRequested();
        }

        Scores scores(TransformationSolution solution) {
            EGraph graph = solution.execute();
            if (graph != lastGraph) {
                if (requestOnly) {
                    parallel.request(graph.getRoots());
                } else {
                    ParallelScoring.Scored scored = parallel.scored(graph.getRoots());
                    lastScores = scored.scores();
                    if (evaluation != EvaluatedPlant.NOT_SEARCHED && !evaluated.containsKey(scored.signature())) {
                        record(scored, solution, graph);
                    }
                }
                lastGraph = graph;
            }
            return requestOnly ? null : lastScores;
        }

        private void record(ParallelScoring.Scored scored, TransformationSolution solution, EGraph graph) {
            Resource copy = models.copy(graph.getRoots());
            try {
                List<RuleApplication> sequence = FrontBuilder.changing(sequence(solution, copy));
                evaluated.put(scored.signature(),
                        new EvaluatedPlant(scored.signature(), scored.scores(), evaluation, sequence));
                if (archive != null) {
                    archive.offer(sequence, copy, scored.scores());
                }
            } finally {
                models.discard(copy);
            }
        }
    }

    /**
     * The fresh values of every application: one set of {@link PlantRules#freshValues(String)} per
     * application of a unit, handed out parameter by parameter (MOMoT asks for each parameter once
     * per application, in any order).
     */
    private static final class FreshSource {
        private final PlantRules rules;
        private final Map<String, Map<String, Object>> pending = new HashMap<>();

        FreshSource(PlantRules rules) {
            this.rules = rules;
        }

        Object next(String unit, String parameter) {
            Map<String, Object> values = pending.get(unit);
            if (values == null || !values.containsKey(parameter)) {
                values = new HashMap<>(rules.freshValues(unit));
                pending.put(unit, values);
            }
            return values.remove(parameter);
        }
    }

    /** A fresh parameter as a MOMoT parameter value. */
    private static final class FreshValue implements IParameterValue<Object> {
        private final FreshSource source;
        private final String unit;
        private final String parameter;

        FreshValue(FreshSource source, String unit, String parameter) {
            this.source = source;
            this.unit = unit;
            this.parameter = parameter;
        }

        @Override
        public Object getInitialValue() {
            return nextValue();
        }

        @Override
        public Object nextValue() {
            return source.next(unit, parameter);
        }
    }

    // --- result ----------------------------------------------------------------------------------

    /** The member of a solution: its resulting graph and its changing applications, canonical names. */
    private FrontBuilder.Member member(TransformationSolution solution) {
        EGraph result = solution.execute();
        Resource graph = models.copy(result.getRoots());
        try {
            return new FrontBuilder.Member(sequence(solution, graph), graph);
        } catch (RuntimeException e) {
            models.discard(graph);
            throw e;
        }
    }

    /** The changing applications of {@code solution}, named as in the canonical model of {@code graph}. */
    private List<RuleApplication> sequence(TransformationSolution solution, Resource graph) {
        Map<String, String> inputNamesById = new HashMap<>();
        for (EObject r : CatalogueModels.resources(graph)) {
            if (!CatalogueModels.isTwin(r)) {
                inputNamesById.put(String.valueOf(CatalogueModels.get(r, "iD")), CatalogueModels.name(r));
            }
        }
        Resource canonical = models.copy(graph);
        Map<String, String> canonicalNames;
        try {
            canonicalNames = Canonicalizer.canonicalize(canonical);
        } finally {
            models.discard(canonical);
        }

        // Provisional names (the graph's), then renamed: a surviving twin to its canonical name, a
        // removed twin to "<origin> (removed twin)".
        Map<String, String> originOfTwin = new HashMap<>();
        List<RuleApplication> provisional = new ArrayList<>();
        for (ITransformationVariable v : solution.getVariables()) {
            if (v instanceof IPlaceholderVariable || !v.isExecuted()) {
                continue;
            }
            RuleApplication application = application(v, inputNamesById);
            if (application.rule().equals("addTwin")) {
                originOfTwin.put(application.parameters().get("twin"),
                        inputNamesById.get(string(value(v, "origin"))));
            }
            provisional.add(application);
        }
        List<RuleApplication> sequence = new ArrayList<>();
        for (RuleApplication application : provisional) {
            Set<String> names = RESOURCE_PARAMETERS.get(application.rule());
            Map<String, String> parameters = new LinkedHashMap<>();
            application.parameters().forEach((name, value) -> parameters.put(name,
                    names.contains(name) ? display(value, canonicalNames, originOfTwin) : value));
            sequence.add(new RuleApplication(application.rule(), parameters));
        }
        return sequence;
    }

    private static String display(String name, Map<String, String> canonicalNames, Map<String, String> originOfTwin) {
        String canonical = canonicalNames.get(name);
        if (canonical != null) {
            return canonical;
        }
        String origin = originOfTwin.get(name);
        return origin != null ? RuleApplication.removedTwin(origin) : name;
    }

    /** An executed application with the names of the graph it ran on (twins: provisional names). */
    private static RuleApplication application(ITransformationVariable v, Map<String, String> inputNamesById) {
        String unit = v.getUnit().getName();
        String rule = REPORTED.get(unit);
        if (rule == null) {
            throw new IllegalStateException("unit '" + unit + "' is not offered to the search");
        }
        return switch (rule) {
            case "addTwin" -> RuleApplication.addTwin(name(value(v, "r")), string(value(v, "tName")));
            case "removeTwin" -> RuleApplication.removeTwin(name(value(v, "t")),
                    inputNamesById.get(string(value(v, "origin"))));
            case "reassignStep" -> RuleApplication.reassignStep(name(value(v, "s")), name(value(v, "r")),
                    name(value(v, "r2")));
            default -> RuleApplication.swapModel(name(value(v, "r")), name(value(v, "c")), name(value(v, "c2")));
        };
    }

    /** The value of a parameter of an executed application: from its result match, else as given. */
    private static Object value(ITransformationVariable v, String parameter) {
        Parameter p = v.getUnit().getParameter(parameter);
        if (p == null) {
            throw new IllegalStateException("unit '" + v.getUnit().getName() + "' has no parameter '" + parameter + "'");
        }
        Object value = v.getResultParameterValue(p);
        if (value == null) {
            value = v.getParameterValue(p);
        }
        if (value == null) {
            throw new IllegalStateException("no value of " + v.getUnit().getName() + "." + parameter);
        }
        return value;
    }

    private static String name(Object node) {
        if (!(node instanceof EObject e)) {
            throw new IllegalStateException("not a model element: " + node);
        }
        return CatalogueModels.name(e);
    }

    private static String string(Object value) {
        return String.valueOf(value).strip();
    }
}
