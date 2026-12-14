// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Sub-command dispatch and exit codes 0/1/2 (contracts/runner-cli.md §Exit codes). */
class MainTest {

    private static final Path REPO = Path.of(System.getProperty("repo.root", "..")).toAbsolutePath().normalize();
    private static final Path FIXTURES = REPO.resolve("tests/fixtures/runner");
    private static final Path ECORE = FIXTURES.resolve("library.ecore");

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        return Main.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private void assertUsage(int code, String what) {
        assertEquals(2, code, stderr());
        String first = stderr().lines().findFirst().orElse("");
        assertTrue(first.startsWith("USAGE: "), stderr());
        assertTrue(first.contains(what), stderr());
        assertTrue(stderr().contains("etl --script"), "synopsis expected: " + stderr());
        assertTrue(stderr().contains("validate --model"), "synopsis expected: " + stderr());
    }

    @Test
    void noArgumentsIsAUsageError() {
        assertEquals(2, Main.run(new String[0]));
        assertUsage(run(), "sub-command");
    }

    @Test
    void unknownSubCommandIsAUsageError() {
        assertEquals(2, Main.run(new String[] {"frobnicate"}));
        assertUsage(run("frobnicate"), "frobnicate");
    }

    @Test
    void etlWithoutScriptIsAUsageError() {
        assertEquals(2, Main.run(new String[] {"etl", "--target", "OUT=xml,out.xml"}));
        assertUsage(run("etl", "--target", "OUT=xml,out.xml"), "--script");
    }

    @Test
    void etlWithoutTargetIsAUsageError() {
        assertUsage(run("etl", "--script", FIXTURES.resolve("copy.etl").toString()), "--target");
    }

    @Test
    void optionWithoutValueIsAUsageError() {
        assertUsage(run("etl", "--target", "OUT=xml,out.xml", "--script"), "--script");
    }

    @Test
    void unknownOptionIsAUsageError() {
        assertUsage(run("validate", "--model", "m.xmi", "--metamodel", "m.ecore", "--bogus", "x"), "--bogus");
    }

    @Test
    void malformedModelSpecIsAUsageError() {
        assertUsage(run("etl", "--script", "s.etl", "--target", "OUT=json,out.json"), "unknown kind");
    }

    @Test
    void malformedParamIsAUsageError() {
        assertUsage(run("etl", "--script", "s.etl", "--target", "OUT=xml,out.xml", "--param", "seed"), "seed");
    }

    @Test
    void validateWithoutMetamodelIsAUsageError() {
        assertUsage(run("validate", "--model", FIXTURES.resolve("library.xmi").toString()), "--metamodel");
    }

    @Test
    void invalidPathIsAUsageError() {
        assertUsage(run("validate", "--model", "m\u0000.xmi", "--metamodel", ECORE.toString()), "--model");
    }

    @Test
    void validateValidFixtureReturnsZero() {
        String[] args = {"validate", "--model", FIXTURES.resolve("library.xmi").toString(),
                "--metamodel", ECORE.toString()};
        assertEquals(0, Main.run(args));
        assertEquals(0, run(args), stderr());
        assertEquals("OK", stdout().strip());
    }

    @Test
    void validateInvalidFixtureReturnsOne() {
        int code = run("validate", "--model", FIXTURES.resolve("library-invalid.xmi").toString(),
                "--metamodel", ECORE.toString());
        assertEquals(1, code);
        assertTrue(stderr().startsWith("ERROR: "), stderr());
    }

    @Test
    void etlDispatchesSourcesAndTargets(@TempDir Path tmp) {
        Path target = tmp.resolve("copy.xmi");
        int code = run("etl", "--script", FIXTURES.resolve("copy.etl").toString(),
                "--source", "SRC=emf," + FIXTURES.resolve("library.xmi") + "," + ECORE,
                "--target", "TGT=emf," + target + "," + ECORE);
        assertEquals(0, code, stderr());
        assertTrue(Files.isRegularFile(target));
    }

    @Test
    void etlDispatchesParams(@TempDir Path tmp) {
        Path target = tmp.resolve("param.xmi");
        int code = run("etl", "--script", FIXTURES.resolve("param.etl").toString(),
                "--target", "TGT=emf," + target + "," + ECORE,
                "--param", "seed=42", "--param", "label=Params");
        assertEquals(0, code, stderr());
        assertTrue(stdout().contains("seed=42"), stdout());
        assertTrue(stderr().contains("WARNING: label is Params"), stderr());
    }

    @Test
    void duplicateParamIsAUsageError() {
        assertUsage(run("etl", "--script", "s.etl", "--target", "OUT=xml,out.xml",
                "--param", "seed=1", "--param", "seed=2"), "seed");
    }

    @Test
    void etlScriptFailureReturnsOne(@TempDir Path tmp) {
        Path target = tmp.resolve("out.xmi");
        int code = run("etl", "--script", FIXTURES.resolve("throw.etl").toString(),
                "--source", "SRC=emf," + FIXTURES.resolve("library.xmi") + "," + ECORE,
                "--target", "TGT=emf," + target + "," + ECORE);
        assertEquals(1, code);
        assertEquals("ERROR: library 'City' rejected", stderr().lines().findFirst().orElse(""), stderr());
        assertFalse(Files.exists(target));
    }
}
