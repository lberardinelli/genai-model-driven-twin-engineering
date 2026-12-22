// SPDX-License-Identifier: Apache-2.0
package org.momot.plant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.ac.tuwien.big.moea.search.algorithm.EvolutionaryAlgorithmFactory;
import at.ac.tuwien.big.moea.search.algorithm.provider.IRegisteredAlgorithm;
import at.ac.tuwien.big.moea.search.fitness.dimension.IFitnessDimension.FunctionType;
import at.ac.tuwien.big.momot.ModuleManager;
import at.ac.tuwien.big.momot.TransformationSearchOrchestration;
import at.ac.tuwien.big.momot.problem.solution.TransformationSolution;
import at.ac.tuwien.big.momot.problem.unit.parameter.fix.FixValue;
import at.ac.tuwien.big.momot.search.algorithm.operator.mutation.TransformationPlaceholderMutation;
import at.ac.tuwien.big.momot.search.algorithm.operator.mutation.TransformationVariableMutation;
import at.ac.tuwien.big.momot.search.fitness.EGraphMultiDimensionalFitnessFunction;
import at.ac.tuwien.big.momot.search.fitness.IEGraphMultiDimensionalFitnessFunction;
import at.ac.tuwien.big.momot.search.fitness.dimension.AbstractEGraphFitnessDimension;
import at.ac.tuwien.big.momot.search.solution.repair.TransformationPlaceholderRepairer;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.aml2pmif.runner.Metamodels;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.eclipse.emf.henshin.interpreter.EGraph;
import org.eclipse.emf.henshin.interpreter.impl.EGraphImpl;
import org.eclipse.emf.henshin.model.Module;
import org.eclipse.emf.henshin.model.Unit;
import org.eclipse.emf.henshin.model.resource.HenshinResourceSet;
import org.junit.jupiter.api.Test;
import org.moeaframework.algorithm.NSGAII;
import org.moeaframework.core.PRNG;
import org.moeaframework.core.Solution;
import org.moeaframework.core.operator.OnePointCrossover;
import org.moeaframework.core.population.NondominatedPopulation;
import org.moeaframework.core.selection.TournamentSelection;

/**
 * T003: MOMoT and MOEA Framework run on the classpath proven by {@link ClasspathTest}. A MOMoT
 * orchestration (NSGA-II) searches with {@code swapModel} of {@code plant.henshin} on the PPU plus a
 * two-class Crane catalogue, minimizing the number of resources whose class ends with {@code _Fast}
 * (research.md R-11).
 */
class MomotSmokeTest {

    private static final Path PROJECT_DIR = Path.of("").toAbsolutePath();
    private static final Path REPO_ROOT = Path.of(System.getProperty("momot.repo.root")).toAbsolutePath().normalize();
    private static final Path PPU = REPO_ROOT.resolve("examples/what-if/ppu-high-demand.aml");
    private static final Path HENSHIN = PROJECT_DIR.resolve("src/main/henshin/plant.henshin");
    private static final String CAEX_NS = "http://www.dke.de/CAEX/300";

    private static final int SOLUTION_LENGTH = 2;
    private static final int POPULATION = 4;
    private static final int EVALUATIONS = 10;
    private static final long SEED = 42;

    @Test
    void orchestrationEndsWithANonEmptyPopulation() throws Exception {
        Metamodels metamodels = new Metamodels();
        EPackage caex = metamodels.loadMetamodel(REPO_ROOT.resolve("inputs/CAEX30.ecore")).get(0);
        Resource model = metamodels.loadModel(PPU);
        addCraneCatalogue(caex, model);

        HenshinResourceSet resourceSet = new HenshinResourceSet();
        resourceSet.getPackageRegistry().put(CAEX_NS, caex);
        Module module = resourceSet.getModule(URI.createFileURI(HENSHIN.toString()), false);
        Unit swapModel = module.getUnit("swapModel");
        assertNotNull(swapModel, "no rule swapModel in " + HENSHIN);

        // addModule registers the module's imported packages (the same CAEX EPackage) in the
        // manager's own resource set.
        ModuleManager moduleManager = new ModuleManager();
        moduleManager.addModule(module);
        // The smoke search uses swapModel only: the other rules of plant.henshin need parameter
        // values (fresh tokens, more constants) that only the real search supplies.
        for (Unit unit : List.copyOf(module.getUnits())) {
            if (unit != swapModel) {
                moduleManager.removeUnit(unit);
            }
        }
        // Constant rule parameters are supplied as MOMoT parameter values (FixValue).
        for (Map.Entry<String, String> constant : Map.of(
                "RR_RESOURCE", "PPRRoleClassLib/Resource",
                "SRC_SERVER", "PMIFRoleClassLib/Node/Server",
                "EXEC", "Exec",
                "KIND", "Kind").entrySet()) {
            assertTrue(moduleManager.setParameterValue(swapModel.getParameter(constant.getKey()),
                    new FixValue<>(constant.getValue())), "cannot set " + constant.getKey());
        }

        // MOEA Framework's PRNG drives MOMoT's own choices (unit, match, mutation); deterministic
        // matching stops Henshin from shuffling candidate matches with an unseeded Random.
        PRNG.setSeed(SEED);
        EGraph graph = new EGraphImpl(model);
        TransformationSearchOrchestration orchestration = new TransformationSearchOrchestration(moduleManager, graph,
                SOLUTION_LENGTH);
        orchestration.setDeterministic(true);

        IEGraphMultiDimensionalFitnessFunction fitness = new EGraphMultiDimensionalFitnessFunction();
        fitness.addObjective(new AbstractEGraphFitnessDimension("fastResources", FunctionType.Minimum) {
            @Override
            protected double internalEvaluate(TransformationSolution solution) {
                return fastResources(solution.execute());
            }
        });
        fitness.setSolutionRepairer(new TransformationPlaceholderRepairer());
        orchestration.setFitnessFunction(fitness);

        EvolutionaryAlgorithmFactory<TransformationSolution> moea =
                orchestration.createEvolutionaryAlgorithmFactory(POPULATION);
        IRegisteredAlgorithm<NSGAII> nsga2 = moea.createNSGAII(
                new TournamentSelection(2),
                new OnePointCrossover(1.0),
                new TransformationPlaceholderMutation(0.15),
                new TransformationVariableMutation(orchestration.getSearchHelper(), 0.10));
        orchestration.addAlgorithm("NSGAII", nsga2);

        // The algorithm the orchestration registered, run directly: MOMoT's SearchExperiment always
        // attaches MOEA's Instrumenter, whose reflective walk of the algorithm fails on EMF objects
        // (ClassCastException on XMLCalendar), see research.md R-11.
        NSGAII algorithm = nsga2.createAlgorithm();
        algorithm.run(EVALUATIONS);

        assertTrue(algorithm.getNumberOfEvaluations() >= EVALUATIONS);
        NondominatedPopulation population = algorithm.getResult();
        assertFalse(population.isEmpty(), "the search ended with an empty population");
        for (Solution solution : population) {
            assertTrue(solution instanceof TransformationSolution);
            System.out.println("MomotSmokeTest: fastResources=" + solution.getObjectiveValue(0) + " " + solution);
        }
    }

    /** As ClasspathTest step 4: a catalogue with Crane_Standard and Crane_Fast; the Crane uses the first. */
    private static void addCraneCatalogue(EPackage caex, Resource model) {
        EObject file = model.getContents().get(0).eContents().get(0);
        assertEquals("CAEXFile", file.eClass().getName());
        EObject library = create(caex, "SystemUnitClassLib");
        set(library, "name", "MachineCatalogue");
        EObject standard = machineClass(caex, "Crane_Standard", "Crane");
        EObject fast = machineClass(caex, "Crane_Fast", "Crane");
        list(library, "systemUnitClass").add(standard);
        list(library, "systemUnitClass").add(fast);
        list(file, "systemUnitClassLib").add(library);
        set(resourceNamed(file, "Crane"), "baseSystemUnit", standard);
    }

    /** Number of InternalElements whose baseSystemUnit is a class named {@code *_Fast}. */
    private static double fastResources(EGraph graph) {
        int count = 0;
        for (EObject e : graph) {
            if (e.eClass().getName().equals("InternalElement")) {
                Object unitClass = get(e, "baseSystemUnit");
                if (unitClass instanceof EObject c && String.valueOf(get(c, "name")).endsWith("_Fast")) {
                    count++;
                }
            }
        }
        return count;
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
