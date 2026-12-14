# SPDX-License-Identifier: Apache-2.0
"""Shared pytest fixtures (research R-14)."""

from collections.abc import Callable
from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import paths
from aml2pmif.runner import model_spec, run_etl

#: The PPU plant model (contracts/plant-model.md).
PPU_AML = paths.REPO_ROOT / "examples" / "ppu.aml"

#: XML namespace of CAEX 3.0 (contracts/plant-model.md §Document).
CAEX_NS = "http://www.dke.de/CAEX/300"


def mutate_plant(tmp_path: Path, edit: Callable[[etree._Element], None]) -> Path:
    """Copies `examples/ppu.aml`, applies `edit` to its root element and returns the new path.

    The copy keeps the file name `ppu.aml` (in `tmp_path / "plant"`), so the plant's `FileName`
    attribute still matches; `examples/ppu.aml` itself is never modified (research R-14).
    """
    tree = etree.parse(str(PPU_AML))
    edit(tree.getroot())
    folder = tmp_path / "plant"
    folder.mkdir(parents=True, exist_ok=True)
    plant = folder / PPU_AML.name
    tree.write(str(plant), xml_declaration=True, encoding="UTF-8")
    return plant


@pytest.fixture(scope="session")
def repo_root() -> Path:
    """The repository root."""
    return paths.REPO_ROOT


@pytest.fixture(scope="session")
def runner_jar() -> Path:
    """The runner jar built by `scripts/check.sh`; a missing jar fails the tests, never skips them."""
    if not paths.RUNNER_JAR.is_file():
        pytest.fail(
            f"runner jar {paths.RUNNER_JAR} is missing: run scripts/check.sh to build it",
            pytrace=False,
        )
    return paths.RUNNER_JAR


@pytest.fixture(scope="session")
def ppu_pmif(runner_jar, tmp_path_factory) -> Path:
    """`pmif.xmi` produced by `transformations/aml2pmif.etl` from `examples/ppu.aml` (US1)."""
    out = tmp_path_factory.mktemp("ppu-pmif")
    pmif = out / paths.PMIF_XMI
    run_etl(
        paths.TRANSFORMATIONS / "aml2pmif.etl",
        [model_spec("CAEX", "emf", PPU_AML, paths.CAEX_ECORE)],
        [model_spec("PMIF", "emf", pmif, paths.PMIF_ECORE)],
        None,
        out / "java-tmp",
    )
    return pmif
