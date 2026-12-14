# SPDX-License-Identifier: Apache-2.0
"""The PPU plant model `examples/ppu.aml` follows contracts/plant-model.md (task T004).

Reads the file with lxml only (no runner). Expected values: spec.md "PPU example: values"
(A-9, A-10) and the PPU layout of contracts/plant-model.md.
"""

from pathlib import Path

import pytest
from lxml import etree

REPO_ROOT = Path(__file__).resolve().parents[2]
PPU = REPO_ROOT / "examples" / "ppu.aml"

CAEX_NS = "http://www.dke.de/CAEX/300"
NS = {"c": CAEX_NS}

RESOURCES = ["Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"]

ARRIVAL_RATES = {"MT": "0.020", "PWT": "0.015", "PBT": "0.015"}

# process name -> (product, [(step name, resource, ServiceTime), ...])  (A-10)
PROCESSES = {
    "MT_Process": (
        "MT",
        [
            ("MT_S1", "Stack", 4.0),
            ("MT_S2", "Crane", 6.0),
            ("MT_S3", "Stamp", 10.0),
            ("MT_S4", "Crane", 6.0),
            ("MT_S5", "Conveyor", 8.0),
            ("MT_S6", "MT Ramp", 10.0),
        ],
    ),
    "PWT_Process": (
        "PWT",
        [
            ("PWT_S1", "Stack", 4.0),
            ("PWT_S2", "Crane", 6.0),
            ("PWT_S3", "Conveyor", 8.0),
            ("PWT_S4", "PWT Ramp", 10.0),
        ],
    ),
    "PBT_Process": (
        "PBT",
        [
            ("PBT_S1", "Stack", 4.0),
            ("PBT_S2", "Crane", 6.0),
            ("PBT_S3", "Conveyor", 8.0),
            ("PBT_S4", "PBT Ramp", 10.0),
        ],
    ),
}

CONNECTORS = [
    ("Stack", "Crane"),
    ("Crane", "Stamp"),
    ("Stamp", "Crane"),
    ("Crane", "Conveyor"),
    ("Conveyor", "MT Ramp"),
    ("Conveyor", "PWT Ramp"),
    ("Conveyor", "PBT Ramp"),
]

PMIF_ROLE_TREE = {
    "QueuingNetworkModel": {},
    "Workload": {"OpenWorkload": {}, "ClosedWorkload": {}},
    "Node": {"Server": {}, "NonServerNode": {"SourceNode": {}, "SinkNode": {}}},
    "Arc": {},
    "ServiceRequest": {},
}


@pytest.fixture(scope="module")
def doc():
    return etree.parse(str(PPU))


@pytest.fixture(scope="module")
def root(doc):
    return doc.getroot()


@pytest.fixture(scope="module")
def ppu(root):
    found = root.xpath("c:InstanceHierarchy/c:InternalElement[@Name='PPU']", namespaces=NS)
    assert len(found) == 1
    return found[0]


def _q(tag):
    return f"{{{CAEX_NS}}}{tag}"


def _children(elem, tag):
    return [child for child in elem if child.tag == _q(tag)]


def _named_child(elem, tag, name):
    found = [child for child in _children(elem, tag) if child.get("Name") == name]
    assert len(found) == 1, f"expected one {tag} named {name!r} under {elem.get('Name')!r}"
    return found[0]


def _class_tree(elem, tag):
    return {child.get("Name"): _class_tree(child, tag) for child in _children(elem, tag)}


def _lib(root, tag, name):
    return _named_child(root, tag, name)


def _pmif_role(elem):
    return [s.get("RefRoleClassPath") for s in _children(elem, "SupportedRoleClass")]


def _ppr_role(elem):
    return [r.get("RefBaseRoleClassPath") for r in _children(elem, "RoleRequirements")]


def _attribute(elem, name):
    attr = _named_child(elem, "Attribute", name)
    values = _children(attr, "Value")
    assert len(values) == 1
    return attr, values[0].text


def _interface(elem, name):
    return _named_child(elem, "ExternalInterface", name)


def _all_interfaces(root):
    return root.xpath("//c:InstanceHierarchy//c:ExternalInterface", namespaces=NS)


def _links(ppu):
    return _children(ppu, "InternalLink")


def _owner_by_id(root):
    owners = {}
    for iface in _all_interfaces(root):
        owners[iface.get("ID")] = iface.getparent().get("Name")
    return owners


def test_document_header(root):
    assert root.tag == _q("CAEXFile")
    assert root.get("SchemaVersion") == "3.0"
    assert root.get("FileName") == "ppu.aml"
    assert len(_children(root, "SourceDocumentInformation")) >= 1


def test_leading_comment_states_indicative_values(doc):
    first = doc.getroot().getprevious()
    while first is not None and first.getprevious() is not None:
        first = first.getprevious()
    assert first is not None and first.tag is etree.Comment
    text = " ".join(first.text.split())
    assert "indicative" in text
    assert "A-9" in text


def test_role_class_libraries(root):
    ppr = _lib(root, "RoleClassLib", "PPRRoleClassLib")
    assert _class_tree(ppr, "RoleClass") == {"Resource": {}, "Product": {}, "Process": {}}
    pmif = _lib(root, "RoleClassLib", "PMIFRoleClassLib")
    assert _class_tree(pmif, "RoleClass") == {**PMIF_ROLE_TREE, "Process": {}}


def test_interface_class_libraries(root):
    ppr = _lib(root, "InterfaceClassLib", "PPRInterfaceClassLib")
    assert _class_tree(ppr, "InterfaceClass") == {"PPRConnector": {}}
    pmif = _lib(root, "InterfaceClassLib", "PMIFInterfaceClassLib")
    assert _class_tree(pmif, "InterfaceClass") == PMIF_ROLE_TREE


def test_resources_in_order_with_roles(ppu):
    elements = _children(ppu, "InternalElement")
    resources = [e for e in elements if _pmif_role(e) == ["PMIFRoleClassLib/Node/Server"]]
    assert [e.get("Name") for e in resources] == RESOURCES
    assert [e.get("Name") for e in elements[: len(RESOURCES)]] == RESOURCES
    for res in resources:
        assert _ppr_role(res) == ["PPRRoleClassLib/Resource"]
        assert _interface(res, "FlowOut").get("RefBaseClassPath") == "PMIFInterfaceClassLib/Arc"
        assert _interface(res, "FlowIn").get("RefBaseClassPath") == "PMIFInterfaceClassLib/Arc"
        assert (
            _interface(res, "Exec").get("RefBaseClassPath") == "PPRInterfaceClassLib/PPRConnector"
        )


def test_ppu_root_has_no_role(ppu):
    assert _pmif_role(ppu) == []
    assert _ppr_role(ppu) == []


def test_products_with_arrival_rates(ppu):
    products = [
        e
        for e in _children(ppu, "InternalElement")
        if _pmif_role(e) == ["PMIFRoleClassLib/Workload/OpenWorkload"]
    ]
    assert [e.get("Name") for e in products] == list(ARRIVAL_RATES)
    for prod in products:
        assert _ppr_role(prod) == ["PPRRoleClassLib/Product"]
        attr, value = _attribute(prod, "ArrivalRate")
        assert value == ARRIVAL_RATES[prod.get("Name")]
        assert attr.get("Unit") == "1/s"
        assert attr.get("AttributeDataType") == "xs:double"
        assert (
            _interface(prod, "Process").get("RefBaseClassPath")
            == "PPRInterfaceClassLib/PPRConnector"
        )


def _link_pairs(root, ppu):
    owners = _owner_by_id(root)
    return [
        (owners.get(link.get("RefPartnerSideA")), owners.get(link.get("RefPartnerSideB")))
        for link in _links(ppu)
    ]


def test_processes_steps_and_service_times(root, ppu):
    processes = [
        e
        for e in _children(ppu, "InternalElement")
        if _pmif_role(e) == ["PMIFRoleClassLib/Process"]
    ]
    assert [e.get("Name") for e in processes] == list(PROCESSES)
    pairs = set(_link_pairs(root, ppu))
    for proc in processes:
        product, expected_steps = PROCESSES[proc.get("Name")]
        assert _ppr_role(proc) == ["PPRRoleClassLib/Process"]
        assert (
            _interface(proc, "Product").get("RefBaseClassPath")
            == "PPRInterfaceClassLib/PPRConnector"
        )
        # one link per product-process pair (A-2), in either direction
        assert (product, proc.get("Name")) in pairs or (proc.get("Name"), product) in pairs
        steps = _children(proc, "InternalElement")
        assert [s.get("Name") for s in steps] == [name for name, _, _ in expected_steps]
        for step, (name, resource, service_time) in zip(steps, expected_steps):
            assert _pmif_role(step) == ["PMIFRoleClassLib/ServiceRequest"]
            assert _ppr_role(step) == []
            attr, value = _attribute(step, "ServiceTime")
            assert float(value) == service_time
            assert attr.get("Unit") == "s"
            assert attr.get("AttributeDataType") == "xs:double"
            assert (
                _interface(step, "Resource").get("RefBaseClassPath")
                == "PPRInterfaceClassLib/PPRConnector"
            )
            # step -> resource link to the resource's Exec interface (A-2)
            linked = [
                link
                for link in _links(ppu)
                if _interface(step, "Resource").get("ID")
                in (link.get("RefPartnerSideA"), link.get("RefPartnerSideB"))
            ]
            assert len(linked) == 1
            other = {linked[0].get("RefPartnerSideA"), linked[0].get("RefPartnerSideB")} - {
                _interface(step, "Resource").get("ID")
            }
            res = _named_child(ppu, "InternalElement", resource)
            assert other == {_interface(res, "Exec").get("ID")}


def test_connectors_with_direction(ppu):
    flow = {}
    for res_name in RESOURCES:
        res = _named_child(ppu, "InternalElement", res_name)
        flow[_interface(res, "FlowOut").get("ID")] = ("out", res_name)
        flow[_interface(res, "FlowIn").get("ID")] = ("in", res_name)
    connectors = []
    for link in _links(ppu):
        side_a = flow.get(link.get("RefPartnerSideA"))
        side_b = flow.get(link.get("RefPartnerSideB"))
        if side_a is None and side_b is None:
            continue
        # A-3: side A is the source's FlowOut, side B the target's FlowIn
        assert side_a is not None and side_a[0] == "out", link.get("Name")
        assert side_b is not None and side_b[0] == "in", link.get("Name")
        connectors.append((side_a[1], side_b[1]))
    assert connectors == CONNECTORS


def test_links_owned_by_ppu_only(root, ppu):
    all_links = root.xpath("//c:InternalLink", namespaces=NS)
    assert all_links == _links(ppu)
    # 7 connectors + 3 product-process links + 14 step-resource links
    assert len(all_links) == 7 + 3 + 14


def test_interface_ids_unique_and_links_resolve(root, ppu):
    ids = [e.get("ID") for e in root.iter() if isinstance(e.tag, str) and e.get("ID")]
    assert len(ids) == len(set(ids)), "IDs must be document-unique"
    interface_ids = {iface.get("ID") for iface in _all_interfaces(root)}
    assert all(iface.get("ID") for iface in _all_interfaces(root))
    for link in _links(ppu):
        assert link.get("Name")
        for side in ("RefPartnerSideA", "RefPartnerSideB"):
            assert link.get(side) in interface_ids, f"{link.get('Name')}: {side}"
