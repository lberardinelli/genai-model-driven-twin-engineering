# Feature Specification: MOMoT search of plant models, capacity vs cost

**Feature Branch**: `002-momot-plant-search`

**Created**: 2026-12-18

**Status**: Draft

**Input**: User description: "Implement a search that replaces the
engineer in the feedback loop of the public chain. Given an AutomationML (CAEX 3.0) plant model and
its demand, MOMoT searches for changed plant models with Henshin rules on the CAEX model: add a twin
of a resource, remove a twin added by the search, move a step to a twin, change the machine model of
a resource from a catalogue. The plant model gains a machine
catalogue (a SystemUnitClassLib with Speed and Cost per machine model) and steps carry Work instead
of ServiceTime; a translator writes ServiceTime = Work / Speed on every step, so that the unchanged
public chain can analyse each model. Constraints: layout coherence and a utilization
threshold of 0.85. Only profile: capacity vs cost, with the sojourn time
reported but not optimized. Candidates are scored analytically in the JVM, through the
translator, the public transformations/aml2pmif.etl and the analytic formulas; the
models of the Pareto front are then confirmed with the public chain and JMT. One command runs the
search and writes the front (D models, translated models, scores, rule sequences) to an output
folder. An input model written for the public chain is read as a D model: its
ServiceTime values are the Work, every resource starts as the standard machine model of a small
catalogue with plausible invented values, a standard and a fast model for each kind.
Acceptance: on ../examples/what-if/ppu-high-demand.aml the search, without an
engineer, returns a front whose every model respects the constraints, relieves both the Crane and
the Conveyor, and has its cost, capacity and sojourn time; for every model of the front the
utilizations simulated by the public chain with JMT are within 5% of the analytic ones."

Paths are relative to `momot/`, the folder of this project. Where the input above is silent, the
choice is recorded as an assumption numbered `A-n` in [Assumptions](#assumptions) (constitution,
M1).

## Terms

- **Public chain**: the unchanged chain of the repository root, `plant .aml -> aml2pmif ->
  pmif2jsim -> JMT -> results2table -> report.md`, run by `../scripts/run.sh`.
- **Resource / station**: an InternalElement with RoleRequirements `PPRRoleClassLib/Resource` and
  SupportedRoleClass `PMIFRoleClassLib/Node/Server`, with interfaces `FlowIn`, `FlowOut`, `Exec`.
  Each resource is one machine with its own queue.
- **Layout**: the InternalLinks `FlowOut -> FlowIn` between resources.
- **Step**: a process step (SupportedRoleClass `PMIFRoleClassLib/ServiceRequest`), linked to exactly
  one resource through `Resource -> Exec`.
- **Machine catalogue**: a SystemUnitClassLib with one SystemUnitClass per machine model; each class
  has a kind, a `Speed` (factor, 1 = reference machine) and a `Cost`.
- **Kind**: the kind of machine a catalogue class belongs to (Crane, Conveyor, ...); the kind of a
  resource is the kind of its catalogue class.
- **D model**: a plant model with a machine catalogue, every resource referring to a class of it
  (`RefBaseSystemUnitPath`), every step carrying `Work` (seconds on a reference machine) instead of
  `ServiceTime`.
- **Translated model**: the D model with `ServiceTime = Work / Speed` written on every step, which
  the public chain reads unchanged.
- **Twin**: a resource added by the search, of the same catalogue class as the resource it was
  made from, with its own interfaces and a copy of every layout link of that resource.
- **Capacity**: `1 / max_k U_k`, the factor by which the whole demand of the model can grow before
  the first station saturates.
- **Sojourn time**: mean time of a product in the plant, from the analytic M/M/1 approximation per
  station `R_k = S_k / (1 - U_k)`.

## User Scenarios & Testing *(mandatory)*

### User Story 1 - Search a better plant without an engineer (Priority: P1)

An engineer has a plant model that no longer copes with its demand (for example the PPU at 2.3
times the planned demand, where the Crane is at 0.966 and the Conveyor at 0.920). Instead of
changing the model by hand and re-running the chain, they run one command on it with the profile
capacity vs cost. The command searches changed plant models (twins of machines, steps moved to
twins, faster machine models) and writes to an output folder the Pareto front of the acceptable
plants: for each one, the D model, the translated model, its cost, capacity and sojourn time, the
utilization of every station, and the sequence of rule applications that produced it.

**Why this priority**: it is the goal of this feature: MOMoT replaces the engineer in the loop.
Without it nothing else has a purpose.

**Independent Test**: run the command on `../examples/what-if/ppu-high-demand.aml` with profile
capacity vs cost and a fixed seed; read the output folder; check every model of the front against
the constraints and the scores against an independent analytic computation.

**Acceptance Scenarios**:

1. **Given** `../examples/what-if/ppu-high-demand.aml` and an empty output folder, **When** the
   command runs with profile capacity vs cost, **Then** it exits 0 and the folder holds a front of
   at least one model, each with its D model, translated model, scores and rule sequence.
2. **Given** that front, **When** each model is checked, **Then** every station of every model has
   analytic utilization at most 0.85 and, for every product, two consecutive steps run on resources
   joined by a `FlowOut -> FlowIn` link.
3. **Given** that front, **When** the stations of kind Crane and of kind Conveyor (original and
   twins) are read, **Then** each has analytic utilization at most 0.85, against 0.966 and 0.920 in
   the input model.
4. **Given** that front, **When** the scores of each model are read, **Then** each has its total
   cost, its capacity and its sojourn time (weighted mean and per product), and no model of the
   front is dominated by another on (capacity, cost).
5. **Given** that front, **When** the scores are recomputed independently from the translated model
   (the public `aml2pmif` and `U_k = Σ_w λ_w · V_w,k · S_w,k`), **Then** they match the reported
   ones.
6. **Given** the same input model and the same seed, **When** the command is run twice, **Then** the
   two fronts are identical (same models, same scores, same rule sequences).
7. **Given** that front, **When** the models are compared with the two cases of the what-if
   (fast Crane only), **Then** the front contains at least one plant that the what-if did not try,
   for example one with a second Crane instead of a faster one.

---

### User Story 2 - Confirm the front with the public chain and JMT (REMOVED 2026-12-19)

> Removed by the maintainer: every performance measure comes from JMT's analytic solver (`mva`),
> which solves every model of the search (constitution, M9), so simulating the front adds nothing.
> The text below is kept for the record and is not a requirement.

After the search, the same command runs every translated model of the front through the unchanged
public chain with JMT, and records next to the analytic utilizations the simulated ones and their
relative deviation, so that the engineer can trust the analytic scores the search used.

**Why this priority**: it was half of the acceptance criterion of the feature: an analytic
front that the simulator does not confirm has no value.

**Independent Test**: on the front written by User Story 1, compare for every model and every
station the utilization in the public chain's report with the analytic one.

**Acceptance Scenarios**:

1. **Given** the front of the acceptance case, **When** the command confirms it, **Then** every
   translated model of the front passes the public chain (exit 0) and its output folder (report
   included) is kept next to the model.
2. **Given** those runs, **When** every station's simulated utilization is compared with the
   analytic one, **Then** `|U_sim − U_analytic| / U_analytic ≤ 0.05` for every station of every
   model of the front, and the command records the comparison per model.
3. **Given** a model of the front for which the public chain fails or a deviation exceeds 5%,
   **When** the command ends, **Then** it reports the model and the station, still writes the
   whole front, and exits with a non-zero status.

---

### User Story 3 - Translate a D model for the public chain (Priority: P2)

A maintainer (or the search itself) gives the translator a D model; it writes the model as the
public chain expects it today, with `ServiceTime = Work / Speed` on every step, where `Speed` is the
one of the catalogue class of the resource the step is linked to.

**Why this priority**: every evaluation of the search and every confirmation depends on it; it is a
part of its own with its own tests, but it brings no value to the engineer alone.

**Independent Test**: translate small D models written for the test (and the D model lifted from the
PPU) and compare each step's `ServiceTime` with `Work / Speed`; run the public chain on the result.

**Acceptance Scenarios**:

1. **Given** a D model where the Crane refers to `Crane_Fast` (speed 2) and step `MT_S2` has
   `Work = 6`, **When** it is translated, **Then** `MT_S2` has `ServiceTime = 3`.
2. **Given** a D model where every resource has speed 1, **When** it is translated, **Then** every
   step's `ServiceTime` equals its `Work`.
3. **Given** any translated model, **When** it is given to the public chain, **Then** the chain
   accepts it without change to the chain.
4. **Given** a D model with a step without `Work`, a resource without a catalogue class, a reference
   to a class missing from the catalogue, or a class without a `Speed` > 0, **When** it is
   translated, **Then** the translator fails with a message naming the element and writes no model.

---

### User Story 4 - Read a model of the public chain as a D model (Priority: P2)

An engineer gives the command a model written for the public chain (steps with `ServiceTime`, no
catalogue). The command reads it as a D model: each `ServiceTime` becomes the `Work` of the step,
the default catalogue of this project (a standard and a fast model for each kind) is added, and
every resource starts as the standard model of its kind (speed 1). The lifted D model and its scores
are written to the output folder as the starting point of the search.

**Why this priority**: it is what lets the acceptance case run on the public example "as it is";
new D models can also be written by hand.

**Independent Test**: lift `../examples/what-if/ppu-high-demand.aml`, translate the result, and
check that the translated model gives the same analytic utilizations as the original (Crane 0.966,
Conveyor 0.920, as in `../examples/what-if/README.md`).

**Acceptance Scenarios**:

1. **Given** `../examples/what-if/ppu-high-demand.aml`, **When** it is lifted, **Then** every step
   carries `Work` equal to its former `ServiceTime`, the model holds the default catalogue, and every
   resource refers to the standard class of its kind.
2. **Given** the lifted model, **When** it is translated and scored, **Then** the analytic
   utilizations equal those of the original model (Stack 0.460, Crane 0.966, Stamp 0.460, Conveyor
   0.920, MT Ramp 0.460, PWT Ramp 0.345, PBT Ramp 0.345) and the starting point is reported as
   infeasible for the 0.85 threshold.
3. **Given** a model that is already a D model, **When** the command reads it, **Then** it is used
   as it is, catalogue included.

---

### User Story 5 - Rules that keep the plant meaningful (Priority: P2)

Every change the search makes is one of four rules on the CAEX model, and each rule keeps true what
the spec requires: `addTwin`, `removeTwin`, `reassignStep`, `swapModel`. The rules never touch
service times or work; the translator recomputes service times every time.

**Why this priority**: the rules define the space of plants the search can reach; their guarantees
are tested on their own so that the search cannot produce meaningless plants.

**Independent Test**: apply each rule to the lifted PPU D model and check the result.

**Acceptance Scenarios**:

1. **Given** the lifted PPU, **When** `addTwin(Crane)` is applied, **Then** a new resource exists
   with the same catalogue class as the Crane, its own `FlowIn`, `FlowOut`, `Exec` interfaces with
   new IDs, a unique name, the same roles, and a link from every resource that has a link to the
   Crane and to every resource the Crane has a link to; no step is linked to it yet.
2. **Given** a model with a twin of the Crane that runs some steps, **When** `removeTwin` is applied
   to the twin, **Then** the twin, its interfaces and its links are gone and each of its steps is
   linked to the resource of the input model of the same kind.
3. **Given** any model, **When** `removeTwin` is tried on a resource of the input model, **Then** it
   does not apply (machines already installed stay, a decision of the maintainer).
4. **Given** a model with a twin of the Crane, **When** `reassignStep(MT_S4, Crane, twin)` is
   applied, **Then** `MT_S4` is linked to the twin only, and the rule does not apply when the two
   resources are of different kinds.
5. **Given** the lifted PPU, **When** `swapModel(Crane, Crane_Standard, Crane_Fast)` is applied,
   **Then** the Crane refers to `Crane_Fast`, no step changes, and the rule does not apply between
   classes of different kinds.

---

### Edge Cases

- **No feasible plant found**: if the search ends with no model that respects the constraints, the
  command writes the lifted input model and its scores, reports that no feasible plant was found
  (naming the most loaded station of the best candidate), and exits with a non-zero status.
- **Input already feasible**: if the input model already respects the constraints, it is a candidate
  like any other (the empty rule sequence) and may be in the front.
- **Idle twin**: a twin to which no step was moved runs nothing; it adds cost and no capacity, so it
  is dominated by the same plant without it and never enters the front (A-9).
- **Twin of a twin**: allowed; it has the same catalogue class and the same links as the original,
  which the copied links already give it.
- **Unknown profile**: a profile other than capacity vs cost is rejected with a message listing the
  supported profile, before any search.
- **Input rejected by the public checks**: an input model the public `aml2pmif` rejects (for
  example a missing link between consecutive steps) is reported with the public message, and no
  search starts.
- **Resource with no kind in the default catalogue**: lifting a model whose resource name is not a
  kind of the default catalogue fails with a message naming the resource (A-4).
- **Mixed input**: a model in which some steps have `Work` and others only `ServiceTime`, or that has
  `Work` but no catalogue, is rejected with a message naming the first offending element.
- **Existing output folder**: the command writes into the output folder, creating it if needed;
  files of a previous run with the same names are overwritten (A-14).
- **Station saturated in a candidate** (`U ≥ 1`): the candidate is scored as infeasible during the
  search (its constraint violation is reported), never an error of the command.
- **JMT unavailable**: if the public chain cannot run (no JMT, no Python environment), the front is
  still written with its analytic scores and the command exits non-zero naming the missing piece.

## Requirements *(mandatory)*

### Functional Requirements

**Command**

- **FR-001**: One command `optimize <plant.aml> <out> --profile <name> [--seed N]` MUST run the whole
  feature: read (and if needed lift) the input, search, write the front, confirm it with the public
  chain. The seed defaults to 42 (A-12).
- **FR-002**: The only supported profile MUST be capacity vs cost, named `capacity-cost` (A-11).
- **FR-003**: With the same input model, profile and seed, the command MUST produce the same front
  (models, scores and rule sequences).

**D model and catalogue**

- **FR-004**: A D model MUST hold a machine catalogue: one SystemUnitClassLib with one
  SystemUnitClass per machine model, each with the attributes `Kind` (text), `Speed` (decimal > 0,
  1 = reference machine) and `Cost` (decimal ≥ 0) (A-1, A-2).
- **FR-005**: In a D model every resource MUST refer to one class of the catalogue through
  `RefBaseSystemUnitPath`, and every step MUST carry `Work` (decimal > 0, seconds on a reference
  machine).
- **FR-006**: The default catalogue of this project MUST hold, for each kind of the PPU, a standard
  model (`<Kind>_Standard`) and a fast model (`<Kind>_Fast`) with invented but plausible values
  (values in A-3).

**Lifting a model of the public chain**

- **FR-007**: A model whose steps carry `ServiceTime` and which has no catalogue MUST be read as a D
  model: `Work` = the former `ServiceTime`, default catalogue added, every resource referring to the
  standard model of its kind, the kind being the name of the resource (A-4).
- **FR-008**: A model that is already a D model MUST be used as it is.
- **FR-009**: The lifted (or given) D model, its translated model and its scores MUST be written to
  the output folder as the starting point.

**Translator**

- **FR-010**: The translator MUST be a part of its own, written in Epsilon like the public
  transformations, taking a D model and writing the translated model.
- **FR-011**: For every step the translator MUST follow its link to the resource, read the `Speed` of
  the resource's catalogue class and write `ServiceTime = Work / Speed` on the step.
- **FR-012**: The translated model MUST be accepted by the unchanged public chain; it keeps `Work`,
  the catalogue and the class references, which the public chain ignores (A-5).
- **FR-013**: The translator MUST fail, naming the element, on a step without `Work`, a resource
  without a class reference, a reference to a class missing from the catalogue, or a class without a
  `Speed` > 0.

**Rules** — each rule matches resources by their RoleRequirements and SupportedRoleClass, and
by kind through the catalogue, and never changes `Work`, `ServiceTime`, products, processes, the
order of steps or the demand.

- **FR-014**: `addTwin(r)` MUST add a new resource of the same catalogue class as `r`, with the same
  roles, its own `FlowIn`, `FlowOut` and `Exec` interfaces (new unique IDs), a unique name (A-6), and
  a copy of every layout link of `r`: for every link `x -> r` a link `x -> twin`, for every link
  `r -> y` a link `twin -> y`. The twin MUST be recognisable in the D model as added by the search
  (A-7).
- **FR-015**: `removeTwin(r)` MUST apply only to a resource added by the search, never to a resource
  of the input model (machines already installed stay, a decision of the maintainer); it removes
  the resource, its interfaces and every link touching it, and links each of its steps to the
  resource of the input model of the same kind (A-8).
- **FR-016**: `reassignStep(s, r, r')` MUST move step `s` from resource `r` to resource `r'` (one
  step-resource link replaced), only when `r` and `r'` are distinct and of the same kind.
- **FR-017**: `swapModel(r, c, c')` MUST change the catalogue class of resource `r` from `c` to `c'`,
  only when `c` and `c'` are distinct classes of the same kind; no step is touched.
- **FR-018**: The routing MUST NOT be changed by any rule: it follows from the order of the steps and
  the resource of each step, through the public `aml2pmif`.

**Constraints**

- **FR-019**: Layout coherence MUST be checked as a constraint of the search on every candidate: for
  every product, two consecutive steps run on resources joined by a `FlowOut -> FlowIn` link.
  Positions and space of machines are not checked.
- **FR-020**: Every station of a candidate MUST have analytic utilization at most 0.85 at the demand
  of the model; this implies stability.
- **FR-021**: Only candidates that satisfy both constraints MAY be in the front written to the
  output folder; the front is taken from every plant the search evaluated, not only from its final
  population (FR-034).

**Evaluation**

- **FR-022**: During the search each candidate MUST be evaluated in the same process as the search:
  the translator, then the public `../transformations/aml2pmif.etl` read in place (not copied),
  then on the PMIF model `U_k = Σ_w λ_w · V_w,k · S_w,k`.
- **FR-023**: Objectives of the profile capacity vs cost: maximize capacity `1 / max_k U_k`; minimize
  cost, the sum of the catalogue `Cost` of the class of every resource of the plant, those of the
  input model included (A-10).
- **FR-024**: For every candidate of the front the sojourn time MUST be reported, not optimized: per
  product `T_w = Σ_k V_w,k · S_w,k / (1 − U_k)`, and the mean over products weighted by arrival rate
  `T = Σ_w λ_w · T_w / Σ_w λ_w` (A-13).
- **FR-025**: Capacity MUST be reported relative to the demand of the input model (A-15).

**Output**

- **FR-026**: For every model of the front the output folder MUST hold: the D model (`.aml`), the
  translated model (`.aml`), the scores (cost, capacity, sojourn time weighted and per product,
  analytic utilization of every station, constraint status), and the ordered sequence of rule
  applications with their parameters (resource, step and class names) that produced it from the
  starting point.
- **FR-027**: The output folder MUST hold a summary of the front, one row per model, sorted by cost,
  with cost, capacity, sojourn time, the most loaded station and its utilization.
- **FR-028**: Rule sequences MUST list only the rule applications that changed the model, in order;
  two models of the front that are the same plant MUST be written once.
- **FR-033**: The output folder MUST hold `candidates.csv`, one row per distinct plant the search
  evaluated, with its scores, whether and as which model it is on the front, the evaluation that
  first produced it and the rule applications that produced it (contracts/output-folder.md).
- **FR-034**: The front MUST be the feasible plants, among all distinct plants the search
  evaluated, that no other evaluated feasible plant dominates on (capacity, cost); plants with the
  same cost and capacity count once, the one first met is kept. Idle twins are still removed from
  a front plant (A-9) and its sequence still shortened (FR-028); a plant thus pruned counts with
  its pruned cost. (Added 2026-12-20, T040: the seed-42 acceptance run had lost a non-dominated
  feasible plant, cost 274.0, capacity 1.630, that had left NSGA-II's final population.)

**Confirmation with the public chain — REMOVED 2026-12-19 (constitution, M9); FR-029
and FR-030 are not requirements**

- **FR-029**: After the search, the command MUST run every translated model of the front through
  the unchanged public chain (`../scripts/run.sh`) with the seed of the run, keep its output next
  to the model, and record for every station the simulated utilization and its relative deviation
  `|U_sim − U_analytic| / U_analytic` from the analytic one (A-12 of the chain's spec, [specs/001-aml-pmif-jmt-chain](../001-aml-pmif-jmt-chain/spec.md)).
- **FR-030**: The command MUST exit non-zero, after writing the whole front, if any public-chain run
  fails or any deviation exceeds 0.05, naming the model and the station.

**Boundaries**

- **FR-031**: Nothing outside `momot/` is written; the public chain, its transformations,
  metamodels and examples are read in place and never copied or changed (constitution,
  M3).
- **FR-032**: Budget and size constraints, profiles other than capacity vs cost, shared queues in
  front of several machines, closed workloads, and changes to products, processes or demand are out
  of scope (A-11).

### Key Entities

- **D model**: CAEX 3.0 plant model with a machine catalogue, resources referring to catalogue
  classes, steps carrying `Work`; input and output of the search.
- **Machine model (catalogue class)**: name, kind, speed, cost.
- **Translated model**: D model plus `ServiceTime` on every step; input of the public chain.
- **Candidate**: a D model reached from the starting point by a sequence of rule applications, with
  its scores and constraint status.
- **Rule application**: rule name and parameters (resource, step, classes) in the order applied.
- **Scores**: cost, capacity, sojourn time (weighted and per product), analytic utilization per
  station (from JMT `mva`), constraint violations.
- **Pareto front**: the feasible candidates, among all those the search evaluated, not dominated on
  (capacity, cost) (FR-034), each written with its D model, translated model, scores and rule
  sequence.

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001**: On `../examples/what-if/ppu-high-demand.aml`, profile capacity vs cost, seed 42,
  the command returns a front of at least one plant, with no engineer action between start and end.
- **SC-002**: 100% of the models of that front have every station at analytic utilization ≤ 0.85
  (so both the Crane and the Conveyor, at 0.966 and 0.920 in the input, are relieved) and 100% are
  layout-coherent.
- **SC-003**: 100% of the models of that front have a reported cost, capacity (> 1/0.85 ≈ 1.18) and
  sojourn time, and no model of the front is dominated by another on capacity and cost.
- **SC-004**: REMOVED 2026-12-19 (constitution, M9): no simulation of the front.
- **SC-005**: The front contains at least one plant the what-if of the public examples did not try
  (any plant other than "faster Crane only"), for example one with a second Crane.
- **SC-006**: Running the command twice with the same input and seed gives identical fronts.
- **SC-007**: For 100% of the steps of every translated model written, `ServiceTime = Work / Speed`
  of the step's resource class (to the precision of a decimal number).
- **SC-008**: On the acceptance case, the whole command ends within 60 minutes on the maintainer's
  machine (A-12). The former 10-minute target of the search phase is not met (about 29 minutes
  with 16 threads at 5,000 evaluations, research.md R-16); on 2026-12-20 the maintainer lowered the
  budget to 1,000 evaluations (R-11, R-16).

## Assumptions

- **A-1 (Catalogue form)**: the catalogue is one SystemUnitClassLib named `MachineCatalogue`; each
  machine model is a SystemUnitClass whose attributes are `Kind` (xs:string), `Speed` (xs:double,
  no unit) and `Cost` (xs:double, unit `kEUR`). Each class has a kind; an attribute is the
  simplest form readable by the rules and by an engineer.
- **A-2 (Class reference)**: a resource refers to its class with
  `RefBaseSystemUnitPath="MachineCatalogue/<ClassName>"`; the public chain ignores it, as it ignores
  every element outside the instance hierarchy.
- **A-3 (Default catalogue values, invented)**: standard model `Speed = 1`, fast model
  `Speed = 1.5`, cost of the fast model 1.6 times the standard one. Standard costs (kEUR): Stack 20,
  Crane 50, Stamp 40, Conveyor 30, MT Ramp 10, PWT Ramp 10, PBT Ramp 10; fast: Stack 32, Crane 80,
  Stamp 64, Conveyor 48, each Ramp 16. Chosen so that the trade-offs are real: a fast Crane
  (0.966 / 1.5 = 0.644, +30) is cheaper but less effective than a second standard Crane sharing the
  steps (+50), and a fast machine alone relieves each of Crane and Conveyor below 0.85. The values
  are not data of the real plant.
- **A-4 (Kind of a lifted resource)**: in a model of the public chain the kind exists only in the
  resource name, so lifting takes the kind to be the resource name: the PPU has seven kinds
  (Stack, Crane, Stamp, Conveyor, MT Ramp, PWT Ramp, PBT Ramp). The three ramps are distinct kinds
  so that `reassignStep` can never move a product's last step to the ramp of another product. The
  default catalogue covers the PPU kinds only; lifting any other model needs its kinds in the
  catalogue.
- **A-5 (Translated model content)**: the translated model is the D model plus `ServiceTime`
  (unit `s`) on every step; `Work`, the catalogue and the class references are kept so that work and
  speed stay readable in every model.
- **A-6 (Twin names)**: a twin is named after the resource of the input model of its kind followed
  by a number, starting at 2 (`Crane 2`, `Crane 3`), the first free one; interface IDs follow the
  public pattern `<name with spaces as _>.FlowIn` etc. Names stay unique among servers, as the
  public checks require.
- **A-7 (Twin marker)**: a resource added by the search is recognised from its marker in the D model
  (fixed in the plan), not from its name; resources of the input model never carry it.
- **A-8 (Steps of a removed twin)**: the steps of a removed twin go back to a resource of the
  same kind: the resource of the input model of that kind (with the
  lifting of A-4 there is exactly one; in a hand-written D model with several, the first in document
  order). Layout coherence is then checked as for any candidate.
- **A-9 (Idle twins)**: no constraint forbids a twin without steps; it is dominated (more cost, same
  capacity), so it is never in the front. The public chain must still accept such a server if one
  is ever evaluated; this is verified in the plan.
- **A-10 (Cost)**: cost is the catalogue cost of every machine of the plant, input machines
  included; swapping the model of
  an installed machine counts the cost of the new model in place of the old one.
- **A-11 (Profile and optional constraints)**: only the profile `capacity-cost` exists; budget and size
  constraints are not offered in this feature (the request names only layout
  coherence and the 0.85 threshold). The 0.85 threshold is fixed, not a command option.
- **A-12 (Search settings)**: seed 42 by default, as in the public chain; the search algorithm,
  population size, number of evaluations and maximum length of a rule sequence are fixed in the plan,
  chosen so that the acceptance case meets SC-001…SC-008. The time limits of SC-008 are generous
  bounds for a laptop, not performance targets.
- **A-13 (Sojourn time with several classes)**: the M/M/1 formula `R_k = S_k / (1 − U_k)` of the Terms is applied per
  class and per visit, `S_w,k / (1 − U_k)`, with `S_w,k` the mean service time of the service request
  (w, k) of the PMIF model; it is an approximation in FCFS with several classes, reported, not
  optimized.
- **A-14 (Output layout)**: the exact file names of the output folder are fixed in the plan; one
  sub-folder per model of the front, numbered in order of cost, plus one for the starting point and
  one summary file.
- **A-15 (Demand and capacity)**: the demand is the arrival rates of the products in the input model;
  there is no separate demand input. Capacity is the growth factor of that demand: on the acceptance
  case, which is already 2.3 times the plan, a capacity of 1.2 means 2.76 times the plan.
- **A-16 (Public chain dependencies)**: the confirmation needs the public chain ready to run
  (`../scripts/run.sh`, its Python environment and JMT from `../inputs/`); the search alone
  needs only the JVM, the MOMoT jars of `inputs/` and the public files read in place.
