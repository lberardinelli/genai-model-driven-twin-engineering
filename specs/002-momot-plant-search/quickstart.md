# Quickstart: validate the MOMoT search

Run guide for the feature; what each file contains is in
[contracts/output-folder.md](contracts/output-folder.md), the commands in
[contracts/optimize-cli.md](contracts/optimize-cli.md). All commands run from `momot/`.

## Prerequisites

| What | Check |
|---|---|
| Java 21 (JDK: `java`, `javac`, `jar`) | `/usr/bin/java -version` → 21 |
| MOMoT jars (built by the maintainer, outside the sandbox; `inputs/README.md`) | `ls inputs/momot-a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a/plugins/*.jar` |
| Public chain built and ready | `ls ../runner/target/original-aml2pmif-runner.jar ../.venv/bin/python ../inputs/JMT-singlejar-1.5.0.jar` |
| Network | Maven Central only, through `https_proxy` when set (handled by `scripts/check.sh`) |

## 1. Build and run every test

```bash
scripts/check.sh
```

Expected: exit 0. It writes only under `momot/` (`build/`, `target/`, `.m2/`). Among the
tests, in this order of dependency:

1. `ClasspathTest` — one EMF copy; CAEX 3.0 loaded; `aml2pmif.etl` run in memory (Crane 0.966,
   Conveyor 0.920); a Henshin rule applied; `MomotSmokeTest` — a 10-evaluation MOMoT run
   (research R-1).
2. Translator, lifter, rule and scoring tests (US3, US4, US5, US1 scenario 5).
3. End-to-end tests on `../examples/what-if/ppu-high-demand.aml`: the translator through the
   public chain (`TranslateChainIT`, US3); with `FULL=1` only, the full searches: acceptance (US1)
   and determinism (SC-006), about half an hour each (constitution, M5).

## 2. Run the acceptance case by hand

```bash
scripts/optimize.sh ../examples/what-if/ppu-high-demand.aml out/ppu-high-demand \
  --profile capacity-cost --seed 42
echo "exit $?"
```

Expected:

- exit 0; stderr phases as in the CLI contract, the start reported **infeasible** with max U 0.966 at
  Crane (US4 scenario 2);
- `out/ppu-high-demand/start/scores.properties`: `utilization.Crane=0.966`,
  `utilization.Conveyor=0.92`, `cost=170.0`, `feasible=false`;
- `out/ppu-high-demand/summary.md`: at least one row (SC-001), every `U max ≤ 0.85` (SC-002),
  capacity > 1.18 (SC-003); the front is not simulated, so there is no `Confirmed` column and no
  `chain/` folder (constitution, M9; SC-004 removed);
- at least one `model-NN/sequence.txt` that is not a single `swapModel` of the Crane (SC-005), e.g.
  one with `addTwin(resource=Crane, ...)`.

Check by hand, for any `model-NN`:

```bash
grep -h 'utilization\.' out/ppu-high-demand/model-01/scores.properties
```

To see the optimized model in the public chain's report, run the chain on it by hand (optional,
not part of `optimize`): `../scripts/run.sh out/ppu-high-demand/model-01/ppu-high-demand-optimized.aml out/m01-chain`.

## 3. Determinism

```bash
scripts/optimize.sh ../examples/what-if/ppu-high-demand.aml out/run-a --profile capacity-cost
scripts/optimize.sh ../examples/what-if/ppu-high-demand.aml out/run-b --profile capacity-cost
diff -r -x optimize.log out/run-a out/run-b && echo identical
```

Expected: `identical` (SC-006; the log holds the search time and is excluded).

## 4. The translator alone (US3)

```bash
scripts/translate.sh out/ppu-high-demand/model-01/ppu-high-demand-with-catalogue.aml out/t.aml
../scripts/run.sh out/t.aml out/t-chain
```

Expected: both exit 0; every step of `out/t.aml` has `ServiceTime = Work / Speed` of its
resource's class (SC-007). A model with catalogue with a step without `Work` gives exit 1,
`translate: step '<name>': attribute 'Work' is missing`, and no `out/t.aml`.

## 5. Error paths

| Command | Expected |
|---|---|
| `scripts/optimize.sh ../examples/what-if/ppu-high-demand.aml out/x --profile sojourn-cost` | exit 2, `optimize: unknown profile 'sojourn-cost'; supported profiles: capacity-cost`, nothing searched |
| a public model whose resource is named `Robot` | exit 1, `optimize: input rejected: resource 'Robot': kind not in the default catalogue` |
| a public model missing a connector between consecutive steps | exit 1, `optimize: input rejected by the public checks: workload ...` |
