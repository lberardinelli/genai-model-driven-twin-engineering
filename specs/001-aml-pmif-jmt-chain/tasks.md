---

description: "Task list for the AutomationML → PMIF → JMT performance chain"
---

# Tasks: AutomationML → PMIF → JMT Performance Chain

**Input**: Design documents from `specs/001-aml-pmif-jmt-chain/`

**Prerequisites**: [plan.md](plan.md), [spec.md](spec.md), [research.md](research.md),
[data-model.md](data-model.md), [contracts/](contracts/), [quickstart.md](quickstart.md),
`.specify/memory/constitution.md`

**Tests**: REQUIRED. The constitution (Principle IV, NON-NEGOTIABLE) asks for test-first work and
for `scripts/check.sh` to run every test and pass after every task. Every task below therefore
names its test file and writes (or extends) that test first.

**Organization**: tasks are grouped by user story. US2 (P1, the one command) integrates the
outputs of US3 and US4 (spec: "it includes stories 3 and 4 as sub-results"), so its phase comes
after them; US1 remains the MVP.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: can run in parallel (different files, no dependency on an unfinished task)
- **[Story]**: the user story the task belongs to (US1…US4)

## Rules for every task (read before starting any task)

Each task is sized for **one fresh session with no memory of the other tasks**: it touches one
or two files plus their test (and, where named, small fixtures or a one-line edit to
`scripts/check.sh`). Every task:

1. Reads only what it needs: the files it names, the documents it links, and the existing code it
   calls.
2. Writes or extends its test first and runs it to see it fail (Principle IV).
3. Implements until the test passes.
4. Runs `scripts/check.sh` and finishes only when it exits 0 with no test skipped. A task is not
   done while `scripts/check.sh` fails.
5. Starts every new source file (Java, Python, ETL/EOL, shell, Ecore as an XML comment) with
   `SPDX-License-Identifier: Apache-2.0`; writes in English (Principle VII).
6. Writes only inside the repository; Maven only as
   `inputs/apache-maven-3.9.12/bin/mvn -B -Dmaven.repo.local=.m2/repository`; Python only from
   `.venv` (Principle VI). Never modifies anything under `inputs/` (Principle III).
7. Gives every ETL rule and helper a comment citing a paper section (`§…`) or an assumption
   (`A-n`) or an FR number, as listed in [data-model.md §3](data-model.md#3-mapping-rules-traceability-transformationsaml2pmifetl)
   (Principle I, FR-011).

Path conventions are those of [plan.md §Project Structure](plan.md#project-structure).

---

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: the green test command and the repository hygiene every later task relies on.

- [X] T001 Create `scripts/check.sh`, `requirements.txt` and `pytest.ini`, with the smoke test `tests/python/test_check_script.py` written first. `requirements.txt` pins exactly `lxml==6.2.1` and `pytest==9.2.0`. `pytest.ini`: `pythonpath = src`, `testpaths = tests/python`, `addopts = --basetemp=build/pytest-tmp -ra`. `scripts/check.sh` (`set -euo pipefail`, `cd` to the repo root): exports `TMPDIR=<repo>/build/tmp`, `PIP_CACHE_DIR=<repo>/.venv/pip-cache` and `PIP_DISABLE_PIP_VERSION_CHECK=1` (research R-9); creates `.venv` with `/usr/bin/python3.12 -m venv` if missing; runs `.venv/bin/pip install -r requirements.txt`; runs `.venv/bin/python -m pytest` and exits with its status. Leave a commented placeholder line where later tasks insert the Maven build (T003) and the JMT schema extraction (T021) before pytest. The test asserts: Python is 3.12; `lxml` imports with version `6.2.1`; `/usr/bin/java -version` reports 21; the four third-party inputs of [plan.md](plan.md) (`inputs/CAEX30.ecore`, `inputs/Table.ecore`, `inputs/JMT-singlejar-1.5.0.jar`, `inputs/apache-maven-3.9.12/bin/mvn`) exist. Make `scripts/check.sh` executable; `scripts/check.sh` and the test file start with `SPDX-License-Identifier: Apache-2.0`. `scripts/check.sh` exits 0.
- [X] T002 [P] Add `LICENSE` (full Apache License 2.0 text) and append `build/` and `runner/target/` to `.gitignore` (research R-9), with the test `tests/python/test_repo_hygiene.py` written first: `LICENSE` contains `Apache License` and `Version 2.0`; `.gitignore` ignores `build/`, `runner/target/`, `.m2/`, `.venv/`, `out/`; every file under `scripts/`, `src/`, `runner/src/`, `transformations/`, `metamodels/` and `tests/python/` that exists contains `SPDX-License-Identifier: Apache-2.0` (the test scans whatever exists, so it keeps passing as files are added). Does not edit `scripts/check.sh` (so it can run in parallel with T003).

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: the PPU plant model, the Java ETL runner, its Python wrapper and the PMIF metamodel.
Every user story needs them.

**⚠️ CRITICAL**: no user story work can begin until this phase is complete.

- [X] T003 Create the Maven project `runner/pom.xml` and `runner/src/main/java/org/aml2pmif/runner/ModelSpec.java`, with `runner/src/test/java/org/aml2pmif/runner/ModelSpecTest.java` written first; then insert the Maven build into `scripts/check.sh` before pytest: `inputs/apache-maven-3.9.12/bin/mvn -q -B -Dmaven.repo.local=.m2/repository -f runner/pom.xml package`. `pom.xml`: `groupId org.aml2pmif`, Java `release 21`, property `epsilon.version=2.9.0` used by `org.eclipse.epsilon.etl.engine`, `org.eclipse.epsilon.emc.emf`, `org.eclipse.epsilon.emc.plainxml`; test dependency `org.junit.jupiter:junit-jupiter:6.1.3`; plugins `maven-compiler-plugin 3.16.0`, `maven-surefire-plugin 3.7.0` with `argLine -Djava.io.tmpdir=${project.build.directory}/tmp` and a system property `repo.root=${project.basedir}/..` (tests resolve `inputs/`, `examples/`, `tests/fixtures/runner/` from it); `finalName aml2pmif-runner` (plan.md, research R-1/R-2). `ModelSpec` parses `NAME=KIND,PATH[,METAMODEL]` with `KIND ∈ {emf, xml}`; `ModelSpecTest` covers: valid emf and xml specs, unknown kind rejected, missing metamodel for `emf` rejected, duplicate names in a list rejected ([contracts/runner-cli.md](contracts/runner-cli.md)).
- [X] T004 [P] Write the PPU plant model `examples/ppu.aml` (CAEX 3.0), with `tests/python/test_example_ppu.py` written first (lxml only, no runner). Follow [contracts/plant-model.md](contracts/plant-model.md) exactly: namespace `http://www.dke.de/CAEX/300`, `SchemaVersion="3.0"`, `FileName="ppu.aml"`; the leading XML comment stating all numbers are indicative values chosen by the spec (A-9); libraries `PPRRoleClassLib`, `PMIFRoleClassLib` (nested after Fig. 3, plus `Process`), `PPRInterfaceClassLib`, `PMIFInterfaceClassLib` (FR-002); the PPU layout (7 resources in order, 3 products with `ArrivalRate`, 3 processes with ordered steps and `ServiceTime`, A-10), roles per the contract's table, document-unique interface `ID`s, and internal links owned by `PPU` (7 connectors with A→B direction, product–process links, step–resource links). Values from [spec.md §PPU example: values](spec.md#ppu-example-values). The test asserts: schema version, the four libraries and their role/interface class names, the 7 resources in order with their PMIF and PPR roles, the arrival rates, each process's step sequence → resource and service times, the 7 connector links with their direction, and that every link side references an existing interface ID.
- [X] T005 Implement `runner/src/main/java/org/aml2pmif/runner/Metamodels.java`, with `runner/src/test/java/org/aml2pmif/runner/MetamodelsTest.java` written first (depends on T003, T004). Per research R-3: one `ResourceSet`; every `.ecore` loaded as XMI and every contained `EPackage` (several roots per file, as in `Table.ecore`) registered by `nsURI`; an empty `nsURI` is set to the package `name` in memory only; extension `aml` bound to an `XMLResourceFactoryImpl` with `OPTION_EXTENDED_META_DATA=true` for load and save; `xmi` bound to `XMIResourceFactoryImpl`; a load error is raised with the file name and parser message. Test: `inputs/CAEX30.ecore` + `examples/ppu.aml` load and the `CAEXFile`'s `schemaVersion` is `3.0` and the instance hierarchy holds an internal element `PPU`; `inputs/Table.ecore` yields packages `PrimitiveTypes` and `Table` with non-empty nsURIs; the file under `inputs/` is unchanged (same bytes before and after); a malformed XML file raises an error naming the file.
- [X] T006 Implement `runner/src/main/java/org/aml2pmif/runner/EtlCommand.java` for `emf` models, with `runner/src/test/java/org/aml2pmif/runner/EtlCommandTest.java` and fixtures under `tests/fixtures/runner/` (a tiny `.ecore`, a `.xmi` instance, small `.etl` scripts) written first (depends on T005). Sources wrapped as `InMemoryEmfModel` over the `Metamodels` resource set (read-only); targets created empty and saved only after a successful run (no partial target file); `--param NAME=VALUE` injected as EOL global String variables; `println`/`errln` forwarded to stdout/stderr; an EOL `throw` returns exit code 1 and an `ERROR: <message>` first line without stack trace ([contracts/runner-cli.md](contracts/runner-cli.md)). Test: emf→emf copy; `--param` visible in the script; `throw` → exit 1 with the message; target file absent after a failing run.
- [X] T007 Extend `runner/src/main/java/org/aml2pmif/runner/EtlCommand.java` with the `xml` kind (`PlainXmlModel`), with new cases in `runner/src/test/java/org/aml2pmif/runner/EtlCommandTest.java` and fixtures in `tests/fixtures/runner/` written first (depends on T006). Test: emf→xml creating a root element with ordered children, attributes and text, saved as well-formed XML in that child order (the order `pmif2jsim` relies on, plan Risks); xml→emf reading elements and attributes of a small XML file into an EMF target.
- [X] T008 [P] Implement `runner/src/main/java/org/aml2pmif/runner/ValidateCommand.java`, with `runner/src/test/java/org/aml2pmif/runner/ValidateCommandTest.java` written first (depends on T005, parallel with T006/T007). Loads the model as `Metamodels` does and runs EMF `Diagnostician` on every root; prints `OK` and returns 0, or prints one `ERROR: <diagnostic>` line per problem and returns 1 ([contracts/runner-cli.md §validate](contracts/runner-cli.md)). Test on fixtures in `tests/fixtures/runner/`: a valid model → `OK`/0; a model missing a required feature → `ERROR:`/1.
- [X] T009 Implement `runner/src/main/java/org/aml2pmif/runner/Main.java` and add `maven-shade-plugin 3.6.2` to `runner/pom.xml` (main class `org.aml2pmif.runner.Main`, filter `META-INF/*.SF`, `*.DSA`, `*.RSA`; output `runner/target/aml2pmif-runner.jar`, research R-2), with `runner/src/test/java/org/aml2pmif/runner/MainTest.java` written first (depends on T007, T008). `Main` dispatches `etl --script … --source … --target … [--param …]` and `validate --model … --metamodel …` and maps exit codes 0/1/2; usage errors print `USAGE: <what is wrong>` and the synopsis and return 2 ([contracts/runner-cli.md §Exit codes](contracts/runner-cli.md)). Test (calling a static `run(String[]) → int`, no `System.exit` in tests): no arguments → 2; unknown sub-command → 2; `etl` without `--script` → 2; `validate` on the T008 valid fixture → 0.
- [X] T010 Create `src/aml2pmif/__init__.py`, `src/aml2pmif/paths.py` and `src/aml2pmif/runner.py`, plus `tests/python/conftest.py`, with `tests/python/test_runner_wrapper.py` written first (depends on T009). `paths.py`: repo root, `inputs/` files, `metamodels/pmif.ecore`, `transformations/`, runner jar `runner/target/aml2pmif-runner.jar`, schema dir `build/jmt-schemas/`, the output file names of [contracts/chain-cli.md](contracts/chain-cli.md) (`pmif.xmi`, `jmt-model.jsim`, `jmt-model.jsim-result.jsim`, `jmt-stdout.log`, `jmt-stderr.log`, `table.xmi`, `report.md`, `run.log`, `.jmt/`), and the JMT jar path overridable by the environment variable `AML2PMIF_JMT_JAR` (test-only override used by T031). `runner.py`: `run_etl(script, sources, targets, params, tmpdir)` and `validate(model, metamodel, tmpdir)` calling `/usr/bin/java -Djava.io.tmpdir=<tmpdir> -jar <jar> …`, returning exit code, stdout, stderr, and raising `RunnerError(message)` carrying the runner's first `ERROR:` line on exit ≠ 0. `conftest.py`: fixtures `repo_root` and `runner_jar`; the session **fails** (not skips) when the jar is missing (research R-14). Test: `validate` of the T008 valid fixture returns `OK`; `validate` of the invalid fixture raises `RunnerError` with an `ERROR:` message.
- [X] T011 Write the PMIF metamodel `metamodels/pmif.ecore` and the hand-written fixture `tests/fixtures/pmif/mm1.xmi` (one open workload `C1`, λ=0.5, one server `Q1`, S=1, Source, Sink, arcs Source→Q1→Sink), with `tests/python/test_pmif_metamodel.py` written first (depends on T010). Package `pmif`, `nsURI http://aml2pmif/pmif/1.0`, `nsPrefix pmif`, classes, supertypes, features and multiplicities exactly as in [data-model.md §2](data-model.md#2-pmif-model-project-metamodel-metamodelspmifecore): `NamedElement.name`; `QueuingNetworkModel.workloads`, `QueuingNetworkModel.nodes`, `QueuingNetworkModel.arcs`, `QueuingNetworkModel.serviceRequests` (containment); `Workload.transits`; `OpenWorkload.arrivalDistribution`, `OpenWorkload.arrivalParameters`, `OpenWorkload.arrivesAt`, `OpenWorkload.departsAt`; `ClosedWorkload.numberOfJobs`, `ClosedWorkload.thinkDevice`, `ClosedWorkload.thinkDistribution` (FR-003, A-7); `Server.schedulingPolicy` (default `FCFS`); `Arc.fromNode`, `Arc.toNode`; `ServiceRequest.server`, `ServiceRequest.workload`, `ServiceRequest.serviceTime`, `ServiceRequest.numberOfVisits`, `ServiceRequest.transits`; `Transit.target`, `Transit.probability`; enums `DistributionKind` (`EXPONENTIAL`) and `SchedulingPolicy` (`FCFS`). Test: lxml checks of the `.ecore` (every class of the table, abstract flags, supertypes, each feature's type, lower/upper bound and containment); runner `validate` of `tests/fixtures/pmif/mm1.xmi` prints `OK`; a copy without `ServiceRequest.server` fails with `ERROR:`.

**Checkpoint**: runner jar built by `scripts/check.sh`, Python wrapper, PPU model and PMIF metamodel ready.

---

## Phase 3: User Story 1 - Plant model to PMIF queueing network (Priority: P1) 🎯 MVP

**Goal**: `transformations/aml2pmif.etl` turns a CAEX 3.0 plant model into a PMIF model with the
paper's mapping rules (§IV-A, §IV-D), rejecting invalid inputs with named causes.

**Independent Test**: run the runner `etl transformations/aml2pmif.etl` on `examples/ppu.aml`
(model names of [contracts/runner-cli.md](contracts/runner-cli.md)); the PMIF model has 7 servers,
3 open workloads, 1 source, 1 sink, 11 arcs, 13 service requests as in
[data-model.md §PPU: expected PMIF content](data-model.md#ppu-expected-pmif-content), and runner
`validate` prints `OK`.

- [X] T012 [US1] Create `transformations/aml2pmif-checks.eol` (helpers `hasRole`, `owner`, `processOf`, `steps`, `resourceOf` of [data-model.md §1](data-model.md#1-plant-model-input-conforms-to-inputscaex30ecore) and research R-12) and `transformations/aml2pmif.etl` (imports the EOL file; rules `File2QNM` and `IE2Server`), with `tests/python/test_aml2pmif.py` written first; add to `tests/python/conftest.py` a session fixture `ppu_pmif` that runs `aml2pmif.etl` on `examples/ppu.aml` into the pytest temp dir and returns the `pmif.xmi` path (depends on T011). `File2QNM`: `QueuingNetworkModel.name` = `CAEXFile.fileName` without extension, one `SourceNode` named `Source`, one `SinkNode` named `Sink` (§III-B Fig. 3, A-6); `IE2Server`: same name, `Server.schedulingPolicy = FCFS` (§IV-A, §IV-D Listing 1, A-8). Test (US1 scenario 1): exactly the servers Stack, Crane, Stamp, Conveyor, MT Ramp, PWT Ramp, PBT Ramp in this order; one Source and one Sink; model name `ppu`.
- [X] T013 [US1] Add rule `IE2OpenWorkload` to `transformations/aml2pmif.etl`, with new cases in `tests/python/test_aml2pmif.py` written first (depends on T012). Per [data-model.md §3](data-model.md#3-mapping-rules-traceability-transformationsaml2pmifetl): name; `OpenWorkload.arrivalDistribution = EXPONENTIAL`; `OpenWorkload.arrivalParameters = [ArrivalRate]`; `OpenWorkload.arrivesAt` Source and `OpenWorkload.departsAt` Sink; one `Workload.transits` entry Source → first server of its process with `Transit.probability` 1 (§IV-A Product → Workload, A-6, A-8, A-11). Test (US1 scenario 2): workloads MT 0.020, PWT 0.015, PBT 0.015 in this order, each arriving at Source, departing at Sink, with transit Source → Stack p=1; runner `validate` prints `OK`.
- [X] T014 [US1] Add rule `Process2ServiceRequests` to `transformations/aml2pmif.etl`, with new cases in `tests/python/test_aml2pmif.py` written first (depends on T013). One `ServiceRequest` per (workload, server) of the process's steps (FR-007, A-5): `NamedElement.name` = `"<workload>@<server>"`, `ServiceRequest.workload`, `ServiceRequest.server`, `ServiceRequest.numberOfVisits` = number of steps on the server, `ServiceRequest.serviceTime` = mean of those steps' `ServiceTime`, `ServiceRequest.transits` = departure fractions to the next node in the step sequence, last step → Sink (FR-008); cites §IV-A Process → ServiceRequests, A-2, A-5. Test (US1 scenario 3): the 13 service requests with V, S and transits of the [data-model.md](data-model.md#ppu-expected-pmif-content) table (e.g. MT@Crane V=2, S=6, Stamp 0.5 / Conveyor 0.5); for every workload and node, transit probabilities sum to 1 within 1e-9.
- [X] T015 [US1] Add rule `IL2Arc` and the `post` block arcs to `transformations/aml2pmif.etl`, with new cases in `tests/python/test_aml2pmif.py` written first (depends on T014). `IL2Arc`: an internal link whose two sides are owned by Servers → `Arc` with `Arc.fromNode` = owner of side A, `Arc.toNode` = owner of side B, `NamedElement.name` = `"<from>-><to>"` (§IV-A Connector → Arc, §IV-D, A-3); `post`: Source → each distinct first server, each distinct last server → Sink (A-6, FR-010). Test (US1 scenario 4): exactly the 11 arcs of [data-model.md](data-model.md#ppu-expected-pmif-content); for every `Transit` `n → t` (workload and service-request transits) an `Arc` `n → t` exists; runner `validate` prints `OK`.
- [X] T016 [US1] Add the `pre` input checks E1–E4 to `transformations/aml2pmif-checks.eol` (called from the `pre` block of `transformations/aml2pmif.etl`), with `tests/python/test_aml2pmif_errors.py` written first; add to `tests/python/conftest.py` a helper `mutate_plant(tmp_path, edit)` that copies `examples/ppu.aml`, applies an lxml edit and returns the new path (research R-14) (depends on T015). Cases from [contracts/plant-model.md §Errors](contracts/plant-model.md#errors): E1 malformed XML (runner load error: file name and parser message); E2 `CAEXFile.schemaVersion` ≠ `3.0` (file name, `CAEX 3.0`, found version); E3 no element with role `Server`; E4 no element with role `OpenWorkload`. Each test asserts runner exit 1, the message content of the contract, and that `pmif.xmi` was not written.
- [X] T017 [US1] Add the checks E5, E6 and E11 to `transformations/aml2pmif-checks.eol`, with new cases in `tests/python/test_aml2pmif_errors.py` written first (depends on T016). E5 unsupported PMIF role (each of `ClosedWorkload` — message contains `only open workloads are supported` — `SourceNode`, `SinkNode`, `Arc`, `QueuingNetworkModel`, `Workload`, `Node`, `NonServerNode`; element name and role, A-7); E6 duplicate server or workload name, or a server named `Source`/`Sink` (uniqueness of `NamedElement.name` among nodes, [data-model.md §2 Validation rules](data-model.md#2-pmif-model-project-metamodel-metamodelspmifecore)); E11 an internal link side referencing an unknown interface ID (link name and ID).
- [X] T018 [US1] Add the checks E7–E10 to `transformations/aml2pmif-checks.eol`, with new cases in `tests/python/test_aml2pmif_errors.py` written first (depends on T017). E7 `ArrivalRate`/`ServiceTime` missing, non-numeric or ≤ 0 — element name and attribute name (US1 scenario 5; guarantees `OpenWorkload.arrivalParameters` and `ServiceRequest.serviceTime` > 0 of [data-model.md §2 Validation rules](data-model.md#2-pmif-model-project-metamodel-metamodelspmifecore)); E8 product without linked process, or process with no steps — product name; E9 step linked to no element or to a non-Server — step name; E10 two consecutive steps on servers without a connector — workload name and both server names (§III-B). One test per condition (missing, non-numeric, zero for E7).
- [X] T019 [US1] Add the PPR-only warning to `transformations/aml2pmif-checks.eol` and write `tests/python/test_rule_citations.py` first, together with a warning case in `tests/python/test_aml2pmif.py` (depends on T018). Warning: an element with a PPR role (`Resource`, `Product`, `Process`) and no PMIF role prints `WARNING: element '<name>' has PPR role '<role>' but no PMIF role; ignored` to stderr; the step still succeeds (§IV-D Listing 1). `test_rule_citations.py` (SC-005, FR-011): every `rule`, `operation`, `pre` and `post` in `transformations/aml2pmif.etl` and `transformations/aml2pmif-checks.eol` is immediately preceded by a comment containing `§` or `A-<n>` or `FR-<n>`; fix any missing citation.

**Checkpoint**: US1 is complete and independently testable through the runner.

---

## Phase 4: User Story 3 - PMIF model to a valid, simulated JMT model (Priority: P2)

**Goal**: `pmif2jsim.etl` produces a JMT 1.5.0 model valid against `SIMmodeldefinition.xsd`;
the analytic oracle rejects saturated servers; JMT simulates headless with a fixed seed.

**Independent Test**: run `pmif2jsim.etl` on `tests/fixtures/pmif/mm1.xmi` and on the PPU PMIF,
validate the output against `build/jmt-schemas/SIMmodeldefinition.xsd`, simulate it and find a
result for every (station, measure).

- [X] T020 [P] [US3] Implement `src/aml2pmif/oracle.py` and fixtures `tests/fixtures/pmif/saturated.xmi` (one server with U ≥ 1) and `tests/fixtures/pmif/two-class.xmi` (two workloads sharing a server, one server visited by only one workload), with `tests/python/test_oracle.py` written first (depends on T019 for the `ppu_pmif` fixture). Reads the PMIF XMI with lxml only (FR-024, no simulator trust): for each server `k`, `U_k = Σ_w λ_w · V_w,k · S_w,k` and `X_k = Σ_w λ_w · V_w,k` from `OpenWorkload.arrivalParameters`, `ServiceRequest.numberOfVisits`, `ServiceRequest.serviceTime` ([data-model.md §Analytic oracle](data-model.md#analytic-oracle-fr-024-computed-by-srcaml2pmiforaclepy-from-the-pmif-xmi-only)), in PMIF server order; `check_saturation(pmif_path)` raises `SaturationError` with `server '<name>' saturated: analytic utilization <U:.4f> >= 1` for the first `U_k ≥ 1` (FR-016). Test: PPU U = 0.200, 0.420, 0.200, 0.400, 0.200, 0.150, 0.150 and X = 0.050, 0.070, 0.020, 0.050, 0.020, 0.015, 0.015 (spec table, 1e-12); two-class hand values; `saturated.xmi` raises naming the server (US3 scenario 4).
- [X] T021 [P] [US3] Implement `src/aml2pmif/jmt_schemas.py` (extracts `jmt/common/xml/{SIMmodeldefinition,Archive,JModelGUI,Results,SIMmodeloutput,JMTmodel}.xsd` from the JMT jar into `build/jmt-schemas/` with `zipfile`; runnable as `python -m aml2pmif.jmt_schemas`) and `src/aml2pmif/jsim_check.py` (`validate_jsim(path)` with lxml `XMLSchema`, raising `JsimInvalid` with the first error's line and message), plus the fixture `tests/fixtures/jmt/mm1.jsim` copied verbatim from [contracts/jsim-model.md](contracts/jsim-model.md), with `tests/python/test_jmt_schemas.py` written first; insert `.venv/bin/python -m aml2pmif.jmt_schemas` into `scripts/check.sh` before pytest (with `PYTHONPATH=src`) (depends on T010; research R-10). Test: the six files exist after extraction; `mm1.jsim` is valid; a copy with an unknown element is rejected with a line number; the jar under `inputs/` is unchanged.
- [X] T022 [US3] Implement `src/aml2pmif/simulate.py` and store the fixture `tests/fixtures/jmt/mm1-result.jsim` (the results file of `mm1.jsim` with seed 42, produced by this module), with `tests/python/test_simulate.py` written first (depends on T021). `simulate(jsim_path, out_dir)` runs, with cwd = `out_dir`, `/usr/bin/java -Djava.awt.headless=true -Djava.io.tmpdir=<out>/.jmt/tmp -Duser.home=<out>/.jmt/home -cp <JMT jar> jmt.commandline.Jmt sim jmt-model.jsim -seed <sim/@seed>` with a 240 s timeout, stdout/stderr to `jmt-stdout.log`/`jmt-stderr.log` (kept on failure), then checks one aggregate (`class=""`) `measure` with numeric `meanValue` per requested (station, type); returns per (station, type) the mean and the `successful` flag ([contracts/jsim-model.md](contracts/jsim-model.md), research R-4, R-6). Raises `SimulationError` for a missing JMT jar, exit ≠ 0, timeout, no results file, missing measure. Test: `mm1.jsim` simulated twice into two temp folders with the same seed → byte-identical results files (FR-018); values near U=0.5, X=0.5, R=2 (10%); nothing written under the real `~/JMT`; missing jar → `SimulationError` and `jmt-stderr.log` exists; a results file with one measure removed → `SimulationError` naming station and type (US3 scenario 3).
- [X] T023 [US3] Create `transformations/pmif2jsim.etl` for single-class models, with `tests/python/test_pmif2jsim.py` written first (depends on T021). Rules map QNM → `sim` (root attributes, `xsi:noNamespaceSchemaLocation`, `seed` from the `seed` param, `maxSamples=1000000`, `disableStatisticStop=false`, constants at the top of the file citing A-13), OpenWorkload → `userClass`, SourceNode → Source node, Server → queue node (Queue/Server/Router), SinkNode → Sink, Arc → `connection`, three aggregate measures per server; children appended in XSD order in `post` (all `userClass`, Source, servers in PMIF order, Sink, measures, connections), per the generalisation table of [contracts/jsim-model.md](contracts/jsim-model.md); each rule cites FR-013/FR-015/A-8/A-13/A-14. Test on `tests/fixtures/pmif/mm1.xmi` with `--param seed=42`: XSD-valid (`jsim_check`); same node, class, measure and connection names and section class names as `tests/fixtures/jmt/mm1.jsim`; `seed="42"` recorded.
- [X] T024 [US3] Extend `transformations/pmif2jsim.etl` to multiple classes and probabilistic routing, with new cases in `tests/python/test_pmif2jsim.py` written first (depends on T023, T020). Every `array="true"` parameter lists every `userClass` in order at every node; a class not visiting a server gets an exponential service with rate 1.0 and `RandomStrategy` routing; server service lambda = `1 / ServiceRequest.serviceTime`; routing = `EmpiricalStrategy` from `ServiceRequest.transits` / `Workload.transits` (`Transit.target` name, `Transit.probability`); `numberOfVisits` 1 for every class (A-5). Test on `tests/fixtures/pmif/two-class.xmi` and on the `ppu_pmif` fixture (US3 scenarios 1 and 2): XSD-valid; PPU has 9 nodes, 3 classes, 21 measures (`<server>_U`, `_X`, `_R`, aggregate), 11 connections, `seed="42"`; MT's routing at Crane is Stamp 0.5 / Conveyor 0.5.
- [X] T025 [US3] Add a PPU simulation case to `tests/python/test_simulate.py` (no new production file; fix `transformations/pmif2jsim.etl` or `src/aml2pmif/simulate.py` only if the case fails) (depends on T022, T024). The PPU JMT model generated from `ppu_pmif` with seed 42 simulates headless and the results hold all 21 aggregate measures with numeric `meanValue` (US3 scenario 3).

**Checkpoint**: US3 is complete: valid JMT model, saturation check, deterministic headless simulation.

---

## Phase 5: User Story 4 - Results as a Table model and a Markdown report (Priority: P3)

**Goal**: JMT results become a Table model conforming to `inputs/Table.ecore` and a Markdown report.

**Independent Test**: run `results2table.etl` on `tests/fixtures/jmt/mm1-result.jsim` +
`tests/fixtures/pmif/mm1.xmi`, validate the Table model, and render a stored Table model with
`report.py`.

- [X] T026 [US4] Create `transformations/results2table.etl`, with `tests/python/test_results2table.py` written first (depends on T022, T011). Sources `PMIF` (emf) and `RES` (xml), target `TABLE` (emf, `inputs/Table.ecore`) as in [contracts/runner-cli.md](contracts/runner-cli.md): one `Table` whose `Table.rows` are the header row (`Station`, `Utilization`, `Throughput`, `Response time`) and one row per Server in PMIF order, each `Row.cells` holding the server name and the aggregate `meanValue` strings unchanged as `Cell.content` ([data-model.md §6](data-model.md#6-table-model-tablexmi-conforms-to-inputstableecore), [contracts/report.md](contracts/report.md)); fails naming the server and measure type if a value is missing; rules cite FR-019, A-14. Test (US4 scenario 1): on the mm1 fixtures, `table.xmi` validates (`OK`) against `inputs/Table.ecore`, has 2 rows × 4 cells with the header and the fixture's exact `meanValue` strings; a results copy without the `Throughput` measure → runner exit 1 naming `Q1` and `Throughput`.
- [X] T027 [P] [US4] Implement `src/aml2pmif/report.py` and the hand-written fixture `tests/fixtures/table/mm1-table.xmi` (Table model with the header row and one `Q1` row), with `tests/python/test_report.py` written first (depends on T010 only). `render_report(table_xmi, plant_name, seed) -> str` and `write_report(...)` produce exactly the layout of [contracts/report.md](contracts/report.md): header from row 0, data rows in order, every number `f"{float(content):.4f}"`, plant base name, seed, units, single trailing newline, no timestamps or absolute paths (FR-020, research R-8). Raises `ReportError` naming row and column for a non-numeric cell, and on a header mismatch. Test (US4 scenario 2): exact expected text for the fixture; non-numeric cell → error naming row 1 and column `Throughput`; wrong header → error.

**Checkpoint**: US4 is complete.

---

## Phase 6: User Story 2 - One command from plant model to performance report (Priority: P1)

**Goal**: `scripts/run.sh <plant.aml> <out-dir> [--seed N]` runs the five steps in order, writes
every output into the folder, and fails naming the step.

**Independent Test**: run the command on `examples/ppu.aml` into an empty temp folder; exit 0;
the six files of [contracts/chain-cli.md](contracts/chain-cli.md) exist; the report has 7 rows.

- [ ] T028 [US2] Implement `src/aml2pmif/chain.py` with the steps `aml2pmif` and `pmif2jsim`, with `tests/python/test_chain.py` written first (depends on T019, T020, T021, T024). `StepError(step, cause)`; a run log appending to `<out>/run.log` one line per step start/end/failure, runner command lines and `WARNING:` lines; step order and state per [data-model.md §8](data-model.md#8-chain-run-state); before a step runs, its own output files are deleted; `aml2pmif` = runner `etl aml2pmif.etl` + runner `validate pmif.xmi`; `pmif2jsim` = `oracle.check_saturation` + runner `etl pmif2jsim.etl --param seed=N` + `jsim_check.validate_jsim` ([contracts/chain-cli.md §Step semantics](contracts/chain-cli.md)); the runner gets `-Djava.io.tmpdir=<out>/.jmt/tmp`. Test: a plant with a step lacking `ServiceTime` → `StepError` with step `aml2pmif` and a cause naming `MT_S2` and `ServiceTime`, no `pmif.xmi`; PPU with MT `ArrivalRate` 0.08 → `StepError` `pmif2jsim` naming `Crane` and `1.1400`, `pmif.xmi` remains; `run.log` records both.
- [ ] T029 [US2] Add the steps `simulate`, `results2table` and `table2report` to `src/aml2pmif/chain.py` and a function `run_chain(plant, out_dir, seed=42)` running all five, with new cases in `tests/python/test_chain.py` written first (depends on T028, T022, T026, T027). `simulate` reads the seed from `sim/@seed`, logs `successful="false"` measures as warnings (research R-6); `results2table` = runner `etl` + `validate table.xmi`; `table2report` = `report.write_report`. Test (US2 scenario 1): on the PPU into an empty temp folder, `pmif.xmi`, `jmt-model.jsim`, `jmt-model.jsim-result.jsim`, `jmt-stdout.log`, `jmt-stderr.log`, `table.xmi`, `report.md`, `run.log` exist; a missing output folder (with parents) is created.
- [ ] T030 [US2] Implement `src/aml2pmif/cli.py` and `src/aml2pmif/__main__.py`, and create `scripts/run.sh` (`PYTHONPATH=src exec .venv/bin/python -m aml2pmif run "$@"`, executable), with `tests/python/test_chain_cli.py` written first (depends on T029). argparse `run <plant-model.aml> <output-folder> [--seed N]` (Java `long` range); exit 0 on success, 1 on `StepError` with the stderr line `aml2pmif: step '<step>' failed: <cause>` (also appended to `run.log`), 2 on usage errors (missing/extra arguments, non-integer seed, plant path not a file) per [contracts/chain-cli.md](contracts/chain-cli.md). Tests through `scripts/run.sh`: no arguments → 2 with usage; `--seed abc` → 2; PPU → 0 and `report.md` has exactly 7 data rows Stack…PBT Ramp each with 3 numbers (US2 scenario 2); two runs with the same seed → byte-identical `report.md` (US2 scenario 4, SC-003); `--seed 7` → `Seed: 7` in the report; a failing plant → exit 1 and stderr names the step (US2 scenario 5).
- [ ] T031 [US2] Add the output-folder and sandbox cases to `tests/python/test_chain_cli.py` (fix `src/aml2pmif/chain.py` only if a case fails) (depends on T030). Cases: rerun into a folder holding earlier outputs and an unrelated file → outputs overwritten, unrelated file untouched; `AML2PMIF_JMT_JAR` pointing to a missing file → exit 1, `step 'simulate' failed`, `jmt-stderr.log` kept, earlier step outputs remain; FR-023 snapshot of the repository tree (excluding `.venv/`, `.m2/`, `runner/target/`, `build/`, `.git/`) and of `~/JMT` before and after a PPU run into a pytest temp folder → nothing changed outside the output folder ([quickstart.md §6](quickstart.md#6-sandbox-rule-fr-023)).

**Checkpoint**: the one command works end to end; every story is complete.

---

## Phase 7: Polish & Cross-Cutting Concerns

- [ ] T032 [P] Extend `tests/python/test_rule_citations.py` to `transformations/pmif2jsim.etl` and `transformations/results2table.etl` (each rule/operation/`pre`/`post` preceded by a comment citing `§`, `A-<n>` or `FR-<n>`, [data-model.md §3](data-model.md#3-mapping-rules-traceability-transformationsaml2pmifetl)); add missing citations in those two files (depends on T026).
- [ ] T033 Write the acceptance test `tests/python/test_acceptance_ppu.py`, run by `scripts/check.sh` through pytest (depends on all previous tasks; last task). It runs `scripts/run.sh examples/ppu.aml <tmp>/ppu` with the default seed 42 and asserts: exit 0 within 300 s (SC-002); `oracle.py` on `<tmp>/ppu/pmif.xmi` gives U = 0.200, 0.420, 0.200, 0.400, 0.200, 0.150, 0.150 (spec table); for **every one of the 7 stations** `|U_sim − U_analytic| / U_analytic ≤ 0.05` with `U_sim` the aggregate Utilization `meanValue` from `jmt-model.jsim-result.jsim` (SC-001, A-12); throughput within 5% of X = 0.050, 0.070, 0.020, 0.050, 0.020, 0.015, 0.015 (SC-007); every measure `successful="true"`; the report's Utilization column equals the results rounded to 4 decimals. On failure the message lists each station's simulated and analytic values. `scripts/check.sh` exits 0.

---

## Dependencies & Execution Order

### Phase Dependencies

- **Setup (Phase 1)**: T001 first (it creates the green `scripts/check.sh`); T002 after T001.
- **Foundational (Phase 2)**: depends on Setup; blocks every story.
  `T003 → T005 → T006 → T007 → T009 → T010 → T011`; `T004` parallel with `T003`; `T008` after
  `T005`, parallel with `T006`/`T007`.
- **US1 (Phase 3)**: after T011; sequential `T012 → … → T019` (same ETL/EOL files).
- **US3 (Phase 4)**: T021 after T010 (can start during US1); T020 after T019 (needs `ppu_pmif`);
  T022 after T021; T023 after T021; T024 after T023 and T020; T025 after T022 and T024.
- **US4 (Phase 5)**: T027 after T010 (can start during US1); T026 after T022.
- **US2 (Phase 6)**: after US1, US3, US4: `T028 → T029 → T030 → T031`.
- **Polish (Phase 7)**: T032 after T026; T033 last, after everything.

### User Story Dependencies

- **US1 (P1)**: only Foundational. MVP.
- **US3 (P2)**: Foundational; uses the PPU PMIF of US1 for its PPU cases (its mm1 and two-class
  cases use hand-written fixtures).
- **US4 (P3)**: Foundational; `results2table` uses the mm1 results fixture of T022; `report.py` is
  independent.
- **US2 (P1)**: integrates US1, US3 and US4 (by the spec's definition of the story).

### Within Each Task

- Test first and seen failing, then implementation, then `scripts/check.sh` green.

### Parallel Opportunities

- T002 ∥ T003 ∥ T004 (after T001).
- T008 ∥ T006/T007.
- T021 and T027 ∥ the whole US1 phase (they need only T010).
- T020 ∥ T021 ∥ T027.
- T032 ∥ T028…T031.

---

## Parallel Example: User Story 3 and 4 alongside User Story 1

```bash
# Once T010 is done, while US1 (T012…T019) proceeds:
Task: "T021 jmt_schemas.py + jsim_check.py + tests/python/test_jmt_schemas.py"
Task: "T027 report.py + tests/fixtures/table/mm1-table.xmi + tests/python/test_report.py"

# Once T019 and T021 are done:
Task: "T020 oracle.py + tests/python/test_oracle.py"
Task: "T022 simulate.py + tests/python/test_simulate.py"
```

---

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Phase 1 (T001–T002): `scripts/check.sh` green from the first task.
2. Phase 2 (T003–T011): runner jar, PPU plant model, PMIF metamodel.
3. Phase 3 (T012–T019): the paper's AML2PMIF transformation with all its input checks.
4. **STOP and VALIDATE**: `scripts/check.sh` green; the PPU PMIF model matches
   [data-model.md](data-model.md#ppu-expected-pmif-content).

### Incremental Delivery

1. + US3 (T020–T025): valid JMT model, saturation check, deterministic simulation.
2. + US4 (T026–T027): Table model and report.
3. + US2 (T028–T031): the one command (`scripts/run.sh`).
4. Polish (T032) and the acceptance test (T033, SC-001) as the last task.

---

## Notes

- Every task keeps `scripts/check.sh` green; commit after each task (constitution workflow).
- `[P]` tasks touch different files and have no dependency on unfinished tasks.
- Tests needing the runner jar or JMT fail (never skip) if they are missing (research R-14).
