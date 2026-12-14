# Quickstart: validating the AutomationML → PMIF → JMT chain

Runnable scenarios proving the feature works. Formats are in [contracts/](contracts/) and
[data-model.md](data-model.md); this guide only says what to run and what to expect.

## Prerequisites

- `/usr/bin/java` (OpenJDK 21) and `/usr/bin/python3.12` with `venv`.
- `inputs/` populated as listed in `inputs/README.md` (`CAEX30.ecore`, `Table.ecore`,
  `JMT-singlejar-1.5.0.jar`, `apache-maven-3.9.12/`). Nothing in `inputs/` is modified.
- Network access to Maven Central and PyPI on the first build only.

## 1. Build and run every test

```bash
scripts/check.sh
```

Does, in order: create `.venv` (if missing) and `pip install -r requirements.txt`; build
`runner/target/aml2pmif-runner.jar` with
`inputs/apache-maven-3.9.12/bin/mvn -B -Dmaven.repo.local=.m2/repository -f runner/pom.xml package`
(runs JUnit); extract the JMT schemas into `build/jmt-schemas/`; run `pytest` (all Python, ETL,
chain and acceptance tests). **Expected**: exit 0, no test skipped. All writes stay in the
repository (`.venv/`, `.m2/`, `runner/target/`, `build/`).

## 2. Run the chain on the PPU (US2)

```bash
scripts/run.sh examples/ppu.aml out/ppu
```

**Expected**: exit 0 in well under 5 minutes (SC-002); `out/ppu/` holds `pmif.xmi`,
`jmt-model.jsim`, `jmt-model.jsim-result.jsim`, `table.xmi`, `report.md`, `run.log`
(+ JMT logs and `.jmt/`), as in [contracts/chain-cli.md](contracts/chain-cli.md).
`report.md` has 7 data rows: Stack, Crane, Stamp, Conveyor, MT Ramp, PWT Ramp, PBT Ramp.

Acceptance (SC-001, automated in `tests/python/test_acceptance_ppu.py`): for each station,
`|U_sim − U_analytic| / U_analytic ≤ 0.05` with `U_analytic` = 0.200, 0.420, 0.200, 0.400, 0.200,
0.150, 0.150 (computed by `src/aml2pmif/oracle.py` from `out/ppu/pmif.xmi`); throughput within 5%
of 0.050, 0.070, 0.020, 0.050, 0.020, 0.015, 0.015 (SC-007); every JMT measure `successful="true"`.

## 3. Determinism (US2-4, SC-003, FR-018)

```bash
scripts/run.sh examples/ppu.aml out/a && scripts/run.sh examples/ppu.aml out/b
cmp out/a/report.md out/b/report.md          # identical
scripts/run.sh examples/ppu.aml out/c --seed 7
grep 'Seed: 7' out/c/report.md                 # seed recorded; numbers differ from out/a
```

## 4. Step-level checks (US1, US3, US4)

Covered by tests; for manual inspection after scenario 2:

| Story | Check | Expected |
|---|---|---|
| US1 | `pmif.xmi` | 7 `Server`, 3 `OpenWorkload`, 1 `SourceNode`, 1 `SinkNode`, 11 `Arc`, 13 `ServiceRequest` with the visits/times/transits of [data-model.md §2](data-model.md#ppu-expected-pmif-content); runner `validate` prints `OK` |
| US3 | `jmt-model.jsim` | valid against `build/jmt-schemas/SIMmodeldefinition.xsd`; 9 nodes, 3 classes, 21 measures, `seed="42"` |
| US3 | `jmt-model.jsim-result.jsim` | 21 aggregate measures with `meanValue` |
| US4 | `table.xmi` | 8 rows × 4 cells, header `Station, Utilization, Throughput, Response time`; runner `validate` prints `OK` |
| US4 | `report.md` | layout of [contracts/report.md](contracts/report.md), 4 decimals |

Manual XSD check, if wanted: `.venv/bin/python -c "from lxml import etree as E; s=E.XMLSchema(E.parse('build/jmt-schemas/SIMmodeldefinition.xsd')); print(s.validate(E.parse('out/ppu/jmt-model.jsim')))"` → `True`.

## 5. Failures name the step (US2-5, SC-004)

Automated in `tests/python/test_aml2pmif_errors.py`, `test_pmif2jsim.py`, `test_simulate.py`,
`test_chain_cli.py`. Examples of the expected behaviour:

| Input | Expected |
|---|---|
| plant model with a step lacking `ServiceTime` | exit 1, stderr `aml2pmif: step 'aml2pmif' failed: …'MT_S2'…'ServiceTime'…`; nothing beyond `run.log` in the output folder |
| PPU with MT `ArrivalRate` = 0.08 (Crane U = 0.08·2·6 + 0.18 = 1.14; all others < 1) | exit 1, `step 'pmif2jsim' failed: server 'Crane' saturated …`; `pmif.xmi` remains |
| JMT jar path pointing to a missing file (test-only override) | exit 1, `step 'simulate' failed: …`; `jmt-stderr.log` kept |
| `scripts/run.sh` with no arguments | exit 2, usage text |

Each error case E1–E11 of [contracts/plant-model.md](contracts/plant-model.md#errors) has its own
test.

## 6. Sandbox rule (FR-023)

`tests/python/test_chain_cli.py` snapshots the repository tree (excluding `.venv/`, `.m2/`,
`runner/target/`, `build/`, `.git/`) before and after a run into a pytest temp folder and asserts
that only the output folder changed.
