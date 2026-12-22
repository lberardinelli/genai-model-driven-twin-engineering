// SPDX-License-Identifier: Apache-2.0
package org.momot.plant;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Principle VIII: every source, script, model and build file of the variant carries the Apache-2.0
 * SPDX header near its top (after a shebang or an XML declaration at most).
 */
class LicenseHeaderTest {

    /** Surefire runs the tests in the project folder, {@code momot}. */
    private static final Path PROJECT_DIR = Path.of("").toAbsolutePath();

    private static final String HEADER = "SPDX-License-Identifier: Apache-2.0";

    private static final Set<String> EXTENSIONS = Set.of("java", "eol", "henshin", "sh", "aml", "xml");

    /** The header must appear within this many lines from the top of the file. */
    private static final int HEADER_LINES = 5;

    @Test
    void everyFileCarriesTheSpdxHeader() throws IOException {
        List<Path> files = new ArrayList<>();
        for (String dir : List.of("src", "scripts")) {
            try (Stream<Path> walk = Files.walk(PROJECT_DIR.resolve(dir))) {
                walk.filter(Files::isRegularFile).filter(LicenseHeaderTest::hasCheckedExtension).forEach(files::add);
            }
        }
        files.add(PROJECT_DIR.resolve("pom.xml"));
        assertTrue(files.size() > 10, "too few files found under " + PROJECT_DIR + ": " + files);

        List<String> missing = files.stream()
                .filter(file -> !hasHeader(file))
                .map(file -> PROJECT_DIR.relativize(file).toString())
                .sorted()
                .toList();
        assertTrue(missing.isEmpty(), "files without '" + HEADER + "' in their first " + HEADER_LINES
                + " lines: " + missing);
    }

    private static boolean hasCheckedExtension(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot >= 0 && EXTENSIONS.contains(name.substring(dot + 1));
    }

    private static boolean hasHeader(Path file) {
        try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
            return lines.limit(HEADER_LINES).anyMatch(line -> line.contains(HEADER));
        } catch (IOException e) {
            throw new UncheckedIOException(file.toString(), e);
        } catch (UncheckedIOException e) {
            // Files.lines reports a decoding error (a non-UTF-8 file) lazily, without the path.
            throw new UncheckedIOException(file.toString(), e.getCause());
        }
    }
}
