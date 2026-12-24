# Contract: the commands

The one command of M6 and FR-001, plus the translator's own entry point (US3).
Paths are relative to the caller's directory. Prerequisite: `scripts/check.sh` has built the
project (`target/classes`, `target/classpath.txt`, `build/momot-classpath.jar`). `optimize` does
not run the public chain: the front is not simulated (constitution, M9; User
Story 2, FR-029 and FR-030 removed).

## `optimize`

```text
scripts/optimize.sh <plant.aml> <out> --profile <name> [--seed N] [--threads N]
# = java -Djava.io.tmpdir=build/tmp -Dmomot.repo.root=<repo root>
#        -cp target/classes:$(cat target/classpath.txt) org.momot.plant.cli.Main optimize ...
```

| Argument | Required | Meaning |
|---|---|---|
| `plant.aml` | yes | a public-chain model (lifted, FR-007) or a model with catalogue (used as is, FR-008) |
| `out` | yes | output folder, created with its parents if missing; files of a previous run with the same names are overwritten (A-14); in the sandbox it must be under `momot/` |
| `--profile <name>` | yes | only `capacity-cost` (FR-002) |
| `--seed N` | no | integer in Java `long` range, default `42` (A-12); seeds the search |
| `--threads N` | no | integer ≥ 1, default `16` (research.md R-16): threads that evaluate the candidates of a generation; the output does not depend on it; otherwise exit 2 with `optimize: the number of threads is not an integer >= 1: '<N>'` |

### Phases (stderr, one line each, also in `<out>/optimize.log`)

```text
optimize: reading <plant.aml>
optimize: lifted (default catalogue)        | optimize: model with catalogue
optimize: start: cost <c>, capacity <x>, max U <u> (<station>), feasible|infeasible
optimize: search: NSGA-II, <evals> evaluations, seed <N>
optimize: search done in <s> s: <k> feasible candidates, front of <m>
optimize: done
```

### Exit codes

| Code | Meaning |
|---|---|
| 0 | front of ≥ 1 model written |
| 1 | input rejected (lifting, validation of the model with catalogue, translator, public checks), or no feasible plant found (front written as the start only), or the output cannot be written, or an internal error |
| 2 | usage error: missing/extra argument, unknown profile, non-integer seed, input not a file |

### Error lines (stderr, first line; then optional detail lines)

```text
optimize: unknown profile '<name>'; supported profiles: capacity-cost
optimize: input rejected: <cause>                 # e.g. resource 'Robot': kind not in the default catalogue
optimize: input rejected by the public checks: <public aml2pmif message>
optimize: no feasible plant found; best candidate: max U <u> at '<station>'
```

Order of checks: usage (code 2, before reading anything), then input, then search, then writing the
front. Unknown profile is rejected before any search (edge case).

## `translate`

```text
scripts/translate.sh <with-catalogue.aml> <optimized.aml>
```

Reads a model with catalogue, writes the translated model (data-model.md §2). Exit 0 on success; exit 1 with
`translate: <message>` (one of the messages of data-model.md §2, or a load error naming the file)
and **no output file** on failure; exit 2 on usage error. The output may not be the input file.
