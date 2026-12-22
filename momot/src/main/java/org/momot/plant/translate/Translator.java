// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.translate;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.epsilon.common.parse.problem.ParseProblem;
import org.eclipse.epsilon.emc.emf.InMemoryEmfModel;
import org.eclipse.epsilon.eol.EolModule;
import org.eclipse.epsilon.eol.exceptions.EolRuntimeException;
import org.eclipse.epsilon.eol.execute.context.EolContext;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;

/**
 * The translator (spec.md US3, FR-010…FR-013, research.md R-7, data-model.md §2): runs the EOL
 * script {@value #SCRIPT_RESOURCE} on a copy of a model with catalogue, which then carries
 * {@code ServiceTime = Work / Speed} on every step and is accepted by the public chain.
 *
 * <p>The script is read from the <b>main classpath</b> (the POM declares {@code src/main/epsilon/}
 * as a resource folder, as for {@code plant.henshin}) and parsed once, by the constructor. Each
 * {@link #translate(Resource)} runs it with a fresh {@link EolContext} on an
 * {@link InMemoryEmfModel} named {@code CAEX} holding an <b>unbound copy</b> of the input
 * ({@link CatalogueModels#unbind(Resource)}: a {@code baseSystemUnit} edge wins over a stale path, and no
 * translated model carries the edge). The input is never changed. The Epsilon model has
 * {@code expand} and {@code caching} off, for the reasons of {@code PmifTransformer} (research.md
 * R-8): {@code X.all} must cover the copy only.
 *
 * <p>Not thread-safe: each run adds a resource to the resource set of the {@link CaexModels} it is
 * given.
 */
public final class Translator {

    /** The translator script on the main classpath (copied from {@code src/main/epsilon/}). */
    public static final String SCRIPT_RESOURCE = "/translate.eol";

    /** The script rejected the model; the message names the element (data-model.md §2). */
    public static final class TranslateException extends Exception {
        private static final long serialVersionUID = 1L;

        TranslateException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final CaexModels models;
    private final EolModule module;
    private String lastOutput = "";

    /**
     * Parses {@value #SCRIPT_RESOURCE}.
     *
     * @throws IllegalStateException if the script is not on the classpath or does not parse
     */
    public Translator(CaexModels models) {
        this.models = models;
        URL url = Translator.class.getResource(SCRIPT_RESOURCE);
        if (url == null) {
            throw new IllegalStateException(SCRIPT_RESOURCE + " is not on the classpath (build with scripts/check.sh)");
        }
        module = new EolModule();
        boolean parsed;
        try {
            parsed = module.parse(url.toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException("bad URL of " + SCRIPT_RESOURCE + ": " + url, e);
        } catch (Exception e) {
            throw new IllegalStateException("cannot parse " + url + ": " + e.getMessage(), e);
        }
        for (ParseProblem problem : module.getParseProblems()) {
            if (problem.getSeverity() == ParseProblem.ERROR) {
                throw new IllegalStateException("cannot parse " + url + ": line " + problem.getLine() + ":"
                        + problem.getColumn() + ": " + problem.getReason());
            }
        }
        if (!parsed) {
            throw new IllegalStateException("cannot parse " + url);
        }
    }

    /**
     * Translates a model with catalogue (bound or not) into a new model of the shared resource set, which the
     * caller discards with {@link CaexModels#discard(Resource)}. The input is not changed.
     *
     * @return the translated model: the unbound model with catalogue plus {@code ServiceTime} on every step
     * @throws TranslateException on an error of FR-013, with the message of data-model.md §2 naming
     *     the element; no model is then left in the resource set
     */
    public Resource translate(Resource catalogueModel) throws TranslateException {
        Resource copy = models.copy(catalogueModel);
        boolean done = false;
        try {
            CatalogueModels.unbind(copy);
            InMemoryEmfModel caex = new InMemoryEmfModel("CAEX", copy, models.caexPackages());
            caex.setStoredOnDisposal(false);
            caex.setExpand(false);
            caex.setCachingEnabled(false);

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            PrintStream messages = new PrintStream(buffer, true, StandardCharsets.UTF_8);
            EolContext context = new EolContext();
            context.setOutputStream(messages);
            context.setWarningStream(messages);
            context.setErrorStream(messages);
            context.getModelRepository().addModel(caex);
            module.setContext(context);
            try {
                module.execute();
            } catch (EolRuntimeException e) {
                throw new TranslateException(reasonOf(e), e);
            } finally {
                messages.flush();
                lastOutput = buffer.toString(StandardCharsets.UTF_8);
            }
            done = true;
            return copy;
        } finally {
            if (!done) {
                models.discard(copy);
            }
        }
    }

    /** What the last run printed, empty if nothing. */
    public String lastOutput() {
        return lastOutput;
    }

    /** The first line of the message thrown by the script, without the EOL stack trace. */
    private static String reasonOf(EolRuntimeException e) {
        String reason = e.getReason();
        if (reason == null || reason.isBlank()) {
            reason = e.getMessage();
        }
        if (reason == null) {
            return e.getClass().getSimpleName();
        }
        return reason.lines().map(String::strip).filter(l -> !l.isEmpty()).findFirst()
                .orElse(e.getClass().getSimpleName());
    }
}
