// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;

/**
 * T010: the {@code translate} subcommand of {@link Main} (contracts/optimize-cli.md "translate"):
 * exit 0 and the output written on success; exit 1, the {@code translate: <message>} line and no
 * output file on failure; exit 2 on a usage error, including an output that is the input.
 *
 * <p>T025: the usage errors of the {@code optimize} subcommand (contracts/optimize-cli.md
 * "optimize"): unknown or missing profile, non-integer seed, input not a file, missing or extra
 * argument give exit 2 before anything is written. The search itself is {@code OptimizeTest}'s.
 */
class MainTest {

    private static final Path DIR = Path.of("target/test-out/cli").toAbsolutePath();

    private static CaexModels models;
    private static Path catalogueModel;
    private static Path noWork;

    private final ByteArrayOutputStream errBuffer = new ByteArrayOutputStream();
    private final PrintStream err = new PrintStream(errBuffer, true, StandardCharsets.UTF_8);

    /** Writes the model with catalogue lifted from the public PPU, and a variant whose MT_S3 has no Work. */
    @BeforeAll
    static void writeInputs() throws Exception {
        models = new CaexModels();
        Files.createDirectories(DIR);
        Resource ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        Resource d = new Lifter(models).toCatalogueModel(ppu).model();
        catalogueModel = DIR.resolve("ppu-high-demand-with-catalogue.aml");
        models.write(d, catalogueModel);
        EcoreUtil.delete(CatalogueModels.attribute(element(d, "MT_S3"), CatalogueModels.WORK));
        noWork = DIR.resolve("no-work.aml");
        models.write(d, noWork);
        models.discard(d);
        models.discard(ppu);
    }

    @AfterAll
    static void release() {
        models = null;
    }

    @BeforeEach
    void cleanOutputs() throws IOException {
        Files.deleteIfExists(DIR.resolve("out.aml"));
    }

    @Test
    void successWritesTheTranslatedModel() throws Exception {
        Path out = DIR.resolve("out.aml");
        assertEquals(0, run("translate", catalogueModel.toString(), out.toString()), stderr());
        assertTrue(Files.isRegularFile(out), "no output written");
        Resource t = models.read(out);
        try {
            List<EObject> steps = CatalogueModels.steps(t);
            assertEquals(14, steps.size());
            for (EObject step : steps) {
                EObject st = CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME);
                assertNotNull(st, CatalogueModels.name(step) + " has no ServiceTime");
                assertEquals(number(CatalogueModels.attribute(step, CatalogueModels.WORK)), number(st), 0.0, CatalogueModels.name(step));
            }
        } finally {
            models.discard(t);
        }
    }

    @Test
    void outputFolderIsCreated() throws Exception {
        Path out = DIR.resolve("nested/deeper/out.aml");
        Files.deleteIfExists(out);
        assertEquals(0, run("translate", catalogueModel.toString(), out.toString()), stderr());
        assertTrue(Files.isRegularFile(out));
    }

    @Test
    void translatorErrorGivesExitOneAndNoOutput() {
        Path out = DIR.resolve("out.aml");
        assertEquals(1, run("translate", noWork.toString(), out.toString()));
        assertEquals("translate: step 'MT_S3': attribute 'Work' is missing", firstLine());
        assertFalse(Files.exists(out), "an output file was written");
    }

    @Test
    void translatorErrorRemovesTheOutputOfAPreviousRun() throws Exception {
        Path out = DIR.resolve("out.aml");
        Files.writeString(out, "stale");
        assertEquals(1, run("translate", noWork.toString(), out.toString()));
        assertFalse(Files.exists(out), "the stale output file is still there");
    }

    @Test
    void missingInputGivesExitOneNamingTheFile() {
        Path in = DIR.resolve("absent.aml");
        Path out = DIR.resolve("out.aml");
        assertEquals(1, run("translate", in.toString(), out.toString()));
        String line = firstLine();
        assertTrue(line.startsWith("translate: "), line);
        assertTrue(line.contains("absent.aml"), line);
        assertFalse(Files.exists(out));
    }

    @Test
    void missingArgumentsGiveExitTwo() {
        assertEquals(2, run());
        assertEquals(2, run("translate"));
        assertEquals(2, run("translate", catalogueModel.toString()));
        assertFalse(Files.exists(DIR.resolve("out.aml")));
    }

    @Test
    void extraArgumentGivesExitTwo() {
        Path out = DIR.resolve("out.aml");
        assertEquals(2, run("translate", catalogueModel.toString(), out.toString(), "extra"));
        assertFalse(Files.exists(out));
    }

    @Test
    void unknownSubcommandGivesExitTwo() {
        assertEquals(2, run("transmogrify", catalogueModel.toString(), DIR.resolve("out.aml").toString()));
        assertFalse(Files.exists(DIR.resolve("out.aml")));
    }

    @Test
    void outputEqualToInputGivesExitTwo() throws Exception {
        byte[] before = Files.readAllBytes(catalogueModel);
        assertEquals(2, run("translate", catalogueModel.toString(), catalogueModel.toString()));
        String sameByAnotherPath = DIR.resolve("nested/../ppu-high-demand-with-catalogue.aml").toString();
        Files.createDirectories(DIR.resolve("nested"));
        assertEquals(2, run("translate", catalogueModel.toString(), sameByAnotherPath));
        assertTrue(stderr().contains("translate: "), stderr());
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(catalogueModel)), "the input was changed");
    }

    @Test
    void outputThatIsAFolderGivesExitTwoAndKeepsTheFolder() throws Exception {
        Path folder = DIR.resolve("a-folder");
        Files.createDirectories(folder);
        assertEquals(2, run("translate", catalogueModel.toString(), folder.toString()));
        assertTrue(firstLine().startsWith("translate: "), stderr());
        assertTrue(Files.isDirectory(folder), "the output folder was removed");
    }

    // --- optimize (T025): usage errors, exit 2, nothing read or written ---------------------------

    @Test
    void unknownProfileGivesExitTwoTheExactLineAndWritesNothing() throws Exception {
        Path out = cleanOptimizeOut();
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "sojourn-cost"));
        assertEquals("optimize: unknown profile 'sojourn-cost'; supported profiles: capacity-cost", firstLine());
        assertFalse(Files.exists(out), "the output folder was created");
    }

    @Test
    void missingProfileGivesExitTwo() throws Exception {
        Path out = cleanOptimizeOut();
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString()));
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--seed", "7"));
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile"));
        assertTrue(firstLine().startsWith("optimize: "), stderr());
        errBuffer.reset();
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "--seed", "7"));
        assertTrue(firstLine().startsWith("optimize: missing value of --profile;"), stderr());
        assertFalse(Files.exists(out));
    }

    @Test
    void nonIntegerSeedGivesExitTwo() throws Exception {
        Path out = cleanOptimizeOut();
        for (String seed : new String[] {"abc", "4.2", "99999999999999999999", ""}) {
            assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "capacity-cost",
                    "--seed", seed), seed);
        }
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "capacity-cost", "--seed"));
        assertFalse(Files.exists(out));
    }

    @Test
    void badThreadsGiveExitTwo() throws Exception {
        Path out = cleanOptimizeOut();
        for (String threads : new String[] {"0", "-3", "abc", "2.5", "99999999999", ""}) {
            errBuffer.reset();
            assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "capacity-cost",
                    "--threads", threads), threads);
            assertEquals("optimize: the number of threads is not an integer >= 1: '" + threads + "'", firstLine());
        }
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "capacity-cost",
                "--threads"));
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "capacity-cost",
                "--threads", "2", "--threads", "2"));
        assertFalse(Files.exists(out));
    }

    @Test
    void inputThatIsNotAFileGivesExitTwo() throws Exception {
        Path out = cleanOptimizeOut();
        assertEquals(2, run("optimize", DIR.resolve("absent.aml").toString(), out.toString(),
                "--profile", "capacity-cost"));
        assertEquals(2, run("optimize", DIR.toString(), out.toString(), "--profile", "capacity-cost"));
        assertTrue(firstLine().startsWith("optimize: "), stderr());
        assertFalse(Files.exists(out));
    }

    @Test
    void missingOrExtraArgumentOrUnknownOptionGivesExitTwo() throws Exception {
        Path out = cleanOptimizeOut();
        assertEquals(2, run("optimize"));
        assertEquals(2, run("optimize", catalogueModel.toString(), "--profile", "capacity-cost"));
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "extra", "--profile", "capacity-cost"));
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "capacity-cost",
                "--profile", "capacity-cost"));
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "capacity-cost",
                "--budget", "5"));
        assertFalse(Files.exists(out));
    }

    @Test
    void outputThatIsAnExistingFileGivesExitTwo() throws Exception {
        Path out = DIR.resolve("optimize-out-file");
        Files.writeString(out, "keep");
        assertEquals(2, run("optimize", catalogueModel.toString(), out.toString(), "--profile", "capacity-cost"));
        assertEquals("keep", Files.readString(out));
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** An output folder of {@code optimize} that does not exist (no test runs a search into it). */
    private static Path cleanOptimizeOut() throws IOException {
        Path out = DIR.resolve("optimize-out");
        if (Files.exists(out)) {
            try (var walk = Files.walk(out)) {
                for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Files.delete(p);
                }
            }
        }
        return out;
    }

    private int run(String... args) {
        return new Main().run(args, err);
    }

    private String stderr() {
        return errBuffer.toString(StandardCharsets.UTF_8);
    }

    private String firstLine() {
        return stderr().lines().findFirst().orElse("");
    }

    private static double number(EObject attribute) {
        return Double.parseDouble(((String) CatalogueModels.get(attribute, "value")).strip());
    }

    private static EObject element(Resource m, String name) {
        for (var it = CaexModels.caexFile(m).eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalElement") && name.equals(CatalogueModels.name(e))) {
                return e;
            }
        }
        throw new AssertionError("no InternalElement " + name);
    }
}
