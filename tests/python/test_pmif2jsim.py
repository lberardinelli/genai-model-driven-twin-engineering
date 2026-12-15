# SPDX-License-Identifier: Apache-2.0
"""PMIF2JSIM: PMIF model -> JMT 1.5.0 simulation model (task T023, contracts/jsim-model.md).

Single-class case: the hand-written M/M/1 PMIF model `tests/fixtures/pmif/mm1.xmi` becomes a JMT
model valid against `SIMmodeldefinition.xsd` with the same node, class, measure and connection
names and section class names as the verified skeleton `tests/fixtures/jmt/mm1.jsim`.

Multi-class case (task T024): `two-class.xmi` and the PPU PMIF model; every per-class array
parameter lists every class, unvisited servers get rate 1.0 and RandomStrategy, routing is
EmpiricalStrategy from the PMIF transits, `numberOfVisits` is 1 (A-5).
"""

from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import paths
from aml2pmif.jsim_check import validate_jsim
from aml2pmif.runner import model_spec, run_etl

FIXTURES = paths.REPO_ROOT / "tests" / "fixtures"
MM1_PMIF = FIXTURES / "pmif" / "mm1.xmi"
MM1_JSIM = FIXTURES / "jmt" / "mm1.jsim"
PMIF2JSIM = paths.TRANSFORMATIONS / "pmif2jsim.etl"
XSI = "http://www.w3.org/2001/XMLSchema-instance"


def pmif2jsim(pmif: Path, out: Path, seed: str = "42") -> Path:
    """Runs `pmif2jsim.etl` on `pmif` into `out/jmt-model.jsim` (contracts/runner-cli.md)."""
    out.mkdir(parents=True, exist_ok=True)
    jsim = out / paths.JSIM
    run_etl(
        PMIF2JSIM,
        [model_spec("PMIF", "emf", pmif, paths.PMIF_ECORE)],
        [model_spec("JSIM", "xml", jsim)],
        {"seed": seed},
        out / "java-tmp",
    )
    return jsim


@pytest.fixture(scope="module")
def mm1_jsim(runner_jar, tmp_path_factory) -> Path:
    return pmif2jsim(MM1_PMIF, tmp_path_factory.mktemp("mm1-jsim"))


def _root(path: Path) -> etree._Element:
    return etree.parse(str(path)).getroot()


def _names(root, tag, attribute="name"):
    return [e.get(attribute) for e in root.findall(tag)]


def _sections(root):
    return {n.get("name"): [s.get("className") for s in n.findall("section")]
            for n in root.findall("node")}


def _lambda(node, section):
    value = node.find(f"section[@className='{section}']//subParameter[@name='lambda']/value")
    return float(value.text)


def test_mm1_is_xsd_valid(mm1_jsim):
    validate_jsim(mm1_jsim)


def test_mm1_root_attributes(mm1_jsim):
    root = _root(mm1_jsim)
    assert root.tag == "sim"
    assert root.get(f"{{{XSI}}}noNamespaceSchemaLocation") == "SIMmodeldefinition.xsd"
    assert root.get("name") == "mm1"
    assert root.get("seed") == "42"
    assert root.get("maxSamples") == "1000000"
    assert root.get("disableStatisticStop") == "false"


def test_mm1_names_match_the_verified_skeleton(mm1_jsim):
    got, want = _root(mm1_jsim), _root(MM1_JSIM)
    assert _names(got, "userClass") == _names(want, "userClass") == ["C1"]
    assert _names(got, "node") == _names(want, "node") == ["Source", "Q1", "Sink"]
    assert _names(got, "measure") == _names(want, "measure") == ["Q1_U", "Q1_X", "Q1_R"]
    assert [(c.get("source"), c.get("target")) for c in got.findall("connection")] == \
        [(c.get("source"), c.get("target")) for c in want.findall("connection")]
    assert _sections(got) == _sections(want)


def test_mm1_children_in_xsd_order(mm1_jsim):
    tags = [child.tag for child in _root(mm1_jsim) if isinstance(child.tag, str)]
    assert tags == ["userClass", "node", "node", "node",
                    "measure", "measure", "measure", "connection", "connection"]


def test_mm1_class_and_measures_match_the_skeleton(mm1_jsim):
    got, want = _root(mm1_jsim), _root(MM1_JSIM)
    assert dict(got.find("userClass").attrib) == dict(want.find("userClass").attrib)
    assert [dict(m.attrib) for m in got.findall("measure")] == \
        [dict(m.attrib) for m in want.findall("measure")]


def test_mm1_rates_and_routing(mm1_jsim):
    root = _root(mm1_jsim)
    source = root.find("node[@name='Source']")
    q1 = root.find("node[@name='Q1']")
    assert _lambda(source, "RandomSource") == pytest.approx(0.5)  # λ (A-8)
    assert _lambda(q1, "Server") == pytest.approx(1.0)  # 1 / S
    for node in (source, q1):
        for parameter in node.iter("parameter"):
            if parameter.get("array") == "true":
                assert [r.text for r in parameter.findall("refClass")] == ["C1"]
    for node, target in ((source, "Q1"), (q1, "Sink")):  # Workload / ServiceRequest transits
        entries = node.findall(".//subParameter[@name='EmpiricalEntry']")
        assert [(e.find("subParameter[@name='stationName']/value").text,
                 float(e.find("subParameter[@name='probability']/value").text))
                for e in entries] == [(target, 1.0)]
    visits = q1.find(".//parameter[@name='numberOfVisits']/subParameter/value")
    assert visits.text == "1"  # A-5


def test_server_not_visited_gets_rate_one_and_random_routing(runner_jar, tmp_path):
    # mm1 plus a Server Q2 (after Sink, so the //@nodes.N references stay valid) that no
    # ServiceRequest names: contracts/jsim-model.md, rate 1.0 and RandomStrategy.
    text = MM1_PMIF.read_text(encoding="utf-8").replace(
        '<nodes xsi:type="pmif:SinkNode" name="Sink"/>',
        '<nodes xsi:type="pmif:SinkNode" name="Sink"/>\n'
        '  <nodes xsi:type="pmif:Server" name="Q2" schedulingPolicy="FCFS"/>')
    assert "Q2" in text
    pmif = tmp_path / "unvisited.xmi"
    pmif.write_text(text, encoding="utf-8")
    jsim = pmif2jsim(pmif, tmp_path / "out")
    validate_jsim(jsim)
    q2 = _root(jsim).find("node[@name='Q2']")
    assert _lambda(q2, "Server") == pytest.approx(1.0)
    routing = q2.find("section[@className='Router']/parameter/subParameter")
    assert routing.get("classPath") == "jmt.engine.NetStrategies.RoutingStrategies.RandomStrategy"


def test_seed_param_is_recorded(runner_jar, tmp_path):
    assert _root(pmif2jsim(MM1_PMIF, tmp_path, seed="7")).get("seed") == "7"


# --- Multiple classes and probabilistic routing (task T024, US3 scenarios 1 and 2) ---

TWO_CLASS_PMIF = FIXTURES / "pmif" / "two-class.xmi"
PPU_SERVERS = ["Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"]
PPU_CLASSES = ["MT", "PWT", "PBT"]
# One connection per PMIF Arc, in PMIF arc order (data-model.md "PPU: expected PMIF content").
PPU_CONNECTIONS = [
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


@pytest.fixture(scope="module")
def two_class_jsim(runner_jar, tmp_path_factory) -> Path:
    return pmif2jsim(TWO_CLASS_PMIF, tmp_path_factory.mktemp("two-class-jsim"))


@pytest.fixture(scope="module")
def ppu_jsim(ppu_pmif, tmp_path_factory) -> Path:
    return pmif2jsim(ppu_pmif, tmp_path_factory.mktemp("ppu-jsim"))


def _per_class(node, section, parameter):
    """The (refClass, subParameter) pairs of an `array="true"` parameter, in document order (R-5)."""
    p = node.find(f"section[@className='{section}']/parameter[@name='{parameter}']")
    assert p is not None, (node.get("name"), section, parameter)
    children = [c for c in p if isinstance(c.tag, str)]
    assert [c.tag for c in children] == ["refClass", "subParameter"] * (len(children) // 2)
    return [(children[i].text, children[i + 1]) for i in range(0, len(children), 2)]


def _rates(node, section):
    return {c: float(s.find(".//subParameter[@name='lambda']/value").text)
            for c, s in _per_class(node, section, "ServiceStrategy")}


def _routing(node):
    """Per class: RandomStrategy -> None, EmpiricalStrategy -> {stationName: probability}."""
    result = {}
    for c, s in _per_class(node, "Router", "RoutingStrategy"):
        if s.get("classPath").endswith("RandomStrategy"):
            result[c] = None
        else:
            assert s.get("classPath") == "jmt.engine.NetStrategies.RoutingStrategies.EmpiricalStrategy"
            result[c] = {e.find("subParameter[@name='stationName']/value").text:
                         float(e.find("subParameter[@name='probability']/value").text)
                         for e in s.findall(".//subParameter[@name='EmpiricalEntry']")}
    return result


def _assert_every_array_lists_every_class(root, classes):
    for node in root.findall("node"):
        arrays = [p for p in node.iter("parameter") if p.get("array") == "true"]
        assert arrays or node.get("name") == "Sink"
        for p in arrays:
            assert [r.text for r in p.findall("refClass")] == classes, (node.get("name"), p.get("name"))


def test_two_class_is_xsd_valid(two_class_jsim):
    validate_jsim(two_class_jsim)


def test_two_class_structure(two_class_jsim):
    root = _root(two_class_jsim)
    assert _names(root, "userClass") == ["A", "B"]
    assert _names(root, "node") == ["Source", "Q1", "Q2", "Sink"]
    assert _names(root, "measure") == ["Q1_U", "Q1_X", "Q1_R", "Q2_U", "Q2_X", "Q2_R"]
    _assert_every_array_lists_every_class(root, ["A", "B"])


def test_two_class_rates_routing_and_visits(two_class_jsim):
    root = _root(two_class_jsim)
    source, q1, q2 = (root.find(f"node[@name='{n}']") for n in ("Source", "Q1", "Q2"))
    assert _rates(source, "RandomSource") == pytest.approx({"A": 0.1, "B": 0.2})
    assert _rates(q1, "Server") == pytest.approx({"A": 1 / 1.5, "B": 1.0})
    # B never visits Q2: rate 1.0 and RandomStrategy (contracts/jsim-model.md).
    assert _rates(q2, "Server") == pytest.approx({"A": 1 / 2.0, "B": 1.0})
    assert _routing(source) == {"A": {"Q1": 1.0}, "B": {"Q1": 1.0}}
    assert _routing(q1) == {"A": {"Q2": 1.0}, "B": {"Sink": 1.0}}
    assert _routing(q2) == {"A": {"Q1": 0.5, "Sink": 0.5}, "B": None}
    for node in (q1, q2):  # A-5: one visit per pass, even where PMIF numberOfVisits = 2
        assert [s.find("value").text for _, s in _per_class(node, "Server", "numberOfVisits")] == ["1", "1"]


def test_ppu_is_xsd_valid(ppu_jsim):
    validate_jsim(ppu_jsim)


def test_ppu_structure(ppu_jsim):
    root = _root(ppu_jsim)
    assert root.get("seed") == "42"
    assert _names(root, "userClass") == PPU_CLASSES
    assert _names(root, "node") == ["Source", *PPU_SERVERS, "Sink"]
    assert len(root.findall("node")) == 9
    assert _names(root, "measure") == [k + s for k in PPU_SERVERS for s in ("_U", "_X", "_R")]
    assert len(root.findall("measure")) == 21
    assert all(m.get("referenceUserClass") == "" for m in root.findall("measure"))
    assert [(c.get("source"), c.get("target")) for c in root.findall("connection")] == PPU_CONNECTIONS
    _assert_every_array_lists_every_class(root, PPU_CLASSES)


def test_ppu_rates_and_routing(ppu_jsim):
    root = _root(ppu_jsim)
    crane = root.find("node[@name='Crane']")
    stamp = root.find("node[@name='Stamp']")
    assert _routing(crane)["MT"] == {"Stamp": 0.5, "Conveyor": 0.5}
    assert _routing(crane)["PWT"] == {"Conveyor": 1.0}
    assert _rates(crane, "Server") == pytest.approx({"MT": 1 / 6.0, "PWT": 1 / 6.0, "PBT": 1 / 6.0})
    assert _rates(stamp, "Server") == pytest.approx({"MT": 1 / 10.0, "PWT": 1.0, "PBT": 1.0})
    assert _routing(stamp) == {"MT": {"Crane": 1.0}, "PWT": None, "PBT": None}
    assert _rates(root.find("node[@name='Source']"), "RandomSource") == \
        pytest.approx({"MT": 0.020, "PWT": 0.015, "PBT": 0.015})
    assert [s.find("value").text for _, s in _per_class(crane, "Server", "numberOfVisits")] == ["1"] * 3
