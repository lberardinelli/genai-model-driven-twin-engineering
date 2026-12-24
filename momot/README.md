# momot/: the MOMoT plant search (release 1.1)

In release 1 the engineer reads the performance report, changes the AutomationML plant model by hand
and runs the chain again. Here MOMoT, a framework for search-based model transformation, makes the
changes: four Henshin rules swap a machine for a faster model, add a second machine, move a step to it
or remove it again, and NSGA-II searches sequences of them. The chain of release 1 (AML2PMIF, then
JMT's analytic solver) scores every candidate plant on capacity and cost, and the search returns the
plants with the best trade-off that keep every station at most 85% busy. The engineer chooses among
them.

The [use case](docs/ppu-use-case.md) describes the problem, the models, the rules, the objectives, the
search configuration and the results. The specification is
[`specs/002-momot-plant-search`](../specs/002-momot-plant-search/).

## What you need

- The chain of release 1, built: run the [quick start](../README.md#quick-start) of the repository
  first (Linux or WSL 2, Java 21, Python 3.12).
- A Java 21 JDK (`java`, `javac`, `jar`).
- Docker, once, to build the MOMoT2 jars, and network access to `github.com` and Docker Hub for that
  build. Measured without a build cache: about 4 minutes and about 1.7 GB of Docker disk space (images
  and build cache, which `docker builder prune` and `docker image prune` free afterwards); the image is
  removed at the end, and 58 MB of jars stay in `momot/inputs/`.
- For the search: about 5 GB of memory. It evaluates candidates on 16 threads by default
  (`--threads N`; the result does not depend on it).

## Try it

From `momot/`:

```bash
scripts/fetch-momot2.sh     # builds the MOMoT2 jars from github.com/jku-win-se/MOMoT2 at a pinned commit
scripts/check.sh            # builds the search and runs its tests (about 7 minutes)
scripts/optimize.sh ../examples/what-if/ppu-high-demand.aml out/ppu-high-demand \
    --profile capacity-cost --seed 42
```

The input is the what-if example of release 1: the PPU at 2.3 times the planned demand, where the
Crane is busy 96.6% of the time. The search runs 1,000 evaluations; on the maintainer's machine
(32 cores, 16 evaluation threads) it took 10 min 44 s, with a peak of 4.9 GB of memory.

## Expected result

`out/ppu-high-demand/summary.md` lists the start, infeasible (max U 0.966 at the Crane, cost
170 kEUR), and the front:

| Model | Cost (kEUR) | Capacity | Sojourn (s) | Most loaded | U max |
|---|---:|---:|---:|---|---:|
| model-01 | 218.0 | 1.553 | 60.9 | Crane | 0.644 |
| model-02 | 274.0 | 1.630 | 54.4 | Conveyor | 0.613 |

Capacity is how many times the high demand a plant can take before its busiest station saturates.
Each `model-NN/` holds the rule sequence (`sequence.txt`), the scores (`scores.properties`) and the
optimized plant model (`ppu-high-demand-optimized.aml`), which the chain of release 1 runs as any
other model: `../scripts/run.sh out/ppu-high-demand/model-01/ppu-high-demand-optimized.aml out/m01`.
With the same seed the output is the same, apart from the times in `optimize.log`.

The front is the best of the plants the search evaluated, not a proof that no better plant exists;
the [use case](docs/ppu-use-case.md#9-differences-from-the-momot-papers-and-limitations) says why.

## Licences

The code of `momot/` is under the Apache License 2.0, as the rest of the repository. MOMoT2
([jku-win-se/MOMoT2](https://github.com/jku-win-se/MOMoT2)) is under EPL-2.0 and its dependencies
under their own licences; the jars are built locally and not distributed ([inputs](inputs/README.md)).
