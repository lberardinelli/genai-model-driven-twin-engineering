# Documentation profile — genai-model-driven-twin-engineering

Base profile: research-prototype
Target: repo
Figures: drawio, svg

## Additions
- `docs/mapping-aml2pmif.md` relates the concepts of each transformation step and names the rule
  that implements each row.
- `docs/conceptual-framework.md` places the use case in Model Driven Digital Twin Engineering.

## Adjustments
- The paper is published; the mapping rules cite its sections instead of deferring to it.

## Vocabulary
- "descriptive", "predictive" = roles of a model in a digital twin, after Eramo et al. 2022
  ([`conceptual-framework.md`](conceptual-framework.md)). There is no prescriptive model here.
- "system design model" = the descriptive digital model, how the plant is designed: a CAEX 3.0 file (`.aml`)
  describing resources, products and processes. "plant model" is its short name.
- "performance analysis model" = the predictive digital model, how the plant will perform: the queueing network in
  PMIF.
- "AML2PMIF" = the model-to-model transformation between them, and only that: "aml2pmif" in lower
  case names the same step. The whole is "the chain" or this repository,
  genai-model-driven-twin-engineering; the Python package `src/aml2pmif` keeps its first name.
- "step" = one of the five stages of the chain: aml2pmif, pmif2jsim, simulate, results2table,
  table2report.
- "supervisor" = the Claude Code session that started the spec sessions and the loop, and made the
  commits listed as supervisor commits in the README.
