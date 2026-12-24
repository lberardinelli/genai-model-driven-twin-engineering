---

description: "Task list for the MOMoT search of plant models, capacity vs cost"
---

# Tasks: MOMoT search of plant models, capacity vs cost

**Input**: Design documents from `specs/002-momot-plant-search/` (all paths below are relative to
`momot/`, the project root; `../` is the repository root, read-only).

**Prerequisites**: [plan.md](plan.md), [spec.md](spec.md), [research.md](research.md),
[data-model.md](data-model.md), [contracts/](contracts/), [quickstart.md](quickstart.md),
`.specify/memory/constitution.md`.

**Tests**: required. Constitution M5 (test-first): in every task the named test is written
first and seen failing (or, for an assertion-only task, seen running), then the code is written.
Every task ends with `scripts/check.sh` exiting 0; from T001 on, it runs **every** test of the
project (surefire `*Test`, failsafe `*IT`).

**Rules for every task** (each task is done by a fresh session with no memory of the others):

- Read the constitution and the documents the task cites; nothing else is assumed.
- Write only inside `momot/`. `../scripts/`, `../transformations/`,
  `../metamodels/`, `../inputs/`, `../examples/`, `../runner/` are read in place, never
  copied or changed (FR-031, M3).
- Run Maven only through `scripts/check.sh`. Public files are reached through the system property
  `momot.repo.root` (set by the POM to `${project.basedir}/..`), never by hard-coded paths.
- Every new source file (Java, EOL, Henshin, shell, `.aml` fixture) carries an SPDX
  `Apache-2.0` header in the comment syntax of its language (M8); English only.
- Java package root: `org.momot.plant` under `src/main/java/` and `src/test/java/`.
- Test fixtures: prefer building variants **in memory** from
  `../examples/what-if/ppu-high-demand.aml` (lifted when a D model is needed); a task adds files
  under `src/test/resources/models/` only where it says so.
- Do not commit (the task runner does).

**Fact found while writing this list** (research.md assumed the MOMoT jars absent): the folder
`inputs/momot-a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a/plugins/` now holds 67 plain jars,
including `org.eclipse.emf.common-2.24.0.jar`, `org.eclipse.emf.ecore-2.26.0.jar`,
`org.eclipse.emf.ecore.xmi-2.16.0.jar` (no `ecore.change`), Henshin
`org.eclipse.emf.henshin.{model,interpreter}_1.8.1.*.jar` (1.8.1, not 1.8.0), `nashorn-core-15.4.jar`,
`MOEAFramework-5.1.jar`, `at.ac.tuwien.big.momot.core-2.0.0-SNAPSHOT.jar`, `guava-31.0.1-jre.jar`,
`antlr-runtime-3.2.jar`, and **two versions** of `commons-lang3`, `commons-math3` and `asm`. Not
every jar has a `Bundle-SymbolicName`. T001 and T002 handle this; T002 records the outcome in
research.md.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on an incomplete task)
- **[Story]**: the user story of spec.md the task serves (US1…US5)

---

## Phase 1: Setup and the classpath proof

**Purpose**: the build, `scripts/check.sh`, and the proof of the known risk of research.md R-1
(MOMoT/Henshin and Epsilon in one JVM with one EMF). Nothing else starts before T002 passes.

- [X] T001 Create `scripts/check.sh` and `pom.xml`, with their test
  `src/test/java/org/momot/plant/BuildSmokeTest.java`.
  `scripts/check.sh` (bash, `set -euo pipefail`, runnable from any directory) follows research.md
  R-14 steps 1–6 exactly: `cd` to `momot`; `TMPDIR=$PWD/build/tmp`,
  `MAVEN_OPTS=-Djava.io.tmpdir=$TMPDIR`; checks every input of R-14 step 2 and names each missing
  one (for the runner jar: "run ../scripts/check.sh first"); writes `build/maven-settings.xml`
  from `https_proxy` with the same parsing as `../scripts/check.sh` (read it, do not change or
  call it); writes `build/momot-bundles.txt` (one line per jar of `plugins/`, sorted by file name:
  file name, `Bundle-SymbolicName` or `-`, `Bundle-Version` or `-`), `build/momot-excluded.txt`
  (jars left out by R-1 rule 3: those whose library Maven also puts on the classpath through
  Epsilon — determine the list from `mvn dependency:list` of the POM, at least checking Guava and
  `antlr-runtime`; one file name per line) and `build/momot-classpath.jar` (R-2: an empty jar built
  with `jar --create --manifest`, whose `Class-Path` lists, as URLs relative to `build/`, every
  other jar of `plugins/`, sorted; nested `Bundle-ClassPath` jars unpacked under
  `build/momot-nested/` per R-2; manifest lines wrapped at 72 bytes); then runs
  `../inputs/apache-maven-3.9.12/bin/mvn -q -B -Dmaven.repo.local=.m2/repository
  [-s build/maven-settings.xml] verify` and exits with its status.
  `pom.xml` (plan.md "Primary Dependencies", research.md R-1, R-2, R-4, R-14): Java 21;
  `org.eclipse.epsilon:org.eclipse.epsilon.etl.engine` and `org.eclipse.epsilon.emc.emf` 2.9.0 with
  `<exclusions>` on `org.eclipse.emf:org.eclipse.emf.common`, `org.eclipse.emf.ecore`,
  `org.eclipse.emf.ecore.xmi` (the folder has no `ecore.change`: keep it from Maven Central, R-1
  rule 4); `system` dependencies on `${project.basedir}/../runner/target/original-aml2pmif-runner.jar`
  and, **last**, `${project.basedir}/build/momot-classpath.jar`; JUnit Jupiter 5.14.5; pinned
  compiler, surefire, failsafe (`*IT`, goals `integration-test` + `verify`) and dependency plugins,
  the latter running `build-classpath` to `target/classpath.txt`; surefire and failsafe get
  `-Djava.io.tmpdir=${project.basedir}/build/tmp` and system property
  `momot.repo.root=${project.basedir}/..`.
  `BuildSmokeTest` asserts that `momot.repo.root` points at a folder holding
  `transformations/aml2pmif.etl`, that `java.io.tmpdir` is under `build/tmp`, and that
  `build/momot-classpath.jar` exists with a non-empty `Class-Path`. Done when `scripts/check.sh`
  exits 0.

- [X] T002 Prove one JVM loads CAEX 3.0, runs the public `aml2pmif.etl` and applies a Henshin rule:
  write `src/test/java/org/momot/plant/ClasspathTest.java` first, then
  `src/main/henshin/plant.henshin` holding only the rule `swapModel` of
  contracts/henshin-rules.md (parameters only, no script expressions, R-3; `checkDangling` and
  `injectiveMatching` true). The test, run by surefire through `scripts/check.sh`, in one JVM:
  (1) `EObject.class`, `EPackage.class`, `ResourceSetImpl.class` each resolve to exactly one URL
  (`ClassLoader.getResources`) and that URL is a jar of the MOMoT `plugins/` folder; (2) loads
  `../inputs/CAEX30.ecore` and reads `../examples/what-if/ppu-high-demand.aml` with the public
  `org.aml2pmif.runner.Metamodels` (R-4; read its source under `../runner/src/` to learn its API);
  (3) runs `../transformations/aml2pmif.etl`, parsed from its file in place, on that model with
  two `InMemoryEmfModel`s `CAEX` and `PMIF` (`../metamodels/pmif.ecore`) and asserts the PMIF
  model has 7 servers named Stack, Crane, Stamp, Conveyor, MT Ramp, PWT Ramp, PBT Ramp and 3
  workloads; (4) in Java, adds to the model a `SystemUnitClassLib` `MachineCatalogue` with
  `Crane_Standard` and `Crane_Fast` (attribute `Kind`=`Crane` on each), sets the Crane's
  `baseSystemUnit` to `Crane_Standard`, loads `plant.henshin` in a `HenshinResourceSet` whose
  package registry holds the same CAEX `EPackage`, applies `swapModel` with the Henshin interpreter
  (constant parameters set by the test) and asserts the edge now points to `Crane_Fast`; (5)
  records whether `new ScriptEngineManager().getEngineByName("JavaScript")` returns an engine (log
  only). If (1), (4) linkage fails, apply research.md R-1's fallback in `pom.xml` and
  `scripts/check.sh`; if neither choice passes, or Henshin needs a script engine none provides,
  stop and report (R-1, R-3). Finally update research.md R-1 and R-3 with what passed: the EMF
  choice, the jars left out, nested jars (yes/no), Henshin 1.8.1 found instead of 1.8.0, the
  JavaScript engine (nashorn-core 15.4 present). Utilization values are asserted later by
  `AnalyticOracleTest` (T006).

- [X] T003 Prove MOMoT and MOEA Framework run on the same classpath:
  `src/test/java/org/momot/plant/MomotSmokeTest.java` runs a MOMoT orchestration with the module
  `src/main/henshin/plant.henshin` (rule `swapModel`) on the in-memory model built as in T002 step
  4, one objective (number of resources whose class name ends with `_Fast`, minimized), solution
  length 2, population 4, 10 evaluations, seed 42, and asserts it ends with a non-empty population.
  Read the MOMoT jar (`javap` on `at.ac.tuwien.big.momot.core-2.0.0-SNAPSHOT.jar`) to confirm the
  class names listed in research.md R-11 ("To confirm in the first search task") and how constant
  parameter values are supplied (`ModuleManager` parameter values) and how MOMoT seeds its own
  random match selection; record the confirmed names and the seeding mechanism in research.md R-11.

**Checkpoint**: `scripts/check.sh` green with the classpath proven; research.md R-1, R-3, R-11
updated.

---

## Phase 2: Foundational (shared model access and analytic scoring)

**Purpose**: CAEX I/O, D-model classification and binding, the default catalogue, the in-memory
public transformation, and the analytic oracle. Used by every user story.

- [X] T004 Create `src/main/java/org/momot/plant/model/CaexModels.java` with its test
  `src/test/java/org/momot/plant/model/CaexModelsTest.java` (research.md R-4): wraps the public
  `Metamodels` to load `CAEX30.ecore` and `../metamodels/pmif.ecore` once (paths from
  `momot.repo.root`), read and write `.aml` files, deep-copy a model into a fresh `Resource`, and
  return a `HenshinResourceSet` sharing the CAEX `EPackage` that loads `plant.henshin` from
  `src/main/henshin/` (main classpath or project path; choose one and document it in the javadoc).
  Test: read `ppu-high-demand.aml`, write it under `target/`, read it back: same number of
  InternalElements, InternalLinks and attributes with equal values; a deep copy is independent of
  its source; the Henshin module loads and contains `swapModel`.

- [X] T005 [P] Create `src/main/resources/catalogue/default-catalogue.aml` (a CAEX 3.0 document with
  only the `SystemUnitClassLib` `MachineCatalogue`, 14 classes, values of the default-catalogue
  table of data-model.md §1.1) with its test
  `src/test/java/org/momot/plant/model/DefaultCatalogueTest.java`, which reads it through
  `CaexModels` and asserts: 14 classes, names `<Kind with spaces as _>_Standard|_Fast`
  (data-model.md §1.1 machine catalogue `Name`), each with `Kind`, `Speed`, `Cost` per data-model.md
  §1.1 `Kind`, `Speed`, `Cost` and the default-catalogue table, `Cost` carrying `Unit="kEUR"`.
  Depends on T004.

- [X] T006 [P] Create `src/main/java/org/momot/plant/evaluate/PmifTransformer.java` and
  `src/main/java/org/momot/plant/evaluate/AnalyticOracle.java` (with the record
  `src/main/java/org/momot/plant/evaluate/Scores.java` it returns) and their test
  `src/test/java/org/momot/plant/evaluate/AnalyticOracleTest.java`. `PmifTransformer` follows
  research.md R-8 (parse `aml2pmif.etl` once from its file in place; fresh `EtlContext` per call;
  output and warnings to a buffer; `EolRuntimeException` → an exception carrying the public
  message). `AnalyticOracle` follows R-9: reads PMIF reflectively, computes `U_k`, `maxU`,
  capacity, sojourn per product and weighted (`inf` when some `U_k ≥ 1`), most loaded station; cost
  is a separate method taking the D model (sum of `Cost` of every resource's class, A-10).
  `Scores` holds the fields of data-model.md §4 `Scores` (`Scores.cost`, `Scores.maxUtilization`,
  `Scores.capacity`, `Scores.sojourn`, `Scores.sojournPerProduct`, `Scores.utilization`,
  `Scores.mostLoaded`, `Scores.layoutViolations`, `Scores.utilizationViolation`, `Scores.feasible`)
  with ordered maps (PMIF server order, product document order). Test on the public
  `ppu-high-demand.aml` directly (it already has `ServiceTime`): utilizations equal those of
  `../examples/what-if/README.md` case 1 to 3 decimals (Stack 0.460 … Crane 0.966, Conveyor
  0.920 …), most loaded Crane, capacity `1/0.966`; the transformer run twice gives equal results;
  a model with a step's connector removed raises the public `aml2pmif` message. Depends on T004.

- [X] T007 Create `src/main/java/org/momot/plant/model/DModels.java` with its test
  `src/test/java/org/momot/plant/model/DModelsTest.java` (data-model.md §1.5, research.md R-5,
  R-6): `classify` → PUBLIC / D / MIXED with the first offending element named for MIXED;
  `validate` a D model (exactly one `MachineCatalogue`; every resource's `RefBaseSystemUnitPath`
  resolves, data-model.md §1.2 Resource `RefBaseSystemUnitPath`; every step has `Work` > 0 and no
  `ServiceTime`, data-model.md §1.3 Step `Work` / `ServiceTime`; no input resource carries
  `AddedBySearch`, data-model.md §1.2 Twin `AddedBySearch`; catalogue classes valid per data-model.md
  §1.1 `Name`, `Kind`, `Speed`, `Cost`), each error naming the element; `bind` sets
  `InternalElement.baseSystemUnit` from the path, `unbind` writes the path from the edge and clears
  the edge; helpers `resources`, `steps`, `kindOf(resource)`, `isTwin`. Test builds every case in
  memory from `ppu-high-demand.aml` plus the catalogue of T005: public model → PUBLIC; a D model
  → D and valid; one step with `Work` and others with `ServiceTime` → MIXED naming that step;
  bad path, `Speed` 0, marker on an input resource → errors naming the element; bind/unbind
  round-trip leaves no `baseSystemUnit` after `unbind`. Depends on T005.

**Checkpoint**: models load, classify, bind; the public transformation and the oracle run in the
JVM with the README's numbers.

---

## Phase 3: User Story 4 - Read a model of the public chain as a D model (Priority: P2)

**Goal**: lift a public-chain model to a D model with the default catalogue (FR-007, FR-008).

**Independent Test**: lift `ppu-high-demand.aml`; Work = former ServiceTime; catalogue present;
every resource on its `_Standard` class. (Scenario 2, equal utilizations after translation, is
asserted in `EvaluatorTest`, T020.)

- [X] T008 [US4] Create `src/main/java/org/momot/plant/model/Lifter.java` with its test
  `src/test/java/org/momot/plant/model/LifterTest.java` (FR-007, FR-008, A-4, data-model.md §1.5
  "Lifting"): `toDModel(resource)` classifies with `DModels`; PUBLIC → copy, rename every step's
  `ServiceTime` to `Work` (value and unit kept; data-model.md §1.3 Step `Work`), add a copy of the
  `MachineCatalogue` of `default-catalogue.aml`, set every resource's `RefBaseSystemUnitPath` to
  `MachineCatalogue/<Kind with spaces as _>_Standard` with Kind = resource name, and report
  "lifted"; D → validated and returned as is, "D model"; MIXED or invalid → error. Test (written
  first): US4 scenarios 1 and 3; a resource renamed `Robot` in memory fails with
  `resource 'Robot': kind not in the default catalogue`; a mixed model fails naming the first
  offending element; the lifted model passes `DModels.validate`.

**Checkpoint**: US4 delivered except scenario 2 (needs the translator and evaluator).

---

## Phase 4: User Story 3 - Translate a D model for the public chain (Priority: P2)

**Goal**: `ServiceTime = Work / Speed` on every step, in Epsilon (FR-010…FR-013).

**Independent Test**: translate D models built in memory and the lifted PPU; compare
`ServiceTime` with `Work / Speed`; the public chain accepts the result.

- [X] T009 [US3] Create `src/main/epsilon/translate.eol` and
  `src/main/java/org/momot/plant/translate/Translator.java` with their test
  `src/test/java/org/momot/plant/translate/TranslatorTest.java` (research.md R-7, data-model.md §2):
  EOL on an `InMemoryEmfModel` named `CAEX`; first pass checks the four errors of data-model.md §2
  (messages exactly as in its table; data-model.md §1.3 Step `Work`, §1.2 Resource
  `RefBaseSystemUnitPath`, §1.1 `Speed`), second pass adds or overwrites `ServiceTime`
  (`AttributeDataType="xs:double"`, `Unit="s"`) = `Work / Speed`; `Translator` parses the script
  once and runs it with a fresh context per model on an unbound copy; it never changes its input.
  Test (written first): US3 scenarios 1, 2, 4 on in-memory variants of the lifted PPU (Crane swapped
  to `Crane_Fast` with speed 1.5 here: assert `ServiceTime = Work / 1.5`; and a variant setting
  `Crane_Fast.Speed` to 2 with `MT_S2.Work = 6` → `ServiceTime = 3`); every error leaves the input
  unchanged; `Work`, catalogue and class paths are kept (A-5); the translated lifted PPU passes
  `PmifTransformer` (T006) with utilizations equal to the public model's (US4 scenario 2, first half).

- [X] T010 [US3] Create `src/main/java/org/momot/plant/cli/Main.java` (subcommand `translate`
  only for now; `optimize` comes in T025) and `scripts/translate.sh` with their test
  `src/test/java/org/momot/plant/cli/MainTest.java` (contracts/optimize-cli.md "translate"):
  `translate.sh` runs `java -Djava.io.tmpdir=build/tmp -Dmomot.repo.root=<repo root> -cp
  target/classes:$(cat target/classpath.txt) org.momot.plant.cli.Main translate "$@"`. `Main`
  returns exit codes through a testable `int run(String[] args, PrintStream err)` (and
  `System.exit` only in `main`). Test: success writes the output, exit 0; an error gives exit 1,
  the `translate: <message>` line, and **no** output file; missing argument or output = input gives
  exit 2.

- [X] T011 [US3] Create the failsafe test
  `src/test/java/org/momot/plant/it/TranslateChainIT.java` (US3 scenario 3, SC-007): lift and
  translate `ppu-high-demand.aml` and a variant with Crane on `Crane_Fast`, write each under
  `target/it/translate/`, run `../scripts/run.sh <translated.aml> <out> --seed 42` with
  `ProcessBuilder` (inherit `TMPDIR`, timeout 600 s), assert exit 0 and a `report.md`; assert every
  step of each written file has `ServiceTime = Work / Speed` to 1e-9.

**Checkpoint**: US3 delivered and independently tested.

---

## Phase 5: User Story 5 - Rules that keep the plant meaningful (Priority: P2)

**Goal**: the four rules in `plant.henshin` with their guarantees (FR-014…FR-018,
contracts/henshin-rules.md). Every task in this phase edits `src/main/henshin/plant.henshin`, so
none is [P].

**Independent Test**: apply each rule to the lifted PPU D model and check the result.

- [X] T012 [US5] Create `src/main/java/org/momot/plant/rules/FreshTokens.java` and
  `src/main/java/org/momot/plant/rules/PlantRules.java` with their test
  `src/test/java/org/momot/plant/rules/PlantRulesTest.java` (research.md R-3): `FreshTokens`
  returns `twin-<n>`, `twin-<n>.FlowIn` / `.FlowOut` / `.Exec`, and link names, `n` a counter per
  instance; `PlantRules` loads `plant.henshin` through `CaexModels`, knows the constant parameters
  of contracts/henshin-rules.md "Shared conventions", fills constants and fresh parameters for any
  rule, and offers `apply(ruleName, EGraph, Map<String,Object> boundNodes) → boolean` with the
  Henshin interpreter, plus `constantValues()` / `freshValues(rule)` for MOMoT (T023). Test:
  `swapModel(Crane, Crane_Standard, Crane_Fast)` on the lifted, bound PPU returns true and moves
  the edge; the same with `Conveyor_Fast` as target returns false; two `FreshTokens` instances
  give equal sequences.

- [X] T013 [US5] Create `src/main/java/org/momot/plant/model/Canonicalizer.java` with its test
  `src/test/java/org/momot/plant/model/CanonicalizerTest.java` (A-6, research.md R-6, data-model.md
  §1.2 Twin canonical form): renames twins in document order `<origin name> <n>` (first free
  `n ≥ 2`), ID `IE_<name with spaces as _>`, interface IDs `<name with spaces as _>.FlowIn` etc.;
  renames links touching a twin (`A->B` for layout, `<step>-<resource>` for step links) and
  rewrites their sides; never touches input resources or their links; `signature(model)` returns
  the canonical text of R-6 (resources with class, step → resource, sorted layout links). Test
  builds twins **by hand in Java** (copy of the Crane with provisional names `twin-7…` and marker
  `IE_Crane`; a second one): names `Crane 2`, `Crane 3`; equal plants built with different
  provisional tokens have equal signatures; different step assignment → different signatures.

- [X] T014 [US5] Add `addTwinOfInput` and `addTwinOfTwin` (kernel + multi-rules `copyIn`,
  `copyOut`) to `src/main/henshin/plant.henshin` per contracts/henshin-rules.md, with the test
  `src/test/java/org/momot/plant/rules/AddTwinTest.java`: every assertion of the `AddTwinTest` rows
  of contracts/henshin-rules.md "Guarantees" and US5 scenario 1 (links `Stack→t`, `Stamp→t`,
  `t→Stamp`, `t→Conveyor`; no step on it; marker `IE_Crane`; after `Canonicalizer` named
  `Crane 2`; twin of twin `Crane 3` with the Crane's links); the idle-twin model, translated
  (T009), passes `PmifTransformer` with the twin's `U = 0` (research.md R-16).

- [X] T015 [US5] Add `removeTwin` (kernel + multi-rules `moveSteps`, `dropIn`, `dropOut`) to
  `src/main/henshin/plant.henshin` with the test
  `src/test/java/org/momot/plant/rules/RemoveTwinTest.java`: US5 scenarios 2 and 3 and the
  `RemoveTwinTest` row of contracts/henshin-rules.md (after `addTwin(Crane)` and moving `MT_S4`'s
  link to the twin in Java: twin, interfaces, links gone, `MT_S4` on `Crane`; `removeTwin` on
  `Crane` does not match); the result passes `DModels.validate`.

- [X] T016 [US5] Add `reassignStepSameClass` and `reassignStepOtherClass` to
  `src/main/henshin/plant.henshin` with the test
  `src/test/java/org/momot/plant/rules/ReassignStepTest.java`: US5 scenario 4 and the
  `ReassignStepTest` row of contracts/henshin-rules.md (only side B of `MT_S4`'s link changes; no
  match to `Stamp`; works after `swapModel` of the twin to `Crane_Fast`; no match with `r = r'`).

- [X] T017 [US5] Create `src/test/java/org/momot/plant/rules/SwapModelTest.java` and
  `src/test/java/org/momot/plant/rules/RulesInvariantTest.java` (only `plant.henshin` may need a
  fix): the `SwapModelTest` and `RulesInvariantTest` rows of contracts/henshin-rules.md and US5
  scenario 5; the invariant test applies one match of every rule (after an `addTwin` where needed)
  and asserts `Work` of every step, products, processes, step order and arrival rates unchanged
  (FR-018, comparing a text dump of those elements before and after).

**Checkpoint**: US5 delivered; every rule tested on its own.

---

## Phase 6: User Story 1 - Search a better plant without an engineer (Priority: P1) 🎯 MVP

**Goal**: constraints, evaluation, search, front, output folder and the `optimize` command
(FR-001…FR-003, FR-019…FR-028), without the JMT confirmation (US2).

**Independent Test**: run the search on `ppu-high-demand.aml`, seed 42; read the output folder;
check constraints and scores; run twice, compare.

- [X] T018 [P] [US1] Create `src/main/java/org/momot/plant/evaluate/Constraints.java` with its test
  `src/test/java/org/momot/plant/evaluate/ConstraintsTest.java` (FR-019, FR-020, research.md R-10):
  `layoutViolations(dModel)` = number of consecutive step pairs of a product whose resources lack a
  `FlowOut → FlowIn` link (populates data-model.md §4 `Scores.layoutViolations`);
  `utilizationViolation(Map<String,Double>)` = `Σ max(0, U − 0.85)` (`Scores.utilizationViolation`).
  Test: lifted PPU → 0 layout violations; a step reassigned in Java to a resource without the link
  → 1; a twin with copied links and a moved step → 0; utilizations of the README case 1 →
  `0.966−0.85 + 0.920−0.85`.

- [X] T019 [P] [US1] Create `src/main/java/org/momot/plant/search/RuleApplication.java` and
  `src/main/java/org/momot/plant/search/Candidate.java` (records of data-model.md §4:
  `RuleApplication.rule`, `RuleApplication.parameters` with the parameter names per rule listed
  there; `Candidate.dModel`, `Candidate.signature`, `Candidate.sequence`, `Candidate.scores`) with
  the test `src/test/java/org/momot/plant/search/RuleApplicationTest.java`: `toString()` gives the
  exact `sequence.txt` line format of contracts/output-folder.md (`addTwin(resource=Crane,
  twin=Crane 2)` …), parameter order preserved, a removed twin displayed as
  `"<origin name> (removed twin)"`.

- [X] T020 [US1] Create `src/main/java/org/momot/plant/evaluate/Evaluator.java` with its test
  `src/test/java/org/momot/plant/evaluate/EvaluatorTest.java` (data-model.md "State of a
  candidate", research.md R-10, R-11): copy → `Canonicalizer` → layout check (incoherent: not
  transformed, `maxU` a large finite value, cost computed) → unbind + `Translator` →
  `PmifTransformer` → `AnalyticOracle` + `Constraints` → `Scores` with `Scores.feasible` per
  data-model.md §4; cache keyed by signature; returns also the canonical D model and the translated
  model. Test: lifted PPU gives the README case 1 utilizations, cost 170.0 and infeasible (US4
  scenario 2); Crane and Conveyor on `_Fast` → Crane 0.644, Conveyor ≈ 0.613, cost 218.0, feasible;
  a second evaluation of an equal plant hits the cache; US1 scenario 5 on one model: `U_k`
  recomputed in the test from the translated model's PMIF (independent loop over service requests)
  equals the reported one.

- [X] T021 [P] [US1] Create `src/main/java/org/momot/plant/search/FrontBuilder.java` with its test
  `src/test/java/org/momot/plant/search/FrontBuilderTest.java` (research.md R-12, FR-021, FR-028,
  A-9): given candidates (sequence + D model graph), keep feasible, prune idle twins by appending
  `removeTwin` (through `PlantRules`) and re-evaluating with `Evaluator`, drop placeholder/no-op
  applications, dedup by signature (shortest sequence, then first), keep the non-dominated set on
  (`maxU`, cost), sort by cost then `maxU`; a feasible start is a candidate with the empty
  sequence. Test with candidates built by applying rules to the lifted PPU in Java: infeasible
  dropped; idle `Crane 2` pruned (lower cost, same `maxU`); duplicates written once; a dominated
  plant dropped; order by cost.

- [X] T022 [P] [US1] Create `src/main/java/org/momot/plant/output/OutputWriter.java` with its test
  `src/test/java/org/momot/plant/output/OutputWriterTest.java` (contracts/output-folder.md,
  research.md R-15, FR-009, FR-026, FR-027): writes `start/` and `model-NN/` (`d-model.aml`
  unbound, `translated.aml`, `scores.properties` with sorted keys and the exact keys of the
  contract, `sequence.txt`) and `summary.md` (columns of the contract; "JMT max deviation" and
  "Confirmed" filled from an optional confirmation argument, `not run (<reason>)` when absent; the
  no-feasible line when the front is empty); overwrites files of a previous run. Test writes a
  start and two models built from the lifted PPU into `target/test-out/`, reads them back with
  `Properties` and `CaexModels`; asserts key set, numbers via `Double.toString`, no
  `baseSystemUnit` in written `.aml`, rows sorted by cost.

- [X] T023 [US1] Create `src/main/java/org/momot/plant/search/SearchSettings.java` and
  `src/main/java/org/momot/plant/search/CapacityCostProblem.java` with the test
  `src/test/java/org/momot/plant/search/CapacityCostProblemTest.java` (research.md R-11, with the
  MOMoT class names confirmed by T003 in R-11): settings as constants (NSGA-II, length 8, population
  50, 5,000 evaluations, the six units); MOMoT orchestration on the lifted D model with
  `PlantRules` parameter values, two minimized objectives `maxU` and `cost` from `Evaluator`, one
  constraint (layout + utilization violation), single-threaded, seeded from the given seed; result:
  the final population as (applied rule applications, resulting graph) pairs, the conversion of
  MOMoT's solution to `List<RuleApplication>` done here (FR-028: only applications that changed the
  model, names of the canonical model). Test with a reduced budget passed in (population 10, 200
  evaluations): runs on the lifted PPU, returns a non-empty population, every sequence ≤ 8, two runs
  with seed 42 give equal (signature, sequence) lists.

- [X] T024 [US1] Create `src/main/java/org/momot/plant/Optimize.java` with its test
  `src/test/java/org/momot/plant/OptimizeTest.java` (contracts/optimize-cli.md phases, exit codes
  and error lines; edge cases of spec.md): read → `Lifter` → translate + public checks on the start
  (rejection: exit 1, `optimize: input rejected…` / `…by the public checks: …`, no search) →
  `CapacityCostProblem` → `FrontBuilder` → `OutputWriter`; phase lines to stderr and
  `<out>/optimize.log`; no feasible plant → start written, `optimize: no feasible plant found…`,
  exit 1. Public API `int run(Path in, Path out, long seed, PrintStream err)`, plus a package-level
  overload taking `SearchSettings`-style budget for tests. Confirmation is added in T027. Test
  (reduced budget): rejected inputs (resource `Robot`; missing connector) exit 1 with the contract
  lines and no `model-01/`; the lifted PPU with a very small budget writes `start/` with
  `feasible=false` and `cost=170.0`.

- [X] T025 [US1] Extend `src/main/java/org/momot/plant/cli/Main.java` with the `optimize`
  subcommand and create `scripts/optimize.sh` (contracts/optimize-cli.md: arguments, `--profile
  capacity-cost` only, `--seed` long default 42, exit 2 on usage errors before reading anything,
  the unknown-profile line), extending
  `src/test/java/org/momot/plant/cli/MainTest.java`: unknown profile `sojourn-cost` → exit 2 and
  the exact line, nothing written; missing `--profile`, non-integer seed, input not a file → exit
  2; `translate` cases still pass.

## Phase 6b: Evaluation with JMT and in parallel (constitution, M9)

**Goal**: every performance measure of a candidate comes from JMT's analytic solver
(`jmt.commandline.Jmt mva`, M9) instead of `AnalyticOracle`; candidates of a generation are
evaluated in parallel; "D model" becomes "model with catalogue". Added by the maintainer on
2026-12-19 after T026's first run: one search took 96 min, all of it in `aml2pmif.etl` (~1 s per
distinct plant, research.md R-16).

**Independent Test**: `bash scripts/check.sh`; one full search of `ppu-high-demand.aml`, seed 42,
under 10 minutes (SC-008), output identical with 1 and with N threads.

- [X] T031 Rename the D model to the **model with catalogue** everywhere in this project (a decision of
  the maintainer): `DModels` → `CatalogueModels` (and its test), identifiers, javadoc, log and error
  messages; in every `model-NN/` and in `start/` the files become `<stem>-with-catalogue.aml`
  (was `d-model.aml`) and `<stem>-optimized.aml` (was `translated.aml`), `<stem>` = the input file
  name without `.aml`; update `OutputWriter`, its test, `contracts/output-folder.md`,
  `contracts/optimize-cli.md` and `data-model.md` accordingly. No behaviour change: every existing
  test passes with the new names.
- [X] T032 Create `src/main/java/org/momot/plant/evaluate/JmvaWriter.java` with its test (research.md
  R-16): a model-to-text transformation, JDK XML only, from the PMIF model that `PmifTransformer`
  returns to a JMVA model (`JMTmodel.xsd` of the JMT jar): one `openclass` per open workload
  (`rate` = its arrival rate), one `listation servers="1"` per server, per class and station a
  `servicetime` and a `visit` (0 where the class has no service request), `ReferenceStation` = the
  first station each class visits, `algType name="MVA" tolerance="1.0E-7"`. Names in PMIF order.
  Test: the written file validates against `JMTmodel.xsd` (extracted from the jar in the test) and
  carries the values of the README case 1 model.
- [X] T033 Create `src/main/java/org/momot/plant/evaluate/JmtMva.java` with its test (research.md
  R-16, M9): writes the `.jmva` into a fresh folder under `target/`, runs
  `java -Djava.awt.headless=true -Djava.io.tmpdir=<folder>/tmp -Duser.home=<folder>/home -cp
  ../inputs/JMT-singlejar-1.5.0.jar jmt.commandline.Jmt mva <file>` (timeout 60 s), reads
  `<file>-result.jmva`: per station and class `Utilization`, `Throughput`, `Residence time`.
  **Saturation**: when JMT exits ≠ 0 without a result because the open network is saturated, rerun
  with every arrival rate divided by 2, 4, 8 … (at most 2^20) until JMT solves it, multiply the
  utilizations by the same factor (exact: utilization is proportional to the arrival rates; never
  done for times), and report the residence times as +∞ and the result as saturated. Any other
  failure is an error with JMT's stderr. Tests: the two-class example of R-16 (Crane U 0.6 + 0.12,
  residence MT 42.857…); the same model with rate 0.2 (saturated: U Crane 2.52, times +∞); a
  malformed model → error.
- [X] T034 Evaluate with JMT (M9): in `Evaluator` replace `AnalyticOracle`
  by `JmvaWriter` + `JmtMva`: `U_k` = JMT's utilization summed over classes, capacity =
  `1 / max_k U_k`, sojourn per product = the sum of its JMT residence times over stations, mean
  sojourn weighted by arrival rates (+∞ when saturated), cost from the catalogue as before;
  `Constraints` and `Scores` read these values. Delete `AnalyticOracle.java` and
  `AnalyticOracleTest.java`. Update `EvaluatorTest` and `CapacityCostProblemTest` to the values JMT
  gives (lifted PPU: Crane 0.966; Crane and Conveyor fast: Crane 0.644, Conveyor ≈ 0.613, cost
  218.0) and drop the test that recomputed `U_k` from the PMIF with an own loop (replaced by JMT).
- [x] T035 Evaluate the candidates of a generation in parallel (research.md R-16): find in the
  MOEA Framework 5.1 / MOMoT2 jars how a population is evaluated and how to evaluate it on a thread
  pool (record the classes used in research.md R-16); `SearchSettings` gets `threads` (default 16,
  CLI `--threads N`); one `Evaluator` per thread (it is not thread-safe), a shared cache of scores by
  canonical signature, results assigned to solutions in population order so that the output does
  not depend on the number of threads or their timing. Test: the reduced search of
  `CapacityCostProblemTest`, seed 42, with 1 and with 4 threads writes byte-identical output
  (except `optimize.log`); record in research.md R-16 the time of one full search of
  `ppu-high-demand.aml` (default budget, default threads); if it exceeds 10 minutes, lower
  `maxEvaluations` until it does not and record that too.

- [X] T036 Make the work folder of `JmtMva` independent of the current directory: the runs of a
  search go under its output folder (e.g. `<out>/work/jmt-mva`, deleted at the end of a successful
  search) and the tests use `@TempDir`; no file may be written under the folder the command starts
  in. Test: `scripts/optimize.sh` started from the repository root writes nothing outside its
  output folder.

- [X] T026 [US1] (after T031-T036; a first draft of the test, written before them, is in `build/pending/DeterminismIT.java`: move it back, adapt it, run it) Create the failsafe test `src/test/java/org/momot/plant/it/DeterminismIT.java`
  (FR-003, SC-006, US1 scenario 6): runs `Optimize` with the full `SearchSettings` budget, seed 42,
  twice on `../examples/what-if/ppu-high-demand.aml` into `target/it/determinism/{a,b}`, and
  asserts the two folders are byte-identical except `optimize.log` (since T037 there is no
  `chain/` or `confirmation.properties` to exclude); also asserts the front is non-empty and every model feasible. If it
  fails, fix the source of nondeterminism (ordered collections, seeding; research.md R-11) in the
  class at fault. Record the search time of one run in research.md R-11 (SC-008: ≤ 10 min; if
  above, reduce evaluations in `SearchSettings` and record it).

**Checkpoint**: MVP — the search writes a deterministic, feasible front with analytic scores.

---

## Phase 7: User Story 2 - Confirm the front with the public chain and JMT (Priority: P1)

**Goal**: run every front model through `../scripts/run.sh` and compare utilizations
(FR-029, FR-030).

**Independent Test**: on a written front, compare each station's utilization in `report.md` with
the analytic one.

- REMOVED 2026-12-19 (constitution, M9: no simulation): T027 [US2] Create `src/main/java/org/momot/plant/output/Confirmation.java` with its test
  `src/test/java/org/momot/plant/output/ConfirmationTest.java` (research.md R-13, data-model.md §4
  `Confirmation.chainExit`, `Confirmation.simulated`, `Confirmation.deviation`,
  `Confirmation.passed`, contracts/output-folder.md `confirmation.properties`): the `run.sh` path is a
  constructor argument (default `../scripts/run.sh` from `momot.repo.root`); runs
  `run.sh <model-NN>/<stem>-optimized.aml <model-NN>/chain --seed <seed>` (timeout 600 s), parses the
  station table of `chain/report.md`, writes `confirmation.properties`; a missing
  `../.venv/bin/python` or `run.sh` → "public chain unavailable: <missing piece>". Test uses a
  fake `run.sh` written under `target/` that writes a `report.md` in the public format (read the public
  contract `../specs/001-aml-pmif-jmt-chain/contracts/chain-cli.md` for the format):
  deviations computed; one station at +6 % → `passed=false`; fake exit 3 → `chainExit=3`,
  `passed=false`.

- REMOVED 2026-12-19 (constitution, M9: no simulation): T028 [US2] Wire `Confirmation` into `src/main/java/org/momot/plant/Optimize.java` and the
  summary columns of `src/main/java/org/momot/plant/output/OutputWriter.java` (contracts/
  optimize-cli.md "confirm model-NN" lines and error lines, exit codes; FR-029, FR-030; edge case
  "JMT unavailable"; the front is always written before confirming), extending
  `src/test/java/org/momot/plant/OptimizeTest.java` with a fake `run.sh` (through the constructor
  argument of T027): all pass → exit 0 and `Confirmed = yes`; one deviation > 0.05 → whole front
  written, the `model-NN: station '<s>': deviation …` line, exit 1; chain unavailable → front
  written with analytic scores, `not run (…)`, exit 1. Keep `DeterminismIT` passing (it may skip
  confirmation through the test-only overload).

**Checkpoint**: US1 and US2 delivered; the command is complete.

---

## Phase 8: Polish and acceptance

- [X] T037 Remove the confirmation with the public chain (constitution, M9; spec.md User Story 2
  REMOVED): delete from the code and its tests every part that exists only for it (e.g. the
  `Confirmed` column and confirmation fields of `OutputWriter`, `confirmation.properties`,
  `chain/`, any `Confirmation` class or overload of `Optimize`), and align
  plan.md, data-model.md, quickstart.md, contracts/optimize-cli.md and contracts/output-folder.md:
  no simulation of the front, exit codes without the confirmation ones. Keep `TranslateChainIT` (it
  tests the translator with the public chain). `scripts/check.sh` must pass.

- [X] T038 Write only the rule applications that change the plant (spec.md FR-028): the full search
  of `ppu-high-demand.aml` (seed 42) wrote for `model-01` a `sequence.txt` of six applications, two
  `swapModel` and two `addTwin`/`removeTwin` pairs that cancel out. Before writing a model, shorten
  its sequence: for each `addTwin`, drop it together with the later applications that name the twin
  it created, replay the shortened sequence on the starting point, and keep the drop if the replayed
  plant has the same canonical signature (`Canonicalizer`) as the found one; repeat until no drop
  is kept. Test (written first): a sequence `swapModel(Crane)`, `swapModel(Conveyor)`,
  `addTwin(Stamp)`, `addTwin(Crane)`, `removeTwin(Stamp twin)`, `removeTwin(Crane twin)` on the
  lifted `ppu-high-demand.aml` is written as the two `swapModel` only; a sequence whose twin stays
  is written unchanged.

- [X] T039 Write every evaluated plant to `candidates.csv` in the output folder: add FR-033 to
  spec.md ("the output folder MUST hold `candidates.csv`, one row per distinct plant the search
  evaluated") and the file to contracts/output-folder.md. Columns: `signature` (short hash of the
  canonical signature), `cost`, `capacity`, `maxUtilization`, `mostLoaded`, `sojourn`, `feasible`,
  `front` (the `model-NN` name or empty), `firstEvaluation` (the number, from 1, of the evaluation
  that first produced the plant; with the population size it gives the generation) and `sequence`
  (the rule applications of the solution that first produced it, as in `sequence.txt`, joined by
  ` ; `, CSV-quoted); rows sorted by cost, then capacity descending, then signature; numbers as in
  `scores.properties`. The rows come from the cache of scores plus what is recorded when a plant
  is first met (no new evaluation). Test (written first): the reduced search of `OptimizeTest` writes `candidates.csv`
  whose `front` rows are exactly the written models with their `scores.properties` values, and
  whose rows are distinct, and whose `sequence` of each front row, once shortened as in T038,
  equals that model's `sequence.txt`; `firstEvaluation` values are between 1 and the budget.

- [X] T029 [P] Create `src/test/java/org/momot/plant/LicenseHeaderTest.java` (M8):
  walks `src/`, `scripts/` and `pom.xml` and asserts every `.java`, `.eol`, `.henshin`, `.sh`,
  `.aml`, `.xml` file carries `SPDX-License-Identifier: Apache-2.0`; add any missing header it
  finds. Also update `specs/002-momot-plant-search/quickstart.md` only if a command or path in it
  no longer matches the code.

- [X] T030 Create the failsafe test `src/test/java/org/momot/plant/it/AcceptanceIT.java`, the
  acceptance check of the spec (constitution "Acceptance Criterion of momot/"; SC-001…SC-003, SC-005, SC-007,
  SC-008; US1 scenarios 1–5 and 7), listed in `scripts/long-tests.txt` and run by
  `FULL=1 scripts/check.sh`: runs `Optimize` with the full settings, seed 42, on
  `../examples/what-if/ppu-high-demand.aml` into `target/it/acceptance/`, and asserts: exit 0;
  `start/scores.properties` has `utilization.Crane=0.966`, `utilization.Conveyor=0.92` (3
  decimals), `cost=170.0`, `feasible=false`; the front has ≥ 1 model, each with
  `ppu-high-demand-with-catalogue.aml`, `ppu-high-demand-optimized.aml`, `scores.properties`,
  `sequence.txt`;
  every station of every model `U ≤ 0.85` (Crane, Conveyor and their twins included) and layout
  coherence re-checked by the test from `ppu-high-demand-with-catalogue.aml` with its own loop over
  products and links; capacity > 1/0.85; cost, capacity, weighted and per-product sojourn present; no
  model dominated by another on (capacity, cost); utilizations recomputed independently from each
  `ppu-high-demand-optimized.aml` (`PmifTransformer`, `JmvaWriter` and a new `JmtMva` run, M9: no own formula) equal the
  reported ones to 1e-9; every step of every `ppu-high-demand-optimized.aml` has `ServiceTime = Work / Speed` (SC-007); at least one
  `sequence.txt` is not a single `swapModel` of the Crane (SC-005); no `sequence.txt` holds an
  `addTwin` whose twin a later `removeTwin` removes (FR-028); `candidates.csv` exists and its
  `front` rows are the written models (FR-033); whole run ≤ 60 min (from
  `optimize.log` timings, SC-008). Record the measured
  times in research.md R-11. This is the last task: when `FULL=1 scripts/check.sh` exits 0 with it
  (run by the maintainer), the feature is accepted.

- [X] T040 Build the front from every plant the search evaluated, not only from the final
  population: the acceptance run (seed 42) wrote a front of one model (cost 218.0, capacity 1.553)
  while its `candidates.csv` holds a feasible plant of cost 274.0 and capacity 1.630 (first met at
  evaluation 354) that no plant dominates; it had left the final population of NSGA-II. Add FR-034
  to spec.md ("the front MUST be the feasible plants, among all distinct plants the search
  evaluated, that no other evaluated feasible plant dominates on (capacity, cost); plants with the
  same cost and capacity count once, the one first met is kept") and align FR-021,
  data-model.md and contracts/output-folder.md. The members come from what T039 already records
  when a plant is first met (its solution and sequence; no new evaluation); the pruning of idle
  twins and the shortening of T038 stay as they are. Tests (written first): a `FrontBuilderTest`
  case where a non-dominated feasible plant is no longer in the final population and is still in
  the front; the reduced search of `OptimizeTest` writes as front exactly the non-dominated feasible
  rows of its `candidates.csv`; `AcceptanceIT` asserts the same on the full run (its `front` rows
  equal the non-dominated feasible rows on (capacity, cost)). `scripts/check.sh` must pass; the
  maintainer reruns `FULL=1 scripts/check.sh`.

- [X] T041 Lower the full budget from 5,000 to 1,000 evaluations (maintainer's decision
  2026-12-20): the acceptance run of seed 42 evaluated 759 distinct plants in 5,000 evaluations and
  first met the two plants of its front at evaluations 81 and 354, so 1,000 still covers the front
  with margin. Change the full settings in `SearchSettings` (length 8 and population 50 stay) and
  every text that states 5,000 for the full search: spec.md (SC-008 note), plan.md, research.md R-11
  (budget table and its reasoning) and R-16 (add a dated note: kept 5,000 on 2026-12-19, lowered to
  1,000 on 2026-12-20 from the `candidates.csv` of the acceptance run, with those numbers), and
  tasks.md text only where it states the current budget (completed task records stay as written).
  Tests (written first): `SearchSettingsTest` asserts the full settings have 1,000 evaluations;
  the tests that use the full settings (`DeterminismIT`, `AcceptanceIT`) need no other change.
  `scripts/check.sh` must pass; the maintainer reruns `FULL=1 scripts/check.sh` and records the new
  times in research.md R-11.

---

## Dependencies and execution order

### Phase dependencies

- **Phase 1** (T001 → T002 → T003): strictly sequential; T002 is the gate of research.md R-1 —
  no later task starts until it passes.
- **Phase 2** (T004 → {T005, T006} → T007): needs Phase 1.
- **Phase 3, US4** (T008): needs T007.
- **Phase 4, US3** (T009 → T010 → T011): needs T008 (fixtures are the lifted PPU) and T006.
- **Phase 5, US5** (T012 → T013 → T014 → T015 → T016 → T017): needs T009 (T014 translates the
  idle-twin model); sequential because T014–T017 share `plant.henshin`.
- **Phase 6, US1** (T018, T019 [P] → T020 → T021, T022 [P] → T023 → T024 → T025 → T026): needs
  Phases 3–5.
- **Phase 7, US2** (T027 → T028): needs T024 (T027 alone needs only T019/T022's output layout).
- **Phase 8** (T029 → T030): needs everything; T030 is last.

### User story dependencies

US1 and US2 are P1 but are built on US3 (translator), US4 (lifter) and US5 (rules), which are P2 in
value but prerequisites in construction (plan.md "Order of implementation"); hence the phase order
US4 → US3 → US5 → US1 → US2. US3, US4 and US5 are each independently testable once Phase 2 is done
(US3's fixtures need the lifter only for convenience).

### Parallel opportunities

- T005 and T006 (after T004): different files, no mutual dependency.
- T018 and T019 (start of Phase 6): different files.
- T021 and T022 (after T020): different files; both use `Candidate` from T019.
- T027 can be started in parallel with T025/T026 (it needs only the output layout of T022).
- T029 can run in parallel with T027–T028.

### Parallel example (Phase 6)

```text
Session A: T018 Constraints.java + ConstraintsTest.java
Session B: T019 RuleApplication.java + Candidate.java + RuleApplicationTest.java
-- then T020 --
Session A: T021 FrontBuilder.java + FrontBuilderTest.java
Session B: T022 OutputWriter.java + OutputWriterTest.java
```

## Implementation strategy

1. **Gate first**: T001–T003. If T002 shows that neither EMF choice of research.md R-1 works, stop
   and report: the pinned stack cannot be met.
2. **Building blocks**: Phase 2, then US4, US3, US5 — each a tested, usable part (lifter,
   translator CLI, rules).
3. **MVP**: Phase 6 (US1) — the search writes a feasible, deterministic front with analytic scores
   (T026 green). Stop and validate with quickstart.md §2–3.
4. **Complete**: Phase 7 (US2) is removed (constitution, M9: no simulation of the front); T037
   removes what existed only for it.
5. **Accept**: T029, then T030 on `../examples/what-if/ppu-high-demand.aml`; `scripts/check.sh`
   green is the acceptance of the feature.
