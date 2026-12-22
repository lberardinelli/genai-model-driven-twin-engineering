// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.search;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.aml2pmif.runner.Metamodels.LoadException;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.momot.plant.evaluate.Evaluator;
import org.momot.plant.evaluate.JmtMva;
import org.momot.plant.evaluate.Scores;
import org.momot.plant.model.CaexModels;

/**
 * The scores of the candidate plants of a search, by canonical signature, computed for a whole
 * generation on a thread pool (research.md R-16).
 *
 * <p>The search thread (the caller of every method) owns the {@link CaexModels} of the search, its
 * {@link Evaluator} and the cache of scores. A plant is keyed by the signature of its canonical model
 * ({@link Evaluator#canonicalize(Resource)}). {@link #request(Collection)} queues a plant not yet
 * scored, as its canonical model serialized to CAEX XML; {@link #computeRequested()} hands the queue
 * to the pool, where each thread has a {@link CaexModels} and an {@link Evaluator} of its own (neither
 * is thread-safe, and an EMF model cannot move between two sets of metamodel packages: it travels as
 * text), and stores the scores in the order of the queue. A thread thus only ever reads its own models,
 * the cache is written by the search thread alone, and which thread computed a score, or when, never
 * shows: the evaluation of a plant is a function of the plant (the public transformation and JMT mva
 * are deterministic).
 *
 * <p>{@link #scores(Collection)} answers from the cache, or evaluates a plant not requested before on
 * the search thread, with the search's {@link Evaluator}.
 *
 * <p>Not thread-safe: the search thread only.
 */
final class ParallelScoring implements AutoCloseable {

    private static final AtomicLong TRANSFERS = new AtomicLong();
    private static final AtomicLong POOLS = new AtomicLong();

    private final CaexModels models;
    private final Evaluator evaluator;
    private final int threads;
    private final Map<String, Scores> cache = new HashMap<>();
    private final Map<String, byte[]> requested = new LinkedHashMap<>();
    private final List<Worker> workers = new ArrayList<>();
    private final ThreadLocal<Worker> worker = new ThreadLocal<>();
    private ExecutorService pool;

    /**
     * Scores on {@code threads} threads, besides the search thread.
     *
     * @param models the models of the search (the plants given here belong to them)
     * @param evaluator the search's evaluator, used on the search thread only
     * @param threads the size of the pool, at least 1
     */
    ParallelScoring(CaexModels models, Evaluator evaluator, int threads) {
        if (threads < 1) {
            throw new IllegalArgumentException("threads must be at least 1: " + threads);
        }
        this.models = Objects.requireNonNull(models, "models");
        this.evaluator = Objects.requireNonNull(evaluator, "evaluator");
        this.threads = threads;
    }

    /**
     * Queues the plant of {@code roots} (the roots of a search graph) for {@link #computeRequested()},
     * unless it is scored or queued already.
     */
    void request(Collection<? extends EObject> roots) {
        Resource canonical = models.copy(roots);
        try {
            String signature = Evaluator.canonicalize(canonical);
            if (!cache.containsKey(signature) && !requested.containsKey(signature)) {
                requested.put(signature, serialize(canonical));
            }
        } finally {
            models.discard(canonical);
        }
    }

    /**
     * Scores every queued plant on the pool and stores the scores in the order of the queue, which
     * is then empty.
     *
     * @throws IllegalStateException if the translator, the public transformation or JMT rejects a
     *     queued plant (the first one in queue order), as {@link Evaluator.EvaluationException} is a
     *     defect during the search
     */
    void computeRequested() {
        if (requested.isEmpty()) {
            return;
        }
        List<String> signatures = new ArrayList<>(requested.keySet());
        List<Future<Scores>> futures = new ArrayList<>();
        for (byte[] text : requested.values()) {
            futures.add(pool().submit(() -> worker().scores(text)));
        }
        requested.clear();
        // Every task is awaited before any failure is reported: no thread still runs afterwards, and
        // the failure reported is the first in queue order, not the first in time.
        RuntimeException failure = null;
        for (int i = 0; i < futures.size(); i++) {
            try {
                Scores s = futures.get(i).get();
                if (failure == null) {
                    cache.put(signatures.get(i), s);
                }
            } catch (ExecutionException e) {
                if (failure == null) {
                    failure = failure(e.getCause());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                futures.forEach(f -> f.cancel(true));
                throw new IllegalStateException("interrupted while evaluating the candidates", e);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * The scores of the plant of {@code roots}: from the cache, else evaluated now on the search
     * thread and stored.
     *
     * @throws IllegalStateException if the translator, the public transformation or JMT rejects it
     */
    Scores scores(Collection<? extends EObject> roots) {
        return scored(roots).scores();
    }

    /** The scores of a plant and its canonical signature, the key of the cache. */
    record Scored(String signature, Scores scores) {
    }

    /**
     * {@link #scores(Collection)} with the plant's canonical signature.
     *
     * @throws IllegalStateException if the translator, the public transformation or JMT rejects it
     */
    Scored scored(Collection<? extends EObject> roots) {
        Resource model = models.copy(roots);
        try {
            Resource canonical = models.copy(model);
            String signature;
            try {
                signature = Evaluator.canonicalize(canonical);
            } finally {
                models.discard(canonical);
            }
            Scores cached = cache.get(signature);
            if (cached != null) {
                return new Scored(signature, cached);
            }
            Scores s;
            try {
                s = evaluator.evaluate(model).scores();
            } catch (Evaluator.EvaluationException e) {
                throw rejected(e);
            }
            cache.put(signature, s);
            return new Scored(signature, s);
        } finally {
            models.discard(model);
        }
    }

    /** Stops the pool and discards the models of every thread. */
    @Override
    public void close() {
        if (pool != null) {
            pool.shutdownNow();
            try {
                if (!pool.awaitTermination(2L * 60, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the evaluation threads did not stop");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            pool = null;
        }
        // After the pool has terminated, every worker is idle: its models are read here alone.
        synchronized (workers) {
            workers.forEach(w -> w.evaluator.close());
            workers.clear();
        }
    }

    // --- pool --------------------------------------------------------------------------------------

    private ExecutorService pool() {
        if (pool == null) {
            long id = POOLS.incrementAndGet();
            AtomicLong count = new AtomicLong();
            ThreadFactory factory = r -> {
                Thread t = new Thread(r, "momot-evaluate-" + id + "-" + count.incrementAndGet());
                t.setDaemon(true);
                return t;
            };
            pool = Executors.newFixedThreadPool(threads, factory);
        }
        return pool;
    }

    /** The worker of the calling pool thread, created on its first task. */
    private Worker worker() {
        Worker w = worker.get();
        if (w == null) {
            w = new Worker(evaluator.jmt());
            worker.set(w);
            synchronized (workers) {
                workers.add(w);
            }
        }
        return w;
    }

    /**
     * The models and the evaluator of one pool thread; its evaluator runs JMT with the search's
     * {@link JmtMva} (thread-safe), so every run of the search stays under one work folder.
     */
    private static final class Worker {
        private final CaexModels models;
        private final Evaluator evaluator;

        Worker(JmtMva jmt) {
            try {
                models = new CaexModels();
            } catch (LoadException e) {
                throw new IllegalStateException("cannot load the metamodels: " + e.getMessage(), e);
            }
            evaluator = new Evaluator(models, jmt);
        }

        /** The scores of a canonical model with catalogue given as CAEX XML. */
        Scores scores(byte[] text) throws Evaluator.EvaluationException {
            Resource model = models.metamodels().resourceSet()
                    .createResource(URI.createURI("memory:/transfer-" + TRANSFERS.incrementAndGet() + ".aml"));
            try {
                try {
                    model.load(new ByteArrayInputStream(text), null);
                } catch (IOException e) {
                    throw new UncheckedIOException("cannot read a candidate back: " + e.getMessage(), e);
                }
                if (!model.getErrors().isEmpty()) {
                    throw new IllegalStateException("cannot read a candidate back: " + model.getErrors().get(0).getMessage());
                }
                return evaluator.evaluate(model).scores();
            } finally {
                models.discard(model);
                // The search keeps the scores; the evaluator's own cache would only hold models no
                // later task asks for (the search thread never queues a plant twice).
                evaluator.close();
            }
        }
    }

    // --- helpers -----------------------------------------------------------------------------------

    /** A canonical model as CAEX XML (the save options of its {@code .aml} resource). */
    private static byte[] serialize(Resource canonical) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            canonical.save(out, null);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write a candidate: " + e.getMessage(), e);
        }
        return out.toByteArray();
    }

    private static RuntimeException failure(Throwable cause) {
        if (cause instanceof Evaluator.EvaluationException e) {
            return rejected(e);
        }
        if (cause instanceof RuntimeException e) {
            return e;
        }
        return new IllegalStateException("evaluation failed: " + cause, cause);
    }

    private static IllegalStateException rejected(Evaluator.EvaluationException e) {
        return new IllegalStateException("a candidate of the search was rejected: " + e.getMessage(), e);
    }
}
