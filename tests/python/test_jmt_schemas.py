# SPDX-License-Identifier: Apache-2.0
"""JMT schema extraction and XSD validation of JMT models (task T021, research R-10)."""

import hashlib
from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import paths
from aml2pmif.jmt_schemas import SCHEMA_NAMES, extract
from aml2pmif.jsim_check import JsimInvalid, validate_jsim

MM1_JSIM = paths.REPO_ROOT / "tests" / "fixtures" / "jmt" / "mm1.jsim"

SIX_SCHEMAS = {
    "SIMmodeldefinition.xsd",
    "Archive.xsd",
    "JModelGUI.xsd",
    "Results.xsd",
    "SIMmodeloutput.xsd",
    "JMTmodel.xsd",
}


def _sha256(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def test_schema_names_are_the_six_of_research_r10():
    assert set(SCHEMA_NAMES) == SIX_SCHEMAS


def test_extract_writes_the_six_schemas_and_leaves_the_jar_unchanged(tmp_path):
    before = _sha256(paths.DEFAULT_JMT_JAR)
    written = extract(dest=tmp_path / "schemas")
    assert {p.name for p in written} == SIX_SCHEMAS
    for path in written:
        assert path.parent == tmp_path / "schemas"
        etree.parse(str(path))  # well-formed XML
    assert _sha256(paths.DEFAULT_JMT_JAR) == before


def test_extract_is_repeatable(tmp_path):
    first = {p.name: p.read_bytes() for p in extract(dest=tmp_path)}
    second = {p.name: p.read_bytes() for p in extract(dest=tmp_path)}
    assert first == second


def test_extract_missing_jar_fails(tmp_path):
    with pytest.raises(FileNotFoundError, match="missing.jar"):
        extract(jar=tmp_path / "missing.jar", dest=tmp_path / "schemas")


def test_build_schemas_extracted_by_check_script():
    for name in SIX_SCHEMAS:
        assert (paths.JMT_SCHEMAS / name).is_file(), f"{name} missing: run scripts/check.sh"


def test_mm1_fixture_is_valid():
    validate_jsim(MM1_JSIM)


def test_mm1_fixture_is_valid_against_freshly_extracted_schemas(tmp_path):
    extract(dest=tmp_path)
    validate_jsim(MM1_JSIM, schema_dir=tmp_path)


def test_unknown_element_rejected_with_line_number(tmp_path):
    tree = etree.parse(str(MM1_JSIM))
    root = tree.getroot()
    root.insert(1, etree.Element("bogusElement"))
    bad = tmp_path / "bad.jsim"
    tree.write(str(bad), xml_declaration=True, encoding="UTF-8")
    bogus_line = next(
        i for i, line in enumerate(bad.read_text().splitlines(), 1) if "bogusElement" in line
    )
    with pytest.raises(JsimInvalid) as caught:
        validate_jsim(bad)
    assert caught.value.line == bogus_line
    assert "bogusElement" in caught.value.message
    assert f"line {bogus_line}" in str(caught.value)


def test_non_sim_root_rejected(tmp_path):
    # `node` is a global element of SIMmodeldefinition.xsd, so the XSD alone accepts it as root.
    bad = tmp_path / "node.jsim"
    bad.write_text('<?xml version="1.0"?>\n<node name="Sink"><section className="JobSink"/></node>\n')
    with pytest.raises(JsimInvalid) as caught:
        validate_jsim(bad)
    assert caught.value.line == 2
    assert "'node'" in caught.value.message


def test_malformed_xml_rejected_with_line_number(tmp_path):
    bad = tmp_path / "broken.jsim"
    bad.write_text('<?xml version="1.0"?>\n<sim>\n<node>\n</sim>\n')
    with pytest.raises(JsimInvalid) as caught:
        validate_jsim(bad)
    assert caught.value.line is not None and caught.value.line >= 3
