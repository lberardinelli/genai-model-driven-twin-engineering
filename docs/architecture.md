# Architecture

The model of every figure is [`diagrams/aml2pmif.model.yaml`](diagrams/aml2pmif.model.yaml); the
`.drawio` files next to it are generated from it, and the SVGs in [`figs/`](figs/) are exported
from them.

## Actors and use cases

One actor, the engineer, analyses a plant model (UC1) and checks the chain against its tests and the
analytic acceptance oracle (UC2).

![Use case view: the engineer analyses a plant model and checks the chain.](figs/usecase-L0.svg)

## Components

The repository owns three parts: the Python chain, which orders the steps and writes the report; the
Java ETL runner, which executes Epsilon transformations; and the three ETL transformations. The ETL
engine, the simulator and the CAEX 3.0 and Table metamodels are third-party inputs, fetched or
committed as listed in [`inputs/README.md`](../inputs/README.md). The PMIF metamodel
([`metamodels/pmif.ecore`](../metamodels/pmif.ecore)) is written in this repository after the paper.

![Component view: the chain drives the ETL runner and JMT; Epsilon, JMT and the metamodels are external.](figs/component-L0.svg)

| Part | Location | Role |
|---|---|---|
| Chain | [`src/aml2pmif/`](../src/aml2pmif/) | command line, step order, run log, analytic oracle, report |
| ETL runner | [`runner/`](../runner/) | `etl` and `validate` sub-commands over EMF models |
| Transformations | [`transformations/`](../transformations/) | aml2pmif, pmif2jsim, results2table |
| PMIF metamodel | [`metamodels/pmif.ecore`](../metamodels/pmif.ecore) | target of aml2pmif, source of pmif2jsim |

## Analysing a plant model (UC1)

The chain runs five steps in a fixed order and stops at the first failure, naming the step on
standard error and in `run.log`. Every intermediate model stays in the output folder, so a failure
can be inspected at the step where it happened.

![Sequence view of UC1: three ETL calls and one simulation; the alternative ends with exit 0 or with the failed step.](figs/sequence-analyse.svg)

| Step | Executed by | Input | Output |
|---|---|---|---|
| aml2pmif | ETL runner, [`aml2pmif.etl`](../transformations/aml2pmif.etl) | plant model (`.aml`) | `pmif.xmi` |
| pmif2jsim | ETL runner, [`pmif2jsim.etl`](../transformations/pmif2jsim.etl) | `pmif.xmi` | `jmt-model.jsim`, validated against JMT's XSD |
| simulate | JMT 1.5.0, seed 42 by default | `jmt-model.jsim` | `jmt-model.jsim-result.jsim` |
| results2table | ETL runner, [`results2table.etl`](../transformations/results2table.etl) | results, `pmif.xmi` | `table.xmi` |
| table2report | [`report.py`](../src/aml2pmif/report.py) | `table.xmi` | `report.md` |

The concept-level correspondences of the three transformations are in
[`mapping-aml2pmif.md`](mapping-aml2pmif.md).

## Checking the chain (UC2)

[`scripts/check.sh`](../scripts/check.sh) builds the runner with Maven, extracts JMT's schemas and
runs every test. The acceptance test runs the chain on the Pick and Place Unit and compares every
station's simulated utilization with its analytic value, the sum over workloads of arrival rate x
visits x service time ([`oracle.py`](../src/aml2pmif/oracle.py)); the tolerance is 5%.
