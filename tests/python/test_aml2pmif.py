# SPDX-License-Identifier: Apache-2.0
"""The AML2PMIF transformation `transformations/aml2pmif.etl` on the PPU (user story 1).

Runs through the session fixture `ppu_pmif` (conftest.py), which transforms `examples/ppu.aml`
into `pmif.xmi` with the runner; the checks read the result with lxml.
"""

import pytest
from lxml import etree

from aml2pmif import paths
from aml2pmif.runner import validate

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


def test_pmif_model_validates(ppu_pmif, tmp_path):
    result = validate(ppu_pmif, paths.PMIF_ECORE, tmp_path / "java-tmp")
    assert result.stdout.strip() == "OK"
