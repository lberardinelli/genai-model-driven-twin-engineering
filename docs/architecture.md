# Architecture

The model of every figure is [`diagrams/genai-model-driven-twin-engineering.model.yaml`](diagrams/genai-model-driven-twin-engineering.model.yaml); the
`.drawio` files next to it are generated from it, and the SVGs in [`figs/`](figs/) are exported
from them.

## Actors and use cases

One actor, the engineer, analyses a plant model, the system design model of the
[conceptual framework](conceptual-framework.md) (UC1), and checks the chain against its tests and the
analytic acceptance oracle (UC2).

![Use case view: the engineer analyses a plant model and checks the chain.](figs/usecase-L0.svg)

## Components

The repository owns two components: the Python chain, which orders the steps and writes the report,
and the Java ETL runner, which executes Epsilon transformations and validates models. The chain calls
the runner and the simulator through their command lines. The three ETL transformations and the
metamodels are files that the runner reads, so they are in the table below and not in the figure. The
ETL engine, the simulator and the CAEX 3.0 and Table metamodels are third-party inputs, fetched or
committed as listed in [`inputs/README.md`](../inputs/README.md). The PMIF metamodel
([`metamodels/pmif.ecore`](../metamodels/pmif.ecore)) is written in this repository after the paper.

![Component view: the chain calls the ETL runner and JMT through their command lines; the runner uses the ETL API of Epsilon; Epsilon and JMT are external.](figs/component-L0.svg)

| Part | Location | Role |
|---|---|---|
| Chain | [`src/aml2pmif/`](../src/aml2pmif/) | command line, step order, run log, analytic oracle, report |
| ETL runner | [`runner/`](../runner/) | `etl` and `validate` sub-commands over EMF models |
| Transformations | [`transformations/`](../transformations/) | aml2pmif, pmif2jsim, results2table |
| PMIF metamodel | [`metamodels/pmif.ecore`](../metamodels/pmif.ecore) | target of aml2pmif, source of pmif2jsim |

Each interface of the figure is a command line or a library API, with this counterpart in the code:

| Interface | Provided by | Required by |
|---|---|---|
| Runner CLI | [`Main.java`](../runner/src/main/java/org/aml2pmif/runner/Main.java), commands `etl` and `validate` ([contract](../specs/001-aml-pmif-jmt-chain/contracts/runner-cli.md)) | [`runner.py`](../src/aml2pmif/runner.py), `run_etl()` and `validate()` |
| ETL API | Epsilon, class `EtlModule` | [`EtlCommand.java`](../runner/src/main/java/org/aml2pmif/runner/EtlCommand.java) |
| JMT CLI | JMT, `jmt.commandline.Jmt sim` ([research R-4](../specs/001-aml-pmif-jmt-chain/research.md)) | [`simulate.py`](../src/aml2pmif/simulate.py), `jmt_command()` |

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
