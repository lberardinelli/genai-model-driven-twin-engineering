# SPDX-License-Identifier: Apache-2.0
"""The what-if cases of examples/what-if: what they change, and the limiting station they show."""

import re

import pytest
from lxml import etree

from aml2pmif import oracle, paths
from aml2pmif.chain import run_chain

from conftest import CAEX_NS, PPU_AML

FOLDER = paths.REPO_ROOT / "examples" / "what-if"
NS = {"c": CAEX_NS}

#: case -> (demand factor, crane speed, limiting station)
CASES = {
    "ppu-high-demand": (2.3, 1, "Crane"),
    "ppu-high-demand-fast-crane": (2.3, 2, "Conveyor"),
}


def values(plant, attribute):
    """Value of each `attribute` of the plant, by the name of its element."""
    root = etree.parse(str(plant)).getroot()
    return {a.getparent().get("Name"): float(a.findtext("c:Value", namespaces=NS))
            for a in root.iterfind(f".//c:Attribute[@Name='{attribute}']", NS)}


def structure(plant):
    """The plant without its file name and without the numbers a case may change."""
    root = etree.parse(str(plant), etree.XMLParser(remove_comments=True)).getroot()
    root.set("FileName", "")
    for value in root.iterfind(".//c:Attribute/c:Value", NS):
        value.text = ""
    return etree.tostring(root, method="c14n")


@pytest.mark.parametrize("name", CASES)
def test_case_changes_only_demand_and_crane_speed(name):
    plant, (demand, speed, _) = FOLDER / f"{name}.aml", CASES[name]
    assert structure(plant) == structure(PPU_AML)
    rates = {k: v * demand for k, v in values(PPU_AML, "ArrivalRate").items()}
    assert values(plant, "ArrivalRate") == pytest.approx(rates)
    # In the PPU only the steps on the Crane take 6 s.
    times = {k: v / speed if v == 6 else v for k, v in values(PPU_AML, "ServiceTime").items()}
    assert values(plant, "ServiceTime") == pytest.approx(times)


@pytest.mark.parametrize("name", CASES)
def test_simulation_names_the_limiting_station_and_agrees_with_the_table(name, runner_jar, tmp_path):
    out = tmp_path / name
    report = run_chain(FOLDER / f"{name}.aml", out).read_text(encoding="utf-8")
    simulated = {station: float(value) for station, value in
                 re.findall(r"^\| ([\w ]+?) \| (\d\.\d+) \|", report, re.MULTILINE)}
    analytic = {load.name: load.utilization for load in oracle.analyze(out / paths.PMIF_XMI)}
    assert simulated == pytest.approx(analytic, rel=0.05)
    limit = CASES[name][2]
    assert max(simulated, key=simulated.get) == max(analytic, key=analytic.get) == limit

    column = 1 + 2 * list(CASES).index(name)
    rows = [[cell.strip() for cell in line.strip("|").split("|")] for line in
            (FOLDER / "README.md").read_text(encoding="utf-8").splitlines() if line.startswith("| ")]
    table = {row[0]: row for row in rows if row[0] in analytic}
    assert list(table) == list(analytic)
    for station, row in table.items():
        assert float(row[column]) == pytest.approx(analytic[station], abs=0.0006), station
        assert float(row[column + 1]) == pytest.approx(simulated[station], abs=0.02), station
