// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import java.io.PrintStream;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Entry point of {@code aml2pmif-runner.jar} (contracts/runner-cli.md, research R-2).
 *
 * <pre>
 * etl --script &lt;file.etl&gt; --source NAME=KIND,PATH[,METAMODEL] ... --target NAME=KIND,PATH[,METAMODEL] ...
 *     [--param NAME=VALUE ...]
 * validate --model PATH --metamodel ECORE
 * </pre>
 *
 * <p>Exit codes: 0 success, 1 failure reported by the sub-command as {@code ERROR: <message>},
 * 2 usage error reported as {@code USAGE: <what is wrong>} followed by the synopsis.
 */
public final class Main {

    /** Exit code of a successful run. */
    public static final int OK = 0;
    /** Exit code of a load, ETL, save or validation failure. */
    public static final int FAILED = 1;
    /** Exit code of a usage error. */
    public static final int USAGE = 2;

    /** The synopsis printed after every {@code USAGE:} line. */
    public static final String SYNOPSIS = String.join(System.lineSeparator(),
            "usage: java -jar aml2pmif-runner.jar <sub-command> ...",
            "  etl --script <file.etl>",
            "      [--source NAME=KIND,PATH[,METAMODEL] ...]   (0..n, read-only)",
            "      --target NAME=KIND,PATH[,METAMODEL] ...     (1..n, saved after a successful run)",
            "      [--param NAME=VALUE ...]                    (EOL global String variables)",
            "  validate --model PATH --metamodel ECORE",
            "  KIND is emf (METAMODEL required: an .ecore file) or xml (no METAMODEL)");

    private Main() {
    }

    /** Runs the runner and exits the JVM with its exit code. */
    public static void main(String[] args) {
        System.exit(run(args));
    }

    /** Runs the runner on {@link System#out} and {@link System#err}, without exiting the JVM. */
    public static int run(String[] args) {
        return run(args, System.out, System.err);
    }

    /**
     * Dispatches a sub-command.
     *
     * @return {@link #OK}, {@link #FAILED} or {@link #USAGE}
     */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            if (args.length == 0) {
                throw new UsageException("missing sub-command (etl or validate)");
            }
            String command = args[0];
            Map<String, List<String>> options = options(args);
            return switch (command) {
                case "etl" -> etl(options, out, err);
                case "validate" -> validate(options, out, err);
                default -> throw new UsageException("unknown sub-command '" + command + "' (expected etl or validate)");
            };
        } catch (UsageException e) {
            err.println("USAGE: " + e.getMessage());
            err.println(SYNOPSIS);
            return USAGE;
        } catch (RuntimeException e) {
            // A bug in the runner itself: still an ERROR line, not a stack trace.
            String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            err.println("ERROR: " + message.lines().findFirst().orElse(""));
            return FAILED;
        } finally {
            out.flush();
            err.flush();
        }
    }

    private static int etl(Map<String, List<String>> options, PrintStream out, PrintStream err)
            throws UsageException {
        allow(options, Set.of("--script", "--source", "--target", "--param"));
        Path script = path(options, "--script");
        List<ModelSpec> sources;
        List<ModelSpec> targets;
        try {
            sources = ModelSpec.parseAll(options.getOrDefault("--source", List.of()));
            targets = ModelSpec.parseAll(options.getOrDefault("--target", List.of()));
        } catch (IllegalArgumentException e) {
            throw new UsageException(e.getMessage());
        }
        if (targets.isEmpty()) {
            throw new UsageException("etl requires at least one --target");
        }
        Map<String, String> params = params(options.getOrDefault("--param", List.of()));
        return new EtlCommand(out, err).run(script, sources, targets, params);
    }

    private static int validate(Map<String, List<String>> options, PrintStream out, PrintStream err)
            throws UsageException {
        allow(options, Set.of("--model", "--metamodel"));
        Path model = path(options, "--model");
        Path metamodel = path(options, "--metamodel");
        return new ValidateCommand(out, err).run(model, metamodel);
    }

    /** Groups {@code --option value} pairs after the sub-command, keeping repeated values in order. */
    private static Map<String, List<String>> options(String[] args) throws UsageException {
        Map<String, List<String>> options = new LinkedHashMap<>();
        for (int i = 1; i < args.length; i++) {
            String option = args[i];
            if (!option.startsWith("--")) {
                throw new UsageException("unexpected argument '" + option + "'");
            }
            if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                throw new UsageException("option " + option + " requires a value");
            }
            options.computeIfAbsent(option, k -> new ArrayList<>()).add(args[++i]);
        }
        return options;
    }

    private static void allow(Map<String, List<String>> options, Set<String> allowed) throws UsageException {
        for (String option : options.keySet()) {
            if (!allowed.contains(option)) {
                throw new UsageException("unknown option '" + option + "'");
            }
        }
    }

    private static String single(Map<String, List<String>> options, String option) throws UsageException {
        List<String> values = options.get(option);
        if (values == null) {
            throw new UsageException("missing required option " + option);
        }
        if (values.size() > 1) {
            throw new UsageException("option " + option + " given more than once");
        }
        String value = values.get(0);
        if (value.isBlank()) {
            throw new UsageException("option " + option + " has an empty value");
        }
        return value;
    }

    /** The single value of a path option; an unparsable path is a usage error, as in {@link ModelSpec}. */
    private static Path path(Map<String, List<String>> options, String option) throws UsageException {
        String value = single(options, option);
        try {
            return Path.of(value);
        } catch (InvalidPathException e) {
            throw new UsageException("option " + option + " has an invalid path '" + value + "': " + e.getReason());
        }
    }

    /** Parses {@code NAME=VALUE} pairs; names must be distinct. */
    private static Map<String, String> params(List<String> pairs) throws UsageException {
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                throw new UsageException("invalid --param '" + pair + "': expected NAME=VALUE");
            }
            String name = pair.substring(0, eq).trim();
            if (!isIdentifier(name)) {
                throw new UsageException("invalid --param '" + pair + "': '" + name + "' is not an EOL identifier");
            }
            if (params.put(name, pair.substring(eq + 1)) != null) {
                throw new UsageException("duplicate --param '" + name + "'");
            }
        }
        return params;
    }

    private static boolean isIdentifier(String name) {
        if (name.isEmpty() || !Character.isJavaIdentifierStart(name.charAt(0))) {
            return false;
        }
        return name.chars().allMatch(Character::isJavaIdentifierPart);
    }

    /** A malformed command line, reported as {@code USAGE: <message>} and exit code 2. */
    private static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        UsageException(String message) {
            super(message);
        }
    }
}
