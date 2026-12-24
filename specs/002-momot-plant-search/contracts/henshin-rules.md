# Contract: the Henshin rules (`src/main/henshin/plant.henshin`)

The rules of the spec (FR-014…FR-018), as Henshin 1.8.1 rules on the CAEX 3.0 metamodel
(`http://www.dke.de/CAEX/300`, the in-memory `EPackage` loaded by the public `Metamodels`, R-4).
Design constraints: no script expressions, only parameters (R-3); the resource → class relation is
the edge `InternalElement.baseSystemUnit` (R-5); twins carry the `AddedBySearch` marker whose value
is the origin's ID (R-6).

## Shared conventions

- **Constant parameters** (value fixed by Java, the same for every application): `RR_RESOURCE =
  "PPRRoleClassLib/Resource"`, `SRC_SERVER = "PMIFRoleClassLib/Node/Server"`, `SRC_STEP =
  "PMIFRoleClassLib/ServiceRequest"`, `FLOW_IN = "FlowIn"`, `FLOW_OUT = "FlowOut"`, `EXEC =
  "Exec"`, `KIND = "Kind"`, `MARKER = "AddedBySearch"`, `ARC = "PMIFInterfaceClassLib/Arc"`,
  `CONNECTOR = "PPRInterfaceClassLib/PPRConnector"`, `XS_STRING = "xs:string"`.
- **Fresh parameters** (a new value per application, from `FreshTokens`): `tName`, `tId`, `inId`,
  `outId`, `execId`, link name `lName` (one per application: every link the application creates,
  multi-rules included, gets it; `Canonicalizer` gives the public link names, R-6).
- **"Resource" pattern** `R(r)`: InternalElement `r` with a RoleRequirements child
  (`refBaseRoleClassPath = RR_RESOURCE`), a SupportedRoleClass child (`refRoleClassPath =
  SRC_SERVER`) and an `externalInterface` child named `EXEC` with `iD = rExec`; where layout matters
  also `FLOW_IN` (`iD = rIn`) and `FLOW_OUT` (`iD = rOut`).
- **"Twin" pattern** `T(t, origin)`: `R(t)` plus an `attribute` child named `MARKER` with `value =
  origin`. **"Input" pattern**: `R(r)` plus a NAC "has an attribute named `MARKER`".
- Every rule has `checkDangling = true` and `injectiveMatching = true`. Exception: the multi-rules
  of `removeTwin` have `checkDangling = false`, because they share interface nodes that the kernel
  deletes. Henshin would otherwise treat the container edge from `t`, which only the kernel has, as
  dangling and find no multi-match. The kernel's own dangling check still covers all of `t`.

## Rules

### `addTwinOfInput(r)` / `addTwinOfTwin(r)` → reported `addTwin(r)` (FR-014)

| | LHS (preserved) | RHS (created) |
|---|---|---|
| kernel | parent `p` —internalElement→ `r` with `R(r)` incl. `rIn`, `rOut`; `r —baseSystemUnit→ c`; *OfInput*: NAC marker on `r`, `origin := r.iD`; *OfTwin*: `T(r, origin)` | `t` under `p` with `name = tName`, `iD = tId`, `t —baseSystemUnit→ c`; RR (`RR_RESOURCE`), SRC (`SRC_SERVER`); interfaces `FLOW_IN`/`inId`/`ARC`, `FLOW_OUT`/`outId`/`ARC`, `EXEC`/`execId`/`CONNECTOR`; attribute `MARKER` (`XS_STRING`) with `value = origin` |
| multi `copyIn` (∀) | link `l` under `p` with `refPartnerSideB = rIn`, `refPartnerSideA = a` | link under `p`: `name = lName`, `A = a`, `B = inId` |
| multi `copyOut` (∀) | link `l` under `p` with `refPartnerSideA = rOut`, `refPartnerSideB = b` | link under `p`: `name = lName`, `A = outId`, `B = b` |

No step link is created: the twin runs nothing until `reassignStep` (US5 scenario 1).

### `removeTwin(t)` (FR-015)

| | LHS | Effect |
|---|---|---|
| kernel | `T(t, origin)` under `p` with `tIn`, `tOut`, `tExec`; resource `o` with `iD = origin` and its `EXEC` interface `oExec` | delete `t`, its three interfaces, RR, SRC and marker attribute |
| multi `moveSteps` (∀) | link with `refPartnerSideB = tExec` | set `refPartnerSideB = oExec` |
| multi `dropIn` (∀) | link with `refPartnerSideB = tIn` | delete link |
| multi `dropOut` (∀) | link with `refPartnerSideA = tOut` | delete link |

Never applies to an input resource (no marker, US5 scenario 3).

### `reassignStepSameClass(s, r, r2)` / `reassignStepOtherClass(s, r, r2)` → reported `reassignStep` (FR-016)

| | LHS | Effect |
|---|---|---|
| both | step `s` with SRC `SRC_STEP` and interface `Resource` (`iD = sRes`); link `l` with `A = sRes`, `B = rExec`; `R(r)`, `R(r2)` (`r ≠ r2` by injectivity), `r2Exec` | set `l.refPartnerSideB = r2Exec` |
| *SameClass* | `r —baseSystemUnit→ c ←baseSystemUnit— r2` | |
| *OtherClass* | `r → c1`, `r2 → c2`, `c1`, `c2` each with attribute `KIND` of `value = k` (same parameter) | |

Does not apply between resources of different kinds (US5 scenario 4).

### `swapModel(r, c, c2)` (FR-017)

| LHS | Effect |
|---|---|
| `R(r)`; `r —baseSystemUnit→ c`; class `c2 ≠ c` (injectivity); `c`, `c2` each with attribute `KIND`, `value = k` | delete edge `r → c`, create edge `r → c2` |

No step is touched (US5 scenario 5).

## Guarantees checked by tests (US5)

| Test | Rule | Asserted |
|---|---|---|
| `AddTwinTest` | `addTwin(Crane)` on the lifted PPU | new resource, same class, own interfaces with new IDs, roles, marker = `IE_Crane`; links `Stack→t`, `Stamp→t`, `t→Stamp`, `t→Conveyor`; no step on it; after canonicalisation named `Crane 2`; `aml2pmif.etl` accepts it (R-16) |
| `AddTwinTest` | `addTwin(Crane 2)` | twin of twin: same links as Crane, marker = `IE_Crane`, named `Crane 3` |
| `RemoveTwinTest` | `removeTwin(Crane 2)` with `MT_S4` on it | twin, interfaces, links gone; `MT_S4` on `Crane`; does not match `Crane` |
| `ReassignStepTest` | `reassignStep(MT_S4, Crane, Crane 2)` | link side B = twin's Exec; no match to `Stamp`; works after `swapModel` of the twin (other class, same kind) |
| `SwapModelTest` | `swapModel(Crane, Crane_Standard, Crane_Fast)` | edge moved; `Work` and step links unchanged; no match to `Conveyor_Fast` |
| `RulesInvariantTest` | every rule on the lifted PPU | `Work`, products, processes, step order, arrival rates unchanged (FR-018) |
