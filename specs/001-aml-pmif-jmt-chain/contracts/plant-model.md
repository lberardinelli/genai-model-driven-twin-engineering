# Contract: plant model conventions (input of `aml2pmif`)

What a CAEX 3.0 document must contain for the `aml2pmif` step, and how `examples/ppu.aml` is
written. Refines spec assumptions A-1, A-2, A-3, A-11 (the spec leaves the names to the plan).

## Document

- XML namespace `http://www.dke.de/CAEX/300` (the `nsURI` of `inputs/CAEX30.ecore`), root
  `CAEXFile` with `SchemaVersion="3.0"` and `FileName="<file name>"`.
- Loaded by EMF with ExtendedMetaData (research R-3), so XML names are the CAEX ones
  (`InternalElement`, `Name`, `ID`, `RefPartnerSideA`, ...).

## Libraries (FR-002)

```text
RoleClassLib  PPRRoleClassLib      : Resource, Product, Process
RoleClassLib  PMIFRoleClassLib     : QueuingNetworkModel, Workload{OpenWorkload, ClosedWorkload},
                                     Node{Server, NonServerNode{SourceNode, SinkNode}},
                                     Arc, ServiceRequest, Process   (Process: grouping role, A-1)
InterfaceClassLib PPRInterfaceClassLib  : PPRConnector
InterfaceClassLib PMIFInterfaceClassLib : one interface class per PMIF metaclass, same names/nesting
```

Role paths are `/`-separated from the library name, e.g. `PMIFRoleClassLib/Node/Server`,
`PMIFRoleClassLib/Workload/OpenWorkload`, `PPRRoleClassLib/Resource`.

## Roles on internal elements (A-1, FR-004)

| Element kind | RoleRequirements (PPR) | SupportedRoleClass (PMIF) |
|---|---|---|
| Resource (Stack, Crane, …) | `PPRRoleClassLib/Resource` | `PMIFRoleClassLib/Node/Server` |
| Product (MT, PWT, PBT) | `PPRRoleClassLib/Product` | `PMIFRoleClassLib/Workload/OpenWorkload` |
| Process (MT_Process, …) | `PPRRoleClassLib/Process` | `PMIFRoleClassLib/Process` |
| Process step (child of a process) | — | `PMIFRoleClassLib/ServiceRequest` |

A role matches by the last path segment, provided the path starts with `PMIFRoleClassLib/`.

## Attributes (A-11)

| On | Name | Unit | AttributeDataType | Value |
|---|---|---|---|---|
| product (role `OpenWorkload`) | `ArrivalRate` | `1/s` | `xs:double` | decimal > 0 |
| process step (role `ServiceRequest`) | `ServiceTime` | `s` | `xs:double` | decimal > 0 |

## Interfaces and links (A-2, A-3)

- Every external interface has a document-unique `ID`. Internal links refer to interfaces by
  `ID` in `RefPartnerSideA` / `RefPartnerSideB`.
- Resources: interfaces `FlowOut`, `FlowIn` (class `PMIFInterfaceClassLib/Arc`) and `Exec`
  (class `PPRInterfaceClassLib/PPRConnector`). Connector Stack→Crane:
  `RefPartnerSideA = <Stack FlowOut ID>`, `RefPartnerSideB = <Crane FlowIn ID>` (direction A→B, A-3).
- Product interface `Process`, process interface `Product` (both `PPRConnector`): one link per
  product–process pair.
- Process step interface `Resource` (`PPRConnector`), linked to the resource's `Exec`.
- All internal links of the PPU are owned by the root internal element `PPU`; the mapping
  collects `InternalLink.all`, so the owner does not matter.

## PPU layout (`examples/ppu.aml`)

```text
InstanceHierarchy "PPU_InstanceHierarchy"
└── InternalElement "PPU"   (no role; owns all internal links)
    ├── Stack, Crane, Stamp, Conveyor, MT Ramp, PWT Ramp, PBT Ramp        (resources, this order)
    ├── MT (ArrivalRate 0.020), PWT (0.015), PBT (0.015)                   (products)
    ├── MT_Process:  MT_S1 Stack 4, MT_S2 Crane 6, MT_S3 Stamp 10,
    │                MT_S4 Crane 6, MT_S5 Conveyor 8, MT_S6 MT Ramp 10      (A-10)
    ├── PWT_Process: PWT_S1 Stack 4, PWT_S2 Crane 6, PWT_S3 Conveyor 8, PWT_S4 PWT Ramp 10
    └── PBT_Process: PBT_S1 Stack 4, PBT_S2 Crane 6, PBT_S3 Conveyor 8, PBT_S4 PBT Ramp 10
Connectors: Stack→Crane, Crane→Stamp, Stamp→Crane, Crane→Conveyor, Conveyor→MT Ramp,
            Conveyor→PWT Ramp, Conveyor→PBT Ramp
```

The file starts with an XML comment stating that all numbers are indicative values chosen by the
spec (A-9), not data from the paper.

## Errors

`aml2pmif` fails (runner exit 1, chain exit 1, step `aml2pmif`) with these causes; each is an
automated test in `tests/python/test_aml2pmif_errors.py` on a mutated copy of the PPU (SC-004):

| # | Condition | Message contains |
|---|---|---|
| E1 | file is not well-formed XML | file name and parser message |
| E2 | root is not a CAEX 3.0 `CAEXFile` or `SchemaVersion` ≠ `3.0` | file name, `CAEX 3.0`, found version |
| E3 | no element with role `Server` | `no element with PMIF role 'Server'` |
| E4 | no element with role `OpenWorkload` | `no element with PMIF role 'OpenWorkload'` |
| E5 | element with an unsupported PMIF role (`ClosedWorkload`, `SourceNode`, `SinkNode`, `Arc`, `QueuingNetworkModel`, `Workload`, `Node`, `NonServerNode`) | element name, role, `only open workloads are supported` for `ClosedWorkload` |
| E6 | duplicate server or workload name (or a server named `Source`/`Sink`) | the duplicated name |
| E7 | `ArrivalRate`/`ServiceTime` missing, non-numeric or ≤ 0 | element name and attribute name |
| E8 | product without a linked process, or process with no steps | product name |
| E9 | process step linked to no element, or to an element that is not a Server | step name |
| E10 | two consecutive steps on servers with no connector between them | workload name and both server names |
| E11 | an internal link side references an unknown interface ID | link name and the ID |

Warning (not an error): an element with a PPR role (`Resource`, `Product`, `Process`) and no PMIF
role → `WARNING: element '<name>' has PPR role '<role>' but no PMIF role; ignored`, in stderr and
`run.log`.
