# SPDX-License-Identifier: Apache-2.0
"""Acceptance test of the whole chain on the PPU (task T033; SC-001, SC-002, SC-007, A-12).

Runs the one command `scripts/run.sh examples/ppu.aml <tmp>/ppu` with the default seed 42 and
compares the JMT simulation with the analytic oracle on the PMIF model it produced: for every
station the simulated utilization and throughput lie within 5% of the analytic values.
"""

import os
import signal
import subprocess
import time
from pathlib import Path

import pytest
from lxml import etree

from aml2pmif import oracle, paths

from conftest import PPU_AML

RUN_SH = paths.REPO_ROOT / "scripts" / "run.sh"

#: SC-002: the whole chain finishes within this many seconds.
TIME_LIMIT_SECONDS = 300

#: SC-001, SC-007: maximum relative error of simulation against the oracle.
TOLERANCE = 0.05

#: Analytic (U, X) of the PPU stations, in PMIF server order (spec table).
EXPECTED = {
    "Stack": (0.200, 0.050),
    "Crane": (0.420, 0.070),
    "Stamp": (0.200, 0.020),
    "Conveyor": (0.400, 0.050),
    "MT Ramp": (0.200, 0.020),
    "PWT Ramp": (0.150, 0.015),
    "PBT Ramp": (0.150, 0.015),
}


@pytest.fixture(scope="module")
def acceptance_run(runner_jar, tmp_path_factory) -> tuple[subprocess.CompletedProcess, float, Path]:
    out = tmp_path_factory.mktemp("acceptance") / "ppu"
    start = time.monotonic()
    # Own process group: on timeout the whole chain (Python and its Java children: the ETL
    # runner, JMT) is killed, not only the Python process `run.sh` execs into.
    process = subprocess.Popen(
        [str(RUN_SH), str(PPU_AML), str(out)],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        start_new_session=True,
    )
    try:
        stdout, stderr = process.communicate(timeout=TIME_LIMIT_SECONDS)
    except subprocess.TimeoutExpired:
        os.killpg(process.pid, signal.SIGKILL)
        process.communicate()
        pytest.fail(f"scripts/run.sh did not finish within {TIME_LIMIT_SECONDS} s (SC-002)")
    elapsed = time.monotonic() - start
    result = subprocess.CompletedProcess(process.args, process.returncode, stdout, stderr)
    return result, elapsed, out


@pytest.fixture(scope="module")
def ppu_out(acceptance_run) -> Path:
    result, elapsed, out = acceptance_run
    assert result.returncode == 0, result.stderr
    assert elapsed <= TIME_LIMIT_SECONDS, f"run took {elapsed:.1f} s (SC-002)"
    return out


def aggregate_measures(result_file: Path) -> dict[tuple[str, str], etree._Element]:
    """(station, type) → aggregate (`class=""`) `measure` element of the JMT results file."""
    root = etree.parse(str(result_file)).getroot()
    return {
        (m.get("station"), m.get("type")): m for m in root.iter("measure") if m.get("class") == ""
    }


def simulated(out: Path, kind: str) -> dict[str, float]:
    measures = aggregate_measures(out / paths.JSIM_RESULT)
    missing = [station for station in EXPECTED if (station, kind) not in measures]
    assert missing == [], f"no aggregate {kind} measure for {missing}"
    return {station: float(measures[(station, kind)].get("meanValue")) for station in EXPECTED}


def comparison(simulated_values: dict[str, float], analytic: dict[str, float]) -> str:
    return "\n".join(
        f"  {station}: simulated {simulated_values[station]:.4f},"
        f" analytic {analytic[station]:.4f},"
        f" relative error {abs(simulated_values[station] - analytic[station]) / analytic[station]:.2%}"
        for station in EXPECTED
    )


def test_run_exits_0_within_the_time_limit(acceptance_run):
    # SC-002.
    result, elapsed, _ = acceptance_run
    assert result.returncode == 0, result.stderr
    assert elapsed <= TIME_LIMIT_SECONDS, f"run took {elapsed:.1f} s"


def test_oracle_gives_the_spec_utilizations_and_throughputs(ppu_out):
    loads = oracle.analyze(ppu_out / paths.PMIF_XMI)
    assert [load.name for load in loads] == list(EXPECTED)
    for load in loads:
        u, x = EXPECTED[load.name]
        assert load.utilization == pytest.approx(u, abs=1e-9), load.name
        assert load.throughput == pytest.approx(x, abs=1e-9), load.name


@pytest.mark.parametrize("kind, index", [("Utilization", 0), ("Throughput", 1)])
def test_simulation_within_5_percent_of_the_oracle(ppu_out, kind, index):
    # SC-001 (utilization, A-12) and SC-007 (throughput), for every one of the 7 stations.
    analytic = {
        load.name: (load.utilization, load.throughput)[index]
        for load in oracle.analyze(ppu_out / paths.PMIF_XMI)
    }
    sim = simulated(ppu_out, kind)
    failing = [
        station
        for station in EXPECTED
        if abs(sim[station] - analytic[station]) / analytic[station] > TOLERANCE
    ]
    assert failing == [], (
        f"{kind} beyond {TOLERANCE:.0%} of the oracle at {failing}:\n"
        + comparison(sim, analytic)
    )


def test_every_measure_is_successful(ppu_out):
    root = etree.parse(str(ppu_out / paths.JSIM_RESULT)).getroot()
    measures = list(root.iter("measure"))
    assert measures
    unsuccessful = [
        (m.get("station"), m.get("type"), m.get("class"))
        for m in measures
        if m.get("successful") != "true"
    ]
    assert unsuccessful == []


def test_report_utilization_column_is_the_rounded_results(ppu_out):
    lines = [
        line
        for line in (ppu_out / paths.REPORT_MD).read_text(encoding="utf-8").splitlines()
        if line.startswith("|")
    ]
    rows = [[cell.strip() for cell in line.strip("|").split("|")] for line in lines[2:]]
    measures = aggregate_measures(ppu_out / paths.JSIM_RESULT)
    assert [row[0] for row in rows] == list(EXPECTED)
    for station, utilization, *_ in rows:
        mean = measures[(station, "Utilization")].get("meanValue")
        assert utilization == f"{float(mean):.4f}", station
