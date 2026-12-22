// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.momot.plant.evaluate.CatalogueCost;
import org.momot.plant.evaluate.Evaluator;
import org.momot.plant.evaluate.Scores;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.rules.PlantRules;

/**
 * Builds the Pareto front from the candidates of a search (research.md R-12, FR-021, FR-028, FR-034,
 * A-9). The candidates are every plant the search evaluated that can be in the front, as kept by an
 * {@link Archive} while the search runs, not only its final population (FR-034, T040):
 *
 * <ol>
 *   <li>placeholders ({@code null} entries) and no-op applications ({@code reassignStep} or
 *       {@code swapModel} whose {@code from} equals its {@code to}) are dropped from every sequence;
 *   <li>only feasible candidates are kept (FR-021);
 *   <li><b>idle twins</b> (a twin no step runs on) are pruned: {@code removeTwin} is applied to each,
 *       in document order, on a copy of the candidate's graph, through {@link PlantRules}; the result
 *       is re-evaluated and replaces the candidate (same {@code maxU}, lower cost). The sequence gets
 *       one {@code removeTwin(twin=<origin> (removed twin), stepsTo=<origin>)} per pruned twin, and
 *       its names are those of the pruned canonical model: a pruned twin is shown as
 *       {@link RuleApplication#removedTwin(String)}, the remaining twins with their new numbers;
 *   <li>every sequence is <b>shortened</b> (FR-028): for each {@code addTwin}, in order, it is dropped
 *       together with the later applications that name the twin it created (and, transitively, the
 *       twins they created); the shortened sequence is replayed on a copy of the start through
 *       {@link PlantRules}, and the drop is kept if the replayed plant has the candidate's canonical
 *       signature. An {@code addTwin} whose resource is a twin the sequence later removes is, when the
 *       drop is not kept, replaced by the {@code addTwin} of the twin's input origin if the replayed
 *       plant keeps the signature (so the removed twin can then be dropped). This repeats until
 *       nothing changes. So a twin added and later removed with no effect on the plant is not written;
 *   <li>candidates that are the same plant (equal canonical signature) are kept once: the shortest
 *       sequence, then the first given;
 *   <li>the non-dominated set on ({@code maxU}, {@code cost}), both minimized, is kept (of plants
 *       with the same {@code maxU} and cost, the first given, FR-034) and sorted by cost, then by
 *       {@code maxU}, then in the given order.
 * </ol>
 *
 * <p>The start model, when feasible, is a candidate like the others with the empty sequence
 * ({@link Member#start(Resource)}). The names of a sequence resolve on the start as follows: a
 * resource of the (canonicalized) start by its name; a twin by the name its {@code addTwin} gave it, the latest one added
 * and not yet removed when several share a name (two removed twins of the same origin). The given
 * graphs are only read. The {@link Candidate}s returned
 * hold the canonical models with catalogue of the {@link Evaluator}: they belong to it, as its
 * {@link Evaluator.Evaluation}s do. Not thread-safe (the evaluator and the rules are not).
 */
public final class FrontBuilder {

    /**
     * A candidate of the search: its rule sequence and its model with catalogue graph.
     *
     * @param sequence the applied rule applications, in order, with the names of the canonical model
     *     of {@code graph}; a {@code null} entry is a placeholder (copied, unmodifiable)
     * @param graph the model with catalogue the sequence led to (bound or not; only read)
     */
    public record Member(List<RuleApplication> sequence, Resource graph) {

        /** Checks the graph and copies the sequence, placeholders included. */
        public Member {
            Objects.requireNonNull(sequence, "sequence");
            Objects.requireNonNull(graph, "graph");
            sequence = Collections.unmodifiableList(new ArrayList<>(sequence));
        }

        /** The start model as a candidate: the empty sequence. */
        public static Member start(Resource graph) {
            return new Member(List.of(), graph);
        }
    }

    /**
     * The plants of a search that can be in its front (FR-034): every feasible plant offered, in the
     * order offered (the order the search first met them), as long as no plant offered dominates it
     * on ({@code maxU}, {@code cost}), nor has the same {@code maxU} and cost and was offered earlier.
     * The cost compared is the one the plant has once its idle twins are removed, as
     * {@link FrontBuilder#build} removes them (same {@code maxU}, A-9); it is read from the catalogue
     * ({@link CatalogueCost}), so no plant is evaluated again. Hence {@code build(start, members())}
     * is the front of every plant offered, without keeping the graph of every plant the search met.
     *
     * <p>The archive holds copies of the offered graphs; {@link #close()} discards them. Not
     * thread-safe.
     */
    public static final class Archive implements AutoCloseable {

        private record Entry(Member member, double maxUtilization, double cost) {
        }

        private final CaexModels models;
        private final List<Entry> entries = new ArrayList<>();

        /** An empty archive of plants of {@code models}. */
        public Archive(CaexModels models) {
            this.models = Objects.requireNonNull(models, "models");
        }

        /**
         * Offers a plant the search met for the first time.
         *
         * @param sequence its changing rule applications (as recorded for {@code candidates.csv})
         * @param graph its model with catalogue (bound or not; only read: a copy is kept)
         * @param scores its scores
         * @return whether it was kept: feasible, and neither dominated by nor equal on
         *     ({@code maxU}, {@code cost}) to a plant offered before; the archived plants it dominates
         *     are dropped
         */
        public boolean offer(List<RuleApplication> sequence, Resource graph, Scores scores) {
            Objects.requireNonNull(sequence, "sequence");
            Objects.requireNonNull(graph, "graph");
            if (!scores.feasible()) {
                return false;
            }
            double maxU = scores.maxUtilization();
            double cost = idleTwins(graph).isEmpty() ? scores.cost() : costWithoutIdleTwins(graph);
            for (Entry e : entries) {
                if (e.maxUtilization() <= maxU && e.cost() <= cost) {
                    return false;
                }
            }
            for (var it = entries.iterator(); it.hasNext();) {
                Entry e = it.next();
                if (maxU <= e.maxUtilization() && cost <= e.cost()) {
                    models.discard(e.member().graph());
                    it.remove();
                }
            }
            Resource copy = models.copy(graph);
            try {
                entries.add(new Entry(new Member(sequence, copy), maxU, cost));
            } catch (RuntimeException e) {
                models.discard(copy);
                throw e;
            }
            return true;
        }

        /** The archived plants, in the order offered; their graphs belong to the archive. */
        public List<Member> members() {
            return entries.stream().map(Entry::member).toList();
        }

        /** Discards the graphs of the archived plants and empties the archive. */
        @Override
        public void close() {
            entries.forEach(e -> models.discard(e.member().graph()));
            entries.clear();
        }

        /**
         * The catalogue cost of a copy of {@code graph} without its idle twins, summed over the
         * canonical model as {@link Evaluator#evaluate} sums it, so that the archive and
         * {@link FrontBuilder#build} compare the same doubles.
         */
        private double costWithoutIdleTwins(Resource graph) {
            Resource copy = models.copy(graph);
            try {
                idleTwins(copy).forEach(EcoreUtil::remove);
                Evaluator.canonicalize(copy);
                return CatalogueCost.cost(copy);
            } finally {
                models.discard(copy);
            }
        }
    }

    /** The parameters of each reported rule whose value is a resource name. */
    private static final Map<String, Set<String>> RESOURCE_PARAMETERS = Map.of(
            "addTwin", Set.of("resource", "twin"),
            "removeTwin", Set.of("twin", "stepsTo"),
            "reassignStep", Set.of("from", "to"),
            "swapModel", Set.of("resource"));

    /** Front order: cost, then {@code maxU} (a stable sort keeps the given order on ties). */
    private static final Comparator<Candidate> FRONT_ORDER = Comparator
            .comparingDouble((Candidate c) -> c.scores().cost())
            .thenComparingDouble(c -> c.scores().maxUtilization());

    private final CaexModels models;
    private final PlantRules rules;
    private final Evaluator evaluator;

    /**
     * A builder on the models, rules and evaluator of one input model.
     *
     * @param models the models the graphs belong to
     * @param rules the rules applied to prune idle twins
     * @param evaluator the evaluator of the candidates (its cache serves the search's evaluations)
     */
    public FrontBuilder(CaexModels models, PlantRules rules, Evaluator evaluator) {
        this.models = Objects.requireNonNull(models, "models");
        this.rules = Objects.requireNonNull(rules, "rules");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
    }

    /**
     * The front of {@code members}: feasible, without idle twins, with shortened sequences, one per
     * plant, non-dominated, sorted by cost then {@code maxU}. Empty when no member is feasible.
     *
     * @param start the model with catalogue the sequences start from (bound or not; only read)
     * @param members the candidates
     * @throws Evaluator.EvaluationException if the translator or the public transformation rejects a
     *     member or a pruned member
     */
    public List<Candidate> build(Resource start, List<Member> members) throws Evaluator.EvaluationException {
        Objects.requireNonNull(start, "start");
        List<Candidate> feasible = new ArrayList<>();
        for (Member member : members) {
            List<RuleApplication> sequence = changing(member.sequence());
            Evaluator.Evaluation evaluation = evaluator.evaluate(member.graph());
            if (!evaluation.scores().feasible()) {
                continue;
            }
            Candidate candidate = idleTwins(member.graph()).isEmpty()
                    ? candidate(evaluation, sequence)
                    : pruned(member.graph(), sequence);
            if (candidate.scores().feasible()) {
                feasible.add(new Candidate(candidate.catalogueModel(), candidate.signature(),
                        shortened(start, candidate.sequence(), candidate.signature()), candidate.scores()));
            }
        }
        List<Candidate> front = nonDominated(oncePerPlant(feasible));
        front.sort(FRONT_ORDER);
        return front;
    }

    // --- steps -----------------------------------------------------------------------------------

    /** The sequence without placeholders and no-op applications (FR-028). */
    static List<RuleApplication> changing(List<RuleApplication> sequence) {
        List<RuleApplication> kept = new ArrayList<>();
        for (RuleApplication application : sequence) {
            if (application != null && !isNoOp(application)) {
                kept.add(application);
            }
        }
        return kept;
    }

    private static boolean isNoOp(RuleApplication application) {
        Map<String, String> p = application.parameters();
        return switch (application.rule()) {
            case "reassignStep", "swapModel" -> p.get("from").equals(p.get("to"));
            default -> false;
        };
    }

    /**
     * Removes every idle twin of a copy of {@code graph}, evaluates the result and renames the
     * sequence to the pruned canonical model, with one {@code removeTwin} appended per pruned twin.
     */
    private Candidate pruned(Resource graph, List<RuleApplication> sequence) throws Evaluator.EvaluationException {
        List<String> oldNames = canonicalTwinNames(graph);
        Resource copy = models.copy(graph);
        try {
            List<EObject> twins = twins(copy);
            List<EObject> idle = idleTwins(copy);
            List<String> origins = new ArrayList<>();
            for (EObject twin : idle) {
                origins.add(CatalogueModels.name(origin(copy, twin)));
            }
            for (EObject twin : idle) {
                if (!rules.apply("removeTwin", new EGraphImpl(copy), Map.of("t", twin))) {
                    throw new IllegalStateException("removeTwin did not apply to the idle twin " + CatalogueModels.name(twin));
                }
            }
            List<String> newNames = canonicalTwinNames(copy);

            Map<String, String> renaming = new HashMap<>();
            int survivor = 0;
            for (int i = 0; i < twins.size(); i++) {
                int pruned = idle.indexOf(twins.get(i));
                renaming.put(oldNames.get(i), pruned >= 0
                        ? RuleApplication.removedTwin(origins.get(pruned))
                        : newNames.get(survivor++));
            }
            List<RuleApplication> renamed = new ArrayList<>();
            for (RuleApplication application : sequence) {
                renamed.add(rename(application, renaming));
            }
            for (String origin : origins) {
                renamed.add(RuleApplication.removeTwin(RuleApplication.removedTwin(origin), origin));
            }
            return candidate(evaluator.evaluate(copy), renamed);
        } finally {
            models.discard(copy);
        }
    }

    /**
     * {@code sequence} shortened as the front's sequences are (step 4 of the class comment): the
     * {@code addTwin}s that do not change the plant {@code sequence} leads to from {@code start} are
     * dropped with the applications that name their twins. The models are only read.
     *
     * @param start the model with catalogue the sequence starts from (bound or not)
     * @param sequence changing applications with the names of the canonical plant they lead to
     * @return the shortened sequence; {@code sequence} itself if it does not replay on {@code start}
     */
    public List<RuleApplication> shortened(Resource start, List<RuleApplication> sequence) {
        String signature = replay(start, sequence, twinReferences(sequence));
        return signature == null ? List.copyOf(sequence) : shortened(start, sequence, signature);
    }

    /**
     * {@code sequence} without the {@code addTwin}s (and the later applications naming their twins)
     * that do not change the plant: see the class comment. {@code signature} is the plant's.
     */
    private List<RuleApplication> shortened(Resource start, List<RuleApplication> sequence, String signature) {
        List<RuleApplication> current = sequence;
        boolean changed = true;
        while (changed) {
            changed = false;
            List<Map<String, Integer>> twins = twinReferences(current);
            for (int i = 0; i < current.size() && !changed; i++) {
                if (!current.get(i).rule().equals("addTwin")) {
                    continue;
                }
                List<RuleApplication> shorter = withoutTwin(current, twins, i);
                if (signature.equals(replay(start, shorter, twinReferences(shorter)))) {
                    current = shorter;
                    changed = true;
                    continue;
                }
                // A twin of a twin the sequence later removes: the removed twin cannot be dropped
                // while this addTwin names it. The same addTwin of the input origin frees it, when
                // it leads to the same plant (it is kept if so; the drop is tried again).
                Integer copied = twins.get(i).get("resource");
                if (copied != null && removedLater(current, twins, copied, i)) {
                    List<RuleApplication> rewritten = new ArrayList<>(current);
                    rewritten.set(i, RuleApplication.addTwin(inputOrigin(current, twins, copied),
                            current.get(i).parameters().get("twin")));
                    if (signature.equals(replay(start, rewritten, twinReferences(rewritten)))) {
                        current = rewritten;
                        changed = true;
                    }
                }
            }
        }
        return current;
    }

    /** Whether an application after {@code after} is the {@code removeTwin} of the twin added at {@code twin}. */
    private static boolean removedLater(List<RuleApplication> sequence, List<Map<String, Integer>> twins, int twin,
            int after) {
        for (int j = after + 1; j < sequence.size(); j++) {
            if (sequence.get(j).rule().equals("removeTwin") && Integer.valueOf(twin).equals(twins.get(j).get("twin"))) {
                return true;
            }
        }
        return false;
    }

    /** The input resource the twin added at {@code twin} descends from, through its {@code addTwin}s. */
    private static String inputOrigin(List<RuleApplication> sequence, List<Map<String, Integer>> twins, int twin) {
        int k = twin;
        while (twins.get(k).get("resource") != null) {
            k = twins.get(k).get("resource");
        }
        return sequence.get(k).parameters().get("resource");
    }

    /**
     * For each application of {@code sequence}, its resource parameters that name a twin added
     * earlier in the sequence, mapped to the index of that {@code addTwin} (the twin's identity).
     * A name resolves to the latest twin of that name added and not yet removed; a parameter
     * without such a twin names an input resource and is left out.
     */
    static List<Map<String, Integer>> twinReferences(List<RuleApplication> sequence) {
        Map<String, List<Integer>> alive = new HashMap<>();
        List<Map<String, Integer>> references = new ArrayList<>();
        for (int j = 0; j < sequence.size(); j++) {
            RuleApplication application = sequence.get(j);
            boolean adds = application.rule().equals("addTwin");
            Set<String> resourceParameters = RESOURCE_PARAMETERS.getOrDefault(application.rule(), Set.of());
            Map<String, Integer> named = new LinkedHashMap<>();
            application.parameters().forEach((name, value) -> {
                List<Integer> twins = alive.get(value);
                if (resourceParameters.contains(name) && !(adds && name.equals("twin"))
                        && twins != null && !twins.isEmpty()) {
                    named.put(name, twins.get(twins.size() - 1));
                }
            });
            if (adds) {
                alive.computeIfAbsent(application.parameters().get("twin"), k -> new ArrayList<>()).add(j);
            } else if (application.rule().equals("removeTwin") && named.containsKey("twin")) {
                alive.get(application.parameters().get("twin")).remove(named.get("twin"));
            }
            references.add(named);
        }
        return references;
    }

    /**
     * {@code sequence} without its {@code addTwin} at {@code index} and the later applications that
     * name a dropped twin (an {@code addTwin} of a dropped twin drops its own twin too).
     */
    private static List<RuleApplication> withoutTwin(List<RuleApplication> sequence,
            List<Map<String, Integer>> twins, int index) {
        Set<Integer> dropped = new HashSet<>(Set.of(index));
        List<RuleApplication> kept = new ArrayList<>(sequence.subList(0, index));
        for (int j = index + 1; j < sequence.size(); j++) {
            if (twins.get(j).values().stream().anyMatch(dropped::contains)) {
                if (sequence.get(j).rule().equals("addTwin")) {
                    dropped.add(j);
                }
            } else {
                kept.add(sequence.get(j));
            }
        }
        return kept;
    }

    /**
     * The canonical signature of the plant {@code sequence} leads to from a copy of {@code start}, or
     * {@code null} if an application names nothing in the plant or finds no match.
     */
    private String replay(Resource start, List<RuleApplication> sequence, List<Map<String, Integer>> twins) {
        Resource copy = models.copy(start);
        try {
            // A given start may hold twins: the sequence names them canonically.
            Canonicalizer.canonicalize(copy);
            CatalogueModels.bind(copy);
            Map<Integer, EObject> added = new HashMap<>();
            for (int j = 0; j < sequence.size(); j++) {
                if (!replayOne(copy, sequence.get(j), twins.get(j), added, j)) {
                    return null;
                }
            }
            return Evaluator.canonicalize(copy);
        } finally {
            models.discard(copy);
        }
    }

    /** Applies one reported application to {@code model}; whether it applied. */
    private boolean replayOne(Resource model, RuleApplication application, Map<String, Integer> twins,
            Map<Integer, EObject> added, int index) {
        Map<String, String> p = application.parameters();
        switch (application.rule()) {
            case "addTwin" -> {
                EObject r = resource(model, p.get("resource"), twins.get("resource"), added);
                if (r == null) {
                    return false;
                }
                Set<EObject> before = new HashSet<>(CatalogueModels.resources(model));
                String rule = CatalogueModels.isTwin(r) ? "addTwinOfTwin" : "addTwinOfInput";
                if (!rules.apply(rule, new EGraphImpl(model), Map.of("r", r))) {
                    return false;
                }
                List<EObject> created = new ArrayList<>(CatalogueModels.resources(model));
                created.removeAll(before);
                if (created.size() != 1) {
                    return false;
                }
                added.put(index, created.get(0));
                return true;
            }
            case "removeTwin" -> {
                EObject t = resource(model, p.get("twin"), twins.get("twin"), added);
                return t != null && CatalogueModels.isTwin(t)
                        && rules.apply("removeTwin", new EGraphImpl(model), Map.of("t", t));
            }
            case "reassignStep" -> {
                EObject s = named(CatalogueModels.steps(model), p.get("step"));
                EObject r = resource(model, p.get("from"), twins.get("from"), added);
                EObject r2 = resource(model, p.get("to"), twins.get("to"), added);
                if (s == null || r == null || r2 == null) {
                    return false;
                }
                Map<String, Object> nodes = Map.of("s", s, "r", r, "r2", r2);
                return rules.apply("reassignStepSameClass", new EGraphImpl(model), nodes)
                        || rules.apply("reassignStepOtherClass", new EGraphImpl(model), nodes);
            }
            case "swapModel" -> {
                EObject r = resource(model, p.get("resource"), twins.get("resource"), added);
                List<EObject> classes = CatalogueModels.list(CatalogueModels.catalogue(model), "systemUnitClass");
                EObject c = named(classes, p.get("from"));
                EObject c2 = named(classes, p.get("to"));
                return r != null && c != null && c2 != null
                        && rules.apply("swapModel", new EGraphImpl(model), Map.of("r", r, "c", c, "c2", c2));
            }
            default -> throw new IllegalArgumentException("unknown rule '" + application.rule() + "'");
        }
    }

    /**
     * The resource a parameter names: the twin added by the application at {@code twin} if not
     * {@code null} (and still in the model), else the resource of the start (an input resource or a
     * twin the start already had) called {@code name}.
     */
    private static EObject resource(Resource model, String name, Integer twin, Map<Integer, EObject> added) {
        List<EObject> resources = CatalogueModels.resources(model);
        if (twin != null) {
            EObject t = added.get(twin);
            return t != null && resources.contains(t) ? t : null;
        }
        return named(resources.stream().filter(r -> !added.containsValue(r)).toList(), name);
    }

    /** The first element of {@code elements} called {@code name}, or {@code null}. */
    private static EObject named(List<EObject> elements, String name) {
        for (EObject e : elements) {
            if (name.equals(CatalogueModels.name(e))) {
                return e;
            }
        }
        return null;
    }

    /**
     * One candidate per signature: the shortest sequence, then the first given. The kept candidates
     * stay at their own place in the given order (the front's last tie-break).
     */
    private static List<Candidate> oncePerPlant(List<Candidate> candidates) {
        Map<String, Integer> keptIndex = new HashMap<>();
        for (int i = 0; i < candidates.size(); i++) {
            Candidate c = candidates.get(i);
            Integer k = keptIndex.get(c.signature());
            if (k == null || c.sequence().size() < candidates.get(k).sequence().size()) {
                keptIndex.put(c.signature(), i);
            }
        }
        List<Candidate> kept = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            if (keptIndex.get(candidates.get(i).signature()) == i) {
                kept.add(candidates.get(i));
            }
        }
        return kept;
    }

    /**
     * The candidates no other candidate dominates on ({@code maxU}, {@code cost}), in order; of
     * candidates with the same {@code maxU} and cost, the first given (FR-034).
     */
    private static List<Candidate> nonDominated(List<Candidate> candidates) {
        List<Candidate> kept = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            Scores c = candidates.get(i).scores();
            boolean dominated = false;
            for (int j = 0; j < candidates.size() && !dominated; j++) {
                Scores o = candidates.get(j).scores();
                dominated = dominates(o, c) || j < i && o.maxUtilization() == c.maxUtilization() && o.cost() == c.cost();
            }
            if (!dominated) {
                kept.add(candidates.get(i));
            }
        }
        return kept;
    }

    private static boolean dominates(Scores a, Scores b) {
        return a.maxUtilization() <= b.maxUtilization() && a.cost() <= b.cost()
                && (a.maxUtilization() < b.maxUtilization() || a.cost() < b.cost());
    }

    // --- helpers ---------------------------------------------------------------------------------

    private static Candidate candidate(Evaluator.Evaluation evaluation, List<RuleApplication> sequence) {
        return new Candidate(evaluation.catalogueModel(), evaluation.signature(), sequence, evaluation.scores());
    }

    /** {@code application} with every resource name found in {@code renaming} replaced. */
    private static RuleApplication rename(RuleApplication application, Map<String, String> renaming) {
        Set<String> resourceParameters = RESOURCE_PARAMETERS.getOrDefault(application.rule(), Set.of());
        Map<String, String> parameters = new LinkedHashMap<>();
        application.parameters().forEach((name, value) -> parameters.put(name,
                resourceParameters.contains(name) ? renaming.getOrDefault(value, value) : value));
        return new RuleApplication(application.rule(), parameters);
    }

    /** The canonical names of the twins of {@code model}, in document order (the model is not changed). */
    private List<String> canonicalTwinNames(Resource model) {
        Resource copy = models.copy(model);
        try {
            Canonicalizer.canonicalize(copy);
            List<String> names = new ArrayList<>();
            for (EObject twin : twins(copy)) {
                names.add(CatalogueModels.name(twin));
            }
            return names;
        } finally {
            models.discard(copy);
        }
    }

    /** The twins of {@code model}, in document order. */
    private static List<EObject> twins(Resource model) {
        List<EObject> found = new ArrayList<>();
        for (EObject r : CatalogueModels.resources(model)) {
            if (CatalogueModels.isTwin(r)) {
                found.add(r);
            }
        }
        return found;
    }

    /**
     * The twins of {@code model} whose {@code Exec} no link of the instance hierarchies reaches, in
     * document order (A-9).
     */
    static List<EObject> idleTwins(Resource model) {
        Set<String> reached = new HashSet<>();
        for (EObject hierarchy : CatalogueModels.list(CaexModels.caexFile(model), "instanceHierarchy")) {
            hierarchy.eAllContents().forEachRemaining(e -> {
                if (e.eClass().getName().equals("InternalLink") && CatalogueModels.get(e, "refPartnerSideB") != null) {
                    reached.add(CatalogueModels.get(e, "refPartnerSideB").toString());
                }
            });
        }
        List<EObject> idle = new ArrayList<>();
        for (EObject twin : twins(model)) {
            String exec = null;
            for (EObject iface : CatalogueModels.list(twin, "externalInterface")) {
                if ("Exec".equals(CatalogueModels.name(iface))) {
                    Object id = CatalogueModels.get(iface, "iD");
                    exec = id == null ? null : id.toString();
                }
            }
            if (exec == null || !reached.contains(exec)) {
                idle.add(twin);
            }
        }
        return idle;
    }

    /** The input resource a twin descends from: the one whose {@code ID} is its marker value. */
    private static EObject origin(Resource model, EObject twin) {
        EObject marker = CatalogueModels.attribute(twin, CatalogueModels.MARKER);
        Object value = marker == null ? null : CatalogueModels.get(marker, "value");
        String originId = value == null ? "" : value.toString().strip();
        for (EObject r : CatalogueModels.resources(model)) {
            if (!CatalogueModels.isTwin(r) && originId.equals(CatalogueModels.get(r, "iD"))) {
                return r;
            }
        }
        throw new IllegalArgumentException("twin '" + CatalogueModels.name(twin) + "': attribute '" + CatalogueModels.MARKER
                + "' names '" + originId + "', which is no input resource");
    }
}
