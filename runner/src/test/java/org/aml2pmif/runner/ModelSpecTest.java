// SPDX-License-Identifier: Apache-2.0
package org.aml2pmif.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Model specifications {@code NAME=KIND,PATH[,METAMODEL]} (contracts/runner-cli.md). */
class ModelSpecTest {

    @Test
    void parsesEmfSpecWithMetamodel() {
        ModelSpec spec = ModelSpec.parse("CAEX=emf,examples/ppu.aml,inputs/CAEX30.ecore");
        assertEquals("CAEX", spec.name());
        assertEquals(ModelSpec.Kind.EMF, spec.kind());
        assertEquals(Path.of("examples/ppu.aml"), spec.path());
        assertEquals(Path.of("inputs/CAEX30.ecore"), spec.metamodel());
    }

    @Test
    void parsesXmlSpecWithoutMetamodel() {
        ModelSpec spec = ModelSpec.parse("JSIM=xml,out/jmt-model.jsim");
        assertEquals("JSIM", spec.name());
        assertEquals(ModelSpec.Kind.XML, spec.kind());
        assertEquals(Path.of("out/jmt-model.jsim"), spec.path());
        assertNull(spec.metamodel());
    }

    @Test
    void rejectsUnknownKind() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ModelSpec.parse("M=csv,data.csv"));
        assertTrue(e.getMessage().contains("csv"), e.getMessage());
    }

    @Test
    void rejectsEmfWithoutMetamodel() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ModelSpec.parse("PMIF=emf,out/pmif.xmi"));
        assertTrue(e.getMessage().contains("metamodel"), e.getMessage());
    }

    @Test
    void rejectsXmlWithMetamodel() {
        assertThrows(IllegalArgumentException.class,
                () -> ModelSpec.parse("JSIM=xml,out/jmt-model.jsim,metamodels/pmif.ecore"));
    }

    @Test
    void rejectsMalformedSpecs() {
        for (String bad : List.of("", "PMIF", "=emf,a.xmi,b.ecore", "PMIF=", "PMIF=emf",
                "PMIF=emf,,b.ecore", "PMIF=emf,a.xmi,", "PMIF=emf,a.xmi,b.ecore,extra")) {
            assertThrows(IllegalArgumentException.class, () -> ModelSpec.parse(bad), bad);
        }
    }

    @Test
    void parsesListOfDistinctNames() {
        List<ModelSpec> specs = ModelSpec.parseAll(List.of(
                "PMIF=emf,out/pmif.xmi,metamodels/pmif.ecore",
                "RES=xml,out/jmt-model.jsim-result.jsim"));
        assertEquals(List.of("PMIF", "RES"), specs.stream().map(ModelSpec::name).toList());
    }

    @Test
    void rejectsDuplicateNamesInList() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ModelSpec.parseAll(List.of(
                        "PMIF=emf,a.xmi,metamodels/pmif.ecore",
                        "PMIF=xml,b.xml")));
        assertTrue(e.getMessage().contains("PMIF"), e.getMessage());
    }
}
