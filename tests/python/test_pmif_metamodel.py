# SPDX-License-Identifier: Apache-2.0
"""The PMIF metamodel `metamodels/pmif.ecore` (task T011, data-model.md §2).

Checks the `.ecore` with lxml against the class table of data-model.md §2, then validates the
hand-written M/M/1 fixture `tests/fixtures/pmif/mm1.xmi` with the runner.
"""

from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import paths
from aml2pmif.runner import RunnerError, validate

FIXTURE = Path(__file__).resolve().parents[1] / "fixtures" / "pmif" / "mm1.xmi"

XSI_TYPE = "{http://www.w3.org/2001/XMLSchema-instance}type"
ECORE = "http://www.eclipse.org/emf/2002/Ecore#//"
XMI_NS = "http://www.omg.org/XMI"

STRING = "ecore:EDataType " + ECORE + "EString"
DOUBLE = "ecore:EDataType " + ECORE + "EDouble"
INT = "ecore:EDataType " + ECORE + "EInt"

# name -> (abstract, supertypes, {feature: (kind, type, lower, upper, containment)})
ATTR, REF = "ecore:EAttribute", "ecore:EReference"
CLASSES = {
    "NamedElement": (True, [], {"name": (ATTR, STRING, 1, 1, False)}),
    "QueuingNetworkModel": (
        False,
        ["NamedElement"],
        {
            "workloads": (REF, "#//Workload", 0, -1, True),
            "nodes": (REF, "#//Node", 0, -1, True),
            "arcs": (REF, "#//Arc", 0, -1, True),
            "serviceRequests": (REF, "#//ServiceRequest", 0, -1, True),
        },
    ),
    "Workload": (True, ["NamedElement"], {"transits": (REF, "#//Transit", 0, -1, True)}),
    "OpenWorkload": (
        False,
        ["Workload"],
        {
            "arrivalDistribution": (ATTR, "#//DistributionKind", 1, 1, False),
            "arrivalParameters": (ATTR, DOUBLE, 1, -1, False),
            "arrivesAt": (REF, "#//SourceNode", 1, 1, False),
            "departsAt": (REF, "#//SinkNode", 1, 1, False),
        },
    ),
    "ClosedWorkload": (
        False,
        ["Workload"],
        {
            "numberOfJobs": (ATTR, INT, 1, 1, False),
            "thinkDevice": (REF, "#//Node", 1, 1, False),
            "thinkDistribution": (ATTR, "#//DistributionKind", 1, 1, False),
        },
    ),
    "Node": (True, ["NamedElement"], {}),
    "Server": (
        False,
        ["Node"],
        {"schedulingPolicy": (ATTR, "#//SchedulingPolicy", 1, 1, False)},
    ),
    "NonServerNode": (True, ["Node"], {}),
    "SourceNode": (False, ["NonServerNode"], {}),
    "SinkNode": (False, ["NonServerNode"], {}),
    "Arc": (
        False,
        ["NamedElement"],
        {
            "fromNode": (REF, "#//Node", 1, 1, False),
            "toNode": (REF, "#//Node", 1, 1, False),
        },
    ),
    "ServiceRequest": (
        False,
        ["NamedElement"],
        {
            "server": (REF, "#//Server", 1, 1, False),
            "workload": (REF, "#//Workload", 1, 1, False),
            "serviceTime": (ATTR, DOUBLE, 1, 1, False),
            "numberOfVisits": (ATTR, INT, 1, 1, False),
            "transits": (REF, "#//Transit", 0, -1, True),
        },
    ),
    "Transit": (
        False,
        [],
        {
            "target": (REF, "#//Node", 1, 1, False),
            "probability": (ATTR, DOUBLE, 1, 1, False),
        },
    ),
}
ENUMS = {"DistributionKind": ["EXPONENTIAL"], "SchedulingPolicy": ["FCFS"]}


@pytest.fixture(scope="module")
def package():
    return etree.parse(str(paths.PMIF_ECORE)).getroot()


def _classifiers(package, kind):
    return {
        c.get("name"): c for c in package.findall("eClassifiers") if c.get(XSI_TYPE) == kind
    }


def test_package_header(package):
    assert etree.QName(package).localname == "EPackage"
    assert package.get("name") == "pmif"
    assert package.get("nsURI") == "http://aml2pmif/pmif/1.0"
    assert package.get("nsPrefix") == "pmif"


def test_starts_with_spdx_comment():
    lines = paths.PMIF_ECORE.read_text(encoding="utf-8").splitlines()
    assert lines[1] == "<!-- SPDX-License-Identifier: Apache-2.0 -->"


def test_classes_and_supertypes(package):
    classes = _classifiers(package, "ecore:EClass")
    assert set(classes) == set(CLASSES)
    for name, (abstract, supers, _) in CLASSES.items():
        cls = classes[name]
        assert (cls.get("abstract") == "true") is abstract, name
        expected = " ".join(f"#//{s}" for s in supers) or None
        assert cls.get("eSuperTypes") == expected, name


@pytest.mark.parametrize("class_name", list(CLASSES))
def test_features(package, class_name):
    cls = _classifiers(package, "ecore:EClass")[class_name]
    features = {f.get("name"): f for f in cls.findall("eStructuralFeatures")}
    expected = CLASSES[class_name][2]
    assert list(features) == list(expected)
    for name, (kind, etype, lower, upper, containment) in expected.items():
        f = features[name]
        where = f"{class_name}.{name}"
        assert f.get(XSI_TYPE) == kind, where
        assert f.get("eType") == etype, where
        assert int(f.get("lowerBound", "0")) == lower, where
        assert int(f.get("upperBound", "1")) == upper, where
        assert (f.get("containment") == "true") is containment, where


def test_scheduling_policy_defaults_to_fcfs(package):
    server = _classifiers(package, "ecore:EClass")["Server"]
    (policy,) = server.findall("eStructuralFeatures")
    assert policy.get("defaultValueLiteral") == "FCFS"


def test_enums(package):
    enums = _classifiers(package, "ecore:EEnum")
    assert set(enums) == set(ENUMS)
    for name, literals in ENUMS.items():
        assert [lit.get("name") for lit in enums[name].findall("eLiterals")] == literals


def test_mm1_fixture_validates(runner_jar, tmp_path):
    result = validate(FIXTURE, paths.PMIF_ECORE, tmp_path / "java-tmp")
    assert result.stdout.strip() == "OK"


def test_mm1_fixture_content():
    root = etree.parse(str(FIXTURE)).getroot()
    source, q1, sink = "//@nodes.0", "//@nodes.1", "//@nodes.2"
    workloads = root.findall("workloads")
    assert [(w.get(XSI_TYPE), w.get("name")) for w in workloads] == [("pmif:OpenWorkload", "C1")]
    (c1,) = workloads
    assert c1.get("arrivalDistribution") == "EXPONENTIAL"
    assert [p.text for p in c1.findall("arrivalParameters")] == ["0.5"]
    assert (c1.get("arrivesAt"), c1.get("departsAt")) == (source, sink)
    assert [(t.get("target"), t.get("probability")) for t in c1.findall("transits")] == [
        (q1, "1.0")
    ]
    nodes = [(n.get(XSI_TYPE), n.get("name")) for n in root.findall("nodes")]
    assert nodes == [("pmif:SourceNode", "Source"), ("pmif:Server", "Q1"), ("pmif:SinkNode", "Sink")]
    assert root.findall("nodes")[1].get("schedulingPolicy") == "FCFS"
    arcs = [(a.get("name"), a.get("fromNode"), a.get("toNode")) for a in root.findall("arcs")]
    assert arcs == [("Source->Q1", source, q1), ("Q1->Sink", q1, sink)]
    (request,) = root.findall("serviceRequests")
    assert request.get("name") == "C1@Q1"
    assert (request.get("server"), request.get("workload")) == (q1, "//@workloads.0")
    assert request.get("serviceTime") == "1.0"
    assert request.get("numberOfVisits") == "1"
    assert [(t.get("target"), t.get("probability")) for t in request.findall("transits")] == [
        (sink, "1.0")
    ]


def test_service_request_without_server_fails(runner_jar, tmp_path):
    tree = etree.parse(str(FIXTURE))
    (request,) = tree.getroot().findall("serviceRequests")
    del request.attrib["server"]
    broken = tmp_path / "mm1-broken.xmi"
    tree.write(str(broken), xml_declaration=True, encoding="UTF-8")
    with pytest.raises(RunnerError) as info:
        validate(broken, paths.PMIF_ECORE, tmp_path / "java-tmp")
    assert info.value.message.startswith("ERROR:")
    assert "required feature 'server'" in info.value.message
    assert "ServiceRequest 'C1@Q1'" in info.value.message
