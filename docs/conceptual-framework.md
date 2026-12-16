# Conceptual framework

This repository is a use case of **model-driven digital twin engineering** [1], in the design phase
of the plant. Its models are classified with the conceptual framework for digital twins of Eramo et
al. [2]. The paper it implements (INDIN 2016) contributes the mapping between AutomationML and PMIF
and does not mention digital twins; this framework was added in 2026.

![The use case in the framework of Eramo et al. 2022: the system design model in AutomationML is the descriptive model; the model-to-model transformation AML2PMIF derives from it the performance analysis model, a queueing network in PMIF, which is the predictive model; JMT simulates it; the results are feedback for the engineer, who can change the AutomationML model by hand. The actual system and its digital shadow are not covered.](figs/conceptual-framework.svg)

## The models and their roles

In [2], a digital twin comprises a set of models and data of an actual system and provides services
that use them. A model plays one of three roles. For the design of a new system (§III-A of [2]),
descriptive models, design models among them, are used to produce predictive models for analysis and
simulation, for example of performance; the decisions to improve the design are encoded in
prescriptive models and applied to it. This example has the first two roles:

| Role [2] | In this repository | Made by |
|---|---|---|
| Descriptive model | **system design model**: the plant as designed so far, in AutomationML (AML, CAEX 3.0): [`examples/ppu.aml`](../examples/ppu.aml) | the engineer |
| Predictive model | **performance analysis model**: how the plant will perform, as a queueing network (QN) in PMIF: [`examples/ppu.pmif.xmi`](../examples/ppu.pmif.xmi) | AML2PMIF, from the system design model |
| Prescriptive model | none | |

The feedback loop is closed by a person: the results are feedback for the engineer, who can change
the AutomationML model by hand and run the chain again. The step is manual on purpose, as a starting
point for extensions.

"System design model" and "performance analysis model" are the names this repository uses for its two
digital models.

**AML2PMIF** is the model-to-model transformation that derives the predictive model from the
descriptive one; its rules are in [`mapping-aml2pmif.md`](mapping-aml2pmif.md). **aml2pmif**, in
lower case, is the command of this repository that runs the whole chain, from the system design model
to the report.

## Why it is digital twin engineering

- A system has several engineering phases, and each may need its own digital twins; one for the
  design phase "may focus on simulation" [1]. This chain answers a question of that phase: which
  station limits the plant, before it is built.
- The models are the engineering artefacts, and transformations connect them. AML4DT [3] derives
  digital twin models from AutomationML models; this chain derives a performance analysis model
  from the same kind of source.
- After a design change the performance analysis model is generated again, not edited by hand, so
  it stays consistent with the design.

## What it is not

It is a use case by one of the authors of [1], not the official implementation of that methodology.

It is not a digital twin. A digital twin is "continuously updated with real-time data" of its actual
system and can influence it, and it holds that data in digital shadows [2]. Here there is no actual
system and no digital shadow: no plant is connected, and the arrival rates and service times are
indicative values.

## References

1. H. S. Fadhlillah, D. E. Khelladi, B. Combemale, V. Muttillo, H. Bruneliere, L. Berardinelli,
   "Towards a Methodology for Continuous Model-Driven Digital Twin Engineering", MODELS 2026,
   pp. 372-378. [doi:10.1145/3822455.3838764](https://doi.org/10.1145/3822455.3838764)
2. R. Eramo, F. Bordeleau, B. Combemale, M. van den Brand, M. Wimmer, A. Wortmann,
   "Conceptualizing Digital Twins", IEEE Software 39(2), 2022, pp. 39-46.
   [doi:10.1109/MS.2021.3130755](https://doi.org/10.1109/MS.2021.3130755)
3. D. Lehner, S. Sint, M. Vierhauser, W. Narzt, M. Wimmer, "AML4DT: A Model-Driven Framework for
   Developing and Maintaining Digital Twins with AutomationML", ETFA 2021.
   [doi:10.1109/ETFA45728.2021.9613376](https://doi.org/10.1109/ETFA45728.2021.9613376)

Further reading, on the state of the art: L. Berardinelli et al., "Barriers and enablers for
traceability and federation in model-based digital twin engineering", Information and Software
Technology 199, 2026, 108230.
[doi:10.1016/j.infsof.2026.108230](https://doi.org/10.1016/j.infsof.2026.108230)
