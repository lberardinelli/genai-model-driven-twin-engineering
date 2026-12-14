# SPDX-License-Identifier: Apache-2.0
"""Input checks of `transformations/aml2pmif.etl` (contracts/plant-model.md §Errors, SC-004).

Each case runs the runner on a mutated copy of `examples/ppu.aml` (conftest `mutate_plant`) and
asserts exit 1, the message content of the contract and that no `pmif.xmi` was written.
"""

from pathlib import Path

import pytest
from conftest import CAEX_NS, PPU_AML, mutate_plant

from aml2pmif import paths
from aml2pmif.runner import RunnerError, model_spec, run_etl


def _q(tag: str) -> str:
    return f"{{{CAEX_NS}}}{tag}"


def _transform_fails(plant: Path, out: Path) -> RunnerError:
    """Runs aml2pmif.etl on `plant` into `out`; expects exit 1 and no `pmif.xmi`."""
    pmif = out / paths.PMIF_XMI
    with pytest.raises(RunnerError) as caught:
        run_etl(
            paths.TRANSFORMATIONS / "aml2pmif.etl",
            [model_spec("CAEX", "emf", plant, paths.CAEX_ECORE)],
            [model_spec("PMIF", "emf", pmif, paths.PMIF_ECORE)],
            None,
            out / "java-tmp",
        )
    error = caught.value
    assert error.returncode == 1, error.stderr
    assert error.message.startswith("ERROR: "), error.stderr
    assert not pmif.exists()
    return error


def _remove_role(root, role: str) -> None:
    """Removes every role reference whose last path segment is `role` (A-1)."""
    removed = 0
    for tag, attribute in (("SupportedRoleClass", "RefRoleClassPath"), ("RoleRequirements", "RefBaseRoleClassPath")):
        for ref in root.iter(_q(tag)):
            if ref.get(attribute, "").split("/")[-1] == role:
                ref.getparent().remove(ref)
                removed += 1
    assert removed, f"the PPU has no element with role {role}"


def test_e1_malformed_xml_names_file_and_parser_message(runner_jar, tmp_path):
    folder = tmp_path / "plant"
    folder.mkdir()
    plant = folder / "ppu.aml"
    text = PPU_AML.read_text(encoding="utf-8")
    plant.write_text(text[: len(text) // 2], encoding="utf-8")  # truncated: not well-formed
    error = _transform_fails(plant, tmp_path / "out")
    assert "ppu.aml" in error.message
    # "ERROR: cannot load '<path>': <parser message>"
    assert "': " in error.message, error.message
    assert error.message.split("': ", 1)[1].strip()


@pytest.mark.parametrize("version", ["2.15", "3.1"])
def test_e2_schema_version_not_3_0(runner_jar, tmp_path, version):
    plant = mutate_plant(tmp_path, lambda root: root.set("SchemaVersion", version))
    error = _transform_fails(plant, tmp_path / "out")
    assert "ppu.aml" in error.message
    assert "CAEX 3.0" in error.message
    assert f"'{version}'" in error.message


def test_e2_schema_version_missing(runner_jar, tmp_path):
    # CAEX30.ecore defaults schemaVersion to "3.00": the message must not report that default.
    plant = mutate_plant(tmp_path, lambda root: root.attrib.pop("SchemaVersion"))
    error = _transform_fails(plant, tmp_path / "out")
    assert "ppu.aml" in error.message
    assert "CAEX 3.0" in error.message
    assert "SchemaVersion is missing" in error.message
    assert "3.00" not in error.message


def test_e3_no_server(runner_jar, tmp_path):
    plant = mutate_plant(tmp_path, lambda root: _remove_role(root, "Server"))
    error = _transform_fails(plant, tmp_path / "out")
    assert "no element with PMIF role 'Server'" in error.message


def test_e4_no_open_workload(runner_jar, tmp_path):
    plant = mutate_plant(tmp_path, lambda root: _remove_role(root, "OpenWorkload"))
    error = _transform_fails(plant, tmp_path / "out")
    assert "no element with PMIF role 'OpenWorkload'" in error.message


def test_unmodified_copy_transforms(runner_jar, tmp_path):
    # Guard for the helper: a copy without edits passes the checks and writes pmif.xmi.
    plant = mutate_plant(tmp_path, lambda root: None)
    out = tmp_path / "out"
    run_etl(
        paths.TRANSFORMATIONS / "aml2pmif.etl",
        [model_spec("CAEX", "emf", plant, paths.CAEX_ECORE)],
        [model_spec("PMIF", "emf", out / paths.PMIF_XMI, paths.PMIF_ECORE)],
        None,
        out / "java-tmp",
    )
    assert (out / paths.PMIF_XMI).is_file()
