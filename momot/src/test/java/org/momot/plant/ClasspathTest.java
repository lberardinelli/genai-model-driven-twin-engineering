// SPDX-License-Identifier: Apache-2.0
package org.momot.plant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javax.script.ScriptEngine;
import javax.script.ScriptEngineManager;
import org.aml2pmif.runner.Metamodels;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.henshin.interpreter.EGraph;
import org.eclipse.emf.henshin.interpreter.Engine;
import org.eclipse.emf.henshin.interpreter.RuleApplication;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.eclipse.emf.henshin.interpreter.impl.EngineImpl;
import org.eclipse.emf.henshin.interpreter.impl.RuleApplicationImpl;
import org.eclipse.emf.henshin.model.Module;
import org.eclipse.emf.henshin.model.Rule;
import org.eclipse.emf.henshin.model.Unit;
import org.eclipse.emf.henshin.model.resource.HenshinResourceSet;
import org.eclipse.epsilon.common.parse.problem.ParseProblem;
import org.eclipse.epsilon.emc.emf.InMemoryEmfModel;
import org.eclipse.epsilon.etl.EtlModule;
import org.junit.jupiter.api.Test;

/**
 * T002, the gate of research.md R-1: one JVM loads CAEX 3.0, runs the public {@code aml2pmif.etl}
 * in place and applies the Henshin rule {@code swapModel} of {@code plant.henshin}, all on one copy
 * of EMF, taken from the MOMoT {@code plugins/} folder (R-1, R-3, R-4, R-8).
 */
class ClasspathTest {

    private static final Path PROJECT_DIR = Path.of("").toAbsolutePath();
    private static final Path REPO_ROOT = Path.of(System.getProperty("momot.repo.root")).toAbsolutePath().normalize();
    private static final Path PLUGINS =
            PROJECT_DIR.resolve("inputs/momot-a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a/plugins");
    private static final Path PPU = REPO_ROOT.resolve("examples/what-if/ppu-high-demand.aml");
    private static final Path HENSHIN = PROJECT_DIR.resolve("src/main/henshin/plant.henshin");
    private static final String CAEX_NS = "http://www.dke.de/CAEX/300";

    /** (1) Each EMF core class is on the classpath exactly once, in a jar of the MOMoT folder. */
    @Test
    void emfComesOnceFromTheMomotFolder() throws IOException {
        for (Class<?> type : List.of(EObject.class, EPackage.class, ResourceSetImpl.class)) {
            String resource = type.getName().replace('.', '/') + ".class";
            List<URL> urls = Collections.list(ClasspathTest.class.getClassLoader().getResources(resource));
            assertEquals(1, urls.size(), resource + " found " + urls.size() + " times: " + urls);
            String url = urls.get(0).toString();
            assertTrue(url.startsWith("jar:") && url.contains("!/"), resource + " is not in a jar: " + url);
            Path jar = Path.of(URI.create(url.substring("jar:".length(), url.indexOf("!/"))));
            assertTrue(jar.startsWith(PLUGINS), resource + " comes from " + jar + ", not from " + PLUGINS);
        }
    }

    /** (2) and (3): the public {@code Metamodels} reads the PPU; the public ETL runs on it in memory. */
    @Test
    void publicTransformationRunsInMemory() throws Exception {
        Metamodels metamodels = new Metamodels();
        List<EPackage> caex = withSubpackages(metamodels.loadMetamodel(REPO_ROOT.resolve("inputs/CAEX30.ecore")));
        List<EPackage> pmif = withSubpackages(metamodels.loadMetamodel(REPO_ROOT.resolve("metamodels/pmif.ecore")));
        Resource model = metamodels.loadModel(PPU);
        assertEquals(CAEX_NS, model.getContents().get(0).eClass().getEPackage().getNsURI());

        EObject qnm = transform(metamodels, model, caex, pmif);

        Set<String> servers = new TreeSet<>();
        for (EObject node : list(qnm, "nodes")) {
            if (node.eClass().getName().equals("Server")) {
                servers.add((String) get(node, "name"));
            }
        }
        assertEquals(new TreeSet<>(List.of("Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp")),
                servers);
        assertEquals(3, list(qnm, "workloads").size());
    }

    /** (4) {@code swapModel} of {@code plant.henshin} moves the Crane's class edge to {@code Crane_Fast}. */
    @Test
    void henshinSwapModelMovesTheClassEdge() throws Exception {
        Metamodels metamodels = new Metamodels();
        List<EPackage> caex = metamodels.loadMetamodel(REPO_ROOT.resolve("inputs/CAEX30.ecore"));
        Resource model = metamodels.loadModel(PPU);
        EPackage caexPackage = caex.get(0);
        // The resource root is the ExtendedMetaData DocumentRoot; its one child is the CAEXFile.
        EObject file = model.getContents().get(0).eContents().get(0);
        assertEquals("CAEXFile", file.eClass().getName());

        EObject library = create(caexPackage, "SystemUnitClassLib");
        set(library, "name", "MachineCatalogue");
        EObject standard = machineClass(caexPackage, "Crane_Standard", "Crane");
        EObject fast = machineClass(caexPackage, "Crane_Fast", "Crane");
        list(library, "systemUnitClass").add(standard);
        list(library, "systemUnitClass").add(fast);
        list(file, "systemUnitClassLib").add(library);
        EObject crane = resourceNamed(file, "Crane");
        set(crane, "baseSystemUnit", standard);

        HenshinResourceSet henshin = new HenshinResourceSet();
        henshin.getPackageRegistry().put(CAEX_NS, caexPackage);
        Module module = henshin.getModule(org.eclipse.emf.common.util.URI.createFileURI(HENSHIN.toString()), false);
        Unit unit = module.getUnit("swapModel");
        assertNotNull(unit, "no rule swapModel in " + HENSHIN);
        Rule rule = (Rule) unit;
        assertTrue(rule.isCheckDangling() && rule.isInjectiveMatching());
        assertSame(caexPackage, rule.getLhs().getNodes().get(0).getType().getEPackage(),
                "plant.henshin must type its nodes with the in-memory CAEX package");

        EGraph graph = new EGraphImpl(model);
        Engine engine = new EngineImpl();
        RuleApplication application = new RuleApplicationImpl(engine, graph, rule, null);
        for (Map.Entry<String, String> constant : Map.of(
                "RR_RESOURCE", "PPRRoleClassLib/Resource",
                "SRC_SERVER", "PMIFRoleClassLib/Node/Server",
                "EXEC", "Exec",
                "KIND", "Kind").entrySet()) {
            application.setParameterValue(constant.getKey(), constant.getValue());
        }
        try {
            assertTrue(application.execute(null), "swapModel did not apply");
        } finally {
            engine.shutdown();
        }

        assertSame(fast, get(crane, "baseSystemUnit"));
        assertSame(crane, application.getResultParameterValue("r"));
        assertSame(standard, application.getResultParameterValue("c"));
        assertSame(fast, application.getResultParameterValue("c2"));
    }

    /** (5) Logged only: whether a JavaScript engine is on the classpath (R-3). */
    @Test
    void reportsJavaScriptEngine() {
        ScriptEngine engine = new ScriptEngineManager().getEngineByName("JavaScript");
        System.out.println("ClasspathTest: JavaScript engine "
                + (engine == null ? "absent" : "present: " + engine.getFactory().getEngineName() + " "
                        + engine.getFactory().getEngineVersion()));
    }

    private static EObject transform(Metamodels metamodels, Resource model, List<EPackage> caex,
            List<EPackage> pmif) throws Exception {
        EtlModule module = new EtlModule();
        File script = REPO_ROOT.resolve("transformations/aml2pmif.etl").toFile();
        assertTrue(module.parse(script), "cannot parse " + script);
        for (ParseProblem problem : module.getParseProblems()) {
            assertTrue(problem.getSeverity() != ParseProblem.ERROR, problem.toString());
        }
        Path pmifPath = Files.createTempFile("pmif", ".xmi");
        Files.delete(pmifPath);
        Resource target = metamodels.createModel(pmifPath);
        InMemoryEmfModel caexModel = new InMemoryEmfModel("CAEX", model, caex);
        caexModel.setStoredOnDisposal(false);
        InMemoryEmfModel pmifModel = new InMemoryEmfModel("PMIF", target, pmif);
        pmifModel.setStoredOnDisposal(false);
        module.getContext().getModelRepository().addModel(caexModel);
        module.getContext().getModelRepository().addModel(pmifModel);
        try {
            module.execute();
        } finally {
            module.getContext().getModelRepository().dispose();
        }
        assertEquals(1, target.getContents().size(), "PMIF model has no single root");
        return target.getContents().get(0);
    }

    private static EObject machineClass(EPackage caex, String name, String kind) {
        EObject unitClass = create(caex, "SystemUnitClass");
        set(unitClass, "name", name);
        EObject attribute = create(caex, "Attribute");
        set(attribute, "name", "Kind");
        set(attribute, "value", kind);
        list(unitClass, "attribute").add(attribute);
        return unitClass;
    }

    private static EObject resourceNamed(EObject file, String name) {
        for (var it = file.eAllContents(); it.hasNext();) {
            EObject e = it.next();
            if (e.eClass().getName().equals("InternalElement") && name.equals(get(e, "name"))) {
                return e;
            }
        }
        throw new AssertionError("no InternalElement " + name);
    }

    private static List<EPackage> withSubpackages(List<EPackage> roots) {
        List<EPackage> all = new ArrayList<>();
        for (EPackage root : roots) {
            all.add(root);
            all.addAll(withSubpackages(root.getESubpackages()));
        }
        return all;
    }

    private static EObject create(EPackage p, String className) {
        return EcoreUtil.create((EClass) p.getEClassifier(className));
    }

    private static EStructuralFeature feature(EObject o, String name) {
        EStructuralFeature f = o.eClass().getEStructuralFeature(name);
        assertNotNull(f, o.eClass().getName() + " has no feature " + name);
        return f;
    }

    private static Object get(EObject o, String name) {
        return o.eGet(feature(o, name));
    }

    private static void set(EObject o, String name, Object value) {
        o.eSet(feature(o, name), value);
    }

    @SuppressWarnings("unchecked")
    private static EList<EObject> list(EObject o, String name) {
        return (EList<EObject>) get(o, name);
    }
}
