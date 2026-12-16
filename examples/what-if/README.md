# What-if: more demand, then a faster crane

Two variants of [`examples/ppu.aml`](../ppu.aml) that ask what happens when demand grows. They differ
from it only in the numbers listed here:

| Case | Arrival rates | Service time of the Crane |
|---|---|---|
| 1. [`ppu-high-demand.aml`](ppu-high-demand.aml) | 2.3 times the plan | 6 s, as in the plan |
| 2. [`ppu-high-demand-fast-crane.aml`](ppu-high-demand-fast-crane.aml) | 2.3 times the plan | 3 s, twice as fast |

Run them from the root of the repository:

```bash
scripts/run.sh examples/what-if/ppu-high-demand.aml out/high-demand
scripts/run.sh examples/what-if/ppu-high-demand-fast-crane.aml out/high-demand-fast-crane
```

## Result

Utilization of each station, analytic and simulated with JMT (seed 42):

| Station | Case 1, analytic | Case 1, JMT | Case 2, analytic | Case 2, JMT |
|---|---:|---:|---:|---:|
| Stack | 0.460 | 0.458 | 0.460 | 0.464 |
| Crane | 0.966 | 0.971 | 0.483 | 0.485 |
| Stamp | 0.460 | 0.461 | 0.460 | 0.459 |
| Conveyor | 0.920 | 0.925 | 0.920 | 0.936 |
| MT Ramp | 0.460 | 0.461 | 0.460 | 0.456 |
| PWT Ramp | 0.345 | 0.344 | 0.345 | 0.344 |
| PBT Ramp | 0.345 | 0.344 | 0.345 | 0.346 |

The Crane limits the plant in case 1. With a Crane twice as fast, the Conveyor limits it: the demand
the plant can handle grows only from 2.38 to 2.50 times the plan, 5% more.

At this demand the response times of the Crane and the Conveyor vary so much that JMT stops at its
limit of one million samples before reaching the requested precision: read them as orders of
magnitude. The utilizations do reach it.

The interactive example of the [project page](https://lberardinelli.github.io/genai-model-driven-twin-engineering/) shows the
same two cases, with the analytic utilization computed in the browser.
`tests/python/test_what_if.py` checks the two files and this table.
