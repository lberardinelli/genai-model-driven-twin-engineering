# Contract: the output folder of `optimize`

Fixes A-14 and FR-009, FR-026…FR-028, FR-033, FR-034. Formats: research R-15. The front is not simulated
(constitution, M9: JMT's analytic solution is final), so the folder holds no
confirmation file and no output of the public chain (FR-029, FR-030 and User Story 2 removed).
Numbers in the examples below are illustrative (the start values are those of the lifted acceptance
input with the default catalogue).

```text
<out>/
├── optimize.log                 # the phase and error lines of contracts/optimize-cli.md
├── summary.md                   # FR-027
├── candidates.csv               # FR-033: every plant evaluated, one row each
├── start/                       # FR-009: lifted or given model with catalogue, empty sequence
│   ├── <stem>-with-catalogue.aml
│   ├── <stem>-optimized.aml
│   ├── scores.properties
│   └── sequence.txt             # empty
├── model-01/                    # front (FR-034), numbered in order of cost (then max U), from 01
│   ├── <stem>-with-catalogue.aml  # canonical model with catalogue (twins with canonical names, no baseSystemUnit)
│   ├── <stem>-optimized.aml     # the plant found, translated: input of the public chain
│   ├── scores.properties
│   └── sequence.txt
├── model-02/
└── ...
```

During the search, JMT's runs go under `<out>/work/jmt-mva/` (T036): `work/` is deleted once the
search has run to its end, and kept only after a failure, with the folders of the failed JMT runs
that the error names. Nothing is written outside `<out>`, whatever the directory the command starts
in (`scripts/optimize.sh` also removes the JVM's temporary folder on exit).

`<stem>` is the input file name without `.aml`: for
`ppu-high-demand.aml` the files are `ppu-high-demand-with-catalogue.aml` and
`ppu-high-demand-optimized.aml`.

## `scores.properties`

Keys sorted; numbers with `Double.toString`; stations in PMIF server order, products in document
order.

```properties
profile=capacity-cost
seed=42
cost=218.0
capacity=1.5527950310559004
maxUtilization=0.644
mostLoaded=Crane
sojourn=37.21...
sojourn.MT=...
sojourn.PWT=...
sojourn.PBT=...
utilization.Stack=0.46
utilization.Crane=0.644
...
layoutViolations=0
utilizationViolation=0.0
feasible=true
stations=Stack,Crane,Stamp,Conveyor,MT Ramp,PWT Ramp,PBT Ramp
products=MT,PWT,PBT
```

Station and product names with spaces are written as they are (escaped by `Properties`).
`sojourn` is `inf` when a station has `U ≥ 1` (start model only; front models are feasible).

## `sequence.txt`

One rule application per line, in order (FR-026, FR-028); only applications that changed the model.

```text
addTwin(resource=Crane, twin=Crane 2)
reassignStep(step=MT_S4, from=Crane, to=Crane 2)
swapModel(resource=Conveyor, from=Conveyor_Standard, to=Conveyor_Fast)
removeTwin(twin=Crane 3, stepsTo=Crane)
```

## `candidates.csv`

FR-033: one row per distinct plant evaluated by the run: the start, every plant the search
evaluated, and a front model whose idle twins were removed after the search. UTF-8, `\n` line ends,
a header line, RFC 4180 quoting (a cell with a comma, a quote or a line break is in double quotes,
inner quotes doubled; `sequence` is always quoted). The rows come from the scores of the search's
cache and what was recorded when each plant was first met: no plant is evaluated again for it.

| Column | Value |
|---|---|
| `signature` | the first 12 hexadecimal digits of the SHA-256 of the plant's canonical signature (research.md R-6) |
| `cost`, `capacity`, `maxUtilization`, `mostLoaded`, `sojourn`, `feasible` | as in `scores.properties` |
| `front` | the folder of the plant on the front (`model-NN`), else empty |
| `firstEvaluation` | the number, from 1, of the search's evaluation that first produced the plant (with the population size it gives the generation); empty for the start and for a plant evaluated only after the search |
| `sequence` | the rule applications of the solution that first produced the plant, only those that changed the model, with the plant's canonical names, as lines of `sequence.txt` joined by ` ; `; empty for the start |

Rows sorted by cost, then capacity descending, then `signature`. A front model's `sequence.txt` is
its `sequence` here, shortened (FR-028).

FR-034: the rows with a `front` value are exactly the `feasible` rows that no other `feasible` row
dominates on (`capacity`, `cost`), rows with the same cost and capacity once (the plant first met).
A searched plant with idle twins is not on the front itself: the row of the same plant without
them (a plant evaluated after the search, or met by it) is, when not dominated.

```text
signature,cost,capacity,maxUtilization,mostLoaded,sojourn,feasible,front,firstEvaluation,sequence
3f9a1c0b7e22,170.0,1.0351966873706004,0.966,Crane,inf,false,,,""
a41d5e9c03b8,218.0,1.5527950310559004,0.644,Crane,37.21...,true,model-01,57,"addTwin(resource=Crane, twin=Crane 2) ; reassignStep(step=MT_S4, from=Crane, to=Crane 2)"
```

## `summary.md`

```markdown
# Pareto front — profile capacity-cost, seed 42

Input: `<plant.aml>` (lifted | model with catalogue). Start: cost 170.0, capacity 1.035, max U 0.966 (Crane), infeasible.

| Model | Cost | Capacity | Sojourn (s) | Most loaded | U max |
|---|---:|---:|---:|---|---:|
| model-01 | 218.0 | 1.553 | 37.2 | Crane | 0.644 |
| ...
```

Rows sorted by cost (FR-027). When no feasible plant is found, the table is empty and a line names the most loaded station of
the best candidate (edge case "No feasible plant found").
