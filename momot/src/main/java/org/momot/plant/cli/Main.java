// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.cli;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.aml2pmif.runner.Metamodels.LoadException;
import org.eclipse.emf.ecore.resource.Resource;
import org.momot.plant.Optimize;
import org.momot.plant.model.CaexModels;
import org.momot.plant.search.SearchSettings;
import org.momot.plant.translate.Translator;
import org.momot.plant.translate.Translator.TranslateException;

/**
 * Entry point of the launchers (contracts/optimize-cli.md). Subcommands:
 *
 * <ul>
 *   <li>{@code optimize <plant.aml> <out> --profile <name> [--seed N] [--threads N]}: the search of
 *       the profile capacity vs cost, run by {@link Optimize} (spec.md US1, FR-001…FR-003). Only the
 *       profile {@code capacity-cost} exists; the seed is a Java {@code long}, default 42; the threads
 *       that evaluate the candidates are an integer &ge; 1, default
 *       {@value SearchSettings#DEFAULT_THREADS} (research.md R-16; the result does not depend on
 *       them). Usage errors (missing or extra argument, unknown option, missing or unknown profile,
 *       non-integer seed, threads not an integer &ge; 1, input not a file, output an existing
 *       non-folder) give exit 2 before anything is read or
 *       written; the unknown profile prints {@code optimize: unknown profile '<name>'; supported
 *       profiles: capacity-cost}. Exit codes 0 and 1 are {@link Optimize}'s.
 *   <li>{@code translate <with-catalogue.aml> <optimized.aml>}: reads a model with catalogue, runs the {@link Translator}
 *       and writes the translated model (spec.md US3, FR-011).
 * </ul>
 *
 * <p>Exit codes of {@code translate}: 0 success; 1 the input is rejected (load error naming the file, or a translator
 * message of data-model.md §2), printed as {@code translate: <message>}, and <b>no output file</b>
 * is left (one of a previous run at that path is removed); 2 usage error (missing or extra argument,
 * unknown subcommand, output that is the input or an existing folder), detected before anything is
 * read.
 *
 * <p>{@link #run(String[], PrintStream)} returns the code and is what the tests call;
 * {@link #main(String[])} alone calls {@link System#exit(int)}.
 */
public final class Main {

    static final String USAGE = "usage: Main optimize <plant.aml> <out> --profile <name> [--seed N] [--threads N]"
            + " | Main translate <with-catalogue.aml> <optimized.aml>";
    static final String TRANSLATE_USAGE = "translate: usage: translate <with-catalogue.aml> <optimized.aml>";
    static final String OPTIMIZE_USAGE =
            "optimize: usage: optimize <plant.aml> <out> --profile <name> [--seed N] [--threads N]";

    /** Runs the subcommand of {@code args} and exits with its code. */
    public static void main(String[] args) {
        System.exit(new Main().run(args, System.err));
    }

    /**
     * Runs the subcommand of {@code args}, writing messages to {@code err}.
     *
     * @return the exit code of contracts/optimize-cli.md
     */
    public int run(String[] args, PrintStream err) {
        if (args.length == 0) {
            err.println(USAGE);
            return 2;
        }
        String[] rest = Arrays.copyOfRange(args, 1, args.length);
        switch (args[0]) {
            case "optimize":
                return optimize(rest, err);
            case "translate":
                return translate(rest, err);
            default:
                err.println("unknown subcommand '" + args[0] + "'; " + USAGE);
                return 2;
        }
    }

    /**
     * {@code optimize <plant.aml> <out> --profile <name> [--seed N]} (contracts/optimize-cli.md): the
     * options may come before, between or after the two positional arguments. Every usage error
     * (exit 2) is detected here, before anything is read or written; the rest is {@link Optimize}'s.
     */
    private int optimize(String[] args, PrintStream err) {
        List<String> positional = new ArrayList<>();
        String profile = null;
        String seedText = null;
        String threadsText = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals("--profile") || arg.equals("--seed") || arg.equals("--threads")) {
                // A following option is not a value: "--profile --seed 7" reports the missing value
                // instead of taking "--seed" as the profile and "7" as an extra argument.
                if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                    return optimizeUsage(err, "missing value of " + arg);
                }
                String value = args[++i];
                if (arg.equals("--profile")) {
                    if (profile != null) {
                        return optimizeUsage(err, "--profile given twice");
                    }
                    profile = value;
                } else if (arg.equals("--threads")) {
                    if (threadsText != null) {
                        return optimizeUsage(err, "--threads given twice");
                    }
                    threadsText = value;
                } else {
                    if (seedText != null) {
                        return optimizeUsage(err, "--seed given twice");
                    }
                    seedText = value;
                }
            } else if (arg.startsWith("--")) {
                return optimizeUsage(err, "unknown option '" + arg + "'");
            } else {
                positional.add(arg);
            }
        }
        if (positional.size() != 2) {
            return optimizeUsage(err, positional.size() < 2 ? "missing argument" : "extra argument");
        }
        if (profile == null) {
            return optimizeUsage(err, "missing --profile");
        }
        if (!profile.equals(Optimize.PROFILE)) {
            err.println("optimize: unknown profile '" + profile + "'; supported profiles: " + Optimize.PROFILE);
            return 2;
        }
        long seed = Optimize.DEFAULT_SEED;
        if (seedText != null) {
            try {
                seed = Long.parseLong(seedText);
            } catch (NumberFormatException e) {
                err.println("optimize: the seed is not an integer in the long range: '" + seedText + "'");
                return 2;
            }
        }
        int threads = SearchSettings.DEFAULT_THREADS;
        if (threadsText != null) {
            try {
                threads = Integer.parseInt(threadsText);
            } catch (NumberFormatException e) {
                threads = 0;
            }
            if (threads < 1) {
                err.println("optimize: the number of threads is not an integer >= 1: '" + threadsText + "'");
                return 2;
            }
        }
        SearchSettings settings;
        try {
            // Only tests set it (SearchSettings.BUDGET_PROPERTY): it is not a command option.
            settings = SearchSettings.withBudgetOf(System.getProperty(SearchSettings.BUDGET_PROPERTY));
        } catch (IllegalArgumentException e) {
            err.println("optimize: " + e.getMessage());
            return 2;
        }
        Path in;
        Path out;
        try {
            in = Path.of(positional.get(0)).toAbsolutePath().normalize();
            out = Path.of(positional.get(1)).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            err.println("optimize: bad path: " + e.getMessage());
            return 2;
        }
        if (!Files.isRegularFile(in)) {
            err.println("optimize: the input is not a file: " + positional.get(0));
            return 2;
        }
        if (Files.exists(out) && !Files.isDirectory(out)) {
            err.println("optimize: the output exists and is not a folder: " + positional.get(1));
            return 2;
        }
        return new Optimize().run(in, out, seed, err, settings.withThreads(threads));
    }

    private static int optimizeUsage(PrintStream err, String problem) {
        err.println("optimize: " + problem + "; " + OPTIMIZE_USAGE.substring("optimize: ".length()));
        return 2;
    }

    private int translate(String[] args, PrintStream err) {
        if (args.length != 2) {
            err.println(TRANSLATE_USAGE);
            return 2;
        }
        Path in;
        Path out;
        try {
            in = Path.of(args[0]).toAbsolutePath().normalize();
            out = Path.of(args[1]).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            err.println("translate: bad path: " + e.getMessage());
            return 2;
        }
        if (sameFile(in, out)) {
            err.println("translate: the output may not be the input file: " + args[1]);
            return 2;
        }
        if (Files.isDirectory(out)) {
            // Rejected up front: a failed write would otherwise remove the (empty) folder.
            err.println("translate: the output is a folder: " + args[1]);
            return 2;
        }

        CaexModels models;
        Resource catalogueModel = null;
        Resource translated = null;
        try {
            models = new CaexModels();
        } catch (LoadException | RuntimeException e) {
            return fail(err, messageOf(e), out);
        }
        try {
            catalogueModel = models.read(in);
            translated = new Translator(models).translate(catalogueModel);
            models.write(translated, out);
            return 0;
        } catch (LoadException | TranslateException e) {
            return fail(err, e.getMessage(), out);
        } catch (IOException e) {
            return fail(err, "cannot write '" + out + "': " + e.getMessage(), out);
        } catch (RuntimeException e) {
            return fail(err, messageOf(e), out);
        } finally {
            if (translated != null) {
                models.discard(translated);
            }
            if (catalogueModel != null) {
                models.discard(catalogueModel);
            }
        }
    }

    /** Prints {@code translate: <message>} and makes sure no output file is left. */
    private static int fail(PrintStream err, String message, Path out) {
        err.println("translate: " + message);
        try {
            Files.deleteIfExists(out);
        } catch (IOException e) {
            err.println("translate: cannot remove '" + out + "': " + e.getMessage());
        }
        return 1;
    }

    /** The message of {@code e}, or its class name when it has none (e.g. a NullPointerException). */
    private static String messageOf(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.toString() : message;
    }

    /** Whether both paths name one file: equal once normalized, or the same existing file. */
    private static boolean sameFile(Path a, Path b) {
        if (a.equals(b)) {
            return true;
        }
        if (Files.exists(a) && Files.exists(b)) {
            try {
                return Files.isSameFile(a, b);
            } catch (IOException e) {
                return false;
            }
        }
        return false;
    }
}
