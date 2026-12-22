// SPDX-License-Identifier: Apache-2.0
package org.momot.plant.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * T005: the default machine catalogue {@code /catalogue/default-catalogue.aml} on the main classpath
 * holds exactly the 14 classes of the default-catalogue table of data-model.md §1.1.
 */
class DefaultCatalogueTest {

    /** Kind → {Standard speed, Standard cost, Fast speed, Fast cost}: data-model.md §1.1. */
    private static final Map<String, double[]> TABLE = new LinkedHashMap<>();

    static {
        TABLE.put("Stack", new double[] {1, 20, 1.5, 32});
        TABLE.put("Crane", new double[] {1, 50, 1.5, 80});
        TABLE.put("Stamp", new double[] {1, 40, 1.5, 64});
        TABLE.put("Conveyor", new double[] {1, 30, 1.5, 48});
        TABLE.put("MT Ramp", new double[] {1, 10, 1.5, 16});
        TABLE.put("PWT Ramp", new double[] {1, 10, 1.5, 16});
        TABLE.put("PBT Ramp", new double[] {1, 10, 1.5, 16});
    }

    private static CaexModels models;
    private static Resource catalogue;

    @BeforeAll
    static void load() throws Exception {
        models = new CaexModels();
        URL url = DefaultCatalogueTest.class.getResource("/catalogue/default-catalogue.aml");
        assertNotNull(url, "default-catalogue.aml is not on the main classpath");
        catalogue = models.read(Path.of(url.toURI()));
    }

    @AfterAll
    static void discard() {
        // Null when load() failed: its own error is the one to report.
        if (models != null && catalogue != null) {
            models.discard(catalogue);
        }
    }

    @Test
    void holdsOnlyTheLibMachineCatalogue() {
        EObject file = CaexModels.caexFile(catalogue);
        List<EObject> libs = children(file, "SystemUnitClassLib");
        assertEquals(1, libs.size());
        assertEquals("MachineCatalogue", get(libs.get(0), "name"));
        assertTrue(children(file, "InstanceHierarchy").isEmpty(), "the catalogue holds a plant");
        assertTrue(children(file, "RoleClassLib").isEmpty());
        assertTrue(children(file, "InterfaceClassLib").isEmpty());
        assertTrue(children(file, "AttributeLib").isEmpty());
    }

    @Test
    void holdsTheFourteenClassesOfTheTable() {
        List<EObject> classes = children(lib(), "SystemUnitClass");
        assertEquals(14, classes.size());

        Map<String, EObject> byName = new LinkedHashMap<>();
        for (EObject c : classes) {
            assertNull(byName.put((String) get(c, "name"), c), "duplicate class " + get(c, "name"));
        }
        for (Map.Entry<String, double[]> row : TABLE.entrySet()) {
            String kind = row.getKey();
            double[] v = row.getValue();
            String base = kind.replace(' ', '_');
            assertClass(byName.get(base + "_Standard"), base + "_Standard", kind, v[0], v[1]);
            assertClass(byName.get(base + "_Fast"), base + "_Fast", kind, v[2], v[3]);
        }
    }

    private static void assertClass(EObject c, String name, String kind, double speed, double cost) {
        assertNotNull(c, "no class " + name);
        List<EObject> attributes = children(c, "Attribute");
        assertEquals(3, attributes.size(), name + ": Kind, Speed and Cost only");

        EObject k = attribute(c, "Kind");
        assertEquals(kind, get(k, "value"), name + ".Kind");
        assertEquals("xs:string", get(k, "attributeDataType"), name + ".Kind type");

        EObject s = attribute(c, "Speed");
        assertEquals(speed, Double.parseDouble((String) get(s, "value")), name + ".Speed");
        assertEquals("xs:double", get(s, "attributeDataType"), name + ".Speed type");

        EObject co = attribute(c, "Cost");
        assertEquals(cost, Double.parseDouble((String) get(co, "value")), name + ".Cost");
        assertEquals("xs:double", get(co, "attributeDataType"), name + ".Cost type");
        assertEquals("kEUR", get(co, "unit"), name + ".Cost unit");
    }

    private static EObject lib() {
        return children(CaexModels.caexFile(catalogue), "SystemUnitClassLib").get(0);
    }

    private static EObject attribute(EObject owner, String name) {
        for (EObject a : children(owner, "Attribute")) {
            if (name.equals(get(a, "name"))) {
                return a;
            }
        }
        throw new AssertionError(get(owner, "name") + " has no attribute " + name);
    }

    private static List<EObject> children(EObject owner, String className) {
        List<EObject> found = new ArrayList<>();
        for (EObject child : owner.eContents()) {
            if (child.eClass().getName().equals(className)) {
                found.add(child);
            }
        }
        return found;
    }

    private static Object get(EObject e, String feature) {
        return e.eGet(e.eClass().getEStructuralFeature(feature));
    }
}
