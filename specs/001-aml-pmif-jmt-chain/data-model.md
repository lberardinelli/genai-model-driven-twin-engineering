# Data Model: AutomationML → PMIF → JMT Performance Chain

Phase 1 output for [plan.md](plan.md). Five models flow through the chain:

```text
plant model (CAEX 3.0, .aml) --aml2pmif--> PMIF model (.xmi) --pmif2jsim--> JMT model (.jsim)
  --simulate--> JMT results (.jsim-result.jsim) --results2table (+ PMIF)--> Table model (.xmi)
  --table2report--> report.md
```

## 1. Plant model (input, conforms to `inputs/CAEX30.ecore`)

Only the CAEX classes the mapping reads (metamodel names; XML names in parentheses):

| Class | Features used |
|---|---|
| `CAEXFile` | `fileName`, `schemaVersion` (must be `3.0`), `instanceHierarchy`, `roleClassLib`, `interfaceClassLib` |
| `InstanceHierarchy` | `name`, `internalElement` |
| `InternalElement` (`InternalElement`) | `iD` (`ID`), `name` (`Name`), `roleRequirements`, `supportedRoleClass`, `attribute`, `externalInterface`, `internalElement`, `internalLink` |
| `RoleRequirements` | `refBaseRoleClassPath` |
| `SupportedRoleClass` | `refRoleClassPath` |
| `Attribute` | `name`, `unit`, `value`, `attributeDataType` |
| `ExternalInterface` | `iD`, `name`, `refBaseClassPath` |
| `InternalLink` | `name`, `refPartnerSideA`, `refPartnerSideB` (interface IDs) |
| `RoleClassLib` / `RoleClass` | `name`, nested `roleClass` (for the PMIF and PPR libraries) |
| `InterfaceClassLib` / `InterfaceClass` | `name`, nested `interfaceClass` |

Conventions (role paths, attribute names, link encoding, PPU layout): [contracts/plant-model.md](contracts/plant-model.md).

Derived notions used by the rules:

- `hasRole(e, R)` — FR-004, A-1 (see research R-12).
- `owner(interfaceId)` — the internal element owning the external interface with that `ID`.
- `processOf(product)` — the unique element with role `Process` linked to `product` by an
  internal link (A-2).
- `steps(process)` — child internal elements of `process` with role `ServiceRequest`, in document
  order (A-2).
- `resourceOf(step)` — the unique element with role `Server` linked to `step` (A-2).

## 2. PMIF model (project metamodel `metamodels/pmif.ecore`)

Package `pmif`, `nsURI = "http://aml2pmif/pmif/1.0"`, `nsPrefix = "pmif"`. Classes after Fig. 3
(§III-B); additions marked **A-4**.

| Class | Super | Features | Notes |
|---|---|---|---|
| `NamedElement` *(abstract)* | — | `name : EString [1]` | **A-4** "each element also has a name" |
| `QueuingNetworkModel` | NamedElement | `workloads : Workload [0..*]` containment; `nodes : Node [0..*]` containment; `arcs : Arc [0..*]` containment; `serviceRequests : ServiceRequest [0..*]` containment | Fig. 3 root; `name` = plant model's `CAEXFile.fileName` without extension |
| `Workload` *(abstract)* | NamedElement | `transits : Transit [0..*]` containment | Fig. 3 "transit probabilities and targets" (from the source / think device), paired via `Transit` (**A-4**) |
| `OpenWorkload` | Workload | `arrivalDistribution : DistributionKind [1]`; `arrivalParameters : EDouble [1..*]`; `arrivesAt : SourceNode [1]`; `departsAt : SinkNode [1]` | for `EXPONENTIAL`, `arrivalParameters = [λ]` in 1/s (A-8) |
| `ClosedWorkload` | Workload | `numberOfJobs : EInt [1]`; `thinkDevice : Node [1]`; `thinkDistribution : DistributionKind [1]` | present for Fig. 3 fidelity; rejected by the chain (A-7) |
| `Node` *(abstract)* | NamedElement | — | |
| `Server` | Node | `schedulingPolicy : SchedulingPolicy [1] = FCFS` | single server, unbounded queue (A-8) |
| `NonServerNode` *(abstract)* | Node | — | |
| `SourceNode` | NonServerNode | — | one per model, named `Source` (A-6) |
| `SinkNode` | NonServerNode | — | one per model, named `Sink` (A-6) |
| `Arc` | NamedElement | `fromNode : Node [1]`; `toNode : Node [1]` | Fig. 3 "source and target nodes"; `name` = `"<from>-><to>"` |
| `ServiceRequest` | NamedElement | `server : Server [1]`; `workload : Workload [1]` (**A-4**); `serviceTime : EDouble [1]` (**A-4**, mean per visit, s); `numberOfVisits : EInt [1]` (**A-4**); `transits : Transit [0..*]` containment (**A-4** targets paired with probabilities) | `name` = `"<workload>@<server>"` |
| `Transit` | — | `target : Node [1]`; `probability : EDouble [1]` | **A-4**; the PMIF 2 pairing of transit target and probability |
| `DistributionKind` *(enum)* | — | `EXPONENTIAL` | A-8 |
| `SchedulingPolicy` *(enum)* | — | `FCFS` | §III-B, A-8 |

Validation rules (checked by `aml2pmif` before writing, and by the runner's `validate` for
multiplicities):

- Node names are unique within the model; `Source` and `Sink` are reserved (a server named so is a
  duplicate).
- Exactly one `SourceNode` and one `SinkNode`.
- For each workload `w` and each node `n` with outgoing transits of `w`, the probabilities are in
  `(0, 1]` and sum to 1 (|Σ − 1| ≤ 1e-9); for every transit `n → t` an `Arc` `n → t` exists.
- `serviceTime > 0`, `numberOfVisits ≥ 1`, `arrivalParameters[0] > 0`.
- At most one `ServiceRequest` per (workload, server).

### Analytic oracle (FR-024, computed by `src/aml2pmif/oracle.py` from the PMIF XMI only)

For each server `k`: `U_k = Σ_w λ_w · V_w,k · S_w,k` and `X_k = Σ_w λ_w · V_w,k`, where
`λ_w = arrivalParameters[0]` of `w`, `V_w,k = numberOfVisits` and `S_w,k = serviceTime` of the
`ServiceRequest` (w, k) (0 if absent). `pmif2jsim` fails if any `U_k ≥ 1` (FR-016).

### PPU: expected PMIF content

Servers (document order): Stack, Crane, Stamp, Conveyor, MT Ramp, PWT Ramp, PBT Ramp.
Workloads: MT (λ=0.020), PWT (λ=0.015), PBT (λ=0.015), all `EXPONENTIAL`, arriving at `Source`,
departing at `Sink`, each with transit `Source → Stack` (p=1).

| ServiceRequest | V | S (s) | Transits |
|---|---|---|---|
| MT@Stack | 1 | 4 | Crane 1 |
| MT@Crane | 2 | 6 | Stamp 0.5, Conveyor 0.5 |
| MT@Stamp | 1 | 10 | Crane 1 |
| MT@Conveyor | 1 | 8 | MT Ramp 1 |
| MT@MT Ramp | 1 | 10 | Sink 1 |
| PWT@Stack / PBT@Stack | 1 | 4 | Crane 1 |
| PWT@Crane / PBT@Crane | 1 | 6 | Conveyor 1 |
| PWT@Conveyor | 1 | 8 | PWT Ramp 1 |
| PBT@Conveyor | 1 | 8 | PBT Ramp 1 |
| PWT@PWT Ramp / PBT@PBT Ramp | 1 | 10 | Sink 1 |

Arcs (11): the 7 connectors of the spec, `Source→Stack`, `MT Ramp→Sink`, `PWT Ramp→Sink`,
`PBT Ramp→Sink`.

Oracle: U = Stack 0.200, Crane 0.420, Stamp 0.200, Conveyor 0.400, MT Ramp 0.200, PWT Ramp 0.150,
PBT Ramp 0.150; X = 0.050, 0.070, 0.020, 0.050, 0.020, 0.015, 0.015 jobs/s.

## 3. Mapping rules traceability (`transformations/aml2pmif.etl`)

Every rule and helper carries the comment shown in the last column (Principle I, FR-011, SC-005).

| Rule / helper | From → To | Logic | Cites |
|---|---|---|---|
| `pre` checks | — | all input checks of [contracts/plant-model.md §Errors](contracts/plant-model.md#errors); `throw` on the first failure | §III-B (FCFS, open workloads), A-1, A-2, A-7, A-11, FR-005…FR-010 edge cases |
| `hasRole` (EOL) | InternalElement, String → Boolean | research R-12 | §IV-D Listing 1 `hasRole`, A-1 |
| `File2QNM` | `CAEXFile` → `QueuingNetworkModel`, `SourceNode`, `SinkNode` | name from `fileName`; creates `Source`, `Sink` | §III-B Fig. 3, A-6 |
| `IE2Server` | IE with role `Server` → `Server` | same name, `FCFS` | §IV-A Resource → Server, §IV-D Listing 1 `IE2Server`, A-8 |
| `IE2OpenWorkload` | IE with role `OpenWorkload` → `OpenWorkload` | name; `EXPONENTIAL`; `[ArrivalRate]`; `arrivesAt` Source, `departsAt` Sink; transit Source → first server | §IV-A Product → Workload, A-6, A-8, A-11 |
| `Process2ServiceRequests` | IE with role `Process` → `ServiceRequest`s (created in the body, one per (workload, server)) | visits = #steps on server; serviceTime = mean of those steps' `ServiceTime`; transits = per-workload departure fractions (FR-008), last step → Sink | §IV-A Process → ServiceRequests, A-2, A-5 |
| `IL2Arc` | InternalLink whose two sides are owned by Servers → `Arc` | `fromNode` = owner of side A, `toNode` = owner of side B | §IV-A Connector → Arc, §IV-D, A-3 |
| `post` arcs | — | `Source → first server` per distinct first server; `last server → Sink` per distinct last server | A-6, FR-010 |
| warnings | IE with PPR role and no PMIF role | printed `WARNING:` to stderr, logged | §IV-D Listing 1 (only PMIF roles drive the mapping) |

`pmif2jsim.etl` and `results2table.etl` rules cite FR numbers and A-8/A-13/A-14 (they implement
the spec's extension, §VI), see [contracts/jsim-model.md](contracts/jsim-model.md) and
[contracts/report.md](contracts/report.md).

## 4. JMT model (`jmt-model.jsim`, valid against JMT 1.5.0 `SIMmodeldefinition.xsd`)

| JMT element | From PMIF | Notes |
|---|---|---|
| `sim` @name, @seed, @maxSamples, xsi attrs | QNM name, seed parameter, A-13 | R-4 fact 3/4 |
| `userClass` (type `open`, priority 0, referenceSource `Source`) | each OpenWorkload | FR-013 |
| `node` Source (RandomSource / ServiceTunnel / Router) | SourceNode | exponential inter-arrival rate λ; empirical routing from `Workload.transits` |
| `node` per Server (Queue FCFS / Server maxJobs 1 / Router) | Server | exponential service rate `1/serviceTime`; empirical routing from `ServiceRequest.transits`; non-visiting classes as in R-5 |
| `node` Sink (JobSink) | SinkNode | |
| `measure` × 3 per server | Server | `Utilization`, `Throughput`, `Response Time`, aggregate (`referenceUserClass=""`) — FR-015, A-14 |
| `connection` | each Arc | |

Child order inside `sim` follows the XSD sequence: all `userClass`, all `node` (Source, servers in
PMIF order, Sink), all `measure`, all `connection`.

## 5. JMT results (`jmt-model.jsim-result.jsim`)

`solutions/measure` with `station`, `class` (`""` = aggregate), `type`, `meanValue`,
`lowerLimit`, `upperLimit`, `successful`. One aggregate entry per requested (station, type)
must exist (R-6).

## 6. Table model (`table.xmi`, conforms to `inputs/Table.ecore`)

`Table` → `rows : Row [1..*]` → `cells : Cell [1..*]` → `content : String [1]`.
Row 0: `Station`, `Utilization`, `Throughput`, `Response time`; then one row per server in PMIF
order: name, and the JMT aggregate `meanValue` strings unchanged (A-14, FR-019). Formatting is
left to the report. Details: [contracts/report.md](contracts/report.md).

## 7. Report (`report.md`)

Markdown produced from the Table model plus run metadata (plant file name, seed, units); numbers
with 4 decimals (FR-020, research R-8). Exact format: [contracts/report.md](contracts/report.md).

## 8. Chain run (state)

Steps run strictly in order `aml2pmif → pmif2jsim → simulate → results2table → table2report`.
Each step is `pending → running → done | failed`; the first `failed` stops the run, later steps
stay `pending`, files of `done` steps remain (US2-5). `run.log` records each transition with the
step name.
