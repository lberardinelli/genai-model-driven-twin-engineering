# SPDX-License-Identifier: Apache-2.0
"""Headless JMT simulation of `jmt-model.jsim` and the check of its results (research R-4, R-6).

Every file JMT writes stays inside the output folder (FR-023): `user.home` and `java.io.tmpdir`
point into `<out>/.jmt/`, and JMT runs with cwd = `<out>` (contracts/jsim-model.md §JMT invocation).
"""

import math
import shutil
import subprocess
from dataclasses import dataclass
from pathlib import Path

from lxml import etree

from aml2pmif import paths

#: Java launcher (Principle VI).
JAVA = "/usr/bin/java"

#: Subprocess timeout guarding a hanging simulation (research R-4, R-7).
TIMEOUT_SECONDS = 240


class SimulationError(Exception):
    """JMT could not run, failed, or produced incomplete results."""


@dataclass(frozen=True)
class MeasureResult:
    """Aggregate (`class=""`) result of one (station, type) measure (research R-6)."""

    mean: float
    successful: bool


def _parse_model(jsim_path: Path | str) -> etree._Element:
    """The root of the JMT model; raises `SimulationError` if it is missing or malformed."""
    try:
        return etree.parse(str(jsim_path)).getroot()
    except (OSError, etree.XMLSyntaxError) as error:
        raise SimulationError(f"cannot read JMT model '{jsim_path}': {error}") from error


def requested_measures(jsim_path: Path | str) -> list[tuple[str, str]]:
    """The (station, type) pairs of the model's aggregate `measure` elements, in model order.

    Raises `SimulationError` if the model requests no aggregate measure, so an empty model
    cannot pass the results check vacuously.
    """
    root = _parse_model(jsim_path)
    requested = [
        (m.get("referenceNode"), m.get("type"))
        for m in root.findall("measure")
        if m.get("referenceUserClass", "") == ""
    ]
    if not requested:
        raise SimulationError(f"JMT model '{jsim_path}' requests no aggregate measure")
    return requested


def read_seed(jsim_path: Path | str) -> str:
    """The seed recorded in `sim/@seed` (FR-015; passed as `-seed`, research R-4 fact 4)."""
    seed = _parse_model(jsim_path).get("seed")
    if seed is None:
        raise SimulationError(f"JMT model '{jsim_path}' records no seed (sim/@seed)")
    return seed


def read_results(
    result_path: Path | str, requested: list[tuple[str, str]]
) -> dict[tuple[str, str], MeasureResult]:
    """Checks the results file structurally (research R-6) and returns one result per request.

    Raises `SimulationError` if the file is missing or malformed, or if a requested
    (station, type) has no aggregate `measure` with a numeric `meanValue`.
    """
    result_path = Path(result_path)
    if not result_path.is_file():
        raise SimulationError(f"JMT wrote no results file '{result_path.name}'")
    try:
        root = etree.parse(str(result_path)).getroot()
    except etree.XMLSyntaxError as error:
        raise SimulationError(f"results file '{result_path.name}' is malformed: {error}") from error
    aggregates = {
        (m.get("station"), m.get("type")): m for m in root.iter("measure") if m.get("class") == ""
    }
    results = {}
    for station, kind in requested:
        measure = aggregates.get((station, kind))
        if measure is None:
            raise SimulationError(f"no result for station '{station}' measure '{kind}'")
        try:
            mean = float(measure.get("meanValue", ""))
        except ValueError:
            mean = math.nan
        if not math.isfinite(mean):
            raise SimulationError(
                f"non-numeric meanValue {measure.get('meanValue')!r}"
                f" for station '{station}' measure '{kind}'"
            )
        results[(station, kind)] = MeasureResult(mean, measure.get("successful") == "true")
    return results


def jmt_command(out_dir: Path | str, seed: str) -> list[str]:
    """The JMT command line run with cwd = `out_dir` (research R-4; logged in `run.log`)."""
    out = Path(out_dir).resolve()
    return [
        JAVA,
        "-Djava.awt.headless=true",
        f"-Djava.io.tmpdir={out / paths.JMT_DIR / 'tmp'}",
        f"-Duser.home={out / paths.JMT_DIR / 'home'}",
        "-cp",
        # Absolute: JMT runs with cwd = `out_dir`, so a relative `$AML2PMIF_JMT_JAR` would miss.
        str(paths.jmt_jar().resolve()),
        "jmt.commandline.Jmt",
        "sim",
        paths.JSIM,
        "-seed",
        seed,
    ]


def simulate(
    jsim_path: Path | str, out_dir: Path | str, timeout: float = TIMEOUT_SECONDS
) -> dict[tuple[str, str], MeasureResult]:
    """Simulates the JMT model headless in `out_dir` and returns its checked results.

    The model is copied to `<out>/jmt-model.jsim` unless it already is that file; JMT writes
    `<out>/jmt-model.jsim-result.jsim`; stdout/stderr go to `jmt-stdout.log`/`jmt-stderr.log`,
    kept on failure. Raises `SimulationError` for a missing JMT jar, exit ≠ 0, timeout, no
    results file or a missing measure (contracts/jsim-model.md).
    """
    out = Path(out_dir).resolve()
    out.mkdir(parents=True, exist_ok=True)
    model = out / paths.JSIM
    if Path(jsim_path).resolve() != model:
        try:
            shutil.copyfile(jsim_path, model)
        except OSError as error:
            raise SimulationError(f"cannot copy JMT model '{jsim_path}': {error}") from error
    result_file = out / paths.JSIM_RESULT
    result_file.unlink(missing_ok=True)  # a stale results file must not pass for a new one
    stdout_log, stderr_log = out / paths.JMT_STDOUT, out / paths.JMT_STDERR
    home, tmp = out / paths.JMT_DIR / "home", out / paths.JMT_DIR / "tmp"
    home.mkdir(parents=True, exist_ok=True)
    tmp.mkdir(parents=True, exist_ok=True)

    jar = paths.jmt_jar()
    if not jar.is_file():
        message = f"JMT jar '{jar}' not found"
        stdout_log.write_text("")
        stderr_log.write_text(message + "\n")
        raise SimulationError(message)

    seed = read_seed(model)
    requested = requested_measures(model)
    command = jmt_command(out, seed)
    with stdout_log.open("wb") as stdout, stderr_log.open("wb") as stderr:
        try:
            completed = subprocess.run(
                command, cwd=out, stdout=stdout, stderr=stderr, timeout=timeout, check=False
            )
        except subprocess.TimeoutExpired as error:
            raise SimulationError(f"JMT timed out after {timeout} s") from error
        except OSError as error:  # e.g. no Java launcher at JAVA
            stderr.write(f"cannot start '{JAVA}': {error}\n".encode())
            raise SimulationError(f"cannot start '{JAVA}': {error}") from error
    if completed.returncode != 0:
        raise SimulationError(
            f"JMT exited with code {completed.returncode} (see {paths.JMT_STDERR})"
        )
    return read_results(result_file, requested)
