# SPDX-License-Identifier: Apache-2.0
"""The PPU figures of the README are drawn from the models (scripts/figures.py).

They must match a fresh drawing, and examples/ppu.pmif.xmi, which the queueing-network figure
reads, must still be what transformations/aml2pmif.etl produces from examples/ppu.aml.
"""

import importlib.util
import sys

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
        assert all(f">{resource}<" in svg for svg in drawn.values())
    network_svg = drawn[figures.QN_SVG]
    for request in figures.read_network(figures.PPU_PMIF).requests:
        assert f"{request.workload} {figures.fmt(request.service_time)} s" in network_svg
