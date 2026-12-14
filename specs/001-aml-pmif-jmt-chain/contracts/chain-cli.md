# Contract: the chain command

The one command of Principle V and FR-021/FR-022.

## Invocation

```text
scripts/run.sh <plant-model.aml> <output-folder> [--seed N]
# equivalent to: PYTHONPATH=src .venv/bin/python -m aml2pmif run <plant-model.aml> <output-folder> [--seed N]
```

| Argument | Required | Meaning |
|---|---|---|
| `plant-model.aml` | yes | CAEX 3.0 plant model (FR-001) |
| `output-folder` | yes | created if missing (parents too); existing chain outputs are overwritten, other files untouched |
| `--seed N` | no | simulation seed, integer in Java `long` range; default `42` (A-13) |

Prerequisite: `scripts/check.sh` has built `runner/target/aml2pmif-runner.jar` and the `.venv`.

## Exit codes

| Code | Meaning |
|---|---|
| 0 | all five steps succeeded |
| 1 | a step failed (message below) |
| 2 | usage error (missing/extra arguments, non-integer seed, plant model path not a file) |

## Error message (stderr, one line, then optional detail lines)

```text
aml2pmif: step '<step>' failed: <cause>
```

`<step>` ∈ `aml2pmif`, `pmif2jsim`, `simulate`, `results2table`, `table2report`. `<cause>` names
the element/attribute/server/file involved, e.g. `element 'MT_S2': attribute 'ServiceTime'
missing` or `server 'Crane' saturated: analytic utilization 1.1400 >= 1`. The same line is
appended to `run.log`.

## Output folder after a successful run

| File | Written by | Content |
|---|---|---|
| `pmif.xmi` | `aml2pmif` | PMIF model (conforms to `metamodels/pmif.ecore`) |
| `jmt-model.jsim` | `pmif2jsim` | JMT model (valid against `SIMmodeldefinition.xsd`) |
| `jmt-model.jsim-result.jsim` | `simulate` | JMT results file (written by JMT) |
| `jmt-stdout.log`, `jmt-stderr.log` | `simulate` | JMT console output (kept also on failure) |
| `table.xmi` | `results2table` | Table model (conforms to `inputs/Table.ecore`) |
| `report.md` | `table2report` | Markdown report |
| `run.log` | chain | one line per step start/end/failure, warnings of `aml2pmif`, runner and JMT command lines |
| `.jmt/` | `simulate` | JMT's redirected `user.home` and `java.io.tmpdir` |

Before a step runs, its own output files are deleted, so a failed rerun never leaves a stale
output of that step. Nothing is written outside the output folder (FR-023).

## Step semantics

| Step | Does | Fails when |
|---|---|---|
| `aml2pmif` | runner `etl aml2pmif.etl` then runner `validate pmif.xmi` | runner exit ≠ 0 (cause = runner's `ERROR:` line) |
| `pmif2jsim` | oracle saturation check; runner `etl pmif2jsim.etl --param seed=N`; XSD validation | `U ≥ 1`, runner exit ≠ 0, XSD errors (first error line and number) |
| `simulate` | JMT as in research R-4, `-seed` = `sim/@seed` | JMT missing, exit ≠ 0, timeout 240 s, no results file, missing measure |
| `results2table` | runner `etl results2table.etl` then `validate table.xmi` | runner exit ≠ 0 |
| `table2report` | `report.py` | Table malformed (header mismatch, non-numeric cell) |
