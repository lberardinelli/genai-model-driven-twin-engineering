# SPDX-License-Identifier: Apache-2.0
"""Table model -> Markdown report, the `table2report` step (FR-020; contracts/report.md).

Reads the Table model (`inputs/Table.ecore`, written by `results2table.etl`) with lxml and renders
the exact layout of contracts/report.md. The text depends only on the table, the plant file's
base name and the seed: no timestamps, absolute paths or host data (SC-003, research R-8).
"""

import math
from pathlib import Path

from lxml import etree

#: Row 0 of the Table model (contracts/report.md, data-model.md §6).
HEADER = ("Station", "Utilization", "Throughput", "Response time")

_PREAMBLE = (
    "# Performance report\n"
    "\n"
    "- Plant model: `{plant}`\n"
    "- Seed: {seed}\n"
    "- Units: time in seconds (s); throughput in jobs per second (jobs/s);"
    " utilization as a fraction in [0, 1]\n"
    "- Values: JMT 1.5.0 simulation, per-station means aggregated over all classes;"
    " response time per visit\n"
    "\n"
)


class ReportError(Exception):
    """The Table model cannot be rendered (unreadable, wrong header, non-numeric cell)."""


def render_report(table_xmi: Path | str, plant_name: Path | str, seed: int) -> str:
    """Returns the Markdown report of `table_xmi`; `plant_name` is reduced to its base name."""
    rows = _read_rows(table_xmi)
    if not rows or tuple(rows[0]) != HEADER:
        found = rows[0] if rows else []
        raise ReportError(
            f"table '{Path(table_xmi).name}': header row is {found}, expected {list(HEADER)}"
        )
    lines = [
        "| " + " | ".join(HEADER) + " |",
        "|---|" + "---:|" * (len(HEADER) - 1),
    ]
    for index, row in enumerate(rows[1:], start=1):
        if len(row) != len(HEADER):
            raise ReportError(
                f"table '{Path(table_xmi).name}': row {index} has {len(row)} cells,"
                f" expected {len(HEADER)}"
            )
        station = row[0].replace("|", "\\|")
        numbers = [_format(row[c], index, HEADER[c]) for c in range(1, len(HEADER))]
        lines.append("| " + " | ".join([station, *numbers]) + " |")
    return _PREAMBLE.format(plant=Path(plant_name).name, seed=seed) + "\n".join(lines) + "\n"


def write_report(
    table_xmi: Path | str, report_path: Path | str, plant_name: Path | str, seed: int
) -> Path:
    """Writes `render_report(...)` to `report_path` (UTF-8, `\\n` line ends) and returns the path."""
    text = render_report(table_xmi, plant_name, seed)
    path = Path(report_path)
    with path.open("w", encoding="utf-8", newline="\n") as stream:
        stream.write(text)
    return path


def _read_rows(table_xmi: Path | str) -> list[list[str]]:
    """The `content` of every `Row.cells`, row by row (`Table.rows`, data-model.md §6)."""
    try:
        root = etree.parse(str(table_xmi)).getroot()
    except (OSError, etree.XMLSyntaxError) as error:
        raise ReportError(f"cannot read Table model '{Path(table_xmi).name}': {error}") from error
    if etree.QName(root).localname != "Table":
        raise ReportError(
            f"'{Path(table_xmi).name}' is not a Table model (root {etree.QName(root).localname})"
        )
    # The saved XMI puts its elements in the namespace of the in-memory nsURI (research R-3).
    return [
        [cell.get("content", "") for cell in row.findall("{*}cells")]
        for row in root.findall("{*}rows")
    ]


def _format(content: str, row: int, column: str) -> str:
    """`f"{float(content):.4f}"`; a non-numeric or non-finite cell names its row and column."""
    try:
        value = float(content)
    except ValueError:
        value = math.nan
    if not math.isfinite(value):
        raise ReportError(f"row {row}, column '{column}': '{content}' is not a finite number")
    return f"{value:.4f}"
