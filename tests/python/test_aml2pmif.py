# SPDX-License-Identifier: Apache-2.0
"""The AML2PMIF transformation `transformations/aml2pmif.etl` on the PPU (user story 1).

Runs through the session fixture `ppu_pmif` (conftest.py), which transforms `examples/ppu.aml`
into `pmif.xmi` with the runner; the checks read the result with lxml.
"""

import pytest
from conftest import CAEX_NS, mutate_plant
from lxml import etree

from aml2pmif import paths
from aml2pmif.runner import model_spec, run_etl, validate

XSI_TYPE = "{http://www.w3.org/2001/XMLSchema-instance}type"
PMIF_NS = "http://aml2pmif/pmif/1.0"

PPU_SERVERS = ["Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"]


@pytest.fixture(scope="module")
def qnm(ppu_pmif):
    return etree.parse(str(ppu_pmif)).getroot()


def _nodes(qnm, xsi_type):
    return [n for n in qnm.findall("nodes") if n.get(XSI_TYPE) == xsi_type]


def test_root_is_one_queuing_network_model_named_after_the_file(qnm):
    # §III-B Fig. 3: the QueuingNetworkModel is the single root; name = FileName without extension.
    assert qnm.tag == f"{{{PMIF_NS}}}QueuingNetworkModel"
    assert qnm.get("name") == "ppu"


def test_servers_in_document_order(qnm):
    # US1 scenario 1, §IV-A Resource -> Server.
    servers = _nodes(qnm, "pmif:Server")
    assert [s.get("name") for s in servers] == PPU_SERVERS
    # FCFS is the metamodel default, so EMF may omit it when serialising (A-8).
    assert all(s.get("schedulingPolicy", "FCFS") == "FCFS" for s in servers)


def test_one_source_and_one_sink(qnm):
    # A-6: one SourceNode `Source`, one SinkNode `Sink`.
    assert [n.get("name") for n in _nodes(qnm, "pmif:SourceNode")] == ["Source"]
    assert [n.get("name") for n in _nodes(qnm, "pmif:SinkNode")] == ["Sink"]


def test_node_order_source_servers_sink(qnm):
    names = [n.get("name") for n in qnm.findall("nodes")]
    assert names == ["Source", *PPU_SERVERS, "Sink"]


PPU_WORKLOADS = [("MT", 0.020), ("PWT", 0.015), ("PBT", 0.015)]


def _resolve(qnm, ref):
    # EMF same-document reference `//@<feature>.<index>`.
    assert ref.startswith("//@"), ref
    feature, index = ref[3:].split(".")
    return qnm.findall(feature)[int(index)]


def _workloads(qnm):
    workloads = qnm.findall("workloads")
    assert len(workloads) == len(PPU_WORKLOADS)
    return workloads


def test_open_workloads_in_document_order(qnm):
    # US1 scenario 2, §IV-A Product -> Workload, A-8, A-11.
    workloads = qnm.findall("workloads")
    assert [w.get("name") for w in workloads] == [name for name, _ in PPU_WORKLOADS]
    for w, (_, rate) in zip(workloads, PPU_WORKLOADS):
        assert w.get(XSI_TYPE) == "pmif:OpenWorkload"
        assert w.get("arrivalDistribution", "EXPONENTIAL") == "EXPONENTIAL"
        params = [float(p.text) for p in w.findall("arrivalParameters")]
        assert params == pytest.approx([rate], abs=1e-12)


def test_open_workloads_arrive_at_source_and_depart_at_sink(qnm):
    # A-6: every open workload arrives at Source and departs at Sink.
    for w in _workloads(qnm):
        assert _resolve(qnm, w.get("arrivesAt")).get("name") == "Source"
        assert _resolve(qnm, w.get("arrivesAt")).get(XSI_TYPE) == "pmif:SourceNode"
        assert _resolve(qnm, w.get("departsAt")).get("name") == "Sink"
        assert _resolve(qnm, w.get("departsAt")).get(XSI_TYPE) == "pmif:SinkNode"


def test_open_workloads_transit_from_source_to_first_server(qnm):
    # §IV-A Product -> Workload: one transit Source -> first server of the process, p = 1.
    for w in _workloads(qnm):
        transits = w.findall("transits")
        assert len(transits) == 1, w.get("name")
        assert _resolve(qnm, transits[0].get("target")).get("name") == "Stack"
        assert float(transits[0].get("probability")) == 1.0


# data-model.md "PPU: expected PMIF content": name -> (workload, server, V, S, {target: p}).
PPU_SERVICE_REQUESTS = {
    "MT@Stack": ("MT", "Stack", 1, 4.0, {"Crane": 1.0}),
    "MT@Crane": ("MT", "Crane", 2, 6.0, {"Stamp": 0.5, "Conveyor": 0.5}),
    "MT@Stamp": ("MT", "Stamp", 1, 10.0, {"Crane": 1.0}),
    "MT@Conveyor": ("MT", "Conveyor", 1, 8.0, {"MT Ramp": 1.0}),
    "MT@MT Ramp": ("MT", "MT Ramp", 1, 10.0, {"Sink": 1.0}),
    "PWT@Stack": ("PWT", "Stack", 1, 4.0, {"Crane": 1.0}),
    "PWT@Crane": ("PWT", "Crane", 1, 6.0, {"Conveyor": 1.0}),
    "PWT@Conveyor": ("PWT", "Conveyor", 1, 8.0, {"PWT Ramp": 1.0}),
    "PWT@PWT Ramp": ("PWT", "PWT Ramp", 1, 10.0, {"Sink": 1.0}),
    "PBT@Stack": ("PBT", "Stack", 1, 4.0, {"Crane": 1.0}),
    "PBT@Crane": ("PBT", "Crane", 1, 6.0, {"Conveyor": 1.0}),
    "PBT@Conveyor": ("PBT", "Conveyor", 1, 8.0, {"PBT Ramp": 1.0}),
    "PBT@PBT Ramp": ("PBT", "PBT Ramp", 1, 10.0, {"Sink": 1.0}),
}


def _transits(qnm, element):
    return {
        _resolve(qnm, t.get("target")).get("name"): float(t.get("probability"))
        for t in element.findall("transits")
    }


def test_service_requests_per_workload_and_server(qnm):
    # US1 scenario 3, §IV-A Process -> ServiceRequests, FR-007, FR-008, A-5.
    requests = qnm.findall("serviceRequests")
    names = [r.get("name") for r in requests]
    assert sorted(names) == sorted(PPU_SERVICE_REQUESTS)
    assert len(names) == len(set(names)) == 13
    for r in requests:
        workload, server, visits, service_time, transits = PPU_SERVICE_REQUESTS[r.get("name")]
        assert _resolve(qnm, r.get("workload")).get("name") == workload
        assert _resolve(qnm, r.get("server")).get("name") == server
        assert _resolve(qnm, r.get("server")).get(XSI_TYPE) == "pmif:Server"
        assert int(r.get("numberOfVisits")) == visits, r.get("name")
        assert float(r.get("serviceTime")) == pytest.approx(service_time, abs=1e-12)
        assert _transits(qnm, r) == pytest.approx(transits, abs=1e-12), r.get("name")


def test_transit_probabilities_sum_to_one(qnm):
    # data-model.md §2 Validation rules: per workload and node, outgoing transits sum to 1.
    # Lists, not the _transits dict: a duplicated target must not be merged away.
    for element in [*_workloads(qnm), *qnm.findall("serviceRequests")]:
        probabilities = [float(t.get("probability")) for t in element.findall("transits")]
        targets = [t.get("target") for t in element.findall("transits")]
        assert probabilities, element.get("name")
        assert len(targets) == len(set(targets)), element.get("name")
        assert all(0 < p <= 1 for p in probabilities), element.get("name")
        assert sum(probabilities) == pytest.approx(1.0, abs=1e-9), element.get("name")


# data-model.md "PPU: expected PMIF content": the 7 connectors, then Source -> first server and
# last servers -> Sink (A-6, FR-010).
PPU_ARCS = [
    ("Stack", "Crane"),
    ("Crane", "Stamp"),
    ("Stamp", "Crane"),
    ("Crane", "Conveyor"),
    ("Conveyor", "MT Ramp"),
    ("Conveyor", "PWT Ramp"),
    ("Conveyor", "PBT Ramp"),
    ("Source", "Stack"),
    ("MT Ramp", "Sink"),
    ("PWT Ramp", "Sink"),
    ("PBT Ramp", "Sink"),
]


def _arcs(qnm):
    return [
        (
            a.get("name"),
            _resolve(qnm, a.get("fromNode")).get("name"),
            _resolve(qnm, a.get("toNode")).get("name"),
        )
        for a in qnm.findall("arcs")
    ]


def test_arcs_are_connectors_plus_source_and_sink_arcs(qnm):
    # US1 scenario 4, §IV-A Connector -> Arc, A-3, A-6, FR-010.
    arcs = _arcs(qnm)
    assert sorted((f, t) for _, f, t in arcs) == sorted(PPU_ARCS)
    assert len(arcs) == 11
    for name, f, t in arcs:
        assert name == f"{f}->{t}"


def test_every_transit_has_an_arc(qnm):
    # data-model.md §2 Validation rules: for every transit n -> t an Arc n -> t exists.
    arcs = {(f, t) for _, f, t in _arcs(qnm)}
    transits = []
    for w in _workloads(qnm):
        origin = _resolve(qnm, w.get("arrivesAt")).get("name")
        for target in _transits(qnm, w):
            transits.append((origin, target))
    for r in qnm.findall("serviceRequests"):
        server = _resolve(qnm, r.get("server")).get("name")
        for target in _transits(qnm, r):
            transits.append((server, target))
    assert transits
    missing = [t for t in transits if t not in arcs]
    assert not missing


def test_pmif_model_validates(ppu_pmif, tmp_path):
    result = validate(ppu_pmif, paths.PMIF_ECORE, tmp_path / "java-tmp")
    assert result.stdout.strip() == "OK"


# Elements with a PPR role and no PMIF role, added to the PPU: (name, PPR role).
PPR_ONLY = [("Buffer", "Resource"), ("Spare", "Product"), ("Rework_Process", "Process")]


def _add_ppr_only_elements(root):
    ppu = next(e for e in root.iter(f"{{{CAEX_NS}}}InternalElement") if e.get("Name") == "PPU")
    # Before the links: CAEX 3.0 orders InternalElement children before InternalLink.
    position = next(
        (i for i, child in enumerate(ppu) if child.tag == f"{{{CAEX_NS}}}InternalLink"), len(ppu)
    )
    for offset, (name, role) in enumerate(PPR_ONLY):
        element = etree.Element(f"{{{CAEX_NS}}}InternalElement", Name=name, ID=f"IE_{name}")
        etree.SubElement(
            element, f"{{{CAEX_NS}}}RoleRequirements", RefBaseRoleClassPath=f"PPRRoleClassLib/{role}"
        )
        if role == "Resource":
            # The same PPR role listed twice still yields one warning (CAEX 3.0 orders
            # SupportedRoleClass before RoleRequirements).
            supported = etree.Element(
                f"{{{CAEX_NS}}}SupportedRoleClass", RefRoleClassPath=f"PPRRoleClassLib/{role}"
            )
            element.insert(0, supported)
        ppu.insert(position + offset, element)


def test_ppr_role_without_pmif_role_is_ignored_with_a_warning(runner_jar, tmp_path):
    # §IV-D Listing 1 (only PMIF roles drive the mapping), contracts/plant-model.md §Errors.
    plant = mutate_plant(tmp_path, _add_ppr_only_elements)
    out = tmp_path / "out"
    pmif = out / paths.PMIF_XMI
    result = run_etl(
        paths.TRANSFORMATIONS / "aml2pmif.etl",
        [model_spec("CAEX", "emf", plant, paths.CAEX_ECORE)],
        [model_spec("PMIF", "emf", pmif, paths.PMIF_ECORE)],
        None,
        out / "java-tmp",
    )
    assert result.returncode == 0
    warnings = [line for line in result.stderr.splitlines() if line.startswith("WARNING:")]
    # Exactly these: the PPU's own elements all carry a PMIF role, so they yield no warning.
    assert warnings == [
        f"WARNING: element '{name}' has PPR role '{role}' but no PMIF role; ignored"
        for name, role in PPR_ONLY
    ]
    assert not any(line.startswith("ERROR:") for line in result.stderr.splitlines())
    # The elements are ignored: the PMIF model is that of the unmodified PPU.
    model = etree.parse(str(pmif)).getroot()
    assert [s.get("name") for s in _nodes(model, "pmif:Server")] == PPU_SERVERS
    assert [w.get("name") for w in model.findall("workloads")] == [n for n, _ in PPU_WORKLOADS]
    assert len(model.findall("serviceRequests")) == 13
    assert len(model.findall("arcs")) == 11
    assert validate(pmif, paths.PMIF_ECORE, out / "java-tmp").stdout.strip() == "OK"
