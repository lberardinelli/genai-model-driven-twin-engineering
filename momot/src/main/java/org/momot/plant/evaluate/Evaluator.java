// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.evaluate;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.Canonicalizer;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.translate.Translator;

/**
 * Scores a candidate plant (data-model.md "State of a candidate", research.md R-10, R-11):
 *
 * <pre>
 *   model with catalogue (search graph, bound or not)
 *     --copy + Canonicalizer + unbind--> canonical model with catalogue, signature
 *     --cache hit on the signature?--> the cached evaluation
 *     --Constraints.layoutViolations--> [incoherent: not transformed, maxU = INCOHERENT_MAX_UTILIZATION]
 *     --Translator--> translated model --PmifTransformer (aml2pmif.etl)--> PMIF
 *     --JmvaWriter + JmtMva (JMT mva)--> JMT's measures --Constraints--> Scores
 * </pre>
 *
 * <p>Every performance measure comes from JMT's analytic solver (Principle IX); the
 * scores only combine JMT's results:
 *
 * <pre>
 *   U_k        = JMT's utilization of station k, summed over classes (scaled back when saturated)
 *   capacity   = 1 / max_k U_k
 *   T_w        = Σ_k JMT's residence time of class w at station k     (+∞ when saturated)
 *   T          = Σ_w λ_w · T_w / Σ_w λ_w                              (+∞ when saturated)
 *   cost       = CatalogueCost.cost(model with catalogue)
 * </pre>
 *
 * <p>Stations are in PMIF server order, products in PMIF workload order.
 *
 * <p>A layout-incoherent plant (FR-019) is not given to the public transformation, which would throw
 * on its first missing connector (R-10): its scores have {@code layoutViolations} = the number of
 * missing pairs, {@code maxUtilization} = {@value #INCOHERENT_MAX_UTILIZATION} (a large finite value,
 * so that the search can still compare it), {@code capacity = 1 / maxUtilization}, the cost of its
 * classes, an infinite sojourn, no station, {@code utilizationViolation = 0}, and are infeasible.
 *
 * <p><b>Cache</b> (R-11): evaluations are kept by the canonical signature of the plant
 * ({@link Canonicalizer#signature(Resource)}), so that an equal plant, however reached, is
 * transformed once. The signature covers the structure only (resources and their classes, step and
 * layout links), not the step {@code Work}, the catalogue or the arrival rates: one evaluator serves
 * the candidates of one input model. The {@link Evaluation}s returned, with their models, belong to this evaluator:
 * callers read them and must not change or discard their models; {@link #close()} discards them all.
 *
 * <p>Not thread-safe: one instance per thread (it uses a {@link Translator} and a
 * {@link PmifTransformer}, which are not; its {@link JmtMva} is).
 */
public final class Evaluator implements AutoCloseable {

    /**
     * {@code maxUtilization} of a layout-incoherent plant: the worst value of the objective, finite so
     * that the search can compare it (research.md R-10).
     */
    public static final double INCOHERENT_MAX_UTILIZATION = 1.0e6;

    /**
     * The evaluation of a plant.
     *
     * @param signature the canonical text of the plant (research.md R-6), the cache key
     * @param catalogueModel the canonical model with catalogue: a copy of the evaluated model, twins renamed, unbound
     * @param translated the translated canonical model ({@code ServiceTime} on every step), or
     *     {@code null} for a layout-incoherent plant, which is not translated
     * @param scores the scores (data-model.md §4)
     */
    public record Evaluation(String signature, Resource catalogueModel, Resource translated, Scores scores) {

        /** Checks that the signature, the model with catalogue and the scores are present. */
        public Evaluation {
            Objects.requireNonNull(signature, "signature");
            Objects.requireNonNull(catalogueModel, "catalogueModel");
            Objects.requireNonNull(scores, "scores");
        }
    }

    /**
     * The translator or the public transformation rejected a layout-coherent plant, or JMT failed on
     * it; the message is theirs, as is.
     */
    public static final class EvaluationException extends Exception {
        private static final long serialVersionUID = 1L;

        EvaluationException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final CaexModels models;
    private final Translator translator;
    private final PmifTransformer transformer;
    private final JmtMva jmt;
    private final Map<String, Evaluation> cache = new LinkedHashMap<>();
    private int transformations;
    private int cacheHits;

    /**
     * An evaluator on the models, translator script and public transformation of {@code models},
     * with JMT run by {@code jmt} (whose work folder holds the runs: there is no default under the
     * current directory).
     */
    public Evaluator(CaexModels models, JmtMva jmt) {
        this.models = models;
        this.translator = new Translator(models);
        this.transformer = new PmifTransformer(models);
        this.jmt = Objects.requireNonNull(jmt, "jmt");
    }

    /** The JMT runner of this evaluator (thread-safe: other evaluators of the same search share it). */
    public JmtMva jmt() {
        return jmt;
    }

    /**
     * Evaluates a model with catalogue, which is only read (it may be the search's bound graph).
     *
     * @throws EvaluationException if the translator or the public transformation rejects the plant,
     *     or JMT fails on it (not cached: no model is left behind)
     * @throws IllegalArgumentException if the model is not a model with catalogue the evaluation applies to (a twin
     *     whose marker names no input resource, a resource without a class or cost)
     */
    public Evaluation evaluate(Resource catalogueModel) throws EvaluationException {
        Resource canonical = models.copy(catalogueModel);
        Resource translated = null;
        boolean kept = false;
        try {
            String signature = canonicalize(canonical);
            Evaluation cached = cache.get(signature);
            if (cached != null) {
                cacheHits++;
                return cached;
            }

            double cost = CatalogueCost.cost(canonical);
            int layoutViolations = Constraints.layoutViolations(canonical);
            Scores scores;
            if (layoutViolations > 0) {
                scores = incoherent(cost, layoutViolations);
            } else {
                transformations++;
                try {
                    translated = translator.translate(canonical);
                    EObject network = transformer.transform(translated);
                    scores = scores(network, jmt.solve(network), cost);
                } catch (Translator.TranslateException | PmifTransformer.TransformException | JmtMva.JmtException e) {
                    throw new EvaluationException(e.getMessage(), e);
                }
            }
            Evaluation evaluation = new Evaluation(signature, canonical, translated, scores);
            cache.put(signature, evaluation);
            kept = true;
            return evaluation;
        } finally {
            if (!kept) {
                models.discard(canonical);
                if (translated != null) {
                    models.discard(translated);
                }
            }
        }
    }

    /**
     * Turns a copy of a model with catalogue into the canonical model {@link #evaluate(Resource)}
     * evaluates (twins renamed by {@link Canonicalizer}, unbound) and returns its signature, the key
     * of the cache.
     *
     * @param copy a copy the caller owns; changed in place
     */
    public static String canonicalize(Resource copy) {
        Canonicalizer.canonicalize(copy);
        CatalogueModels.unbind(copy);
        return Canonicalizer.signature(copy);
    }

    /**
     * The number of layout-coherent plants given to the translator (cache misses), whether or not the
     * translator and the public transformation accept them.
     */
    public int transformations() {
        return transformations;
    }

    /** The number of evaluations answered from the cache. */
    public int cacheHits() {
        return cacheHits;
    }

    /** Discards the models of every cached evaluation and empties the cache. */
    @Override
    public void close() {
        for (Evaluation e : cache.values()) {
            models.discard(e.catalogueModel());
            if (e.translated() != null) {
                models.discard(e.translated());
            }
        }
        cache.clear();
    }

    /**
     * The scores of a layout-coherent plant from JMT's result on its PMIF model (see the class
     * comment): stations in PMIF server order, products in PMIF workload order.
     *
     * @throws IllegalArgumentException if JMT's result lacks a station or class of the PMIF model, or
     *     holds a utilization (or, unsaturated, a residence time) that is not a finite number >= 0
     */
    static Scores scores(EObject network, JmtMva.Result result, double cost) {
        Map<String, Double> utilization = new LinkedHashMap<>();
        String mostLoaded = null;
        double maxUtilization = Double.NEGATIVE_INFINITY;
        for (String station : JmvaWriter.serverNames(network)) {
            double u = result.utilization(station);
            // JmtMva parses "NaN"/"Infinity": a NaN would make every comparison false and leave the
            // violation NaN, so a non-finite or negative utilization is an error, not a score.
            if (!Double.isFinite(u) || u < 0) {
                throw new IllegalArgumentException("station '" + station + "': JMT utilization '" + u
                        + "' is not a finite number >= 0");
            }
            utilization.put(station, u);
            if (u > maxUtilization) {
                maxUtilization = u;
                mostLoaded = station;
            }
        }
        double violation = Constraints.utilizationViolation(utilization);
        // A station at U >= 1 has no steady state: its times are +inf even if JMT returned a result.
        boolean saturated = result.saturated() || maxUtilization >= 1;

        Map<String, Double> rates = JmvaWriter.arrivalRates(network);
        Map<String, Double> sojournPerProduct = new LinkedHashMap<>();
        double weighted = 0;
        double totalRate = 0;
        for (Map.Entry<String, Double> product : rates.entrySet()) {
            double sojourn = 0;
            for (String station : utilization.keySet()) {
                JmtMva.Measures m = result.stations().get(station).get(product.getKey());
                if (m == null) {
                    throw new IllegalArgumentException("no class '" + product.getKey() + "' at station '" + station
                            + "' in the JMT result");
                }
                if (!saturated && (!Double.isFinite(m.residenceTime()) || m.residenceTime() < 0)) {
                    throw new IllegalArgumentException("class '" + product.getKey() + "' at station '" + station
                            + "': JMT residence time '" + m.residenceTime() + "' is not a finite number >= 0");
                }
                sojourn += m.residenceTime();
            }
            if (saturated) {
                sojourn = Double.POSITIVE_INFINITY;
            }
            sojournPerProduct.put(product.getKey(), sojourn);
            weighted += product.getValue() * sojourn;
            totalRate += product.getValue();
        }
        double meanSojourn = saturated ? Double.POSITIVE_INFINITY : totalRate > 0 ? weighted / totalRate : 0.0;

        return new Scores(cost, maxUtilization, 1 / maxUtilization, meanSojourn, sojournPerProduct, utilization,
                mostLoaded, 0, violation, violation == 0);
    }

    private static Scores incoherent(double cost, int layoutViolations) {
        return new Scores(cost, INCOHERENT_MAX_UTILIZATION, 1 / INCOHERENT_MAX_UTILIZATION, Double.POSITIVE_INFINITY,
                Map.of(), Map.of(), "", layoutViolations, 0.0, false);
    }
}
