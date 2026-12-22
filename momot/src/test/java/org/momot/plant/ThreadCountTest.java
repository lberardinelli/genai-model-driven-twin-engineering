// SPDX-License-Identifier: Apache-2.0
package org.momot.plant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.momot.plant.search.SearchSettings;

/**
 * T035: the candidates of a generation are evaluated in parallel (research.md R-16), and the output
 * does not depend on the number of threads. The reduced search of {@code CapacityCostProblemTest}
 * (population 10, 200 evaluations, seed 42) on the public {@code ppu-high-demand.aml}, run by
 * {@link Optimize} with 1 and with 4 threads into {@code target/test-out/threads/{t1,t4}}, writes
 * byte-identical folders except {@code optimize.log} (which holds the time of the search).
 */
class ThreadCountTest {

    private static final Path OUT_ROOT = Path.of("target/test-out/threads");
    private static final SearchSettings REDUCED = SearchSettings.DEFAULT.withBudget(10, 200);

    @Test
    void outputDoesNotDependOnTheNumberOfThreads() throws Exception {
        Path in = CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml");
        Path one = fresh("t1");
        Path four = fresh("t4");

        Run first = run(in, one, 1);
        Run second = run(in, four, 4);

        assertEquals(first.code, second.code, first.err + "\n---\n" + second.err);
        List<Path> files = files(one);
        assertEquals(files, files(four), "the two runs wrote different files");
        assertTrue(files.contains(Path.of("summary.md")), "no summary written: " + files);
        assertTrue(files.contains(Path.of("start/scores.properties")), "no start written: " + files);
        for (Path file : files) {
            assertArrayEquals(Files.readAllBytes(one.resolve(file)), Files.readAllBytes(four.resolve(file)),
                    file + " differs between 1 and 4 threads");
        }
        System.out.println("ThreadCountTest: " + files.size() + " files identical; 1 thread: "
                + searchLine(first) + "; 4 threads: " + searchLine(second));
    }

    private record Run(int code, String err) {
    }

    private static Run run(Path in, Path out, int threads) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int code;
        try (PrintStream err = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            code = new Optimize().run(in, out, 42L, err, REDUCED.withThreads(threads));
        }
        return new Run(code, buffer.toString(StandardCharsets.UTF_8));
    }

    private static String searchLine(Run run) {
        return run.err.lines().filter(l -> l.startsWith("optimize: search done")).findFirst().orElse(run.err);
    }

    /** The regular files under {@code dir} but {@code optimize.log}, relative, sorted. */
    private static List<Path> files(Path dir) throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.filter(Files::isRegularFile).map(dir::relativize)
                    .filter(p -> !p.equals(Path.of(Optimize.LOG)))
                    .sorted()
                    .forEach(files::add);
        }
        return files;
    }

    private static Path fresh(String name) throws IOException {
        Path dir = OUT_ROOT.resolve(name);
        if (Files.exists(dir)) {
            try (Stream<Path> walk = Files.walk(dir)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            }
        }
        return dir;
    }
}
