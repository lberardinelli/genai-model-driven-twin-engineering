// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.it;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.momot.plant.model.CaexModels;
import org.momot.plant.model.CatalogueModels;
import org.momot.plant.model.Lifter;
import org.momot.plant.translate.Translator;

/**
 * T011: a translated model runs through the public chain (spec.md US3 scenario 3) and every step of
 * every translated model written has {@code ServiceTime = Work / Speed} of its resource's class
 * (SC-007).
 *
 * <p>The model with catalogue lifted from the public {@code ppu-high-demand.aml}, and a variant with the Crane on
 * {@code Crane_Fast}, are translated and written under {@code target/it/translate/}; each goes
 * through {@code ../scripts/run.sh <translated.aml> <out> --seed 42} (research.md R-13: inherits
 * {@code TMPDIR}, timeout 600 s). The SC-007 check reads each written file back and follows the
 * step-resource link itself (data-model.md §1.4), independently of the translator.
 */
class TranslateChainIT {

    private static final Path DIR = Path.of("target/it/translate").toAbsolutePath();
    private static final long TIMEOUT_SECONDS = 600;
    private static final double TOLERANCE = 1e-9;

    private static CaexModels models;
    private static Lifter lifter;
    private static Translator translator;
    private static Resource ppu;

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        lifter = new Lifter(models);
        translator = new Translator(models);
        ppu = models.read(CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml"));
        Files.createDirectories(DIR);
    }

    @AfterAll
    static void release() {
        if (models != null && ppu != null) {
            models.discard(ppu);
        }
        models = null;
    }

    /** The lifted PPU as is: every class has speed 1. */
    @Test
    void liftedPpuRunsThroughThePublicChain() throws Exception {
        Path translated = translateAndWrite("ppu-high-demand", d -> { });
        assertServiceTimeIsWorkOverSpeed(translated, false);
        runChain(translated, DIR.resolve("ppu-high-demand-chain"));
    }

    /** The Crane on Crane_Fast: its steps get a ServiceTime below their Work. */
    @Test
    void craneOnFastClassRunsThroughThePublicChain() throws Exception {
        Path translated = translateAndWrite("ppu-crane-fast",
                d -> CatalogueModels.set(element(d, "Crane"), "refBaseSystemUnitPath", "MachineCatalogue/Crane_Fast"));
        assertServiceTimeIsWorkOverSpeed(translated, true);
        runChain(translated, DIR.resolve("ppu-crane-fast-chain"));
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** Lifts the PPU, applies {@code change}, translates it and writes {@code <name>.aml}. */
    private static Path translateAndWrite(String name, Consumer<Resource> change)
            throws Exception {
        Resource d = lifter.toCatalogueModel(ppu).model();
        Resource t = null;
        try {
            change.accept(d);
            t = translator.translate(d);
            Path out = DIR.resolve(name + ".aml");
            models.write(t, out);
            assertTrue(Files.isRegularFile(out), "not written: " + out);
            return out;
        } finally {
            if (t != null) {
                models.discard(t);
            }
            models.discard(d);
        }
    }

    /**
     * SC-007 on the written file: for every step, the resource on side B of the link from its
     * interface {@code Resource}, its class in the MachineCatalogue, and
     * {@code ServiceTime = Work / Speed} to {@value #TOLERANCE}.
     *
     * @param expectFaster whether some step must run on a class with {@code Speed != 1}
     */
    private static void assertServiceTimeIsWorkOverSpeed(Path file, boolean expectFaster) throws Exception {
        Resource m = models.read(file);
        try {
            List<EObject> steps = CatalogueModels.steps(m);
            assertEquals(14, steps.size(), "steps of " + file.getFileName());
            Map<String, EObject> owners = interfaceOwners(m);
            Map<String, String> links = links(m);
            EObject catalogue = CatalogueModels.catalogue(m);
            assertNotNull(catalogue, "no MachineCatalogue in " + file.getFileName());
            boolean faster = false;
            for (EObject step : steps) {
                String name = CatalogueModels.name(step);
                double work = number(CatalogueModels.attribute(step, CatalogueModels.WORK), name + ".Work");
                double serviceTime = number(CatalogueModels.attribute(step, CatalogueModels.SERVICE_TIME), name + ".ServiceTime");
                double speed = number(CatalogueModels.attribute(classOf(resourceOf(step, owners, links), catalogue), "Speed"),
                        name + " Speed");
                assertEquals(work / speed, serviceTime, TOLERANCE, name + ": ServiceTime = Work / Speed");
                faster |= speed != 1.0;
            }
            assertEquals(expectFaster, faster, "some step runs on a class with Speed != 1");
        } finally {
            models.discard(m);
        }
    }

    /** Runs the public chain on {@code model} into a fresh {@code out}; asserts exit 0 and a report. */
    private static void runChain(Path model, Path out) throws Exception {
        deleteRecursively(out);
        Path log = DIR.resolve(out.getFileName() + ".log");
        ProcessBuilder pb = new ProcessBuilder(
                CaexModels.repoRoot().resolve("scripts/run.sh").toString(),
                model.toString(), out.toString(), "--seed", "42")
                .redirectErrorStream(true)
                .redirectOutput(log.toFile());
        // The environment, TMPDIR included, is inherited; outside check.sh keep it under build/tmp.
        if (System.getenv("TMPDIR") == null) {
            pb.environment().put("TMPDIR", System.getProperty("java.io.tmpdir"));
        }
        Process process = pb.start();
        if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            fail("run.sh did not end within " + TIMEOUT_SECONDS + " s; see " + log);
        }
        assertEquals(0, process.exitValue(), "run.sh exit code; output:\n" + Files.readString(log, StandardCharsets.UTF_8));
        Path report = out.resolve("report.md");
        assertTrue(Files.isRegularFile(report), "no report.md in " + out);
        String text = Files.readString(report, StandardCharsets.UTF_8);
        assertFalse(text.isBlank(), "report.md is empty");
        assertTrue(text.contains("| Station"), "report.md has no station table:\n" + text);
    }

    /** Interface ID → the instance-hierarchy element owning that external interface. */
    private static Map<String, EObject> interfaceOwners(Resource m) {
        Map<String, EObject> owners = new HashMap<>();
        for (EObject e : internalElements(m)) {
            for (EObject iface : CatalogueModels.list(e, "externalInterface")) {
                Object id = CatalogueModels.get(iface, "iD");
                if (id != null) {
                    owners.putIfAbsent(id.toString(), e);
                }
            }
        }
        return owners;
    }

    /** RefPartnerSideA → RefPartnerSideB of every InternalLink of the model. */
    private static Map<String, String> links(Resource m) {
        Map<String, String> links = new HashMap<>();
        for (var it = CaexModels.caexFile(m).eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalLink")) {
                Object a = CatalogueModels.get(e, "refPartnerSideA");
                Object b = CatalogueModels.get(e, "refPartnerSideB");
                if (a != null && b != null) {
                    links.putIfAbsent(a.toString(), b.toString());
                }
            }
        }
        return links;
    }

    /** The resource on side B of the link whose side A is the step's interface {@code Resource}. */
    private static EObject resourceOf(EObject step, Map<String, EObject> owners, Map<String, String> links) {
        String name = CatalogueModels.name(step);
        EObject iface = CatalogueModels.list(step, "externalInterface").stream()
                .filter(i -> "Resource".equals(CatalogueModels.name(i)))
                .findFirst()
                .orElseThrow(() -> new AssertionError(name + " has no interface Resource"));
        String sideB = links.get(String.valueOf(CatalogueModels.get(iface, "iD")));
        EObject resource = sideB == null ? null : owners.get(sideB);
        if (resource == null) {
            throw new AssertionError(name + " is linked to no resource");
        }
        return resource;
    }

    /** The MachineCatalogue class named by the resource's RefBaseSystemUnitPath. */
    private static EObject classOf(EObject resource, EObject catalogue) {
        Object path = CatalogueModels.get(resource, "refBaseSystemUnitPath");
        for (EObject c : CatalogueModels.list(catalogue, "systemUnitClass")) {
            if ((CatalogueModels.CATALOGUE + "/" + CatalogueModels.name(c)).equals(path)) {
                return c;
            }
        }
        throw new AssertionError("resource '" + CatalogueModels.name(resource) + "': no class " + path);
    }

    private static double number(EObject attribute, String what) {
        assertNotNull(attribute, what + " is missing");
        if (!(CatalogueModels.get(attribute, "value") instanceof String value)) {
            throw new AssertionError(what + " has no value");
        }
        try {
            return Double.parseDouble(value.strip());
        } catch (NumberFormatException e) {
            throw new AssertionError(what + " is not a number: '" + value + "'", e);
        }
    }

    private static List<EObject> internalElements(Resource m) {
        List<EObject> found = new ArrayList<>();
        for (EObject hierarchy : CatalogueModels.list(CaexModels.caexFile(m), "instanceHierarchy")) {
            for (var it = hierarchy.eAllContents(); it.hasNext();) {
                EObject e = it.next();
                if (e.eClass().getName().equals("InternalElement")) {
                    found.add(e);
                }
            }
        }
        return found;
    }

    private static EObject element(Resource m, String name) {
        return internalElements(m).stream()
                .filter(e -> name.equals(CatalogueModels.name(e)))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no InternalElement " + name));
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
