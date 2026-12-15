# SPDX-License-Identifier: Apache-2.0
"""The PPU figures of the README are drawn from the models (scripts/figures.py).

They must match a fresh drawing, and examples/ppu.pmif.xmi, which the queueing-network figure
reads, must still be what transformations/aml2pmif.etl produces from examples/ppu.aml.
"""

import importlib.util
import re
import sys
import xml.etree.ElementTree as ET

from aml2pmif import paths

SPEC = importlib.util.spec_from_file_location("figures", paths.REPO_ROOT / "scripts" / "figures.py")
figures = importlib.util.module_from_spec(SPEC)
sys.modules["figures"] = figures  # dataclasses look their module up there
SPEC.loader.exec_module(figures)


def test_committed_pmif_is_the_chain_output(ppu_pmif):
    assert figures.PPU_PMIF.read_bytes() == ppu_pmif.read_bytes(), (
        "examples/ppu.pmif.xmi is out of date: copy the chain's pmif.xmi over it, "
        "then run scripts/figures.py")


def test_committed_figures_are_up_to_date():
    for path, content in figures.figures().items():
        assert path.read_text(encoding="utf-8") == content, (
            f"{path.name} is out of date: run python3 scripts/figures.py")


def test_figures_show_every_station_and_service_time():
    plant = figures.read_plant(figures.PLANT_AML)
    drawn = figures.figures()
    for resource in plant.resources:
        assert f">{resource}<" in drawn[figures.PLANT_SVG]
        assert f">{resource}<" in drawn[figures.QN_SVG]
    network_svg = drawn[figures.QN_SVG]
    for request in figures.read_network(figures.PPU_PMIF).requests:
        assert f"{request.workload} {figures.fmt(request.service_time)} s" in network_svg


def test_plant_figure_shows_every_role():
    root = ET.parse(figures.PLANT_AML).getroot()
    plant_svg = figures.figures()[figures.PLANT_SVG]
    for acronym, tag in (("RR", "RoleRequirements"), ("SRC", "SupportedRoleClass")):
        in_model = len(list(root.iter(figures.CAEX + tag)))
        assert in_model > 0
        # plus one icon in the note at the top and one in the legend
        assert plant_svg.count(f">{acronym}</text>") == in_model + 2


def test_mapping_figure_shows_every_rule():
    etl = (paths.TRANSFORMATIONS / "aml2pmif.etl").read_text(encoding="utf-8")
    rules = re.findall(r"^rule (\w+)", etl, re.MULTILINE)
    assert rules
    mapping_svg = figures.figures()[figures.MAPPING_SVG]
    for rule in rules:
        assert f">{rule}<" in mapping_svg
