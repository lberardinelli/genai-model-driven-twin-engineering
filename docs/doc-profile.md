# Documentation profile — aml2pmif

Base profile: research-prototype
Target: repo
Figures: drawio, svg

## Additions
- `docs/mapping-aml2pmif.md` relates the concepts of each transformation step and names the rule
  that implements each row.
- `tools/speckit-loop/` is documented with the `tool-or-library` profile: one component view and
  one activity view, in `tools/speckit-loop/docs/architecture.md`.

## Adjustments
- The paper is published; the mapping rules cite its sections instead of deferring to it.

## Vocabulary
- "plant model" = a CAEX 3.0 file (`.aml`) describing resources, products and processes.
- "step" = one of the five stages of the chain: aml2pmif, pmif2jsim, simulate, results2table,
  table2report.
- "supervisor" = the Claude Code session that started the spec sessions and the loop, and made the
  commits listed as supervisor commits in the README.
