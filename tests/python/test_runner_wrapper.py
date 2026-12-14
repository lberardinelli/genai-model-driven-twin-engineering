# SPDX-License-Identifier: Apache-2.0
"""The Python wrapper of the Java ETL runner (task T010, contracts/runner-cli.md).

Runs the real runner jar built by `scripts/check.sh` on the fixtures of the runner's own tests
(`tests/fixtures/runner/`, task T008).
"""

from pathlib import Path

import pytest

from aml2pmif import paths
from aml2pmif.runner import RunnerError, RunResult, model_spec, run_etl, validate

FIXTURES = Path(__file__).resolve().parents[1] / "fixtures" / "runner"
LIBRARY_ECORE = FIXTURES / "library.ecore"


def test_paths_point_into_the_repository(repo_root):
    assert paths.REPO_ROOT == repo_root
    assert paths.CAEX_ECORE == repo_root / "inputs" / "CAEX30.ecore"
    assert paths.TABLE_ECORE == repo_root / "inputs" / "Table.ecore"
    assert paths.PMIF_ECORE == repo_root / "metamodels" / "pmif.ecore"
    assert paths.TRANSFORMATIONS == repo_root / "transformations"
    assert paths.RUNNER_JAR == repo_root / "runner" / "target" / "aml2pmif-runner.jar"
    assert paths.JMT_SCHEMAS == repo_root / "build" / "jmt-schemas"
    assert paths.CAEX_ECORE.is_file()
    assert paths.TABLE_ECORE.is_file()


def test_output_file_names_follow_the_chain_contract():
    assert paths.PMIF_XMI == "pmif.xmi"
    assert paths.JSIM == "jmt-model.jsim"
    assert paths.JSIM_RESULT == "jmt-model.jsim-result.jsim"
    assert paths.JMT_STDOUT == "jmt-stdout.log"
    assert paths.JMT_STDERR == "jmt-stderr.log"
    assert paths.TABLE_XMI == "table.xmi"
    assert paths.REPORT_MD == "report.md"
    assert paths.RUN_LOG == "run.log"
    assert paths.JMT_DIR == ".jmt"


def test_jmt_jar_defaults_to_inputs(monkeypatch, repo_root):
    monkeypatch.delenv(paths.JMT_JAR_ENV, raising=False)
    assert paths.jmt_jar() == repo_root / "inputs" / "JMT-singlejar-1.5.0.jar"
    assert paths.jmt_jar().is_file()


def test_jmt_jar_overridable_by_environment(monkeypatch, tmp_path):
    missing = tmp_path / "no-such-jmt.jar"
    monkeypatch.setenv("AML2PMIF_JMT_JAR", str(missing))
    assert paths.jmt_jar() == missing


def test_runner_jar_fixture_is_the_built_jar(runner_jar):
    assert runner_jar == paths.RUNNER_JAR
    assert runner_jar.is_file()


def test_model_spec_formats_the_runner_syntax(tmp_path):
    assert model_spec("CAEX", "emf", tmp_path / "a.aml", tmp_path / "b.ecore") == (
        f"CAEX=emf,{tmp_path / 'a.aml'},{tmp_path / 'b.ecore'}"
    )
    assert model_spec("JSIM", "xml", tmp_path / "m.jsim") == f"JSIM=xml,{tmp_path / 'm.jsim'}"
    with pytest.raises(ValueError):
        model_spec("X", "csv", tmp_path / "a")
    with pytest.raises(ValueError):
        model_spec("X", "emf", tmp_path / "a.xmi")
    with pytest.raises(ValueError):
        model_spec("X", "xml", tmp_path / "out,1" / "m.jsim")
    with pytest.raises(ValueError):
        model_spec("A=B", "xml", tmp_path / "m.jsim")


def test_runner_error_without_prefix_keeps_the_first_stderr_line(monkeypatch, tmp_path):
    from aml2pmif import runner

    monkeypatch.setattr(runner.paths, "RUNNER_JAR", tmp_path / "no-such-runner.jar")
    with pytest.raises(RunnerError) as info:
        validate(tmp_path / "m.xmi", tmp_path / "m.ecore", tmp_path / "java-tmp")
    assert info.value.message.startswith("ERROR: runner exited with code 1: ")
    assert "no-such-runner.jar" in info.value.message


def test_validate_valid_fixture_prints_ok(runner_jar, tmp_path):
    result = validate(FIXTURES / "library.xmi", LIBRARY_ECORE, tmp_path / "java-tmp")
    assert isinstance(result, RunResult)
    assert result.returncode == 0
    assert result.stdout.strip() == "OK"
    assert (tmp_path / "java-tmp").is_dir()


def test_validate_invalid_fixture_raises_runner_error(runner_jar, tmp_path):
    with pytest.raises(RunnerError) as info:
        validate(FIXTURES / "library-invalid.xmi", LIBRARY_ECORE, tmp_path / "java-tmp")
    error = info.value
    assert error.message.startswith("ERROR:")
    assert str(error) == error.message
    assert error.returncode == 1
    assert "ERROR:" in error.stderr


def test_run_etl_copies_and_passes_params(runner_jar, tmp_path):
    target = tmp_path / "copy.xmi"
    result = run_etl(
        FIXTURES / "copy.etl",
        [model_spec("SRC", "emf", FIXTURES / "library.xmi", LIBRARY_ECORE)],
        [model_spec("TGT", "emf", target, LIBRARY_ECORE)],
        None,
        tmp_path / "java-tmp",
    )
    assert result.returncode == 0
    assert target.is_file()
    validate(target, LIBRARY_ECORE, tmp_path / "java-tmp")


def test_run_etl_throw_raises_with_script_message(runner_jar, tmp_path):
    target = tmp_path / "never.xmi"
    with pytest.raises(RunnerError) as info:
        run_etl(
            FIXTURES / "throw.etl",
            [model_spec("SRC", "emf", FIXTURES / "library.xmi", LIBRARY_ECORE)],
            [model_spec("TGT", "emf", target, LIBRARY_ECORE)],
            {},
            tmp_path / "java-tmp",
        )
    assert info.value.message.startswith("ERROR:")
    assert "rejected" in info.value.message
    assert "\tat " not in info.value.message
    assert info.value.returncode == 1
    assert not target.exists()


def test_run_etl_params_and_script_output(runner_jar, tmp_path):
    target = tmp_path / "param.xmi"
    result = run_etl(
        FIXTURES / "param.etl",
        [],
        [model_spec("TGT", "emf", target, LIBRARY_ECORE)],
        {"seed": "42", "label": "demo"},
        tmp_path / "java-tmp",
    )
    assert "seed=42" in result.stdout.splitlines()
    assert "WARNING: label is demo" in result.stderr.splitlines()
    assert target.is_file()
