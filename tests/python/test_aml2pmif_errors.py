# SPDX-License-Identifier: Apache-2.0
"""Input checks of `transformations/aml2pmif.etl` (contracts/plant-model.md §Errors, SC-004).

Each case runs the runner on a mutated copy of `examples/ppu.aml` (conftest `mutate_plant`) and
asserts exit 1, the message content of the contract and that no `pmif.xmi` was written.
"""

from pathlib import Path

import pytest
from lxml import etree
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


def _element(root, name: str):
    """The plant internal element named `name` (exactly one)."""
    found = [e for e in root.iter(_q("InternalElement")) if e.get("Name") == name]
    assert len(found) == 1, f"the PPU has {len(found)} elements named {name}"
    return found[0]


def _add_role(element, path: str) -> None:
    """Adds a SupportedRoleClass with role class path `path` after the element's last role."""
    role = etree.SubElement(element, _q("SupportedRoleClass"))
    role.set("RefRoleClassPath", path)


#: Unsupported PMIF roles and their role class paths in PMIFRoleClassLib (A-7, Fig. 3).
UNSUPPORTED_ROLES = {
    "ClosedWorkload": "PMIFRoleClassLib/Workload/ClosedWorkload",
    "SourceNode": "PMIFRoleClassLib/Node/NonServerNode/SourceNode",
    "SinkNode": "PMIFRoleClassLib/Node/NonServerNode/SinkNode",
    "Arc": "PMIFRoleClassLib/Arc",
    "QueuingNetworkModel": "PMIFRoleClassLib/QueuingNetworkModel",
    "Workload": "PMIFRoleClassLib/Workload",
    "Node": "PMIFRoleClassLib/Node",
    "NonServerNode": "PMIFRoleClassLib/Node/NonServerNode",
}


@pytest.mark.parametrize("role", sorted(UNSUPPORTED_ROLES))
def test_e5_unsupported_role(runner_jar, tmp_path, role):
    plant = mutate_plant(tmp_path, lambda root: _add_role(_element(root, "Crane"), UNSUPPORTED_ROLES[role]))
    error = _transform_fails(plant, tmp_path / "out")
    assert "'Crane'" in error.message
    assert f"'{role}'" in error.message
    if role == "ClosedWorkload":
        assert "only open workloads are supported" in error.message
    else:
        assert "only open workloads are supported" not in error.message


def test_e5_closed_workload_instead_of_open(runner_jar, tmp_path):
    def edit(root):
        role = _element(root, "MT").find(_q("SupportedRoleClass"))
        role.set("RefRoleClassPath", UNSUPPORTED_ROLES["ClosedWorkload"])

    error = _transform_fails(mutate_plant(tmp_path, edit), tmp_path / "out")
    assert "'MT'" in error.message
    assert "'ClosedWorkload'" in error.message
    assert "only open workloads are supported" in error.message


def test_e5_unsupported_role_in_role_requirements(runner_jar, tmp_path):
    def edit(root):
        requirement = etree.SubElement(_element(root, "Stamp"), _q("RoleRequirements"))
        requirement.set("RefBaseRoleClassPath", UNSUPPORTED_ROLES["SinkNode"])

    error = _transform_fails(mutate_plant(tmp_path, edit), tmp_path / "out")
    assert "'Stamp'" in error.message
    assert "'SinkNode'" in error.message


@pytest.mark.parametrize(
    ("element", "new_name", "kind"),
    [("Crane", "Stack", "server"), ("PWT", "MT", "workload")],
)
def test_e6_duplicate_name(runner_jar, tmp_path, element, new_name, kind):
    plant = mutate_plant(tmp_path, lambda root: _element(root, element).set("Name", new_name))
    error = _transform_fails(plant, tmp_path / "out")
    assert f"duplicate {kind} name '{new_name}'" in error.message


@pytest.mark.parametrize("reserved", ["Source", "Sink"])
def test_e6_server_named_like_source_or_sink(runner_jar, tmp_path, reserved):
    plant = mutate_plant(tmp_path, lambda root: _element(root, "Stack").set("Name", reserved))
    error = _transform_fails(plant, tmp_path / "out")
    assert f"'{reserved}'" in error.message
    assert "reserved" in error.message


@pytest.mark.parametrize("side", ["RefPartnerSideA", "RefPartnerSideB"])
def test_e11_link_side_unknown_interface(runner_jar, tmp_path, side):
    def edit(root):
        link = next(l for l in root.iter(_q("InternalLink")) if l.get("Name") == "Stamp->Crane")
        link.set(side, "Nowhere.FlowIn")

    error = _transform_fails(mutate_plant(tmp_path, edit), tmp_path / "out")
    assert "'Stamp->Crane'" in error.message
    assert "unknown interface ID 'Nowhere.FlowIn'" in error.message


def _attribute(element, name: str):
    """The direct child Attribute of `element` named `name` (exactly one)."""
    found = [a for a in element.findall(_q("Attribute")) if a.get("Name") == name]
    assert len(found) == 1, f"{element.get('Name')} has {len(found)} attributes named {name}"
    return found[0]


def _set_value(element, name: str, value: str) -> None:
    _attribute(element, name).find(_q("Value")).text = value


def _link(root, name: str):
    """The internal link named `name` (exactly one)."""
    found = [l for l in root.iter(_q("InternalLink")) if l.get("Name") == name]
    assert len(found) == 1, f"the PPU has {len(found)} links named {name}"
    return found[0]


def _remove(element) -> None:
    element.getparent().remove(element)


#: E7 targets: a product with `ArrivalRate` and a process step with `ServiceTime` (A-11).
NUMERIC_ATTRIBUTES = [("MT", "ArrivalRate"), ("MT_S2", "ServiceTime")]


@pytest.mark.parametrize(("element", "attribute"), NUMERIC_ATTRIBUTES)
def test_e7_attribute_missing(runner_jar, tmp_path, element, attribute):
    plant = mutate_plant(tmp_path, lambda root: _remove(_attribute(_element(root, element), attribute)))
    error = _transform_fails(plant, tmp_path / "out")
    assert f"'{element}'" in error.message
    assert f"'{attribute}'" in error.message
    assert "missing" in error.message


@pytest.mark.parametrize("empty", [False, True])
@pytest.mark.parametrize(("element", "attribute"), NUMERIC_ATTRIBUTES)
def test_e7_attribute_without_value(runner_jar, tmp_path, element, attribute, empty):
    # No `Value` child, or an empty `<Value></Value>` (EMF loads both as an unset value).
    def edit(root):
        value = _attribute(_element(root, element), attribute).find(_q("Value"))
        if empty:
            value.text = ""
        else:
            _remove(value)

    plant = mutate_plant(tmp_path, edit)
    error = _transform_fails(plant, tmp_path / "out")
    assert f"'{element}'" in error.message
    assert f"'{attribute}'" in error.message
    assert "missing" in error.message


@pytest.mark.parametrize("value", ["abc", "  ", "NaN", "Infinity", "1d", "0x10"])
@pytest.mark.parametrize(("element", "attribute"), NUMERIC_ATTRIBUTES)
def test_e7_attribute_non_numeric(runner_jar, tmp_path, element, attribute, value):
    plant = mutate_plant(tmp_path, lambda root: _set_value(_element(root, element), attribute, value))
    error = _transform_fails(plant, tmp_path / "out")
    assert f"'{element}'" in error.message
    assert f"'{attribute}'" in error.message
    assert "not a number" in error.message


@pytest.mark.parametrize("value", ["0", "0.0", "-0.5"])
@pytest.mark.parametrize(("element", "attribute"), NUMERIC_ATTRIBUTES)
def test_e7_attribute_not_positive(runner_jar, tmp_path, element, attribute, value):
    plant = mutate_plant(tmp_path, lambda root: _set_value(_element(root, element), attribute, value))
    error = _transform_fails(plant, tmp_path / "out")
    assert f"'{element}'" in error.message
    assert f"'{attribute}'" in error.message
    assert "> 0" in error.message
    assert f"'{value}'" in error.message


@pytest.mark.parametrize(("element", "attribute"), NUMERIC_ATTRIBUTES)
def test_e7_attribute_out_of_range(runner_jar, tmp_path, element, attribute):
    # Well-formed but beyond the double range: it would parse to Infinity.
    plant = mutate_plant(tmp_path, lambda root: _set_value(_element(root, element), attribute, "1e999"))
    error = _transform_fails(plant, tmp_path / "out")
    assert f"'{element}'" in error.message
    assert f"'{attribute}'" in error.message
    assert "out of range" in error.message
    assert "'1e999'" in error.message


def test_e8_product_without_process(runner_jar, tmp_path):
    plant = mutate_plant(tmp_path, lambda root: _remove(_link(root, "MT-MT_Process")))
    error = _transform_fails(plant, tmp_path / "out")
    assert "'MT'" in error.message
    assert "no linked process" in error.message


def test_e8_process_without_steps(runner_jar, tmp_path):
    def edit(root):
        process = _element(root, "MT_Process")
        for step in process.findall(_q("InternalElement")):
            _remove(step)
        for link in [l for l in root.iter(_q("InternalLink")) if l.get("Name").startswith("MT_S")]:
            _remove(link)  # their step interfaces are gone (E11 otherwise)

    error = _transform_fails(mutate_plant(tmp_path, edit), tmp_path / "out")
    assert "'MT'" in error.message
    assert "'MT_Process'" in error.message
    assert "no steps" in error.message


def test_e9_step_linked_to_no_element(runner_jar, tmp_path):
    plant = mutate_plant(tmp_path, lambda root: _remove(_link(root, "MT_S3-Stamp")))
    error = _transform_fails(plant, tmp_path / "out")
    assert "'MT_S3'" in error.message
    assert "linked to no element" in error.message


def test_e9_step_linked_to_non_server(runner_jar, tmp_path):
    # MT_S3 linked to the product MT instead of the resource Stamp.
    plant = mutate_plant(tmp_path, lambda root: _link(root, "MT_S3-Stamp").set("RefPartnerSideB", "MT.Process"))
    error = _transform_fails(plant, tmp_path / "out")
    assert "'MT_S3'" in error.message
    assert "'MT'" in error.message
    assert "not a Server" in error.message


def test_e10_consecutive_steps_without_connector(runner_jar, tmp_path):
    # MT_S2 (Crane) -> MT_S3 (Stamp) loses its connector.
    plant = mutate_plant(tmp_path, lambda root: _remove(_link(root, "Crane->Stamp")))
    error = _transform_fails(plant, tmp_path / "out")
    assert "workload 'MT'" in error.message
    assert "'Crane'" in error.message
    assert "'Stamp'" in error.message
    assert "no connector" in error.message


def test_e10_connector_in_wrong_direction(runner_jar, tmp_path):
    # Connectors are directed A -> B (A-3): Stamp->Crane does not serve Crane -> Stamp.
    def edit(root):
        link = _link(root, "Crane->Stamp")
        link.set("RefPartnerSideA", "Stamp.FlowOut")
        link.set("RefPartnerSideB", "Crane.FlowIn")

    error = _transform_fails(mutate_plant(tmp_path, edit), tmp_path / "out")
    assert "workload 'MT'" in error.message
    assert "from server 'Crane' to server 'Stamp'" in error.message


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
