// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.it;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.momot.plant.Optimize;
import org.momot.plant.model.CaexModels;
import org.momot.plant.output.OutputWriter;
import org.momot.plant.search.SearchSettings;

/**
 * T026: two runs of {@code optimize} with the full budget of {@link SearchSettings#DEFAULT} (16
 * evaluation threads, JMT's analytic solver) and seed 42 on the public {@code ppu-high-demand.aml}
 * write byte-identical folders (FR-003, SC-006, US1 scenario 6), except what may differ between
 * runs: {@code optimize.log} (it holds the search time). Also checks that the front is
 * non-empty, every front model is feasible and the work folder is gone, and prints the search time
 * of each run (SC-008; recorded in research.md R-11: one full search takes about half an hour, so
 * this test takes about an hour).
 */
class DeterminismIT {

    private static final long SEED = 42L;

    @Test
    void twoRunsWithTheSameSeedWriteTheSameFolder() throws Exception {
        Path repoRoot = CaexModels.repoRoot();
        Path in = repoRoot.resolve("examples/what-if/ppu-high-demand.aml");
        Path dir = repoRoot.resolve("momot/target/it/determinism").toAbsolutePath().normalize();
        Path a = dir.resolve("a");
        Path b = dir.resolve("b");

        runOptimize(in, a);
        runOptimize(in, b);

        List<String> filesA = comparedFiles(a);
        List<String> filesB = comparedFiles(b);
        assertEquals(filesA, filesB, "the two runs wrote different files");
        for (String relative : filesA) {
            assertArrayEquals(Files.readAllBytes(a.resolve(relative)), Files.readAllBytes(b.resolve(relative)),
                    "the two runs wrote different bytes in " + relative);
        }

        List<Path> front = frontModels(a);
        assertFalse(front.isEmpty(), "the front is empty");
        for (Path model : front) {
            Properties scores = new Properties();
            try (Reader r = Files.newBufferedReader(model.resolve(OutputWriter.SCORES), StandardCharsets.UTF_8)) {
                scores.load(r);
            }
            assertEquals("true", scores.getProperty("feasible"), model.getFileName() + " is not feasible");
        }
    }

    /**
     * Runs {@code optimize} with {@link SearchSettings#DEFAULT} into a fresh {@code out}; asserts exit
     * 0 and that the work folder was deleted.
     */
    private static void runOptimize(Path in, Path out) throws IOException {
        deleteRecursively(out);
        ByteArrayOutputStream lines = new ByteArrayOutputStream();
        long began = System.nanoTime();
        int exit;
        try (PrintStream err = new PrintStream(lines, true, StandardCharsets.UTF_8)) {
            exit = new Optimize().run(in, out, SEED, err, SearchSettings.DEFAULT);
        }
        double seconds = (System.nanoTime() - began) / 1e9;
        String text = lines.toString(StandardCharsets.UTF_8);
        System.out.printf("DeterminismIT: optimize into %s took %.1f s%n%s", out.getFileName(), seconds, text);
        assertEquals(0, exit, "optimize exit code; lines:\n" + text);
        assertFalse(Files.exists(out.resolve(Optimize.WORK)), "the work folder was not deleted: " + out);
    }

    /**
     * The files of {@code root} compared between runs, as sorted relative paths with '/' separators:
     * every regular file but {@code optimize.log}.
     */
    private static List<String> comparedFiles(Path root) throws IOException {
        TreeSet<String> files = new TreeSet<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path p : paths.filter(Files::isRegularFile).toList()) {
                Path relative = root.relativize(p);
                if (!relative.equals(Path.of(Optimize.LOG))) {
                    files.add(relative.toString().replace('\\', '/'));
                }
            }
        }
        assertTrue(files.contains(OutputWriter.SUMMARY), "no " + OutputWriter.SUMMARY + " in " + root);
        return List.copyOf(files);
    }

    /** The {@code model-NN} folders of {@code root}, sorted by name. */
    private static List<Path> frontModels(Path root) throws IOException {
        try (Stream<Path> paths = Files.list(root)) {
            return paths.filter(Files::isDirectory)
                    .filter(p -> p.getFileName().toString().matches("model-\\d{2,}"))
                    .sorted()
                    .toList();
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
