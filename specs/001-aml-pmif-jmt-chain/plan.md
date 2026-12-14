# Implementation Plan: AutomationML → PMIF → JMT Performance Chain

**Branch**: `001-aml-pmif-jmt-chain` | **Date**: 2026-12-14 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `specs/001-aml-pmif-jmt-chain/spec.md`

## Summary

Build the paper's AML2PMIF transformation (§IV-D) and extend it into an executable performance
analysis. Three Epsilon ETL transformations (`aml2pmif`, `pmif2jsim`, `results2table`) are run by a
small Java 21 command-line runner (Maven project `runner/`, Epsilon 2.9.0 from Maven Central). A
Python 3.12 package `aml2pmif` (under `src/`) orchestrates the five steps, extracts the JMT XML
schemas from the JMT jar, validates the JMT model with them, computes the analytic oracle from the
PMIF model, runs JMT 1.5.0 headless with a fixed seed, and renders the Table model as a Markdown
report. One command (`scripts/run.sh <plant.aml> <out-dir> [--seed N]`) runs the chain; a failing
step stops it with a non-zero exit and a message naming the step. `scripts/check.sh` builds the
runner, creates `.venv`, and runs every JUnit and pytest test, including the PPU acceptance test
(SC-001). Technical decisions and the facts verified against the real JMT jar are in
[research.md](research.md).

## Technical Context

**Language/Version**: Java 21 (OpenJDK 21 at `/usr/bin/java`) for the ETL runner; Python 3.12
(`/usr/bin/python3.12`) for orchestration; Epsilon ETL/EOL 2.9.0 for the transformations.

**Primary Dependencies**:
- Maven Central, all `org.eclipse.epsilon` at **2.9.0**: `org.eclipse.epsilon.etl.engine`,
  `org.eclipse.epsilon.emc.emf`, `org.eclipse.epsilon.emc.plainxml` (EMF comes transitively with
  `emc.emf`). Test: `org.junit.jupiter:junit-jupiter` 6.1.3. Build plugins:
  `maven-compiler-plugin` 3.16.0 (`release` 21), `maven-surefire-plugin` 3.7.0,
  `maven-shade-plugin` 3.6.2 (one runnable jar) — versions as released on Maven Central on
  2026-12-14.
- PyPI, exact pins in `requirements.txt`: `lxml==6.2.1` (XSD validation, XMI/XML parsing),
  `pytest==9.2.0`.
- Third-party inputs (from `inputs/`, never modified): `CAEX30.ecore`, `Table.ecore`,
  `JMT-singlejar-1.5.0.jar`, `apache-maven-3.9.12/`.

**Storage**: files only — models in the output folder; build outputs in `runner/target/` and
`build/` (both git-ignored).

**Testing**: JUnit 5 API (Jupiter 6.1.3) via Surefire for the runner; pytest for the Python package,
the three ETL transformations (exercised through the runner), the end-to-end chain and the
acceptance oracle. All run by `scripts/check.sh`.

**Target Platform**: Linux (WSL2) command line; sandbox that writes only inside the repository and
reaches only Maven Central and PyPI.

**Project Type**: command-line tool (Python orchestrator + Java runner + ETL scripts).

**Performance Goals**: whole chain on the PPU in < 5 minutes (SC-002); measured JMT smoke run of an
M/M/1 model: ~1.2 s.

**Constraints**: writes only inside the output folder and repository build/cache folders (FR-023,
Principle VI) — JMT is run with `user.home`, `java.io.tmpdir` and cwd redirected into the output
folder; same seed ⇒ byte-identical report (SC-003); no GUI (`java.awt.headless=true`).

**Scale/Scope**: PPU example: 7 servers, 3 open workloads, 1 source, 1 sink, 11 arcs (7 connectors
+ Source→Stack + MT Ramp/PWT Ramp/PBT Ramp→Sink), 13 service requests (5 for MT, 4 each for PWT
and PBT). Models with tens of elements; no scalability target.

No NEEDS CLARIFICATION remains; every choice the spec left to the plan (attribute names, seed,
stopping criterion, file names, CAEX conventions) is fixed in [research.md](research.md) and the
contracts.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| Principle | Gate | Pre-research | Post-design |
|---|---|---|---|
| I. Faithful to the Paper | Every ETL rule carries a `// §… / A-n` comment; choices where the paper is silent are spec assumptions A-1…A-16 | PASS — spec already numbers all assumptions | PASS — every rule in [data-model.md](data-model.md#mapping-rules-traceability) has a paper section or assumption; plan-level conventions (attribute names, link encoding) refine A-1/A-2/A-11, which the spec delegates to the plan |
| II. Fixed, Pinned Stack | ETL + Java 21 runner (Maven) + Python 3.12 + pinned deps; JMT 1.5.0 fixed seed; nothing else | PASS | PASS — Epsilon single version 2.9.0; lxml, pytest pinned exactly; `xmllint` is NOT used by the project (only during research); bash only for the two required scripts |
| III. Controlled Third-Party Inputs | Inputs only from `inputs/`, listed in `inputs/README.md`, not committed; no other implementation consulted | PASS | PASS — JMT schemas are extracted at build time into git-ignored `build/jmt-schemas/`, not copied into the repo; `inputs/` is only read |
| IV. Test-First (NON-NEGOTIABLE) | Each story has tests written first; `scripts/check.sh` runs all; analytic 5% oracle | PASS | PASS — [quickstart.md](quickstart.md) maps every story/edge case to a test; acceptance test `tests/python/test_acceptance_ppu.py` is run by `check.sh` |
| V. Simplicity | One command; small single-purpose files; no speculative features | PASS | PASS — 3 ETL files + 1 EOL helper, 9 small Python modules, 5 Java classes; ClosedWorkload exists only in the metamodel (FR-003) and is rejected |
| VI. Reproducible in a Sandbox | Writes only in repo; Maven as `inputs/apache-maven-3.9.12/bin/mvn -Dmaven.repo.local=.m2/repository`; `.venv`; network only Central/PyPI; `.m2/`, `.venv/`, build outputs ignored | PASS | PASS — `check.sh` sets `TMPDIR`, `PIP_CACHE_DIR`, `-Djava.io.tmpdir` inside the repo; JMT `user.home` redirected (it writes `~/JMT/JSIM.log` otherwise — verified); `.gitignore` gains `build/`, `runner/target/` |
| VII. English and Apache-2.0 | English everywhere; `LICENSE` with Apache-2.0 text | PASS (LICENSE pending — constitution TODO) | PASS — first task adds `LICENSE` (Apache-2.0) and SPDX headers |

No violations → Complexity Tracking is empty.

## Project Structure

### Documentation (this feature)

```text
specs/001-aml-pmif-jmt-chain/
├── plan.md              # This file
├── research.md          # Phase 0: decisions and verified facts
├── data-model.md        # Phase 1: PMIF metamodel, plant-model conventions, mapping rules, JSIM/Table/report shapes
├── quickstart.md        # Phase 1: runnable validation scenarios
├── contracts/
│   ├── chain-cli.md         # the one command: arguments, exit codes, output folder
│   ├── runner-cli.md        # Java ETL runner command line
│   ├── plant-model.md       # CAEX 3.0 conventions the aml2pmif step relies on
│   ├── jsim-model.md        # JMT model and results file shape (verified against JMT 1.5.0)
│   └── report.md            # Table model and Markdown report format
├── checklists/requirements.md
└── tasks.md             # Phase 2 (/speckit-tasks; not created here)
```

### Source Code (repository root)

```text
LICENSE                                # Apache-2.0
requirements.txt                       # lxml==6.2.1, pytest==9.2.0
pytest.ini                             # pythonpath=src, testpaths=tests/python, basetemp in build/
scripts/
├── check.sh                           # venv + pip, mvn package (JUnit), schema extraction, pytest
└── run.sh                             # the one command: .venv python -m aml2pmif run ...
metamodels/
└── pmif.ecore                         # project PMIF metamodel (FR-003, A-4)
transformations/
├── aml2pmif.etl                       # CAEX 3.0 → PMIF (§IV-A, §IV-D)
├── aml2pmif-checks.eol                # input checks + helpers (hasRole, links, attributes) imported by aml2pmif.etl
├── pmif2jsim.etl                      # PMIF → JMT sim XML (plainxml target)
└── results2table.etl                  # JMT results XML + PMIF → Table model
examples/
└── ppu.aml                            # PPU plant model, CAEX 3.0 (FR-002, A-9…A-11)
runner/
├── pom.xml
└── src/
    ├── main/java/org/aml2pmif/runner/
    │   ├── Main.java                  # argument parsing, sub-commands, exit codes
    │   ├── ModelSpec.java             # parses NAME=kind,path[,metamodel] specs
    │   ├── Metamodels.java            # loads .ecore files, fills empty nsURIs, ExtendedMetaData for .aml
    │   ├── EtlCommand.java            # builds Epsilon models, runs ETL, saves targets
    │   └── ValidateCommand.java       # EMF Diagnostician conformance check
    └── test/java/org/aml2pmif/runner/
        ├── ModelSpecTest.java
        ├── MetamodelsTest.java        # CAEX ppu.aml loads; Table.ecore gets nsURI
        ├── EtlCommandTest.java        # tiny ETL fixtures: emf→emf, emf→plainxml, error → exit 1
        └── ValidateCommandTest.java
src/aml2pmif/
├── __init__.py
├── __main__.py                        # python -m aml2pmif
├── cli.py                             # argparse for `run`
├── chain.py                           # the five steps, StepError, run log
├── paths.py                           # repo root, inputs, runner jar, schema dir, output file names
├── runner.py                          # subprocess wrapper for the Java runner
├── jmt_schemas.py                     # extracts jmt/common/xml/*.xsd from the JMT jar
├── jsim_check.py                      # XSD validation of the JMT model (lxml)
├── simulate.py                        # runs JMT headless, checks the results file
├── oracle.py                          # analytic U and X from the PMIF model (FR-024)
└── report.py                          # Table model → Markdown (table2report)
tests/
├── fixtures/
│   ├── jmt/mm1.jsim                   # verified minimal JMT model (research R-5)
│   ├── jmt/mm1-result.jsim            # a stored JMT results file for results2table tests
│   ├── pmif/                          # small hand-written PMIF models (saturated, two-class)
│   └── runner/                        # tiny .etl/.ecore files for JUnit
└── python/
    ├── conftest.py                    # repo paths, plant-model mutation helper, runner-built skip guard
    ├── test_check_script.py           # T001 smoke: tooling present
    ├── test_example_ppu.py            # example file content (FR-002)
    ├── test_pmif_metamodel.py         # FR-003
    ├── test_aml2pmif.py               # US1 acceptance scenarios
    ├── test_aml2pmif_errors.py        # edge cases of aml2pmif (SC-004)
    ├── test_oracle.py                 # FR-024, PPU table values
    ├── test_jmt_schemas.py
    ├── test_pmif2jsim.py              # US3 1, 2, 4
    ├── test_simulate.py               # US3 3, FR-018
    ├── test_results2table.py          # US4 1
    ├── test_report.py                 # US4 2
    ├── test_chain_cli.py              # US2 1, 2, 4, 5; output folder rules
    └── test_acceptance_ppu.py         # SC-001, SC-007 (last task)
```

**Structure Decision**: single repository with three code areas that match the constitution's
stack: `runner/` (Java, Maven), `transformations/` + `metamodels/` (Epsilon/Ecore, shared by both),
`src/aml2pmif/` + `tests/python/` (Python). The Python side never parses CAEX; all model-to-model
mapping is in ETL. Python reads XML/XMI only for validation, the oracle and the report.

## Phase Outputs

- Phase 0 → [research.md](research.md): R-1…R-14 (Epsilon version and drivers, CAEX loading,
  Table.ecore without nsURI, JMT headless invocation and its pitfalls, JSIM element shapes, results
  file shape, determinism, stopping criterion, sandbox redirections, Python validation, package
  layout, PPU modelling conventions, test strategy).
- Phase 1 → [data-model.md](data-model.md), [contracts/](contracts/), [quickstart.md](quickstart.md).

## Risks and Mitigations

| Risk | Mitigation |
|---|---|
| Dynamic EMF loading of the XSD-derived `CAEX30.ecore` (ExtendedMetaData, `DocumentRoot`) misbehaves | Early runner test `MetamodelsTest` loads `examples/ppu.aml`; ETL uses `CAEXFile.all` / `InternalElement.all`, not the document root |
| Epsilon plainxml creation/ordering semantics differ from expectation | `EtlCommandTest` covers creating a root, nested children, attributes, text and save; `pmif2jsim.etl` appends children explicitly in XSD order in its `post` block |
| JMT CLI quirks | Verified in research R-4/R-5 (needs `xsi:noNamespaceSchemaLocation`, `-seed` flag, writes `~/JMT/JSIM.log`, temp file in `java.io.tmpdir`) and encoded in [contracts/jsim-model.md](contracts/jsim-model.md) |
| Probabilistic routing for MT's repeated Crane visits changes response times | Accepted by A-5; acceptance is on utilization (and throughput), which are preserved exactly in the mean |

## Complexity Tracking

No constitution violations to justify.
