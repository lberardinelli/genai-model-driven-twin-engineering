# SPDX-License-Identifier: Apache-2.0
"""The one command `scripts/run.sh` (tasks T030, T031; contracts/chain-cli.md, US2, FR-023)."""

import os
import shutil
import subprocess
from pathlib import Path

import pytest

from aml2pmif import paths

from conftest import CAEX_NS, PPU_AML, mutate_plant

RUN_SH = paths.REPO_ROOT / "scripts" / "run.sh"

#: The PPU stations in PMIF server order (data-model.md §PPU: expected PMIF content).
PPU_STATIONS = ["Stack", "Crane", "Stamp", "Conveyor", "MT Ramp", "PWT Ramp", "PBT Ramp"]


def run(*args, timeout: float = 600) -> subprocess.CompletedProcess:
    return subprocess.run(
        [str(RUN_SH), *map(str, args)], capture_output=True, text=True, timeout=timeout
    )


def data_rows(report: Path) -> list[list[str]]:
    """The cells of each data row of the report's table (after header and separator)."""
    lines = [line for line in report.read_text(encoding="utf-8").splitlines() if line.startswith("|")]
    return [[cell.strip() for cell in line.strip("|").split("|")] for line in lines[2:]]


@pytest.fixture(scope="module")
def ppu_run(runner_jar, tmp_path_factory) -> tuple[subprocess.CompletedProcess, Path]:
    out = tmp_path_factory.mktemp("cli") / "ppu"
    return run(PPU_AML, out), out


def test_run_sh_is_executable():
    assert RUN_SH.is_file() and RUN_SH.stat().st_mode & 0o111
    assert "SPDX-License-Identifier: Apache-2.0" in RUN_SH.read_text(encoding="utf-8")


def test_no_arguments_is_a_usage_error():
    result = run()
    assert result.returncode == 2
    assert "usage:" in result.stderr


@pytest.mark.parametrize(
    "extra",
    [
        ["--seed", "abc"],
        ["--seed", "1.5"],
        ["--seed", "1_000"],
        ["--seed", " 7"],
        ["--seed", str(2**63)],
        ["--seed", str(-(2**63) - 1)],
        ["unexpected"],
    ],
)
def test_bad_arguments_are_usage_errors(tmp_path, extra):
    result = run(PPU_AML, tmp_path / "out", *extra)
    assert result.returncode == 2, result.stderr
    assert "usage:" in result.stderr
    assert not (tmp_path / "out").exists()


def test_missing_output_folder_argument_is_a_usage_error():
    result = run(PPU_AML)
    assert result.returncode == 2 and "usage:" in result.stderr


@pytest.mark.parametrize("plant", ["no-such.aml", "."])
def test_plant_path_not_a_file_is_a_usage_error(tmp_path, plant):
    result = run(tmp_path / plant, tmp_path / "out")
    assert result.returncode == 2
    assert "usage:" in result.stderr and "not a file" in result.stderr
    assert not (tmp_path / "out").exists()


def test_empty_output_folder_is_a_usage_error(tmp_path):
    result = subprocess.run(
        [str(RUN_SH), str(PPU_AML), ""], capture_output=True, text=True, timeout=60, cwd=tmp_path
    )
    assert result.returncode == 2 and "usage:" in result.stderr
    assert list(tmp_path.iterdir()) == []


def test_output_folder_that_is_a_file_is_a_usage_error(tmp_path):
    out = tmp_path / "out"
    out.write_text("not a folder", encoding="utf-8")
    result = run(PPU_AML, out)
    assert result.returncode == 2
    assert "usage:" in result.stderr and "not a folder" in result.stderr
    assert out.read_text(encoding="utf-8") == "not a folder"


def test_module_of_the_callers_folder_does_not_shadow_the_package(tmp_path):
    # `python -m` would put the caller's folder first on `sys.path`; run.sh passes `-P`.
    (tmp_path / "aml2pmif.py").write_text("raise SystemExit(99)\n", encoding="utf-8")
    result = subprocess.run(
        [str(RUN_SH)], capture_output=True, text=True, timeout=60, cwd=tmp_path
    )
    assert result.returncode == 2 and "usage:" in result.stderr


def test_ppu_run_writes_a_report_with_seven_stations(ppu_run):
    # US2 scenario 2.
    result, out = ppu_run
    assert result.returncode == 0, result.stderr
    report = out / paths.REPORT_MD
    rows = data_rows(report)
    assert [row[0] for row in rows] == PPU_STATIONS
    for row in rows:
        assert len(row) == 4
        for cell in row[1:]:
            float(cell)
            assert len(cell.split(".")[1]) == 4, cell
    assert "- Seed: 42" in report.read_text(encoding="utf-8")


def test_same_seed_gives_a_byte_identical_report(ppu_run, tmp_path):
    # US2 scenario 4, SC-003.
    first, out = ppu_run
    assert first.returncode == 0, first.stderr
    again = tmp_path / "again"
    second = run(PPU_AML, again, "--seed", "42")
    assert second.returncode == 0, second.stderr
    assert (again / paths.REPORT_MD).read_bytes() == (out / paths.REPORT_MD).read_bytes()


def test_seed_option_reaches_the_report(runner_jar, tmp_path):
    out = tmp_path / "out"
    result = run(PPU_AML, out, "--seed", "7")
    assert result.returncode == 0, result.stderr
    assert "- Seed: 7" in (out / paths.REPORT_MD).read_text(encoding="utf-8")


def _remove_service_time(root) -> None:
    q = lambda tag: f"{{{CAEX_NS}}}{tag}"  # noqa: E731
    step = next(e for e in root.iter(q("InternalElement")) if e.get("Name") == "MT_S2")
    attribute = next(a for a in step.findall(q("Attribute")) if a.get("Name") == "ServiceTime")
    step.remove(attribute)


def test_failing_plant_names_the_step(runner_jar, tmp_path):
    # US2 scenario 5.
    plant = mutate_plant(tmp_path, _remove_service_time)
    out = tmp_path / "out"
    result = run(plant, out)
    assert result.returncode == 1
    first = result.stderr.splitlines()[0]
    assert first.startswith("aml2pmif: step 'aml2pmif' failed: ")
    assert "MT_S2" in first and "ServiceTime" in first
    log = (out / paths.RUN_LOG).read_text(encoding="utf-8").splitlines()
    assert log.count(first) == 1
    assert not (out / paths.PMIF_XMI).exists()


# --- Output folder and sandbox (task T031; contracts/chain-cli.md, FR-023, quickstart.md §6) ---

#: The outputs of a successful run (contracts/chain-cli.md §Output folder after a successful run).
OUTPUTS = (
    paths.PMIF_XMI,
    paths.JSIM,
    paths.JSIM_RESULT,
    paths.JMT_STDOUT,
    paths.JMT_STDERR,
    paths.TABLE_XMI,
    paths.REPORT_MD,
)

STALE = b"stale output of an earlier run\n"


def test_rerun_overwrites_outputs_and_keeps_unrelated_files(ppu_run, tmp_path):
    first, earlier = ppu_run
    assert first.returncode == 0, first.stderr
    out = tmp_path / "out"
    shutil.copytree(earlier, out)
    for name in OUTPUTS:
        assert (out / name).is_file(), name
        (out / name).write_bytes(STALE)
    unrelated = out / "notes.txt"
    unrelated.write_bytes(b"mine\n")
    result = run(PPU_AML, out, "--seed", "7")
    assert result.returncode == 0, result.stderr
    for name in OUTPUTS:
        assert (out / name).read_bytes() != STALE, f"{name} was not overwritten"
    assert "- Seed: 7" in (out / paths.REPORT_MD).read_text(encoding="utf-8")
    assert unrelated.read_bytes() == b"mine\n"


def test_missing_jmt_jar_fails_the_simulate_step(runner_jar, tmp_path):
    out = tmp_path / "out"
    env = {**os.environ, paths.JMT_JAR_ENV: str(tmp_path / "no-such-jmt.jar")}
    result = subprocess.run(
        [str(RUN_SH), str(PPU_AML), str(out)], capture_output=True, text=True, timeout=600, env=env
    )
    assert result.returncode == 1, result.stderr
    assert result.stderr.splitlines()[0].startswith("aml2pmif: step 'simulate' failed: ")
    assert (out / paths.JMT_STDERR).is_file()
    assert (out / paths.PMIF_XMI).is_file() and (out / paths.JSIM).is_file()
    for later in (paths.JSIM_RESULT, paths.TABLE_XMI, paths.REPORT_MD):
        assert not (out / later).exists(), later


#: Folders of the repository a run may change (quickstart.md §6).
SNAPSHOT_EXCLUDED = {".venv", ".m2", "build", ".git", "runner/target"}

#: Python's bytecode caches, at any depth: the run's interpreter (re)writes `.pyc` files of the
#: modules pytest has not imported yet (e.g. when this test runs alone), which is not a change.
SNAPSHOT_EXCLUDED_NAMES = {"__pycache__"}


def snapshot(root: Path, excluded: frozenset[str] | set[str] = frozenset()) -> dict[str, tuple]:
    """Relative path → (kind, size, mtime_ns) for every entry below `root`; `{}` if absent.

    `root` itself is the entry `"."`, so creating `root` (even empty) is a change.
    """
    entries: dict[str, tuple] = {}
    if not root.is_dir():
        return entries
    entries["."] = ("dir", None)
    for folder, dirs, files in os.walk(root):
        base = Path(folder)
        rel_base = base.relative_to(root)
        dirs[:] = sorted(
            d
            for d in dirs
            if d not in SNAPSHOT_EXCLUDED_NAMES and (rel_base / d).as_posix() not in excluded
        )
        for name in dirs + sorted(files):
            path = base / name
            info = path.lstat()
            entries[(rel_base / name).as_posix()] = (
                "dir" if path.is_dir() else "file",
                None if path.is_dir() else info.st_size,
                info.st_mtime_ns,
            )
    return entries


def test_ppu_run_changes_nothing_outside_the_output_folder(runner_jar, tmp_path):
    # FR-023: the output folder is a pytest temp folder under `build/`, which is excluded.
    jmt_home = Path.home() / "JMT"
    repo_before = snapshot(paths.REPO_ROOT, SNAPSHOT_EXCLUDED)
    jmt_before = snapshot(jmt_home)
    result = run(PPU_AML, tmp_path / "out")
    assert result.returncode == 0, result.stderr
    repo_after = snapshot(paths.REPO_ROOT, SNAPSHOT_EXCLUDED)
    changed = sorted(
        name
        for name in repo_before.keys() | repo_after.keys()
        if repo_before.get(name) != repo_after.get(name)
    )
    assert changed == [], f"changed outside the output folder: {changed}"
    assert snapshot(jmt_home) == jmt_before
