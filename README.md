# Model Driven Digital Twin Engineering, assisted by GenAI

[![DOI 10.5281/zenodo.25284730](https://zenodo.org/badge/DOI/10.5281/zenodo.25284730.svg)](https://doi.org/10.5281/zenodo.25284730)

An incremental use case that combines model-driven engineering (MDE), digital twins (DT) and
generative AI (GenAI).

The first release is about early performance analysis: **which station limits a production plant,
before the plant is built?** One command answers from the plant's AutomationML model.

Two digital models describe the same plant. The **system design model** (AutomationML, AML) says how
the plant is designed; the **performance analysis model** (a queueing network, QN, in PMIF) predicts
how it will perform. **AML2PMIF**, a model-to-model transformation, derives the second from the
first and is the core of the chain. JMT then simulates it, and the report gives utilization,
throughput and response time per station.

![The use case in the framework of Eramo et al. 2022: the system design model in AutomationML is the descriptive model; the model-to-model transformation AML2PMIF derives from it the performance analysis model, a queueing network in PMIF, which is the predictive model; JMT simulates it; the results are feedback for the engineer, who can change the AutomationML model by hand. The actual system and its digital shadow are not covered.](docs/figs/conceptual-framework.svg)

The roles are those of Eramo et al., "Conceptualizing Digital Twins" (2022): the system design model
is *descriptive*, the performance analysis model *predictive*. The results are feedback for the
engineer, who can change the AutomationML model by hand and run the chain again: this closes the
loop, without a prescriptive model. The step is manual on purpose, as a starting point for extensions.
No plant is connected and no live data is used, so this is not yet a digital twin. Definitions and
sources: [conceptual framework](docs/conceptual-framework.md).

**[Change the plant yourself](https://lberardinelli.github.io/genai-model-driven-twin-engineering/)**:
double the crane speed and see which station limits the plant, in your browser.

![Recorded terminal session: one command runs the five steps on the example and prints the utilization of each station.](docs/media/demo.gif)

The whole use case in a [short video](docs/media/demo.mp4) (93 s, silent, with text in English).

## Releases

| Release | What it adds | Try it |
|---|---|---|
| [v1.1.0](https://github.com/lberardinelli/genai-model-driven-twin-engineering/releases/tag/v1.1.0) | **The feedback loop, automated.** MOMoT changes the plant model with four Henshin rules (faster machine models, a second machine, steps moved to it), the chain of v1.0.0 scores every candidate plant with JMT's analytic solver, and the search returns the plants with the best trade-off between capacity and cost. The engineer still chooses. | [`momot/`](momot/README.md), [use case](momot/docs/ppu-use-case.md) |
| [v1.0.0](https://github.com/lberardinelli/genai-model-driven-twin-engineering/releases/tag/v1.0.0), 16 December 2026 | **Early performance analysis.** AML2PMIF and JMT find the station that limits the plant; the engineer changes the model by hand. | [Quick start](#quick-start) |

v1.1.0 adds `momot/` and leaves the chain of v1.0.0 as it was: its commands, models and results do not
change. Both releases are cited with the same DOI.

## Where it comes from

The chain is a from-zero implementation of the one described in

> Berardinelli, L., Maetzler, E., Mayerhofer, T., & Wimmer, M. (2016). Integrating performance
> modeling in industrial automation through AutomationML and PMIF. In *2016 IEEE 14th International
> Conference on Industrial Informatics (INDIN)* (pp. 383–388). IEEE.
> <https://doi.org/10.1109/INDIN.2016.7819190>

The paper contributes the mapping between AutomationML and PMIF; the digital twin engineering
framework around it was added in 2026. This is a use case by one of the authors of the methodology
paper cited in the [conceptual framework](docs/conceptual-framework.md), not its official
implementation.

![The chain as metamodels, transformations and models: the plant model, the queueing network and AML2PMIF come from the 2016 method and are completed here; the JMT simulation, the results table and the report are new in this repository.](docs/figs/mde-view.svg)

**What this repository shows.** An Applied-AI engineering method: turning a research paper into
working, tested software with AI agents, under human direction and with every step on record.

- **Human (Luca Berardinelli):** the paper and its domain knowledge; the method (GitHub Spec Kit
  for the specification; the loop, a private script, for the implementation, one fresh
  sandboxed session per task); the decisions that bound the agents: stack, inputs, sandbox,
  acceptance oracle, constitution amendments; supervision between runs, recorded in the
  history.
- **AI (Claude Code sessions):** the specification, the plan, the tasks, the code, the tests, the
  documentation and the texts of the project page, written from the paper within those decisions;
  the review of each change.

The git history records every step (see
[How this repository was built](#how-this-repository-was-built)).

![Component view: the chain calls the ETL runner and JMT through their command lines; the runner uses the ETL API of Epsilon; Epsilon and JMT are external.](docs/figs/component-L0.svg)

## Result on the Pick and Place Unit

The example is the paper's Pick and Place Unit (PPU): seven stations and three products (metallic,
white plastic and black plastic tanks). Arrival rates and service times are not in the paper: the
specification chose indicative values (assumption A-9 in
[`spec.md`](specs/001-aml-pmif-jmt-chain/spec.md)).

The system design model, or plant model for short, gives the stations, the material flow between
them and, for each product, the ordered steps of its process with the station and the service time
of each step. Each icon names the CAEX concept of an element; AutomationML defines no graphical
notation, so the [icon set](docs/figs/caex-icons.svg) is this project's own. Highlighted are the
roles that make the mapping possible (§IV-A of the paper): `RR` is what the element is in the plant,
`SRC` the PMIF concept it is matched with.

![PPU plant model in CAEX icons: seven stations, the material flow, the steps of the three products, and the PPR and PMIF role of each element.](docs/figs/ppu-plant.svg)

Artefact: [`examples/ppu.aml`](examples/ppu.aml).

AML2PMIF maps each station to a queue, each product to an open class and each process to the
visits and service times of its class; the metallic tanks pass the Crane twice, so their requests
there merge into one with two visits and a 0.5 routing probability to the Stamp. The table at the
bottom counts the elements each rule maps:

![PPU queueing network: source, seven queues and sink, service times per class, and the mapping.](docs/figs/ppu-queueing-network.svg)

The chain turns this model into a JMT simulation model, `out/ppu/jmt-model.jsim`, which also opens in
JMT's graphical editor, JSIMgraph (if a link is missing on opening, resize the window to redraw it):

![The PPU queueing network open in JSIMgraph: source, seven stations, sink and the eleven links between them.](docs/media/jmt-ppu.png)

Artefacts: [`examples/ppu.pmif.xmi`](examples/ppu.pmif.xmi), the queueing network the chain
generates; [`transformations/aml2pmif.etl`](transformations/aml2pmif.etl), the rules; and
[`docs/mapping-aml2pmif.md`](docs/mapping-aml2pmif.md), the mapping table with a
[drawn example of each rule](docs/figs/aml2pmif-mapping.svg). The figures are drawn by
[`scripts/figures.py`](scripts/figures.py) from these files; a test fails when one is out of date.

Simulated with seed 42, next to the analytic solution of the same queueing network; response times
are in seconds and per visit:

| Station | Simulated utilization | Analytic utilization | Simulated response time | Analytic response time |
|---|---:|---:|---:|---:|
| Stack | 0.1982 | 0.200 | 4.99 | 5.00 |
| Crane | 0.4191 | 0.420 | 10.34 | 10.34 |
| Stamp | 0.1955 | 0.200 | 12.38 | 12.50 |
| Conveyor | 0.3971 | 0.400 | 13.33 | 13.33 |
| MT Ramp | 0.1989 | 0.200 | 12.39 | 12.50 |
| PWT Ramp | 0.1489 | 0.150 | 11.88 | 11.76 |
| PBT Ramp | 0.1486 | 0.150 | 11.78 | 11.76 |

Every station is within 5% of the analytic utilization (sum over products of arrival rate x visits x
service time), which is the acceptance test of the chain. The Crane, visited twice by metallic tanks,
is the busiest station.

**For performance analysts.** The model is an open network with three classes, Poisson arrivals,
exponential service times and one first-come-first-served server per station, without queue limit. All
classes have the same mean service time at a station, so the network is in product form (BCMP) and can
be solved both analytically, with exact mean values (response time = service time / (1 - utilization)),
and by simulation. The chain runs JMT headless, with 99% confidence intervals and a maximum relative
error of 3%. This shows that the analysis is feasible; it is not an exhaustive study, and it stays simple
on purpose, as a starting point for extensions.

**What if demand grows?** At 2.3 times the planned demand the Crane is busy 97% of the time; with a
Crane twice as fast, the Conveyor becomes the limit and the plant gains only 5%. The two cases, with the
analytic and the JMT results, are in [`examples/what-if/`](examples/what-if/README.md).

## Quick start

Requirements: Linux or WSL 2, Java 21 at `/usr/bin/java`, Python 3.12 at `/usr/bin/python3.12`,
`curl`. Everything else is fetched into `inputs/` and checked against its published checksum.

```bash
scripts/fetch_inputs.sh                      # JMT 1.5.0, CAEX30.ecore, Apache Maven 3.9.12
scripts/check.sh                             # builds the runner, runs all tests (about 3 minutes)
scripts/run.sh examples/ppu.aml out/ppu      # the chain on the PPU
```

`out/ppu/` then holds every intermediate model (`pmif.xmi`, `jmt-model.jsim`, the JMT results,
`table.xmi`), `run.log` and `report.md`. A failing step exits with status 1 and names the step;
`--seed N` changes the simulation seed.

## Documentation

- [Project page](https://lberardinelli.github.io/genai-model-driven-twin-engineering/), built
  from [`site/`](site/) by [`scripts/build_site.py`](scripts/build_site.py).
- [Conceptual framework](docs/conceptual-framework.md): the two digital models, AML2PMIF and digital
  twin engineering, with sources.
- [Architecture](docs/architecture.md): use cases, components, the sequence of the five steps.
- [Mapping](docs/mapping-aml2pmif.md): concept-level correspondences of the three transformations,
  each row with its rule and the section of the paper it implements.
- [Specification](specs/001-aml-pmif-jmt-chain/): spec, plan, research, data model, contracts and
  the 33 tasks.
- [Inputs](inputs/README.md): the third-party files, their sources and licences.
- [MOMoT plant search](momot/README.md) (v1.1.0): how to run it, and its
  [use case](momot/docs/ppu-use-case.md): problem, rules, objectives, search configuration and results.
- [Specification of the search](specs/002-momot-plant-search/): spec, plan, research, data model,
  contracts and tasks.

## How this repository was built

The same story in a [short video](docs/media/how-it-was-built.mp4) (52 s, silent, with text in English) and
on the [second view of the project page](https://lberardinelli.github.io/genai-model-driven-twin-engineering/how-it-was-built.html).

1. **Scaffold.** `specify init --integration claude` (GitHub Spec Kit v1.5.0), a Claude Code sandbox
   configuration ([`.claude/settings.json`](.claude/settings.json): no access to other folders,
   network only to Maven Central and PyPI), and the list of inputs.
2. **Specification.** Four headless Claude Code sessions, one per Spec Kit command: constitution,
   specify, plan, tasks. The exact prompt of each is in [`docs/prompts/`](docs/prompts/), committed
   with what the session wrote. The specify session took the domain rules from the paper; the
   prompts fix the stack, the inputs and the acceptance test.
3. **Implementation.** The loop, a private script (version in
   [`tools/speckit-loop.version`](tools/speckit-loop.version)), ran the 33 tasks of
   [`tasks.md`](specs/001-aml-pmif-jmt-chain/tasks.md) in order, each in a fresh sandboxed
   session: implement the task, run `scripts/check.sh`, review the change with `/code-review`, run
   the tests again, commit `T0xx: <task>`.

The supervising session intervened between runs, and the history shows each intervention:

| When | What |
|---|---|
| after T004 | The agent had committed T004 itself (the constitution asks for a commit per task) and the runner found nothing to commit. The runner was changed to accept such a commit and to ask the agent not to commit. |
| after T008 | T009 called Maven directly, which cannot reach Maven Central from the sandbox. Commit `88eda8e` adds [`CLAUDE.md`](CLAUDE.md): run Maven only through `scripts/check.sh`. T009 then ran again. |

The pinned runner version is the one after these changes; T001 to T004 ran with an earlier one.
Maintainers re-run the process with [`scripts/dev/rebuild.sh`](scripts/dev/rebuild.sh); it is not
needed to build, test or run the chain.

After the last task, the reviewer's own changes, made with Claude Code outside Spec Kit:

| Commit | What |
|---|---|
| `95ac841` | `scripts/fetch_inputs.sh` fetches and checks the inputs; `inputs/Table.ecore` committed so that a fresh clone builds. |
| `a7dbe40` | The version of the loop pinned in `tools/speckit-loop.version`; `scripts/dev/rebuild.sh`. |
| `c647e0f` | README and documentation, with draw.io figures generated from YAML models. |
| `65d9cf7` | PPU figures drawn from the models, the paper's DOI, `examples/ppu.pmif.xmi` committed. |
| `b12a508` | `NOTICE` and `CITATION.cff`. |
| `ca9078e` | Component view redrawn with ports and interfaces, and the code behind each interface. |
| `6d3dd4d` | Plant figure in CAEX icons with the PPR and PMIF roles highlighted; a figure of the mapping rules. |
| `4cf9306` | Digital twin engineering framework, terminology of the two digital models, recorded demo and JMT screenshot. |
| `a3895ac` | Project page built from the models, its workflow and its test. |
| `09d7dd0` | Page: AI-assisted model-driven engineering, wall of standards and technologies. |
| `e40a8ef` | The repository presented as an incremental use case of MDE, digital twins and GenAI. |
| `f2a9bbe` | Page: second view, "How AI agents built it", with a 52 s video. |
| `3cdddf6` | Zenodo DOI in the README, `CITATION.cff` and the project page. |

**What has been checked, and by whom.** Luca Berardinelli directs the work and decides what
changes, without a line-by-line review of the code and the documentation. The reviews of the
changes were made by Claude Code sessions, and every later correction is a commit of its own. The checks that passed so far are mechanical: every test of `scripts/check.sh` (the runner's JUnit tests and 251
Python tests, the acceptance test among them), run again outside the sandbox after the last task.

## Licences

The code of this repository is under the Apache License 2.0 ([`LICENSE`](LICENSE)).
Attribution notices: [`NOTICE`](NOTICE). To cite this repository:
[`CITATION.cff`](CITATION.cff), DOI [10.5281/zenodo.25284730](https://doi.org/10.5281/zenodo.25284730) (all versions, archived on Zenodo).

Third-party notices:

- `inputs/Table.ecore`: Table metamodel of the ATL Zoo (Eclipse ATL), EPL-2.0, committed unchanged.
- JMT 1.5.0 (Politecnico di Milano), GPL-2.0-or-later: fetched, not distributed; its XML schemas are
  extracted from the jar at build time.
- `CAEX30.ecore` (amlModeling/caex-workbench): fetched, not distributed.
- Epsilon (Eclipse), EPL-2.0, and Apache Maven, Apache-2.0: fetched by the build.
- MOMoT2 ([jku-win-se/MOMoT2](https://github.com/jku-win-se/MOMoT2)), EPL-2.0, with Henshin 1.8.1 and
  MOEA Framework 5.1: built locally by `momot/scripts/fetch-momot2.sh` from a pinned commit, not
  distributed.
- Logos on the project page, in [`site/logos/`](site/logos/): trademarks of their owners, unmodified
  copies from the official sites of AutomationML, Epsilon, JMT, Python, Apache Maven and GitHub Spec
  Kit. The licence of this repository does not cover them.
- Illustration of the plant on the project page: generated with Gemini.
- Fonts of the project page, Saira and B612: SIL Open Font License 1.1, committed as subsets with their
  licences in [`site/fonts/`](site/fonts/).
- The paper is not part of the repository.
