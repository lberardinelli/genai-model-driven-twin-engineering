# SPDX-License-Identifier: Apache-2.0
"""Every mapping rule and helper of the chain's transformations cites its source (SC-005, FR-011,
Principle I): AML2PMIF, its plant checks, PMIF2JSIM and RESULTS2TABLE.

Each top-level `rule`, `operation`, `pre` and `post` of the transformation files is immediately
preceded by a `//` comment block (annotation lines such as `@lazy` may sit in between) that
contains a paper section `§…`, an assumption `A-<n>` or a requirement `FR-<n>`
(data-model.md §3).
"""

import re
from pathlib import Path

import pytest

from aml2pmif import paths

FILES = ["aml2pmif.etl", "aml2pmif-checks.eol", "pmif2jsim.etl", "results2table.etl"]

DECLARATION = re.compile(r"^(?:rule|operation|pre|post)\b")
CITATION = re.compile(r"§|\bA-\d+\b|\bFR-\d+\b")


def _declarations(path: Path) -> list[tuple[int, str, str]]:
    """(line number, declaration line, preceding comment block) for each declaration."""
    lines = path.read_text(encoding="utf-8").splitlines()
    found = []
    for index, line in enumerate(lines):
        if not DECLARATION.match(line):
            continue
        above = index - 1
        while above >= 0 and lines[above].lstrip().startswith("@"):
            above -= 1
        comment = []
        while above >= 0 and lines[above].lstrip().startswith("//"):
            comment.insert(0, lines[above])
            above -= 1
        found.append((index + 1, line.strip(), "\n".join(comment)))
    return found


@pytest.mark.parametrize("name", FILES)
def test_every_declaration_cites_a_source(name):
    path = paths.TRANSFORMATIONS / name
    declarations = _declarations(path)
    assert declarations, f"{name}: no rule, operation, pre or post found"
    uncited = [
        f"{name}:{number}: {line}"
        for number, line, comment in declarations
        if not CITATION.search(comment)
    ]
    assert not uncited, "declarations without a §, A-<n> or FR-<n> comment:\n" + "\n".join(uncited)


def test_the_scan_finds_the_known_declarations():
    # Guards against a scan that silently matches nothing.
    etl = [line for _, line, _ in _declarations(paths.TRANSFORMATIONS / "aml2pmif.etl")]
    for expected in ("pre {", "post {", "rule File2QNM", "rule IE2Server", "rule IE2OpenWorkload",
                     "rule Process2ServiceRequests", "rule IL2Arc"):
        assert expected in etl, expected
    eol = [line for _, line, _ in _declarations(paths.TRANSFORMATIONS / "aml2pmif-checks.eol")]
    assert any(line.startswith("operation checkPlant()") for line in eol)
    assert any(line.startswith("operation warnPprOnly()") for line in eol)
    jsim = [line for _, line, _ in _declarations(paths.TRANSFORMATIONS / "pmif2jsim.etl")]
    for expected in ("pre {", "post {", "rule QNM2Sim", "rule OpenWorkload2UserClass",
                     "rule Source2Node", "rule Server2Node", "rule Sink2Node", "rule Arc2Connection"):
        assert expected in jsim, expected
    assert any(line.startswith("operation addClass(") for line in jsim)
    table = [line for _, line, _ in _declarations(paths.TRANSFORMATIONS / "results2table.etl")]
    for expected in ("pre {", "rule QNM2Table", "rule Server2Row"):
        assert expected in table, expected
    assert any(line.startswith("operation meanValue(") for line in table)


def test_an_uncited_declaration_is_reported(tmp_path):
    sample = tmp_path / "sample.eol"
    sample.write_text(
        "// FR-011: cited.\noperation a() {}\n\n// no source here\noperation b() {}\n\noperation c() {}\n",
        encoding="utf-8",
    )
    uncited = [line for _, line, comment in _declarations(sample) if not CITATION.search(comment)]
    assert uncited == ["operation b() {}", "operation c() {}"]
