# SPDX-License-Identifier: Apache-2.0
"""RESULTS2TABLE: JMT results + PMIF model -> Table model (task T026, US4 scenario 1).

`transformations/results2table.etl` reads the PMIF model (`PMIF`, emf) and the JMT results file
(`RES`, plain XML) and writes one `Table` conforming to `inputs/Table.ecore`: the header row and
one row per Server in PMIF order holding the aggregate `meanValue` strings unchanged
(contracts/report.md, data-model.md §6, FR-019, A-14).
"""

from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import paths
from aml2pmif.runner import RunnerError, model_spec, run_etl, validate

FIXTURES = paths.REPO_ROOT / "tests" / "fixtures"
MM1_PMIF = FIXTURES / "pmif" / "mm1.xmi"
MM1_RESULT = FIXTURES / "jmt" / "mm1-result.jsim"
RESULTS2TABLE = paths.TRANSFORMATIONS / "results2table.etl"
HEADER = ["Station", "Utilization", "Throughput", "Response time"]


def results2table(pmif: Path, results: Path, out: Path) -> Path:
    """Runs `results2table.etl` into `out/table.xmi` (contracts/runner-cli.md)."""
    out.mkdir(parents=True, exist_ok=True)
    table = out / paths.TABLE_XMI
    run_etl(
        RESULTS2TABLE,
        [model_spec("PMIF", "emf", pmif, paths.PMIF_ECORE), model_spec("RES", "xml", results)],
        [model_spec("TABLE", "emf", table, paths.TABLE_ECORE)],
        None,
        out / "java-tmp",
    )
    return table


def _rows(table: Path) -> list[list[str]]:
    # The saved XMI puts its elements in the default namespace `Table` (the in-memory nsURI, R-3).
    root = etree.parse(str(table)).getroot()
    assert etree.QName(root).localname == "Table"
    return [[cell.get("content") for cell in row.findall("{*}cells")]
            for row in root.findall("{*}rows")]


def _mean(results: Path, station: str, measure_type: str) -> str:
    root = etree.parse(str(results)).getroot()
    (m,) = root.xpath("measure[@station=$s and @type=$t and @class='']", s=station, t=measure_type)
    return m.get("meanValue")


@pytest.fixture(scope="module")
def mm1_table(runner_jar, tmp_path_factory) -> Path:
    return results2table(MM1_PMIF, MM1_RESULT, tmp_path_factory.mktemp("mm1-table"))


def test_mm1_table_validates(mm1_table, tmp_path):
    assert validate(mm1_table, paths.TABLE_ECORE, tmp_path).stdout.strip() == "OK"


def test_mm1_table_rows_and_cells(mm1_table):
    rows = _rows(mm1_table)
    assert len(rows) == 2 and all(len(r) == 4 for r in rows)
    assert rows[0] == HEADER
    assert rows[1] == [
        "Q1",
        _mean(MM1_RESULT, "Q1", "Utilization"),
        _mean(MM1_RESULT, "Q1", "Throughput"),
        _mean(MM1_RESULT, "Q1", "Response Time"),
    ]
    # The JMT strings unchanged, no rounding (contracts/report.md).
    assert rows[1][1:] == ["0.5040241014954092", "0.5024099027416631", "2.0102017912170314"]


def test_missing_measure_fails_naming_server_and_type(runner_jar, tmp_path):
    tree = etree.parse(str(MM1_RESULT))
    (throughput,) = tree.getroot().xpath("measure[@type='Throughput']")
    throughput.getparent().remove(throughput)
    results = tmp_path / paths.JSIM_RESULT
    tree.write(str(results), xml_declaration=True, encoding="UTF-8")
    out = tmp_path / "out"
    with pytest.raises(RunnerError) as error:
        results2table(MM1_PMIF, results, out)
    assert error.value.returncode == 1
    assert error.value.message.startswith("ERROR:")
    assert "Q1" in error.value.message and "Throughput" in error.value.message
    assert not (out / paths.TABLE_XMI).exists()
