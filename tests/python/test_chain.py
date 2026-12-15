# SPDX-License-Identifier: Apache-2.0
"""The chain steps and `run_chain` (tasks T028, T029; contracts/chain-cli.md, data-model.md §8)."""

from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import chain, paths
from aml2pmif.jsim_check import validate_jsim
from aml2pmif.simulate import MeasureResult

from conftest import CAEX_NS, PPU_AML, mutate_plant


def _q(tag: str) -> str:
    return f"{{{CAEX_NS}}}{tag}"


def _element(root, name: str):
    found = [e for e in root.iter(_q("InternalElement")) if e.get("Name") == name]
    assert len(found) == 1, f"the PPU has {len(found)} elements named {name}"
    return found[0]


def _attribute(element, name: str):
    found = [a for a in element.findall(_q("Attribute")) if a.get("Name") == name]
    assert len(found) == 1, f"{element.get('Name')} has {len(found)} attributes named {name}"
    return found[0]


def _remove_service_time(root) -> None:
    attribute = _attribute(_element(root, "MT_S2"), "ServiceTime")
    attribute.getparent().remove(attribute)


def _saturate_crane(root) -> None:
    # Crane: U = 0.08 · 2 · 6 (MT) + 0.18 (PWT, PBT) = 1.14 (data-model.md §Analytic oracle).
    _attribute(_element(root, "MT"), "ArrivalRate").find(_q("Value")).text = "0.08"


def _add_ppr_only_resource(root) -> None:
    ppu = _element(root, "PPU")
    position = next(
        (i for i, child in enumerate(ppu) if child.tag == _q("InternalLink")), len(ppu)
    )
    element = etree.Element(_q("InternalElement"), Name="Buffer", ID="IE_Buffer")
    etree.SubElement(element, _q("RoleRequirements"), RefBaseRoleClassPath="PPRRoleClassLib/Resource")
    ppu.insert(position, element)


def _log(out: Path) -> list[str]:
    return (out / paths.RUN_LOG).read_text(encoding="utf-8").splitlines()


def test_aml2pmif_and_pmif2jsim_on_the_ppu(runner_jar, tmp_path):
    out = tmp_path / "out"
    log = chain.RunLog(out)
    pmif = chain.step_aml2pmif(PPU_AML, out, log)
    assert pmif == out / paths.PMIF_XMI and pmif.is_file()
    jsim = chain.step_pmif2jsim(out, 42, log)
    assert jsim == out / paths.JSIM
    validate_jsim(jsim)
    assert etree.parse(str(jsim)).getroot().get("seed") == "42"
    lines = _log(out)
    # Each transition, in order, with the step name (data-model.md §8).
    transitions = [line for line in lines if line.startswith("step ")]
    assert transitions == [
        "step 'aml2pmif' running",
        "step 'aml2pmif' done",
        "step 'pmif2jsim' running",
        "step 'pmif2jsim' done",
    ]
    # Runner command lines: etl + validate for aml2pmif, etl for pmif2jsim.
    commands = [line for line in lines if line.startswith("command: ")]
    assert len(commands) == 3
    assert "aml2pmif.etl" in commands[0]
    assert " validate " in commands[1]
    assert "pmif2jsim.etl" in commands[2] and "seed=42" in commands[2]
    # The runner's temp dir is inside the output folder (FR-023).
    assert all(f"-Djava.io.tmpdir={out / paths.JMT_DIR / 'tmp'}" in c for c in commands)


def test_aml2pmif_failure_names_the_element_and_attribute(runner_jar, tmp_path):
    plant = mutate_plant(tmp_path, _remove_service_time)
    out = tmp_path / "out"
    with pytest.raises(chain.StepError) as caught:
        chain.step_aml2pmif(plant, out, chain.RunLog(out))
    error = caught.value
    assert error.step == "aml2pmif"
    assert "MT_S2" in error.cause and "ServiceTime" in error.cause
    assert not error.cause.startswith("ERROR:")
    assert str(error) == f"step 'aml2pmif' failed: {error.cause}"
    assert not (out / paths.PMIF_XMI).exists()
    lines = _log(out)
    assert "step 'aml2pmif' running" in lines
    assert f"aml2pmif: step 'aml2pmif' failed: {error.cause}" in lines
    assert "step 'aml2pmif' done" not in lines


def test_pmif2jsim_rejects_a_saturated_server(runner_jar, tmp_path):
    plant = mutate_plant(tmp_path, _saturate_crane)
    out = tmp_path / "out"
    log = chain.RunLog(out)
    chain.step_aml2pmif(plant, out, log)
    # A stale JMT model of an earlier run is deleted before the step runs.
    stale = out / paths.JSIM
    stale.write_text("stale", encoding="utf-8")
    with pytest.raises(chain.StepError) as caught:
        chain.step_pmif2jsim(out, 42, log)
    error = caught.value
    assert error.step == "pmif2jsim"
    assert "'Crane'" in error.cause and "1.1400" in error.cause
    assert (out / paths.PMIF_XMI).is_file()
    assert not stale.exists()
    lines = _log(out)
    assert "step 'aml2pmif' done" in lines
    assert f"aml2pmif: step 'pmif2jsim' failed: {error.cause}" in lines


def test_stale_pmif_is_deleted_before_a_failing_aml2pmif(runner_jar, tmp_path):
    out = tmp_path / "out"
    out.mkdir()
    (out / paths.PMIF_XMI).write_text("stale", encoding="utf-8")
    plant = mutate_plant(tmp_path, _remove_service_time)
    with pytest.raises(chain.StepError):
        chain.step_aml2pmif(plant, out, chain.RunLog(out))
    assert not (out / paths.PMIF_XMI).exists()


def test_runner_warnings_go_to_the_run_log(runner_jar, tmp_path):
    plant = mutate_plant(tmp_path, _add_ppr_only_resource)
    out = tmp_path / "out"
    chain.step_aml2pmif(plant, out, chain.RunLog(out))
    assert (
        "WARNING: element 'Buffer' has PPR role 'Resource' but no PMIF role; ignored" in _log(out)
    )


def test_a_plant_path_the_runner_cannot_take_is_a_step_error(tmp_path):
    plant = tmp_path / "a,b.aml"
    plant.write_bytes(PPU_AML.read_bytes())
    out = tmp_path / "out"
    with pytest.raises(chain.StepError) as caught:
        chain.step_aml2pmif(plant, out, chain.RunLog(out))
    assert caught.value.step == "aml2pmif"
    assert f"aml2pmif: {caught.value}" in _log(out)


def test_an_output_that_cannot_be_deleted_is_a_step_error(tmp_path):
    out = tmp_path / "out"
    (out / paths.PMIF_XMI).mkdir(parents=True)
    with pytest.raises(chain.StepError) as caught:
        chain.step_aml2pmif(PPU_AML, out, chain.RunLog(out))
    assert caught.value.step == "aml2pmif"
    lines = _log(out)
    assert lines[0] == "step 'aml2pmif' running"
    assert f"aml2pmif: {caught.value}" in lines


#: Files of a successful run (contracts/chain-cli.md §Output folder after a successful run).
RUN_OUTPUTS = (
    paths.PMIF_XMI,
    paths.JSIM,
    paths.JSIM_RESULT,
    paths.JMT_STDOUT,
    paths.JMT_STDERR,
    paths.TABLE_XMI,
    paths.REPORT_MD,
    paths.RUN_LOG,
)


def test_run_chain_on_the_ppu_into_a_missing_folder(runner_jar, tmp_path):
    # US2 scenario 1: a missing output folder (with parents) is created.
    out = tmp_path / "missing" / "parent" / "out"
    report = chain.run_chain(PPU_AML, out)
    assert report == out / paths.REPORT_MD
    for name in RUN_OUTPUTS:
        assert (out / name).is_file(), name
    text = report.read_text(encoding="utf-8")
    assert "- Plant model: `ppu.aml`" in text and "- Seed: 42" in text
    lines = _log(out)
    transitions = [line for line in lines if line.startswith("step ")]
    assert transitions == [f"step '{s}' {state}" for s in chain.STEPS for state in ("running", "done")]
    commands = [line for line in lines if line.startswith("command: ")]
    # aml2pmif: etl + validate; pmif2jsim: etl; simulate: JMT; results2table: etl + validate.
    assert len(commands) == 6
    assert "jmt.commandline.Jmt" in commands[3] and "-seed 42" in commands[3]
    assert "results2table.etl" in commands[4]
    assert " validate " in commands[5] and paths.TABLE_XMI in commands[5]
    # Everything the JVMs write stays in the output folder (FR-023).
    assert f"-Duser.home={out.resolve() / paths.JMT_DIR / 'home'}" in commands[3]


def test_run_chain_passes_the_seed(runner_jar, tmp_path, monkeypatch):
    out = tmp_path / "out"
    seen = {}
    real = chain.simulate.simulate

    def spy(jsim, out_dir):
        seen["seed"] = chain.simulate.read_seed(jsim)
        return real(jsim, out_dir)

    monkeypatch.setattr(chain.simulate, "simulate", spy)
    chain.run_chain(PPU_AML, out, seed=7)
    assert seen["seed"] == "7"
    assert "- Seed: 7" in (out / paths.REPORT_MD).read_text(encoding="utf-8")


def test_unsuccessful_measures_are_warnings(tmp_path, monkeypatch):
    out = tmp_path / "out"
    out.mkdir()
    (out / paths.JSIM).write_bytes((paths.REPO_ROOT / "tests/fixtures/jmt/mm1.jsim").read_bytes())

    def fake(jsim, out_dir):
        return {
            ("Q1", "Utilization"): MeasureResult(0.5, True),
            ("Q1", "Throughput"): MeasureResult(0.5, False),
        }

    monkeypatch.setattr(chain.simulate, "simulate", fake)
    chain.step_simulate(out, chain.RunLog(out))
    lines = _log(out)
    assert (
        "WARNING: station 'Q1' measure 'Throughput': precision not reached"
        " (successful=\"false\"); value reported" in lines
    )
    assert not any("'Utilization'" in line for line in lines if line.startswith("WARNING:"))
    assert "step 'simulate' done" in lines


def test_simulate_failure_is_a_step_error(tmp_path, monkeypatch):
    out = tmp_path / "out"
    out.mkdir()
    (out / paths.JSIM).write_bytes((paths.REPO_ROOT / "tests/fixtures/jmt/mm1.jsim").read_bytes())
    (out / paths.JSIM_RESULT).write_text("stale", encoding="utf-8")
    monkeypatch.setenv(paths.JMT_JAR_ENV, str(tmp_path / "no-such.jar"))
    with pytest.raises(chain.StepError) as caught:
        chain.step_simulate(out, chain.RunLog(out))
    assert caught.value.step == "simulate" and "no-such.jar" in caught.value.cause
    assert not (out / paths.JSIM_RESULT).exists()
    assert (out / paths.JMT_STDERR).is_file()
    assert f"aml2pmif: {caught.value}" in _log(out)


def test_results2table_failure_is_a_step_error(runner_jar, tmp_path):
    out = tmp_path / "out"
    out.mkdir()
    (out / paths.PMIF_XMI).write_bytes((paths.REPO_ROOT / "tests/fixtures/pmif/mm1.xmi").read_bytes())
    (out / paths.JSIM_RESULT).write_text("<solutions/>", encoding="utf-8")
    with pytest.raises(chain.StepError) as caught:
        chain.step_results2table(out, chain.RunLog(out))
    assert caught.value.step == "results2table"
    assert "Q1" in caught.value.cause and not caught.value.cause.startswith("ERROR:")
    assert not (out / paths.TABLE_XMI).exists()


def test_table2report_on_the_mm1_table(tmp_path):
    out = tmp_path / "out"
    out.mkdir()
    (out / paths.TABLE_XMI).write_bytes(
        (paths.REPO_ROOT / "tests/fixtures/table/mm1-table.xmi").read_bytes()
    )
    report = chain.step_table2report(tmp_path / "plant.aml", out, 42, chain.RunLog(out))
    assert report == out / paths.REPORT_MD
    assert "- Plant model: `plant.aml`" in report.read_text(encoding="utf-8")


def test_table2report_failure_is_a_step_error(tmp_path):
    out = tmp_path / "out"
    out.mkdir()
    (out / paths.TABLE_XMI).write_text("not xml", encoding="utf-8")
    (out / paths.REPORT_MD).write_text("stale", encoding="utf-8")
    with pytest.raises(chain.StepError) as caught:
        chain.step_table2report(PPU_AML, out, 42, chain.RunLog(out))
    assert caught.value.step == "table2report" and paths.TABLE_XMI in caught.value.cause
    assert not (out / paths.REPORT_MD).exists()


def test_run_chain_stops_at_the_first_failure(runner_jar, tmp_path):
    plant = mutate_plant(tmp_path, _saturate_crane)
    out = tmp_path / "out"
    with pytest.raises(chain.StepError) as caught:
        chain.run_chain(plant, out)
    assert caught.value.step == "pmif2jsim"
    assert (out / paths.PMIF_XMI).is_file()
    lines = _log(out)
    # Later steps stay pending (data-model.md §8).
    assert not any("'simulate'" in line for line in lines)


def test_run_log_appends(tmp_path):
    out = tmp_path / "missing" / "out"
    log = chain.RunLog(out)
    log.write("first")
    chain.RunLog(out).write("second")
    assert _log(out) == ["first", "second"]
