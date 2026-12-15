# SPDX-License-Identifier: Apache-2.0
"""Headless JMT simulation and the structural check of its results (tasks T022, T025; R-4, R-6)."""

from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import paths
from aml2pmif.runner import model_spec, run_etl
from aml2pmif.simulate import MeasureResult, SimulationError, read_results, simulate

FIXTURES = paths.REPO_ROOT / "tests" / "fixtures" / "jmt"
MM1_JSIM = FIXTURES / "mm1.jsim"
MM1_RESULT = FIXTURES / "mm1-result.jsim"

MM1_KEYS = {("Q1", "Utilization"), ("Q1", "Throughput"), ("Q1", "Response Time")}


def _home_jmt_snapshot() -> dict[str, tuple[int, int]] | None:
    """Files under the real `~/JMT` with size and mtime, or None if the folder does not exist."""
    home_jmt = Path.home() / "JMT"
    if not home_jmt.is_dir():
        return None
    return {
        str(p.relative_to(home_jmt)): (p.stat().st_size, p.stat().st_mtime_ns)
        for p in home_jmt.rglob("*")
        if p.is_file()
    }


@pytest.fixture(scope="module")
def mm1_runs(tmp_path_factory):
    """`mm1.jsim` simulated twice (seed 42 recorded in the model) into two fresh folders."""
    before = _home_jmt_snapshot()
    outs, results = [], []
    for name in ("run1", "run2"):
        out = tmp_path_factory.mktemp(name)
        results.append(simulate(MM1_JSIM, out))
        outs.append(out)
    return outs, results, before


def test_same_seed_gives_byte_identical_results(mm1_runs):
    (out1, out2), _, _ = mm1_runs
    first = (out1 / paths.JSIM_RESULT).read_bytes()
    second = (out2 / paths.JSIM_RESULT).read_bytes()
    assert first == second  # FR-018, research R-4 fact 5


def test_mm1_values_near_the_analytic_ones(mm1_runs):
    _, (result, _), _ = mm1_runs
    assert set(result) == MM1_KEYS
    expected = {"Utilization": 0.5, "Throughput": 0.5, "Response Time": 2.0}
    for (station, kind), measure in result.items():
        assert isinstance(measure, MeasureResult)
        assert measure.mean == pytest.approx(expected[kind], rel=0.10), (station, kind)
        assert measure.successful is True


def test_logs_and_jmt_files_stay_in_the_output_folder(mm1_runs):
    (out1, _), _, before = mm1_runs
    assert (out1 / paths.JSIM).is_file()
    assert (out1 / paths.JMT_STDOUT).is_file()
    assert (out1 / paths.JMT_STDERR).is_file()
    assert (out1 / paths.JMT_DIR / "home").is_dir()
    assert (out1 / paths.JMT_DIR / "tmp").is_dir()
    assert _home_jmt_snapshot() == before  # nothing written under the real ~/JMT (FR-023)


def test_stored_fixture_equals_a_fresh_run(mm1_runs):
    (out1, _), _, _ = mm1_runs
    assert (out1 / paths.JSIM_RESULT).read_bytes() == MM1_RESULT.read_bytes()


def test_read_results_of_the_stored_fixture():
    result = read_results(MM1_RESULT, sorted(MM1_KEYS))
    assert set(result) == MM1_KEYS
    assert result[("Q1", "Utilization")].mean == pytest.approx(0.5, rel=0.10)


def test_missing_jar_raises_and_keeps_stderr_log(tmp_path, monkeypatch):
    missing = tmp_path / "no-such-jmt.jar"
    monkeypatch.setenv(paths.JMT_JAR_ENV, str(missing))
    out = tmp_path / "out"
    with pytest.raises(SimulationError, match="no-such-jmt.jar"):
        simulate(MM1_JSIM, out)
    stderr_log = out / paths.JMT_STDERR
    assert stderr_log.is_file()
    assert "no-such-jmt.jar" in stderr_log.read_text()
    assert not (out / paths.JSIM_RESULT).exists()


def test_results_with_a_measure_removed_raise_naming_station_and_type(tmp_path):
    tree = etree.parse(str(MM1_RESULT))
    for measure in tree.getroot().findall("measure"):
        if measure.get("type") == "Throughput":
            measure.getparent().remove(measure)
    bad = tmp_path / "bad-result.jsim"
    tree.write(str(bad))
    with pytest.raises(SimulationError) as caught:
        read_results(bad, sorted(MM1_KEYS))
    assert "'Q1'" in str(caught.value)
    assert "'Throughput'" in str(caught.value)


def test_non_numeric_mean_value_raises(tmp_path):
    tree = etree.parse(str(MM1_RESULT))
    for measure in tree.getroot().findall("measure"):
        if measure.get("type") == "Utilization":
            measure.set("meanValue", "NaN-ish")
    bad = tmp_path / "bad-result.jsim"
    tree.write(str(bad))
    with pytest.raises(SimulationError, match="'Utilization'"):
        read_results(bad, sorted(MM1_KEYS))


def test_missing_results_file_raises(tmp_path):
    with pytest.raises(SimulationError, match="results file"):
        read_results(tmp_path / "absent.jsim", sorted(MM1_KEYS))


def test_jmt_failure_raises_with_exit_code(tmp_path):
    # Without `xsi:noNamespaceSchemaLocation` JMT crashes (research R-4 fact 3): either a non-zero
    # exit or no results file, both a SimulationError.
    broken = tmp_path / "broken.jsim"
    broken.write_text(
        '<?xml version="1.0"?>\n<sim name="broken" seed="42">\n'
        '  <measure name="Q1_U" referenceNode="Q1" referenceUserClass="" type="Utilization"/>\n'
        "</sim>\n"
    )
    with pytest.raises(SimulationError):
        simulate(broken, tmp_path / "out")
    assert (tmp_path / "out" / paths.JMT_STDERR).is_file()


def test_malformed_model_raises_simulation_error(tmp_path):
    malformed = tmp_path / "malformed.jsim"
    malformed.write_text("<sim seed='42'>")
    with pytest.raises(SimulationError, match="cannot read JMT model"):
        simulate(malformed, tmp_path / "out")


def test_missing_model_raises_simulation_error(tmp_path):
    with pytest.raises(SimulationError, match="cannot copy JMT model"):
        simulate(tmp_path / "absent.jsim", tmp_path / "out")


def test_model_without_aggregate_measures_raises(tmp_path):
    empty = tmp_path / "empty.jsim"
    empty.write_text('<?xml version="1.0"?>\n<sim name="empty" seed="42"/>\n')
    with pytest.raises(SimulationError, match="no aggregate measure"):
        simulate(empty, tmp_path / "out")


PPU_SERVERS = ["Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"]


@pytest.fixture(scope="module")
def ppu_run(ppu_pmif, tmp_path_factory):
    """The JMT model generated from `ppu_pmif` with seed 42, simulated headless (task T025)."""
    out = tmp_path_factory.mktemp("ppu-sim")
    jsim = out / paths.JSIM
    run_etl(
        paths.TRANSFORMATIONS / "pmif2jsim.etl",
        [model_spec("PMIF", "emf", ppu_pmif, paths.PMIF_ECORE)],
        [model_spec("JSIM", "xml", jsim)],
        {"seed": "42"},
        out / "java-tmp",
    )
    return out, simulate(jsim, out)


def test_ppu_simulates_with_all_21_aggregate_measures(ppu_run):
    # US3 scenario 3: every requested (station, type) has an aggregate result with numeric mean.
    out, result = ppu_run
    expected = {(s, k) for s in PPU_SERVERS for k in ("Utilization", "Throughput", "Response Time")}
    assert len(expected) == 21
    assert set(result) == expected
    # read_results already rejects non-numeric means; check the values are also plausible.
    for (station, kind), m in result.items():
        assert m.mean >= 0, (station, kind)
        if kind == "Utilization":
            assert m.mean <= 1, station
    assert (out / paths.JSIM_RESULT).is_file()
    assert etree.parse(str(out / paths.JSIM)).getroot().get("seed") == "42"


def test_timeout_raises(tmp_path):
    with pytest.raises(SimulationError, match="timed out"):
        simulate(MM1_JSIM, tmp_path / "out", timeout=0.01)
    assert (tmp_path / "out" / paths.JMT_STDERR).is_file()
