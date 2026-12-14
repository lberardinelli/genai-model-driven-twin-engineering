// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.eclipse.emf.common.util.Diagnostic;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.Diagnostician;
import org.eclipse.emf.ecore.util.EcoreUtil;

/**
 * The {@code validate} sub-command (contracts/runner-cli.md §validate).
 *
 * <p>Loads the metamodel and the model as {@code etl} does ({@link Metamodels}, research R-3) and
 * runs the EMF {@link Diagnostician} on every root. Prints {@code OK} to stdout and returns 0, or
 * prints one {@code ERROR: <diagnostic>} line per problem to stderr and returns 1. Warnings are
 * printed as {@code WARNING: <diagnostic>} lines and do not fail the validation.
 */
public final class ValidateCommand {

    /** Exit code of a valid model. */
    public static final int OK = 0;
    /** Exit code of a load failure or an invalid model. */
    public static final int FAILED = 1;

    private final PrintStream out;
    private final PrintStream err;

    /** Creates the command writing {@code OK} to {@code out} and diagnostics to {@code err}. */
    public ValidateCommand(PrintStream out, PrintStream err) {
        this.out = out;
        this.err = err;
    }

    /**
     * Validates a model against its metamodel.
     *
     * @param model the model file ({@code .aml} or {@code .xmi})
     * @param metamodel the {@code .ecore} file
     * @return {@link #OK} or {@link #FAILED}
     */
    public int run(Path model, Path metamodel) {
        try {
            Metamodels metamodels = new Metamodels();
            metamodels.loadMetamodel(metamodel);
            Resource resource = metamodels.loadModel(model);
            if (resource.getContents().isEmpty()) {
                err.println("ERROR: model '" + model + "' has no root element");
                return FAILED;
            }
            List<Diagnostic> errors = new ArrayList<>();
            List<Diagnostic> warnings = new ArrayList<>();
            Diagnostician diagnostician = new LabellingDiagnostician();
            for (EObject root : resource.getContents()) {
                collect(diagnostician.validate(root), errors, warnings);
            }
            // Errors first: on exit 1 the first stderr line must be ERROR: (contracts/runner-cli.md).
            for (Diagnostic error : errors) {
                err.println("ERROR: " + describe(error));
            }
            for (Diagnostic warning : warnings) {
                err.println("WARNING: " + describe(warning));
            }
            if (!errors.isEmpty()) {
                return FAILED;
            }
            out.println("OK");
            return OK;
        } catch (Metamodels.LoadException e) {
            err.println("ERROR: " + oneLine(e.getMessage()));
            return FAILED;
        } catch (RuntimeException e) {
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            err.println("ERROR: cannot validate '" + model + "': " + oneLine(message));
            return FAILED;
        } finally {
            out.flush();
            err.flush();
        }
    }

    /**
     * Collects the problems by severity. The root returned by {@link Diagnostician#validate(EObject)}
     * only aggregates: each of its children is one problem (the whole containment tree shares one
     * chain). A problem's own children are details (e.g. the data type constraint a bad value
     * breaks) and are kept with it by {@link #describe(Diagnostic)}, so the object and feature
     * named by the problem are not lost.
     */
    private static void collect(Diagnostic root, List<Diagnostic> errors, List<Diagnostic> warnings) {
        List<Diagnostic> problems = root.getChildren().isEmpty() ? List.of(root) : root.getChildren();
        for (Diagnostic problem : problems) {
            if (problem.getSeverity() >= Diagnostic.ERROR) {
                errors.add(problem);
            } else if (problem.getSeverity() == Diagnostic.WARNING) {
                warnings.add(problem);
            }
        }
    }

    /** The problem's message on one line, followed by its details, if any. */
    private static String describe(Diagnostic problem) {
        StringBuilder text = new StringBuilder(oneLine(problem.getMessage()));
        List<String> details = new ArrayList<>();
        for (Diagnostic detail : problem.getChildren()) {
            String message = oneLine(detail.getMessage());
            if (!message.isEmpty()) {
                details.add(message);
            }
        }
        if (!details.isEmpty()) {
            text.append(" (").append(String.join("; ", details)).append(')');
        }
        return text.toString();
    }

    private static String oneLine(String message) {
        return message == null ? "" : message.replaceAll("\\s*\\R\\s*", " ").strip();
    }

    /**
     * Names objects in diagnostics by class, {@code name} attribute (if any) and URI fragment, e.g.
     * {@code ServiceRequest 'MT@Crane' (//@serviceRequests.0)}, instead of the default
     * {@code DynamicEObjectImpl@hash{file:/abs/path#fragment}}.
     */
    private static final class LabellingDiagnostician extends Diagnostician {
        @Override
        public String getObjectLabel(EObject object) {
            StringBuilder label = new StringBuilder(object.eClass().getName());
            EStructuralFeature name = object.eClass().getEStructuralFeature("name");
            if (name != null && !name.isMany() && object.eGet(name) instanceof String value && !value.isEmpty()) {
                label.append(" '").append(value).append('\'');
            }
            String fragment = EcoreUtil.getURI(object).fragment();
            if (fragment != null) {
                label.append(" (").append(fragment).append(')');
            }
            return label.toString();
        }
    }
}
