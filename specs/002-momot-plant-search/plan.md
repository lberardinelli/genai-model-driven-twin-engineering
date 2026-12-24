# Implementation Plan: MOMoT search of plant models, capacity vs cost

**Branch**: `002-momot-plant-search` | **Date**: 2026-12-18 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `specs/002-momot-plant-search/spec.md`

## Summary

A Java 21 command `optimize <plant.aml> <out> --profile capacity-cost [--seed N]` reads a plant
model (lifting a public-chain model to a D model with the default catalogue), lets MOMoT (NSGA-II)
search sequences of four Henshin rules on the CAEX model (`addTwin`, `removeTwin`, `reassignStep`, `swapModel`), scores every candidate in the same JVM — EOL translator (`ServiceTime = Work /
Speed`), then the public `../transformations/aml2pmif.etl` read in place, then the analytic
formulas — under the constraints layout coherence and `U ≤ 0.85`, and writes the Pareto front
on (capacity, cost) with D models, translated models, scores, sojourn times and rule sequences.
The front is not simulated: JMT's analytic solution is final (constitution, M9;
User Story 2, FR-029 and FR-030 removed).

The known risk — MOMoT/Henshin and Epsilon each bringing EMF — is resolved first: one flat
classpath with a single EMF (MOMoT's), Epsilon's EMF excluded in the POM, the MOMoT jars entering
through a generated classpath jar; the first implementation task proves it with one test that
loads CAEX 3.0, runs `aml2pmif.etl` and applies a Henshin rule in one JVM
([research.md](research.md) R-1, R-2).

## Technical Context

**Language/Version**: Java 21 (OpenJDK 21.0.13, `/usr/bin/java`, `javac`, `jar`); EOL (Epsilon 2.9.0)
for the translator; Henshin 1.8.1 rule file (XMI).

**Primary Dependencies**:
- MOMoT2 `standalone` @ `a5a5302` jars from `inputs/momot-a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a/plugins/`
  (MOMoT core, MOEA Framework 5.1, Henshin 1.8.1, EMF), via `build/momot-classpath.jar` (`system`
  scope, R-2);
- `org.eclipse.epsilon:org.eclipse.epsilon.etl.engine` and `org.eclipse.epsilon.emc.emf` 2.9.0 from
  Maven Central, `org.eclipse.emf:*` excluded (R-1);
- the public runner's own classes, `../runner/target/original-aml2pmif-runner.jar` (`system`
  scope), for `org.aml2pmif.runner.Metamodels` only (R-4);
- JUnit Jupiter 5.14.5 (tests); Maven plugins: compiler, surefire, failsafe, dependency
  (`build-classpath`), all pinned.

**Storage**: files only — `.aml` (CAEX 3.0) in and out; `.properties`, `.txt`, `.md` outputs (R-15).

**Testing**: JUnit 5 via `scripts/check.sh` → `mvn verify`: surefire for unit, translator and rule
tests; failsafe for the end-to-end tests (the translator through the public chain; the full
searches only with `FULL=1`, M5). Test-first per user story (M5).

**Target Platform**: Linux (WSL2 sandbox of the agents and the maintainer's machine), headless.

**Project Type**: single Maven project (CLI + library) under `momot/`.

**Performance Goals**: SC-008 — search ≤ 10 min, whole command ≤ 60 min on
the acceptance case; in-JVM evaluation expected at tens of ms per candidate, ≤ 1,000 evaluations
with a cache (R-11; 5,000 until 2026-12-20, R-16).

**Constraints**: write only inside `momot/` (`TMPDIR` and `java.io.tmpdir` under `build/tmp`;
public chain outputs under the `out` folder, which must be under `momot/` in the sandbox);
Maven only as `../inputs/apache-maven-3.9.12/bin/mvn -Dmaven.repo.local=.m2/repository` with the
generated proxy settings; network: Maven Central only; public files read in place, never copied;
deterministic for a given seed (FR-003).

**Scale/Scope**: the PPU — 7 resources, 3 products, 14 steps, 14 catalogue classes; rule sequences of
at most 8 applications; front of a handful of models; one profile.

No open NEEDS CLARIFICATION: the unknowns (one classpath, a folder of jars in Maven, Henshin without
a script engine, reading CAEX, search settings, output layout) are resolved in
[research.md](research.md). Three facts could not be checked in this session because the MOMoT jars
were absent from `inputs/`; each is an assertion of the first task, with a fallback or a stop
(R-1, R-3, R-11).

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Check | Status |
|---|---|---|
| M1. Faithful to the Spec | every rule/constraint/objective names its requirement (data-model §3, contracts/henshin-rules.md, R-9, R-10); spec assumptions A-1…A-16 are followed; plan-level choices the spec left open (A-7 marker, A-12 settings, A-14 layout) are fixed here and in research; the one refinement of an assumption (A-8, origin) is listed in Complexity Tracking | PASS (1 justified refinement) |
| M2. Fixed, Pinned Stack | Java 21, Maven, MOMoT jars of the pinned commit, Epsilon 2.9.0, JUnit 5 only. Maven plugins are build tooling, not dependencies. The public runner's classes are public code of this repository, not a new third-party dependency. No script engine is added (R-3: if Henshin needs one, the first task stops and asks for an amendment) | PASS |
| M3. The Chain Reused, Never Changed or Copied | `aml2pmif.etl` (+ its imported `.eol`), `CAEX30.ecore`, `pmif.ecore`, `run.sh` (in `TranslateChainIT` only) and the runner's `Metamodels` used in place from `../`; nothing copied; nothing written outside `momot/`; the proxy-settings logic of `../scripts/check.sh` is re-written in this project's script, the root one is untouched | PASS |
| M4. Controlled Third-Party Inputs | MOMoT jars from `inputs/` (listed in `inputs/README.md`); CAEX/JMT/Maven from `../inputs/`; Maven Central artifacts only for Epsilon/JUnit/plugins; `.gitignore` already excludes `inputs/*`, `.m2/`, `build/`, `target/`, `out/` | PASS |
| M5. Test-First and Verifiable | each user story's tests are written and seen failing before its code (tasks order); `scripts/check.sh` runs all tests incl. end-to-end; translator has its own tests (`TranslatorTest`) | PASS |
| M6. Simple | one command `optimize` (+ the translator's maintainer entry `translate`, a part of its own, FR-010); one profile; one class per concern; no options beyond the spec | PASS |
| M7. Reproducible in a Sandbox | TMPDIR/`java.io.tmpdir` under `build/tmp`; Maven with the same arguments as `check.sh`; Maven Central through the proxy only; JMT `mva` runs under `<out>/work/` and `TranslateChainIT`'s `run.sh` into a folder under `momot/` | PASS |
| M8. English and Apache-2.0 | all code and docs in English; SPDX `Apache-2.0` header on every source file | PASS |
| Acceptance Criterion | end-to-end test `AcceptanceIT` on `ppu-high-demand.aml`: constraints on every front model, from JMT's analytic solver (no simulation of the front, M9) | PASS (covered) |

**Post-design re-check (after Phase 1)**: PASS — the design artifacts introduce no new dependency,
no copy of public files, no write outside the project; the only deviation is the A-8 refinement below.

## Project Structure

### Documentation (this feature)

```text
specs/002-momot-plant-search/
├── spec.md
├── plan.md              # this file
├── research.md          # Phase 0: R-1 … R-16
├── data-model.md        # Phase 1: CAEX elements, rules, Java records
├── quickstart.md        # Phase 1: validation guide
├── contracts/
│   ├── optimize-cli.md      # `optimize` and `translate` commands, exit codes, messages
│   ├── output-folder.md     # files of the output folder and their formats
│   └── henshin-rules.md     # the rules of plant.henshin and their tests
├── checklists/
└── tasks.md             # Phase 2 (/speckit-tasks, not created here)
```

### Source Code (`momot/`)

```text
pom.xml                               # one Maven project, Java 21 (R-1, R-2, R-14)
scripts/
├── check.sh                          # build inputs, proxy settings, classpath jar, mvn verify (R-14)
├── optimize.sh                       # launcher of `optimize` (contracts/optimize-cli.md)
└── translate.sh                      # launcher of `translate`
src/main/java/org/momot/plant/
├── cli/Main.java                     # argument parsing, phases, exit codes
├── model/
│   ├── CaexModels.java               # wraps public Metamodels: load CAEX30.ecore, pmif.ecore, read/write .aml (R-4)
│   ├── DModels.java                  # classify (public/D/mixed), validate, bind/unbind baseSystemUnit (R-5)
│   ├── Lifter.java                   # public-chain model → D model with default catalogue (FR-007)
│   └── Canonicalizer.java            # twin names/IDs, link names, plant signature (A-6, R-6)
├── translate/Translator.java         # runs translate.eol (FR-010…FR-013, R-7)
├── evaluate/
│   ├── PmifTransformer.java          # public aml2pmif.etl in memory (FR-022, R-8)
│   ├── JmvaWriter.java               # PMIF → JMVA model (R-16, T032)
│   ├── JmtMva.java                   # runs JMT mva, reads its result, saturation (R-16, M9, T033)
│   ├── CatalogueCost.java            # cost from the catalogue (FR-023, A-10)
│   ├── Constraints.java              # layout coherence, U ≤ 0.85 (FR-019…FR-021, R-10)
│   ├── Scores.java                   # record
│   └── Evaluator.java                # copy → canonicalize → check → translate → ETL → JMT mva, cached (T034)
├── rules/
│   ├── PlantRules.java               # loads plant.henshin, constant/fresh parameter values (R-3)
│   └── FreshTokens.java
├── search/
│   ├── SearchSettings.java           # constants of R-11
│   ├── CapacityCostProblem.java      # MOMoT orchestration: units, objectives, constraint
│   ├── RuleSequences.java            # MOMoT solution → List<RuleApplication> (FR-028)
│   └── FrontBuilder.java             # feasible, idle-twin pruning, dedup, non-dominated (R-12)
├── output/OutputWriter.java          # start/, model-NN/, summary.md, candidates.csv (contracts/output-folder.md)
└── Optimize.java                     # the whole command, used by Main and by the end-to-end tests
src/main/epsilon/translate.eol        # the translator (R-7)
src/main/henshin/plant.henshin        # the rules (contracts/henshin-rules.md)
src/main/resources/catalogue/default-catalogue.aml   # A-3 values (data-model §1.1)
src/test/java/org/momot/plant/
├── ClasspathTest.java                # FIRST task: one EMF, CAEX + aml2pmif.etl + Henshin (+ MOMoT smoke) in one JVM
├── model/{DModelsTest, LifterTest, CanonicalizerTest}.java
├── translate/TranslatorTest.java
├── rules/{AddTwinTest, RemoveTwinTest, ReassignStepTest, SwapModelTest, RulesInvariantTest}.java
├── evaluate/{PmifTransformerTest, JmvaWriterTest, JmtMvaTest, CatalogueCostTest, ConstraintsTest, EvaluatorTest}.java
├── search/FrontBuilderTest.java
├── output/OutputWriterTest.java
├── cli/MainTest.java                 # usage errors, unknown profile, exit codes
└── it/{AcceptanceIT, DeterminismIT, TranslateChainIT}.java   # failsafe: full searches (FULL=1); translator + public chain
src/test/resources/models/            # small hand-written D models and invalid inputs for the tests
```

**Structure Decision**: one Maven project at `momot/` (constitution: one project), packages by
concern so that every file stays small and single-purpose (M6). Public files are referenced
through the system property `momot.repo.root` (= `${project.basedir}/..`), never copied.

### Order of implementation (input to /speckit-tasks)

1. **Setup + classpath proof**: `pom.xml`, `scripts/check.sh`, `ClasspathTest` (with a minimal
   `plant.henshin` holding `swapModel`, the default catalogue and enough of `Lifter`/`DModels.bind`
   to apply it, or a hand-written D model fixture) — must pass before anything else (R-1). Records
   in research.md which EMF choice passed, whether nested jars or a JS engine exist.
2. US3 translator (`TranslatorTest` first) and US4 lifter (`LifterTest` first) — both needed by any
   evaluation.
3. US5 rules (`*Test` per rule first), `Canonicalizer`.
4. Evaluation: `PmifTransformer`, `JmvaWriter`, `JmtMva`, `CatalogueCost`, `Constraints`, `Evaluator`.
5. US1 search, front, output writer, CLI (`AcceptanceIT`, `DeterminismIT` first).
6. (US2 confirmation: removed, M9: the front is not simulated.)
7. Quickstart run; timings recorded against SC-008.

## Complexity Tracking

| Violation / deviation | Why Needed | Simpler Alternative Rejected Because |
|---|---|---|
| A-8 refined: steps of a removed twin go to the input resource **the twin descends from** (marker value), not "the first input resource of the kind in document order" | Henshin matches cannot express "first in document order"; the origin makes `removeTwin` a structural, deterministic rule. Identical to A-8 on every lifted model (one input resource per kind, incl. the acceptance case) | Java code choosing the target inside a rule application (outside Henshin, whereas the rules are Henshin rules); a boolean marker + search among same-kind resources (non-deterministic match choice) |
| `addTwin` and `reassignStep` are two Henshin rules each, reported as one | Henshin matching is injective; "same class" and "different class, same kind" need two left-hand sides; twin-of-input and twin-of-twin copy the origin differently | non-injective matching (would allow `r = r'`, a no-op application the sequences would then have to filter) |
| Second `system` dependency on the public runner's unshaded jar | reuse `Metamodels` in place (M3) | re-implementing the CAEX in-memory completions (duplicates public logic) |
