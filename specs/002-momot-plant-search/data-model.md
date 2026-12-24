# Data model: MOMoT search of plant models, capacity vs cost

Phase 1 of [plan.md](plan.md). Two layers: the **CAEX elements** the search reads and changes
(they live in `.aml` files and in EMF memory, typed by `../inputs/CAEX30.ecore`), and the **Java
records** of the search and its output. Decisions cited as R-n are in [research.md](research.md).

## 1. CAEX elements of a model with catalogue

All plant elements are inside an `InstanceHierarchy` (the public chain ignores everything else).
Roles are written as in the public examples: `RoleRequirements/@RefBaseRoleClassPath` (RR) and
`SupportedRoleClass/@RefRoleClassPath` (SRC).

### 1.1 Machine catalogue (FR-004, A-1)

```xml
<SystemUnitClassLib Name="MachineCatalogue">
  <SystemUnitClass Name="Crane_Standard">
    <Attribute Name="Kind"  AttributeDataType="xs:string"><Value>Crane</Value></Attribute>
    <Attribute Name="Speed" AttributeDataType="xs:double"><Value>1</Value></Attribute>
    <Attribute Name="Cost"  AttributeDataType="xs:double" Unit="kEUR"><Value>50</Value></Attribute>
  </SystemUnitClass>
  ...
</SystemUnitClassLib>
```

| Field | Type | Rule |
|---|---|---|
| `Name` | string | unique in the lib; default catalogue: `<Kind without spaces>_Standard`, `<Kind without spaces>_Fast` |
| `Kind` | string | non-empty |
| `Speed` | double | > 0 (FR-004, FR-013) |
| `Cost` | double | ≥ 0 |

Exactly one lib named `MachineCatalogue` in a model with catalogue. In memory each class is the target of the
`baseSystemUnit` edges of its resources (R-5).

**Default catalogue** (FR-006, A-3), file `src/main/resources/catalogue/default-catalogue.aml`
(a CAEX document holding only this lib; the lifter copies the lib into the model):

| Kind | Standard: Speed / Cost | Fast: Speed / Cost |
|---|---|---|
| Stack | 1 / 20 | 1.5 / 32 |
| Crane | 1 / 50 | 1.5 / 80 |
| Stamp | 1 / 40 | 1.5 / 64 |
| Conveyor | 1 / 30 | 1.5 / 48 |
| MT Ramp | 1 / 10 | 1.5 / 16 |
| PWT Ramp | 1 / 10 | 1.5 / 16 |
| PBT Ramp | 1 / 10 | 1.5 / 16 |

Class names replace spaces by `_` (`MT_Ramp_Standard`); the `Kind` attribute keeps the space
(`MT Ramp`), so that it equals the resource name used by lifting (A-4).

### 1.2 Resource

InternalElement with RR `PPRRoleClassLib/Resource`, SRC `PMIFRoleClassLib/Node/Server`, external
interfaces `FlowIn`, `FlowOut` (`PMIFInterfaceClassLib/Arc`) and `Exec`
(`PPRInterfaceClassLib/PPRConnector`), and, in a model with catalogue, `RefBaseSystemUnitPath =
"MachineCatalogue/<Class>"` (FR-005, A-2). Its **kind** is the `Kind` of its class.

| Variant | Distinguished by |
|---|---|
| Input resource | no `AddedBySearch` attribute; never removed (a decision of the maintainer) |
| Twin (A-7, R-6) | `<Attribute Name="AddedBySearch" AttributeDataType="xs:string"><Value>{ID of the input resource it descends from}</Value></Attribute>` |

Twin structure is fixed (created only by `addTwin`): name, ID, `RefBaseSystemUnitPath`, the three
interfaces, one RR, one SRC, one `AddedBySearch` attribute — nothing else. Canonical form (A-6,
R-6): `Name = "<origin name> <n>"`, `n ≥ 2` the first free number in document order, `ID =
"IE_<name with spaces as _>"`, interface IDs `"<name with spaces as _>.FlowIn"` / `.FlowOut` /
`.Exec`.

### 1.3 Step (FR-005)

InternalElement with SRC `PMIFRoleClassLib/ServiceRequest`, child of a process element, one
interface `Resource`, linked to exactly one resource by an InternalLink `step.Resource → res.Exec`.

| Attribute | Model with catalogue | Translated model |
|---|---|---|
| `Work` (xs:double, `Unit="s"`) | required, > 0 | kept (A-5) |
| `ServiceTime` (xs:double, `Unit="s"`) | **absent** (mixed input is rejected) | `Work / Speed` (FR-011) |

### 1.4 Links

| Link | Side A | Side B | Changed by |
|---|---|---|---|
| Layout | `x.FlowOut` | `y.FlowIn` | `addTwin` (copies), `removeTwin` (deletes) |
| Step–resource | `step.Resource` | `res.Exec` | `reassignStep` (side B), `removeTwin` (side B) |
| Product–process | `product.Process` | `process.Product` | never |

### 1.5 Model kinds and validation

| Kind | Recognised by | Accepted when |
|---|---|---|
| **Public-chain model** | no `MachineCatalogue`, no step has `Work`, every step has `ServiceTime` | every resource name is a `Kind` of the default catalogue (else error naming the resource, A-4) → lifted (FR-007) |
| **Model with catalogue** | a `MachineCatalogue`, every step has `Work` and no `ServiceTime` | every resource has a path to an existing class (FR-005), no input resource carries `AddedBySearch` |
| **Mixed** (anything else) | — | rejected, naming the first offending element (edge case "Mixed input") |

Then, for both, the model with catalogue must pass the public checks: it is translated (§2 below) and run through
`aml2pmif.etl` once before the search; a public error is reported as is and no search starts
(edge case "Input rejected by the public checks").

**Lifting** (FR-007, US4): for every step, rename attribute `ServiceTime` → `Work` (value and unit
kept); add the default `MachineCatalogue`; set each resource's `RefBaseSystemUnitPath` to
`MachineCatalogue/<Kind>_Standard` with `Kind` = resource name.

## 2. Translation (FR-010…FR-013, R-7)

For every step `s` of the instance hierarchy:
`r = owner(link(s.Resource).sideB)`; `c = class(r.RefBaseSystemUnitPath)`;
`s.ServiceTime := s.Work / c.Speed`.

Errors (FR-013), detected in a first pass before any change, message names the element:

| Error | Message (contract) |
|---|---|
| step without `Work` | `step '<step>': attribute 'Work' is missing` |
| resource without class reference | `resource '<res>': no RefBaseSystemUnitPath` |
| reference to a missing class | `resource '<res>': class '<path>' not found in MachineCatalogue` |
| class without `Speed` > 0 | `class '<class>': attribute 'Speed' must be > 0` |

## 3. Rules (FR-014…FR-018) — `src/main/henshin/plant.henshin`

Parameter names in **bold** are nodes matched in the model; others are values supplied by Java
(constants and fresh tokens, R-3). Full contract: [contracts/henshin-rules.md](contracts/henshin-rules.md).

| Rule (reported as) | Henshin rules | Effect |
|---|---|---|
| `addTwin(r)` | `addTwinOfInput`, `addTwinOfTwin` | new twin `t` under r's parent: same `baseSystemUnit` class, same RR/SRC paths, interfaces with fresh IDs, marker = origin ID; multi-rules: for each link `x.FlowOut→r.FlowIn` add `x.FlowOut→t.FlowIn`, for each `r.FlowOut→y.FlowIn` add `t.FlowOut→y.FlowIn` |
| `removeTwin(t)` | `removeTwin` | `t` has a marker; `o` is the resource whose ID is the marker; multi-rules: every step link `→t.Exec` set to `→o.Exec`, every layout link touching `t` deleted; then `t` and its fixed children deleted |
| `reassignStep(s, r, r')` | `reassignStepSameClass`, `reassignStepOtherClass` | the step link `s.Resource→r.Exec` gets side B `r'.Exec`; `r ≠ r'` (injective match), same class, or different classes with equal `Kind` |
| `swapModel(r, c, c')` | `swapModel` | `r.baseSystemUnit` moves from `c` to `c'`; `c ≠ c'`, equal `Kind` |

No rule touches `Work`, `ServiceTime`, products, processes, step order or arrival rates (FR-018).

## 4. Java records (package `org.momot.plant`)

```text
Candidate
  catalogueModel: canonical model with catalogue (EMF Resource, unbound for saving)
  signature     : String                       // R-6, identity of the plant
  sequence      : List<RuleApplication>
  scores        : Scores

RuleApplication
  rule          : addTwin | removeTwin | reassignStep | swapModel
  parameters    : ordered map name → display value
                  addTwin:      resource, twin
                  removeTwin:   twin, stepsTo
                  reassignStep: step, from, to
                  swapModel:    resource, from, to   (class names)

Scores
  cost          : double (kEUR)                // FR-023, A-10
  maxUtilization: double
  capacity      : double = 1 / maxUtilization  // FR-023, FR-025
  sojourn       : double                       // weighted, FR-024
  sojournPerProduct : ordered map product → double
  utilization   : ordered map station → double // PMIF server order
  mostLoaded    : station name
  layoutViolations : int                       // FR-019
  utilizationViolation : double                // Σ max(0, U − 0.85), FR-020
  feasible      : boolean = layoutViolations == 0 && utilizationViolation == 0

Front
  start         : Candidate (lifted or given model with catalogue, empty sequence)
  models        : List<Candidate>, sorted by cost, then maxUtilization
                  // FR-034: the feasible plants, among the start and every plant the search
                  // evaluated, not dominated on (capacity, cost); equal cost and capacity: the first met

Archive (FrontBuilder.Archive, FR-034)
  members       : List<(sequence, graph)>, in the order first met
                  // fed by the search when a plant is first met (the sequence of candidates.csv);
                  // keeps a feasible plant while no plant met dominates it on (maxU, cost), nor has
                  // its maxU and cost and was met earlier; cost = cost without idle twins (A-9),
                  // read from the catalogue: no plant is evaluated again
```

### State of a candidate

```text
sequence (MOMoT) --apply--> graph of the model with catalogue --copy+canonicalize--> canonical model with catalogue
   --layout check--> [incoherent: infeasible, not transformed]
   --copy+unbind+translate--> translated (optimized) model --aml2pmif.etl--> PMIF (memory) --oracle--> Scores
first met by the search --offer--> Archive --with the start--> FrontBuilder --> front member --write--> model-NN/
```

The front is not simulated (constitution, M9): there is no confirmation entity
(FR-029 and FR-030 removed); the scores of JMT's analytic solver are final.

Names in `RuleApplication` are those of the canonical model the sequence ends in; a twin that was
added and later removed in the same sequence is shown as `"<origin name> (removed twin)"`.
