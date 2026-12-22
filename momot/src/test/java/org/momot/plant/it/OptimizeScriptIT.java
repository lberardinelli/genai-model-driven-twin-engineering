// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.momot.plant.Optimize;
import org.momot.plant.model.CaexModels;
import org.momot.plant.search.SearchSettings;

/**
 * T036: {@code scripts/optimize.sh} started from the repository root writes nothing outside its
 * output folder (JMT's runs go under {@code <out>/work/jmt-mva}, deleted at the end of the search;
 * the JVM's temporary folder is removed by the script).
 *
 * <p>The script runs with relative paths from the repository root, on the public
 * {@code ppu-high-demand.aml}, into {@code target/it/optimize-script/out}, with a tiny budget
 * ({@link SearchSettings#BUDGET_PROPERTY} {@value #BUDGET}, through {@code MOMOT_JAVA_OPTS}: a full
 * search takes about half an hour, research.md R-16). Every path under the repository root, but
 * {@code .git}, the output folder, the log of this test and the reports Maven writes, is recorded
 * with its kind (folder, file, other) before and after the run: no path may appear or disappear.
 * Contents are not compared, so that a log the caller of the build writes inside the repository may
 * grow meanwhile; what the bug of T036 left (JMT's run folders under the current directory) are new
 * paths.
 */
class OptimizeScriptIT {

    private static final String BUDGET = "4,10";
    private static final long TIMEOUT_SECONDS = 600;

    @Test
    void scriptStartedFromTheRepositoryRootWritesNothingOutsideItsOutputFolder() throws Exception {
        Path repoRoot = CaexModels.repoRoot().toRealPath();
        Path project = repoRoot.resolve("momot");
        Path base = project.resolve("target/it/optimize-script");
        Path out = base.resolve("out");
        Path log = base.resolve("run.log");
        deleteRecursively(base);
        Files.createDirectories(base);
        Set<Path> skipped = Set.of(repoRoot.resolve(".git"), out, log,
                project.resolve("target/failsafe-reports"), project.resolve("target/surefire-reports"));

        Map<Path, String> before = snapshot(repoRoot, skipped);

        ProcessBuilder pb = new ProcessBuilder("bash", "momot/scripts/optimize.sh",
                "examples/what-if/ppu-high-demand.aml", repoRoot.relativize(out).toString(),
                "--profile", Optimize.PROFILE, "--threads", "4")
                .directory(repoRoot.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        pb.environment().put("MOMOT_JAVA_OPTS", "-D" + SearchSettings.BUDGET_PROPERTY + "=" + BUDGET);
        Process process = pb.start();
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            fail("optimize.sh did not end within " + TIMEOUT_SECONDS + " s; see " + log);
        }
        String output = Files.readString(log, StandardCharsets.UTF_8);
        int code = process.exitValue();

        // A tiny budget may find no feasible plant (exit 1 with a summary); any other outcome is a failure.
        assertTrue(code == 0 || (code == 1 && output.contains("optimize: no feasible plant found")),
                "optimize.sh exit " + code + ":\n" + output);
        assertTrue(output.contains("optimize: search: NSGA-II, 10 evaluations, seed 42"), output);
        assertTrue(Files.isRegularFile(out.resolve("summary.md")), "no summary in " + out + ":\n" + output);
        assertTrue(Files.isRegularFile(out.resolve("start/scores.properties")), "no start in " + out);
        assertFalse(Files.exists(out.resolve(Optimize.WORK)), "the work folder was not deleted: " + out);

        Map<Path, String> after = snapshot(repoRoot, skipped);
        assertEquals(List.of(), differences(before, after),
                "optimize.sh wrote outside its output folder " + out + " (run from " + repoRoot + ")");
    }

    /** Path → kind ("dir", "file", "other", "unreadable") of everything under {@code root} but {@code skipped}. */
    private static Map<Path, String> snapshot(Path root, Set<Path> skipped) throws IOException {
        Map<Path, String> found = new TreeMap<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (skipped.contains(dir)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                found.put(root.relativize(dir), "dir");
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (!skipped.contains(file)) {
                    found.put(root.relativize(file), attrs.isRegularFile() ? "file" : "other");
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                // Unreadable (e.g. a sandbox placeholder): recorded as such, the same before and after.
                found.put(root.relativize(file), "unreadable");
                return FileVisitResult.CONTINUE;
            }
        });
        return found;
    }

    private static List<String> differences(Map<Path, String> before, Map<Path, String> after) {
        List<String> diff = new ArrayList<>();
        for (Map.Entry<Path, String> e : after.entrySet()) {
            String old = before.get(e.getKey());
            if (old == null) {
                diff.add("new " + e.getKey());
            } else if (!Objects.equals(old, e.getValue())) {
                diff.add("changed " + e.getKey());
            }
        }
        before.keySet().stream().filter(p -> !after.containsKey(p)).forEach(p -> diff.add("removed " + p));
        return diff;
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
