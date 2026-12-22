// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.henshin.model.Module;
import org.eclipse.emf.henshin.model.Rule;
import org.eclipse.emf.henshin.model.Unit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T004: {@link CaexModels} reads, writes and copies CAEX 3.0 models and loads the rules (research R-4). */
class CaexModelsTest {

    private static final Path OUT = Path.of("target/caex-models-test").toAbsolutePath();

    private static CaexModels models;
    private static Path ppu;

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        ppu = CaexModels.repoRoot().resolve("examples/what-if/ppu-high-demand.aml");
    }

    @Test
    void loadsBothMetamodelsOnce() {
        assertEquals(CaexModels.CAEX_NS, models.caexPackage().getNsURI());
        assertTrue(models.caexPackages().contains(models.caexPackage()));
        assertFalse(models.pmifPackages().isEmpty());
        assertSame(models.caexPackage(),
                models.metamodels().resourceSet().getPackageRegistry().getEPackage(CaexModels.CAEX_NS));
    }

    @Test
    void writeThenReadKeepsElementsLinksAndAttributes() throws Exception {
        Resource original = models.read(ppu);
        Path written = OUT.resolve("ppu-high-demand.aml");
        Files.deleteIfExists(written);
        models.write(original, written);
        assertTrue(Files.isRegularFile(written));
        assertEquals(ppu.toAbsolutePath().normalize().toString(), original.getURI().toFileString(),
                "write must not move the model to the written file");

        Resource reread = models.read(written);
        assertNotSame(original, reread);
        assertEquals("CAEXFile", CaexModels.caexFile(reread).eClass().getName());
        int elements = count(original, "InternalElement");
        assertTrue(elements > 0, "the PPU has no InternalElement");
        assertEquals(elements, count(reread, "InternalElement"));
        int links = count(original, "InternalLink");
        assertTrue(links > 0, "the PPU has no InternalLink");
        assertEquals(links, count(reread, "InternalLink"));
        List<String> attributes = attributes(original);
        assertFalse(attributes.isEmpty(), "the PPU has no Attribute");
        assertEquals(attributes, attributes(reread));
        models.discard(reread);
        models.discard(original);
    }

    @Test
    void deepCopyIsIndependentOfItsSource() throws Exception {
        Resource original = models.read(ppu);
        Resource copy = models.copy(original);
        assertNotSame(original, copy);
        assertNotSame(original.getURI(), copy.getURI());
        assertFalse(original.getURI().equals(copy.getURI()), "the copy needs a URI of its own");
        assertSame(models.metamodels().resourceSet(), copy.getResourceSet());
        assertTrue(EcoreUtil.equals(original.getContents(), copy.getContents()), "the copy differs from its source");

        // No object of the copy refers to an object of the source.
        for (var it = copy.getAllContents(); it.hasNext();) {
            EObject e = it.next();
            for (EReference reference : e.eClass().getEAllReferences()) {
                if (reference.isContainment() || reference.isContainer() || reference.isDerived()) {
                    continue;
                }
                Object value = e.eGet(reference);
                for (Object target : value instanceof List<?> l ? l : value == null ? List.of() : List.of(value)) {
                    assertFalse(target instanceof EObject t && t.eResource() == original,
                            e.eClass().getName() + "." + reference.getName() + " points into the source");
                }
            }
        }

        // Changing the copy leaves the source untouched.
        EObject element = first(copy, "InternalElement");
        EStructuralFeature name = element.eClass().getEStructuralFeature("name");
        String before = (String) first(original, "InternalElement").eGet(name);
        element.eSet(name, "changed-in-copy");
        assertEquals(before, first(original, "InternalElement").eGet(name));
        assertFalse(EcoreUtil.equals(original.getContents(), copy.getContents()));

        models.discard(copy);
        assertFalse(models.metamodels().resourceSet().getResources().contains(copy));
        models.discard(original);
    }

    @Test
    void loadsTheHenshinModuleWithSwapModel() {
        Module module = models.loadRules();
        Unit unit = module.getUnit("swapModel");
        assertNotNull(unit, "plant.henshin has no swapModel");
        Rule rule = (Rule) unit;
        assertSame(models.caexPackage(), rule.getLhs().getNodes().get(0).getType().getEPackage(),
                "plant.henshin must type its nodes with the in-memory CAEX package");
        assertSame(models.caexPackage(),
                models.henshinResourceSet().getPackageRegistry().getEPackage(CaexModels.CAEX_NS));
    }

    private static int count(Resource model, String className) {
        int n = 0;
        for (var it = model.getAllContents(); it.hasNext();) {
            if (it.next().eClass().getName().equals(className)) {
                n++;
            }
        }
        return n;
    }

    private static EObject first(Resource model, String className) {
        for (var it = model.getAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals(className)) {
                return e;
            }
        }
        throw new AssertionError("no " + className);
    }

    /** Every Attribute, in document order, as {@code name=value}. */
    private static List<String> attributes(Resource model) {
        List<String> all = new ArrayList<>();
        for (var it = model.getAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("Attribute")) {
                all.add(e.eGet(e.eClass().getEStructuralFeature("name")) + "="
                        + e.eGet(e.eClass().getEStructuralFeature("value")));
            }
        }
        return all;
    }
}
