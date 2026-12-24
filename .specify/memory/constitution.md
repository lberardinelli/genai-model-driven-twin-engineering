<!--
Sync Impact Report (1.1.0)
- Version change: 1.0.0 → 1.1.0 (MINOR: one section added)
- Modified principles: none; Principles I-VII keep governing the chain
- Added sections: "Extension: momot/, the MOMoT plant search", principles M1-M9 and its
  acceptance criterion, for feature specs/002-momot-plant-search
- Removed sections: none
- Templates: not modified (they read the constitution at runtime)
- Follow-up TODOs: none

Sync Impact Report (1.0.0)
- Version change: (unratified template) → 1.0.0
- Modified principles: none (initial adoption); template placeholders replaced by:
  I. Faithful to the Paper
  II. Fixed, Pinned Stack
  III. Controlled Third-Party Inputs
  IV. Test-First and Verifiable (NON-NEGOTIABLE)
  V. Simplicity
  VI. Reproducible in a Sandbox
  VII. English and Apache-2.0
- Added sections: Core Principles (7), Technology and Repository Constraints,
  Development Workflow and Quality Gates, Governance
- Removed sections: none
- Templates: not modified by this command (they read the constitution at runtime)
- Follow-up TODOs: add the Apache-2.0 `LICENSE` file required by Principle VII (absent today)
-->

# aml2pmif Constitution

aml2pmif is a from-zero implementation of the model-transformation chain described in the
paper `inputs/paper.pdf` (AutomationML → PMIF → JMT simulation).

## Core Principles

### I. Faithful to the Paper

- Every mapping rule MUST name, in a comment next to the rule, the section of the paper it
  implements.
- Where the paper is silent or ambiguous, the choice made MUST be recorded as an explicit,
  numbered assumption in the feature spec, and the rule MUST reference that assumption.
- No rule may contradict the paper without a recorded assumption explaining why.

Rationale: the project's value is a traceable reproduction of the paper's chain.

### II. Fixed, Pinned Stack

- Model transformations MUST be written in Epsilon ETL, using `org.eclipse.epsilon` artifacts
  from Maven Central at one single pinned version.
- ETL MUST be run by a small Java 21 command-line runner built with Maven.
- Orchestration, JMT input/output and reports MUST be written in Python 3.12, using the
  standard library plus packages pinned to exact versions in `requirements.txt`.
- Simulation MUST use JMT 1.5.0 (`inputs/JMT-singlejar-1.5.0.jar`) with a fixed seed.
- No other language, tool or dependency may be introduced without a constitution amendment.

Rationale: a fixed stack keeps results reproducible and reviews simple.

### III. Controlled Third-Party Inputs

- Third-party inputs (paper, metamodels, JMT, Maven) MUST come only from `inputs/` and MUST be
  listed in `inputs/README.md` with source, checksum where available, and licence.
- Third-party inputs MUST NOT be committed; `inputs/` content other than `README.md` is ignored
  by git.
- No other existing implementation of this chain may be used, copied, or looked up.

Rationale: provenance and licences stay clear, and the implementation stays independent.

### IV. Test-First and Verifiable (NON-NEGOTIABLE)

- Every user story MUST have at least one automated test, written before its implementation
  and seen to fail first.
- `scripts/check.sh` MUST run every test of the project (Java and Python) and MUST pass after
  every task; a task is not done while it fails.
- Acceptance oracle (analytic): for every station, the simulated utilization MUST be within 5%
  of the expected utilization `U = Σ_w λ_w · V_w · S_w` (sum over workloads `w` of arrival
  rate × visits × service time).

Rationale: an analytic oracle checks the whole chain end to end without trusting any stage.

### V. Simplicity

- One command MUST run the whole chain, from AutomationML input to simulation results and
  report.
- Files MUST stay small and single-purpose.
- No speculative features: only what a user story in the current spec requires is built.

Rationale: a small codebase is easier to check against the paper.

### VI. Reproducible in a Sandbox

- Commands MUST write only inside the repository.
- Maven MUST be invoked as `inputs/apache-maven-3.9.12/bin/mvn` with
  `-Dmaven.repo.local=.m2/repository`.
- Python packages MUST be installed in `.venv` inside the repository.
- Network access MUST be limited to Maven Central and PyPI.
- `.m2/`, `.venv/` and build outputs MUST NOT be committed.

Rationale: anyone can rebuild and rerun the chain in the same restricted environment.

### VII. English and Apache-2.0

- Code, comments, documentation and commit messages MUST be in English.
- Project code MUST be licensed under Apache-2.0; a `LICENSE` file holds the licence text.

Rationale: a common language and a permissive licence ease review and reuse.

## Technology and Repository Constraints

- Java: 21, Maven build, Epsilon ETL at one pinned version from Maven Central.
- Python: 3.12, standard library plus exact pins in `requirements.txt`, installed in `.venv`.
- Simulator: JMT 1.5.0 from `inputs/`, fixed seed recorded in the generated JMT model.
- Metamodels: taken from `inputs/` (e.g. `CAEX30.ecore`, `Table.ecore`); project-defined
  metamodels live in the repository.
- Generated artifacts (intermediate models, JMT files, reports) go to an ignored output folder.

## Development Workflow and Quality Gates

- Work follows Spec Kit: specify → plan → tasks → implement; each plan includes a
  Constitution Check against every principle above.
- Per task: write the failing test, implement, run `scripts/check.sh`, and commit only when it
  passes.
- Every mapping rule added or changed is reviewed for its paper-section reference or
  recorded assumption (Principle I).
- Any deviation from a principle MUST be justified in the plan's Complexity Tracking table, or
  the work is rejected.

## Extension: momot/, the MOMoT plant search

`momot/` is a Spec Kit project of its own, feature `specs/002-momot-plant-search`. In it the
search-based model transformation framework MOMoT changes the plant model in place of the engineer
who changes it by hand after reading the performance report, and the chain scores every candidate.
Principles I-VII govern the chain; for `momot/` the principles M1-M9 below apply instead.

### M1. Faithful to the Spec

- Every transformation rule, constraint and objective MUST name the requirement of
  `specs/002-momot-plant-search/spec.md` it implements.
- Where the spec is silent, the choice MUST be recorded as an assumption in the spec, with its
  reason; it MUST NOT be left implicit in the code.

### M2. Fixed, Pinned Stack

- Java 21, built with Maven.
- MOMoT2 (`github.com/jku-win-se/MOMoT2`), branch `standalone`, commit
  `a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a`, used only through its jars in
  `momot/inputs/momot-a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a/plugins/`, which include Henshin
  1.8.1, MOEA Framework 5.1 and EMF. `momot/scripts/fetch-momot2.sh` builds them from that commit;
  the MOMoT2 repository is never modified.
- Epsilon (EOL/ETL) 2.9.0 from Maven Central, the version of the chain's runner.
- From Maven Central, at the versions of MOEA Framework 5.1's pom, the two runtime libraries the
  MOMoT2 jars lack or hold too old: `org.apache.commons:commons-text` 1.13.0 and
  `commons-io:commons-io` 2.18.0, placed on the classpath before the MOMoT2 jars.
- JUnit 5 for tests.
- No other language, tool or dependency MAY be added without an amendment of this constitution.

### M3. The Chain Reused, Never Changed or Copied

- `transformations/aml2pmif.etl`, `inputs/CAEX30.ecore`, the PMIF metamodel in `metamodels/` and
  `scripts/run.sh` MUST be read in place from the repository root.
- They MUST NOT be copied into `momot/` nor modified, and the chain never depends on `momot/`.

### M4. Controlled Third-Party Inputs

- Third-party inputs come only from `momot/inputs/`, each listed in `momot/inputs/README.md`, or
  from `inputs/`; they are never committed.

### M5. Test-First and Verifiable (NON-NEGOTIABLE)

- Every user story MUST have an automated test written, and seen to fail, before its
  implementation.
- `momot/scripts/check.sh` MUST pass after every task. It runs every test except the full searches
  listed in `momot/scripts/long-tests.txt`; `FULL=1 momot/scripts/check.sh` runs them too and MUST
  pass before the feature is accepted.

### M6. Simple

- One command runs the search on a plant model:
  `momot/scripts/optimize.sh <plant.aml> <out> --profile <name> [--seed N]`.
- Small, single-purpose files; only the profile capacity vs cost is implemented.

### M7. Reproducible in a Sandbox

- Commands write only inside `momot/`.
- Maven runs as `inputs/apache-maven-3.9.12/bin/mvn` with `-Dmaven.repo.local=.m2/repository`,
  through `momot/scripts/check.sh` or with the arguments it builds.
- Network access is limited to Maven Central; building the MOMoT2 jars needs `github.com` and
  Docker Hub, and is done once, outside the sandbox.

### M8. English and Apache-2.0

- Code, comments and documentation are in English; code is licensed under Apache-2.0.

### M9. Performance Analysis Only with JMT

- Utilizations, throughputs, response and sojourn times MUST be computed by JMT 1.5.0
  (`inputs/JMT-singlejar-1.5.0.jar`): analytic solution (`jmt.commandline.Jmt mva`), or simulation
  (`jmt.commandline.Jmt sim`) only for models `mva` cannot solve.
- Project code MAY only transform models into JMT inputs, read JMT results, and do arithmetic on
  them (e.g. capacity = 1 / max U, the utilization threshold) or on non-performance data (cost).
- Any other analysis code requires an amendment of this constitution stating what JMT lacks.

### Acceptance Criterion of momot/

On `examples/what-if/ppu-high-demand.aml` with the profile capacity vs cost, every plant of the
Pareto front respects the constraints of the spec, with the utilizations computed by JMT's analytic
solver (M9), and `FULL=1 momot/scripts/check.sh` passes.

## Governance

- This constitution supersedes all other practices in the project.
- Amendments are made through `/speckit-constitution`, with a Sync Impact Report, and are
  committed with a message stating the new version.
- Versioning is semantic: MAJOR for removing or redefining a principle; MINOR for adding a
  principle or section or materially expanding guidance; PATCH for clarifications and wording.
- Compliance is reviewed at every plan (Constitution Check) and at every task completion
  (`scripts/check.sh` green).

**Version**: 1.1.0 | **Ratified**: 2026-12-14 | **Last Amended**: 2026-12-24
