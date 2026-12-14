# Feature Specification: AutomationML → PMIF → JMT Performance Chain

**Feature Branch**: `001-aml-pmif-jmt-chain`

**Created**: 2026-12-14

**Status**: Draft

**Input**: User description: "Implement, from the paper in inputs/paper.pdf, the chain that turns an AutomationML plant model into performance results. (1) A plant model in CAEX 3.0 (metamodel inputs/CAEX30.ecore) is transformed with the paper's AML2PMIF mapping rules into a PMIF queueing-network model (a PMIF metamodel written in this project after the paper's description of PMIF). (2) The PMIF model is transformed into a JMT simulation model (JSIM) that is valid against JMT 1.5.0's SIMmodeldefinition.xsd (inside the JMT jar). (3) JMT 1.5.0 simulates it headless with a fixed seed. (4) JMT's results become a Table model (inputs/Table.ecore) and a Markdown report with one row per station: utilization, throughput, response time. The example is the paper's Pick and Place Unit (PPU), written as a CAEX 3.0 model under examples/; where the paper gives no number, the spec chooses indicative values and says so. One command runs the whole chain on a plant model and writes every intermediate model and the report to an output folder; a failing step exits non-zero and names the step. Acceptance: on the PPU, every station's simulated utilization is within 5% of its analytic utilization (sum over workloads of arrival rate x visits x service time)."

**Paper**: L. Berardinelli, E. Maetzler, T. Mayerhofer, M. Wimmer, "Integrating Performance
Modeling in Industrial Automation through AutomationML and PMIF" (2016), `inputs/paper.pdf`.
Section references below (e.g. §IV-A) point to that paper.

## Overview

The paper (§IV-D) integrates AutomationML (AML) and PMIF by model transformation: plant
elements that carry PMIF roles (§IV-A) are turned into the elements of a queueing-network model
(QNM). This feature builds that transformation and extends it, as the paper's conclusion (§VI)
envisages, into an executable performance analysis: the QNM is solved by simulation and the
results are reported per station.

The chain has five named steps, run in this order by one command:

| Step name | From | To |
|---|---|---|
| `aml2pmif` | CAEX 3.0 plant model | PMIF model (conforms to the project's PMIF metamodel) |
| `pmif2jsim` | PMIF model | JMT simulation model (valid against JMT 1.5.0 `SIMmodeldefinition.xsd`) |
| `simulate` | JMT simulation model | JMT simulation results (JMT 1.5.0, headless, fixed seed) |
| `results2table` | JMT simulation results | Table model (conforms to `inputs/Table.ecore`) |
| `table2report` | Table model | Markdown report |

## User Scenarios & Testing *(mandatory)*

The users are automation engineers who own an AML plant model and want an early performance
estimate (paper §I), and performance engineers / reviewers who want to check that the chain
reproduces the paper's mapping faithfully.

### User Story 1 - Plant model to PMIF queueing network (Priority: P1)

An engineer has a CAEX 3.0 plant model whose internal elements carry the PMIF roles of the
paper's semantics layer (§IV-A). They transform it and obtain a PMIF queueing-network model in
which every resource is a server, every product an open workload, every process an ordered set
of service requests and every connector an arc (§IV-A matching rules, §IV-D).

**Why this priority**: it is the paper's own contribution (AML2PMIF); every later step consumes
its output. Alone it already delivers the paper's Transformation integration mechanism.

**Independent Test**: run the `aml2pmif` step on the PPU example and inspect the produced PMIF
model: 7 servers, 3 open workloads, 1 source, 1 sink, the expected arcs and service requests
(numbers in the PPU table below), and the model conforms to the PMIF metamodel.

**Acceptance Scenarios**:

1. **Given** the PPU plant model, **When** `aml2pmif` runs, **Then** the PMIF model contains
   exactly the servers Stack, Crane, Stamp, Conveyor, MT Ramp, PWT Ramp, PBT Ramp, each named
   after its source internal element.
2. **Given** the PPU plant model, **When** `aml2pmif` runs, **Then** the PMIF model contains the
   open workloads MT, PWT and PBT with the arrival rates given in the plant model.
3. **Given** the PPU plant model, **When** `aml2pmif` runs, **Then** for each workload there is
   one service request per visited server, with the number of visits and the service time per
   visit derived from the workload's process, and the routing probabilities reproduce the
   process's step order.
4. **Given** the PPU plant model, **When** `aml2pmif` runs, **Then** every connector link between
   two resources becomes an arc between the corresponding servers, plus generated arcs from
   the source to each workload's first server and from each workload's last server to the sink.
5. **Given** a plant model with an element whose required performance attribute is missing,
   **When** `aml2pmif` runs, **Then** the step fails and the message names the element and the
   attribute.

---

### User Story 2 - One command from plant model to performance report (Priority: P1)

An engineer runs a single command with a plant model and an output folder. The command runs
the five steps in order, writes every intermediate model and the final report into the output
folder, and exits with status 0. The report has one row per station with its utilization,
throughput and response time.

**Why this priority**: it is the end-to-end value asked for and the target of the acceptance
oracle; it includes stories 3 and 4 as sub-results.

**Independent Test**: run the command on the PPU example into an empty folder; check that the
folder holds the PMIF model, the JMT simulation model, the JMT results, the Table model and the
report; check the acceptance oracle (SC-001).

**Acceptance Scenarios**:

1. **Given** the PPU plant model and an output folder, **When** the command runs, **Then** it
   exits 0 and the folder contains one file per step output (see FR-021).
2. **Given** a successful run on the PPU, **When** the report is read, **Then** it has exactly
   one row per server (7 rows), each with utilization, throughput and response time.
3. **Given** a successful run on the PPU, **When** each station's simulated utilization is
   compared with its analytic utilization `U = Σ_w λ_w · V_w · S_w`, **Then** the relative
   deviation is at most 5% for every station.
4. **Given** the same plant model and the same seed, **When** the command is run twice,
   **Then** the two reports are identical.
5. **Given** an input that makes a step fail, **When** the command runs, **Then** it stops at
   that step, exits non-zero, and its error output names the failing step (one of the five
   step names) and the cause; outputs of the steps already completed remain in the folder.

---

### User Story 3 - PMIF model to a valid, simulated JMT model (Priority: P2)

A performance engineer has a PMIF model (produced by story 1 or written by hand) and wants it
simulated. The `pmif2jsim` step produces a JMT simulation model that JMT 1.5.0 accepts, and the
`simulate` step runs JMT headless with a fixed seed and stores its raw results.

**Why this priority**: it makes the paper's QNM executable; it depends on a PMIF model but can
be tested with a hand-written one.

**Independent Test**: run `pmif2jsim` on the PPU PMIF model, validate the output against JMT
1.5.0's `SIMmodeldefinition.xsd`, then run `simulate` and check that results exist for every
station and every measure.

**Acceptance Scenarios**:

1. **Given** a PMIF model, **When** `pmif2jsim` runs, **Then** the produced model is valid
   against `SIMmodeldefinition.xsd` of JMT 1.5.0 and has one station per server, one class per
   open workload, a source and a sink.
2. **Given** a produced JMT model, **When** it is inspected, **Then** it records the seed used,
   and for each station it requests utilization, throughput and response time measures.
3. **Given** a valid JMT model, **When** `simulate` runs, **Then** JMT runs without any graphical
   interface and the results file holds a value for each requested measure.
4. **Given** a PMIF model in which some server's analytic utilization is 1 or more,
   **When** `pmif2jsim` runs, **Then** the step fails, naming the saturated server, instead of
   launching a simulation that cannot reach steady state.

---

### User Story 4 - Results as a Table model and a Markdown report (Priority: P3)

A reviewer wants the results in a model-based form (Table model, for further model-driven
processing) and in a human-readable form (Markdown report).

**Why this priority**: presentation of results; valuable only once results exist.

**Independent Test**: run `results2table` on a stored JMT results file and `table2report` on the
produced Table model; check row count, column headers and that the numbers match the results
file.

**Acceptance Scenarios**:

1. **Given** JMT results for the PPU, **When** `results2table` runs, **Then** the Table model
   conforms to `inputs/Table.ecore`, its first row is the header (Station, Utilization,
   Throughput, Response time) and it has one further row per station.
2. **Given** a Table model, **When** `table2report` runs, **Then** the report is a Markdown
   table with the same header and rows, in the same order, with numbers formatted with a
   fixed number of decimals and the time unit stated.

---

### Edge Cases

- **Input not a CAEX 3.0 model** (malformed XML, wrong schema version): `aml2pmif` fails naming
  the file and the problem.
- **No element with a PMIF Server role** or **no element with a PMIF Workload role**: `aml2pmif`
  fails, since no QNM can be built.
- **A process step refers to no resource, or to an element that is not a Server**: `aml2pmif`
  fails naming the step.
- **Two consecutive process steps on servers with no connector between them**: `aml2pmif` fails
  naming the workload and the two servers (a job cannot move along a missing arc, §III-B).
- **A product without a process, or a process with no steps**: `aml2pmif` fails naming the
  product.
- **Non-positive or non-numeric arrival rate or service time**: `aml2pmif` fails naming the
  element and attribute.
- **Element with a PMIF role the chain does not support** (e.g. ClosedWorkload): `aml2pmif` fails
  naming the element and stating that only open workloads are supported.
- **Element with a PPR role (Resource, Product, Process) but no PMIF role**: ignored; listed as a
  warning in the step's log, since only PMIF roles drive the mapping (§IV-D, Listing 1).
- **Saturated station** (analytic utilization ≥ 1): `pmif2jsim` fails (see Story 3).
- **Simulator missing, crashes or produces no results**: `simulate` fails, and JMT's own error
  output is kept in the output folder.
- **Output folder does not exist**: it is created. **Output folder already has files from an
  earlier run**: they are overwritten; no other file is touched.
- **Duplicate element names** for servers or workloads: `aml2pmif` fails naming the duplicate,
  because station rows in the report are identified by name.

## Requirements *(mandatory)*

### Functional Requirements

**Input plant model**

- **FR-001**: The chain MUST accept as input an AutomationML plant model serialized as a
  CAEX 3.0 document conforming to `inputs/CAEX30.ecore`.
- **FR-002**: The repository MUST provide the PPU plant model of the paper (§II, Fig. 1a) as a
  CAEX 3.0 document under `examples/`, containing: the instance hierarchy with resources,
  products, processes and connectors (PPRC, §III-A); the PMIF role class library and PMIF
  interface class library of the paper's semantics layer (§IV-A), with one role class and one
  interface class per PMIF metaclass, named after it; and the performance attributes of the
  PPU table below.

**PMIF metamodel**

- **FR-003**: The project MUST define a PMIF metamodel after the paper's description (§III-B,
  Fig. 3): QueuingNetworkModel containing Workloads, Nodes, Arcs and ServiceRequests; Workload
  specialized into OpenWorkload (arrival distribution, arrival parameters, transit
  probabilities and targets, arrives-at source node, departs-at sink node) and ClosedWorkload
  (number of jobs, think device, think distribution, transit targets); Node specialized into
  Server (scheduling policy) and NonServerNode (SourceNode, SinkNode); Arc with source and
  target nodes; ServiceRequest referring to its server, with transit probabilities. Additions
  beyond Fig. 3 are listed in Assumption A-4.

**Step `aml2pmif` (paper §IV-A, §IV-D)**

- **FR-004**: An internal element "has role R" when one of its role requirements or supported
  role classes refers to the role class named R of the PMIF role class library (§IV-D,
  Listing 1 `hasRole`).
- **FR-005**: Each internal element with role `Server` MUST become one PMIF Server with the same
  name (rule Resource → Server, §IV-A; rule `IE2Server`, Listing 1).
- **FR-006**: Each internal element with role `OpenWorkload` MUST become one PMIF OpenWorkload
  with the same name, its arrival rate taken from the element's arrival-rate attribute
  (rule Product → Workload, §IV-A).
- **FR-007**: For each workload, its process (the internal element with role `Process`
  linked to the product) and the ordered process steps under it (internal elements with role
  `ServiceRequest`) MUST become the workload's ServiceRequests: one per (workload, server)
  pair, with the number of visits equal to the number of steps of that workload on that
  server and the service time per visit equal to the mean of those steps' service times
  (rule Process → ServiceRequests, "an ordered set of ServiceReqs builds up a process",
  §IV-A).
- **FR-008**: The step order of each process MUST be encoded as per-workload routing: from each
  server (and from the source), the transit probability to each next node equals the fraction
  of that workload's departures from that node that go to it in the step sequence; the last
  step routes to the sink.
- **FR-009**: Each internal link whose two external interfaces belong to two internal elements
  with role `Server` MUST become one PMIF Arc between the corresponding servers (rule
  Connector → Arc, §IV-A; "IEs, ExtIs, and IL into PMIF Servers and Arcs", §IV-D).
- **FR-010**: The PMIF model MUST contain exactly one SourceNode and one SinkNode, with every
  open workload arriving at the source and departing at the sink (Fig. 1b), and arcs from the
  source to each workload's first server and from each workload's last server to the sink.
- **FR-011**: Every mapping rule MUST name, next to it, the paper section it implements or the
  assumption (A-n) it relies on.
- **FR-012**: The produced PMIF model MUST conform to the PMIF metamodel.

**Step `pmif2jsim`**

- **FR-013**: The step MUST map each Server to a JMT queueing station, the SourceNode to a JMT
  source, the SinkNode to a JMT sink, each OpenWorkload to an open customer class with its
  arrival distribution, each ServiceRequest to the class's service time distribution at that
  station, and the transit probabilities to per-class probabilistic routing.
- **FR-014**: The produced model MUST be valid against `SIMmodeldefinition.xsd` contained in
  `inputs/JMT-singlejar-1.5.0.jar`; the step MUST check this and fail if it is not.
- **FR-015**: The produced model MUST request, for each station, utilization, throughput and
  response time (aggregated over all classes), and MUST record the simulation seed.
- **FR-016**: The step MUST reject a PMIF model in which a server's analytic utilization is ≥ 1.

**Step `simulate`**

- **FR-017**: The step MUST run JMT 1.5.0 from `inputs/JMT-singlejar-1.5.0.jar` without a
  graphical interface on the produced model, with the recorded seed, and store JMT's results
  file in the output folder.
- **FR-018**: With the same model and seed, two runs MUST produce identical results.

**Steps `results2table` and `table2report`**

- **FR-019**: `results2table` MUST produce a Table model conforming to `inputs/Table.ecore` whose
  first row holds the headers `Station`, `Utilization`, `Throughput`, `Response time`, followed
  by one row per station (same order as the servers in the PMIF model), with the mean values
  from the JMT results.
- **FR-020**: `table2report` MUST produce a Markdown report containing the table rows of the
  Table model, preceded by the plant model's file name, the seed and the units (time in
  seconds, throughput in jobs per second, utilization as a fraction in [0, 1]).

**Orchestration**

- **FR-021**: One command MUST take a plant model path and an output folder path and run the
  five steps in order, writing into the output folder at least: the PMIF model, the JMT
  simulation model, the JMT results, the Table model and the Markdown report, plus a log of
  the run.
- **FR-022**: The command MUST exit 0 when all steps succeed. When a step fails it MUST stop,
  exit non-zero, and print a message stating the failing step's name (`aml2pmif`, `pmif2jsim`,
  `simulate`, `results2table`, `table2report`) and the cause.
- **FR-023**: The command MUST write only inside the output folder (and the repository's own
  build/cache folders).
- **FR-024**: The analytic utilization oracle `U_k = Σ_w λ_w · V_w,k · S_w,k` MUST be computable
  from the PMIF model alone, so that the acceptance check does not trust any simulator stage.

### Key Entities

- **Plant model (CAEX 3.0)**: a CAEX file with an instance hierarchy of internal elements
  (resources, products, processes and their steps, connectors), external interfaces, internal
  links, role class libraries (PPR base roles, PMIF roles) and interface class libraries
  (PPR connector, PMIF interfaces), and attributes carrying performance values.
- **PMIF model**: a queueing-network model: servers, one source, one sink, arcs, open
  workloads with arrival rates, service requests (workload × server, visits, service time,
  routing).
- **JMT simulation model**: stations, source, sink, customer classes, routing, requested
  measures, seed.
- **JMT results**: per station and measure, the mean value with its confidence interval.
- **Table model**: rows of cells with string content (header row + one row per station).
- **Report**: Markdown rendering of the Table model with run metadata.

### PPU example: values

The paper gives the PPU's structure (§II, Fig. 1) but **no performance numbers**. The values
below are **indicative, chosen by this spec** (Assumption A-9) so that the stations are
moderately loaded (utilization 0.15–0.42) and the oracle is meaningful; they are not data from
the paper or the real plant. Time unit: seconds.

Workloads (open, Poisson arrivals):

| Workload | Arrival rate λ (1/s) | Process (ordered steps → server) |
|---|---|---|
| MT (metallic tank) | 0.020 | Stack → Crane → Stamp → Crane → Conveyor → MT Ramp |
| PWT (plastic white tank) | 0.015 | Stack → Crane → Conveyor → PWT Ramp |
| PBT (plastic black tank) | 0.015 | Stack → Crane → Conveyor → PBT Ramp |

Service time per visit (s, exponential, same for every workload): Stack 4, Crane 6, Stamp 10,
Conveyor 8, each Ramp 10.

Connectors (arcs): Stack→Crane, Crane→Stamp, Stamp→Crane, Crane→Conveyor, Conveyor→MT Ramp,
Conveyor→PWT Ramp, Conveyor→PBT Ramp.

Expected analytic utilization (`Σ_w λ_w · V_w · S_w`):

| Station | Computation | U |
|---|---|---|
| Stack | (0.020 + 0.015 + 0.015) · 1 · 4 | 0.200 |
| Crane | 0.020 · 2 · 6 + 0.015 · 1 · 6 + 0.015 · 1 · 6 | 0.420 |
| Stamp | 0.020 · 1 · 10 | 0.200 |
| Conveyor | 0.050 · 1 · 8 | 0.400 |
| MT Ramp | 0.020 · 1 · 10 | 0.200 |
| PWT Ramp | 0.015 · 1 · 10 | 0.150 |
| PBT Ramp | 0.015 · 1 · 10 | 0.150 |

## Success Criteria *(mandatory)*

### Measurable Outcomes

- **SC-001** (acceptance): on the PPU example, for every one of the 7 stations,
  `|U_sim − U_analytic| / U_analytic ≤ 0.05`, where `U_analytic` is computed from the PMIF model
  (FR-024) and must equal the table above.
- **SC-002**: on the PPU example, the single command completes all five steps and exits 0 in
  under 5 minutes on a developer laptop.
- **SC-003**: running the chain twice on the PPU with the same seed yields byte-identical
  reports.
- **SC-004**: for each edge case listed above that a step must reject, the command exits non-zero
  and its message contains the name of the failing step; 100% of those cases are covered by
  automated tests.
- **SC-005**: every mapping rule of `aml2pmif` cites a paper section or a numbered assumption
  (100% coverage, checked in review).
- **SC-006**: all intermediate models validate: PMIF model against the PMIF metamodel, JMT model
  against `SIMmodeldefinition.xsd`, Table model against `inputs/Table.ecore`.
- **SC-007**: in the PPU report, each station's throughput is within 5% of its analytic
  throughput `Σ_w λ_w · V_w` (consistency check of the flow, secondary to SC-001).

## Assumptions

Each assumption is numbered so that mapping rules can cite it (constitution, Principle I).

- **A-1 (Roles drive the mapping)**: the mapping triggers on PMIF roles (`Server`,
  `OpenWorkload`, `ServiceRequest`, plus `Process` for grouping steps), detected through role
  requirements or supported role classes as in Listing 1. In CAEX 3.0 these are path
  references; a role matches when the last segment of the path is R and the path starts at the
  PMIF role class library. The PPU elements carry both the PPR role (role requirement, e.g.
  `Resource`) and the PMIF role (supported role class, e.g. `Server`), as in Fig. 4.
- **A-2 (Linking in CAEX)**: following §III-A ("connection through generic internal links
  between pairs of external interfaces"), a product is linked to its process, and each process
  step to the resource it runs on, by internal links between external interfaces. Steps are
  ordered by their document order under the process element.
- **A-3 (Arc direction)**: CAEX internal links are undirected; an arc goes from the element
  owning partner side A to the one owning partner side B. Bidirectional flow (Crane↔Stamp)
  uses two links.
- **A-4 (PMIF additions beyond Fig. 3)**: Fig. 3 is "an excerpt"; from PMIF 2 ([12] in the paper)
  the metamodel adds to ServiceRequest a reference to its workload, the service time per
  visit, the number of visits and the transit targets paired with the transit probabilities.
  Each element also has a name.
- **A-5 (Repeated visits)**: a workload visiting the same server several times (MT at the
  Crane) becomes one ServiceRequest with visits > 1 and probabilistic routing (FR-007, FR-008).
  This preserves the mean visits and the service demand, hence utilization and throughput
  exactly; per-job sequence (and so response-time detail) is approximated. Exact sequencing
  would need class switching, which PMIF as described in the paper does not express.
- **A-6 (Source and sink)**: the paper's AML side has no source/sink element; the PMIF model
  gets one generated SourceNode and one SinkNode shared by all open workloads, as drawn in
  Fig. 1b.
- **A-7 (Open workloads only)**: the PPU (§III-B, Fig. 1b) uses open workloads only. The PMIF
  metamodel includes ClosedWorkload (Fig. 3), but the chain rejects it as unsupported.
- **A-8 (Distributions and scheduling)**: inter-arrival and service times are exponential
  (classic product-form QNM, the paper gives none); every server is single-server FCFS
  ("first come, first served", §III-B) with an unbounded queue.
- **A-9 (PPU numbers)**: all numeric values in "PPU example: values" are indicative, chosen by
  this spec; the paper gives none.
- **A-10 (MT process)**: §III-A lists four steps for MT (stack, crane, conveyor, ramp), while
  §II states that metallic tanks are labeled at the stamp and then moved by the crane to the
  conveyor. The example follows §II (six steps), because the stamp is one of the seven
  resources and otherwise no workload would use it.
- **A-11 (Performance attributes in AML)**: arrival rate is an attribute of the product element
  (unit `1/s`), service time an attribute of each process step (unit `s`); names are fixed in
  the plan. The paper leaves timed properties to "a performance analysis scenario" (§III-B).
- **A-12 (Tolerance meaning)**: "within 5%" is the relative deviation
  `|U_sim − U_analytic| / U_analytic ≤ 0.05`.
- **A-13 (Simulation settings)**: default seed 42 (overridable on the command line and always
  recorded in the JMT model and the report); JMT stopping criterion: 99% confidence, maximum
  relative error 0.03 (stricter than the 5% acceptance), with a sample cap large enough to
  reach it on the PPU. Exact values are fixed in the plan.
- **A-14 (Station metrics)**: report values are JMT's per-station means aggregated over all
  classes; throughput counts every visit; response time is per visit (waiting + service).
- **A-15 (Scope)**: the paper's native and linking integration mechanisms (§IV-B, §IV-C), GUI
  tools and other solvers (WEASEL, §VI) are out of scope; only the Transformation mechanism
  (§IV-D) is implemented, extended to simulation and reporting.
- **A-16 (Toolchain)**: languages, tools and pinned versions are those fixed by the project
  constitution; this spec does not repeat them.
