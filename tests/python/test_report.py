# SPDX-License-Identifier: Apache-2.0
"""TABLE2REPORT: Table model -> Markdown report (task T027, US4 scenario 2).

`src/aml2pmif/report.py` renders a Table model (`inputs/Table.ecore`, as written by
`results2table.etl`) into the exact layout of contracts/report.md: numbers with 4 decimals, the
plant base name, the seed, no timestamps or absolute paths (FR-020, research R-8).
"""

from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import paths
from aml2pmif.report import ReportError, render_report, write_report

MM1_TABLE = paths.REPO_ROOT / "tests" / "fixtures" / "table" / "mm1-table.xmi"

EXPECTED_MM1 = """\
# Performance report

- Plant model: `mm1.aml`
- Seed: 42
- Units: time in seconds (s); throughput in jobs per second (jobs/s); utilization as a fraction in [0, 1]
- Values: JMT 1.5.0 simulation, per-station means aggregated over all classes; response time per visit

| Station | Utilization | Throughput | Response time |
|---|---:|---:|---:|
| Q1 | 0.5040 | 0.5024 | 2.0102 |
"""


def _edit_cell(tmp_path: Path, row: int, column: int, content: str) -> Path:
    tree = etree.parse(str(MM1_TABLE))
    rows = tree.getroot().findall("{*}rows")
    rows[row].findall("{*}cells")[column].set("content", content)
    path = tmp_path / paths.TABLE_XMI
    tree.write(str(path), xml_declaration=True, encoding="UTF-8")
    return path


def test_mm1_report_exact_text():
    assert render_report(MM1_TABLE, "mm1.aml", 42) == EXPECTED_MM1


def test_plant_name_is_reduced_to_base_name():
    # No absolute paths in the report (SC-003).
    text = render_report(MM1_TABLE, Path("/some/where/mm1.aml"), 42)
    assert text == EXPECTED_MM1
    assert "/some/where" not in text


def test_seed_is_reported():
    assert "- Seed: 7\n" in render_report(MM1_TABLE, "mm1.aml", 7)


def test_write_report_writes_the_rendered_text(tmp_path):
    out = tmp_path / paths.REPORT_MD
    assert write_report(MM1_TABLE, out, "mm1.aml", 42) == out
    data = out.read_bytes()
    assert data == EXPECTED_MM1.encode("utf-8")
    assert data.endswith(b"|\n") and not data.endswith(b"\n\n")


def test_non_numeric_cell_names_row_and_column(tmp_path):
    table = _edit_cell(tmp_path, 1, 2, "n/a")
    with pytest.raises(ReportError) as error:
        render_report(table, "mm1.aml", 42)
    message = str(error.value)
    assert "row 1" in message and "Throughput" in message and "n/a" in message


@pytest.mark.parametrize("content", ["nan", "inf", ""])
def test_non_finite_or_empty_cell_is_rejected(tmp_path, content):
    with pytest.raises(ReportError, match="row 1"):
        render_report(_edit_cell(tmp_path, 1, 1, content), "mm1.aml", 42)


def test_wrong_header_is_rejected(tmp_path):
    table = _edit_cell(tmp_path, 0, 3, "Residence time")
    with pytest.raises(ReportError, match="header"):
        render_report(table, "mm1.aml", 42)


def test_row_with_wrong_cell_count_is_rejected(tmp_path):
    tree = etree.parse(str(MM1_TABLE))
    row = tree.getroot().findall("{*}rows")[1]
    row.remove(row.findall("{*}cells")[3])
    table = tmp_path / paths.TABLE_XMI
    tree.write(str(table), xml_declaration=True, encoding="UTF-8")
    with pytest.raises(ReportError, match="row 1"):
        render_report(table, "mm1.aml", 42)


def test_unreadable_table_is_rejected(tmp_path):
    table = tmp_path / paths.TABLE_XMI
    table.write_text("<Table", encoding="utf-8")
    with pytest.raises(ReportError, match="table.xmi"):
        render_report(table, "mm1.aml", 42)
