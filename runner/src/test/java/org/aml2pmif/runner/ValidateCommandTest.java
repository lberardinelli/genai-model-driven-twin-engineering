// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The {@code validate} sub-command (contracts/runner-cli.md §validate). */
class ValidateCommandTest {

    private static final Path REPO = Path.of(System.getProperty("repo.root", "..")).toAbsolutePath().normalize();
    private static final Path FIXTURES = REPO.resolve("tests/fixtures/runner");
    private static final Path ECORE = FIXTURES.resolve("library.ecore");

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private ValidateCommand command;

    @BeforeEach
    void setUp() {
        command = new ValidateCommand(new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    @Test
    void validModelPrintsOk() {
        int code = command.run(FIXTURES.resolve("library.xmi"), ECORE);

        assertEquals(0, code, stderr());
        assertEquals("OK", stdout().strip());
        assertEquals("", stderr());
    }

    @Test
    void missingRequiredFeaturePrintsOneErrorLinePerProblem() {
        int code = command.run(FIXTURES.resolve("library-invalid.xmi"), ECORE);

        assertEquals(1, code);
        List<String> lines = stderr().lines().toList();
        assertEquals(1, lines.size(), stderr());
        assertTrue(lines.get(0).startsWith("ERROR: "), stderr());
        assertTrue(lines.get(0).contains("'title'"), stderr());
        assertTrue(lines.get(0).contains("Book (//@books.1)"), stderr());
        assertEquals("", stdout());
    }

    @Test
    void malformedModelIsALoadErrorNamingTheFile(@TempDir Path tmp) throws Exception {
        Path broken = tmp.resolve("broken.xmi");
        Files.writeString(broken, "<library:Library xmlns:library=\"http://aml2pmif/test/library\"");

        int code = command.run(broken, ECORE);

        assertEquals(1, code);
        String first = stderr().lines().findFirst().orElse("");
        assertTrue(first.startsWith("ERROR: "), stderr());
        assertTrue(first.contains("broken.xmi"), stderr());
    }

    @Test
    void missingMetamodelIsALoadError() {
        int code = command.run(FIXTURES.resolve("library.xmi"), FIXTURES.resolve("missing.ecore"));

        assertEquals(1, code);
        assertTrue(stderr().startsWith("ERROR: "), stderr());
        assertTrue(stderr().contains("missing.ecore"), stderr());
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }
}
