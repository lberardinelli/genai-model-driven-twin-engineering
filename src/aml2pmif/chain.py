# SPDX-License-Identifier: Apache-2.0
"""The chain steps (contracts/chain-cli.md §Step semantics, data-model.md §8).

Steps run in the order of `STEPS`. Each step is `pending → running → done | failed`; `run.log`
records every transition with the step name. Before a step runs its own output files are deleted,
so a failed rerun never leaves a stale output of that step. Every file is written inside the
output folder, including the runner's `java.io.tmpdir` (FR-023).
"""

import shlex
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path

from aml2pmif import jsim_check, oracle, paths, report, runner, simulate

#: Step names, in run order (contracts/chain-cli.md §Error message).
STEPS = ("aml2pmif", "pmif2jsim", "simulate", "results2table", "table2report")

#: Output files of each step, relative to the output folder (contracts/chain-cli.md).
STEP_OUTPUTS = {
    "aml2pmif": (paths.PMIF_XMI,),
    "pmif2jsim": (paths.JSIM,),
    "simulate": (paths.JSIM_RESULT, paths.JMT_STDOUT, paths.JMT_STDERR),
    "results2table": (paths.TABLE_XMI,),
    "table2report": (paths.REPORT_MD,),
}


class StepError(Exception):
    """Step `step` failed; `cause` names the element, attribute, server or file involved."""

    def __init__(self, step: str, cause: str):
        super().__init__(f"step '{step}' failed: {cause}")
        self.step = step
        self.cause = cause


class RunLog:
    """Appends lines to `<out>/run.log`, creating the output folder if missing."""

    def __init__(self, out_dir: Path | str):
        self.path = Path(out_dir) / paths.RUN_LOG

    def write(self, line: str) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with self.path.open("a", encoding="utf-8") as log:
            log.write(line + "\n")

    def runner_call(self, result: runner.RunResult) -> None:
        """The runner command line and its `WARNING:` lines."""
        self.write(f"command: {shlex.join(result.command)}")
        for line in result.stderr.splitlines():
            if line.startswith("WARNING:"):
                self.write(line)


def java_tmpdir(out_dir: Path) -> Path:
    """The runner's `java.io.tmpdir`, inside the output folder (FR-023)."""
    return out_dir / paths.JMT_DIR / "tmp"


@contextmanager
def _step(name: str, out_dir: Path, log: RunLog) -> Iterator[None]:
    """Deletes the step's outputs, logs `running`, then `done` or the failure line."""
    log.write(f"step '{name}' running")
    try:
        # Inside the `try`, so a failed deletion (e.g. a folder named like an output) is a
        # failure of this step, not a bare `OSError` with the step left `running` in `run.log`.
        for output in STEP_OUTPUTS[name]:
            (out_dir / output).unlink(missing_ok=True)
        yield
    except runner.RunnerError as error:
        log.runner_call(error.result)
        raise _failed(name, _strip_error(error.message), log) from error
    # `ValueError`: `runner.model_spec` rejects a path the runner cannot parse (e.g. one with ',').
    except (
        oracle.SaturationError,
        oracle.OracleError,
        jsim_check.JsimInvalid,
        simulate.SimulationError,
        report.ReportError,
        OSError,
        ValueError,
    ) as error:
        raise _failed(name, str(error), log) from error
    log.write(f"step '{name}' done")


def _failed(name: str, cause: str, log: RunLog) -> StepError:
    error = StepError(name, cause)
    # The same line the command prints on stderr (contracts/chain-cli.md §Error message).
    log.write(f"aml2pmif: {error}")
    return error


def _strip_error(message: str) -> str:
    """The runner's `ERROR: <cause>` line without its prefix."""
    return message.removeprefix("ERROR:").strip() or message


def step_aml2pmif(plant: Path | str, out_dir: Path | str, log: RunLog) -> Path:
    """Runner `etl aml2pmif.etl` then runner `validate pmif.xmi`; returns `<out>/pmif.xmi`."""
    out_dir = Path(out_dir)
    pmif = out_dir / paths.PMIF_XMI
    tmp = java_tmpdir(out_dir)
    with _step("aml2pmif", out_dir, log):
        log.runner_call(
            runner.run_etl(
                paths.TRANSFORMATIONS / "aml2pmif.etl",
                [runner.model_spec("CAEX", "emf", Path(plant).resolve(), paths.CAEX_ECORE)],
                [runner.model_spec("PMIF", "emf", pmif.resolve(), paths.PMIF_ECORE)],
                None,
                tmp,
            )
        )
        log.runner_call(runner.validate(pmif.resolve(), paths.PMIF_ECORE, tmp))
    return pmif


def step_pmif2jsim(out_dir: Path | str, seed: int, log: RunLog) -> Path:
    """Oracle saturation check, runner `etl pmif2jsim.etl --param seed=N`, XSD validation.

    Returns `<out>/jmt-model.jsim`.
    """
    out_dir = Path(out_dir)
    pmif = out_dir / paths.PMIF_XMI
    jsim = out_dir / paths.JSIM
    with _step("pmif2jsim", out_dir, log):
        oracle.check_saturation(pmif)
        log.runner_call(
            runner.run_etl(
                paths.TRANSFORMATIONS / "pmif2jsim.etl",
                [runner.model_spec("PMIF", "emf", pmif.resolve(), paths.PMIF_ECORE)],
                [runner.model_spec("JSIM", "xml", jsim.resolve())],
                {"seed": str(seed)},
                java_tmpdir(out_dir),
            )
        )
        jsim_check.validate_jsim(jsim)
    return jsim


def step_simulate(out_dir: Path | str, log: RunLog) -> Path:
    """JMT headless on `<out>/jmt-model.jsim` with `-seed` = `sim/@seed` (research R-4, R-6).

    Measures with `successful="false"` are logged as warnings; their values are still reported.
    Returns `<out>/jmt-model.jsim-result.jsim`.
    """
    out_dir = Path(out_dir)
    jsim = out_dir / paths.JSIM
    with _step("simulate", out_dir, log):
        try:
            seed = simulate.read_seed(jsim)
        except simulate.SimulationError:
            # `simulate.simulate` reports it, after its own checks (missing JMT jar first) and
            # writing the JMT logs that are kept on failure (contracts/chain-cli.md).
            pass
        else:
            log.write(f"command: {shlex.join(simulate.jmt_command(out_dir, seed))}")
        results = simulate.simulate(jsim, out_dir)
        for (station, kind), result in results.items():
            if not result.successful:
                log.write(
                    f"WARNING: station '{station}' measure '{kind}': precision not reached"
                    ' (successful="false"); value reported'
                )
    return out_dir / paths.JSIM_RESULT


def step_results2table(out_dir: Path | str, log: RunLog) -> Path:
    """Runner `etl results2table.etl` then runner `validate table.xmi`; returns `<out>/table.xmi`."""
    out_dir = Path(out_dir)
    table = out_dir / paths.TABLE_XMI
    tmp = java_tmpdir(out_dir)
    with _step("results2table", out_dir, log):
        log.runner_call(
            runner.run_etl(
                paths.TRANSFORMATIONS / "results2table.etl",
                [
                    runner.model_spec(
                        "PMIF", "emf", (out_dir / paths.PMIF_XMI).resolve(), paths.PMIF_ECORE
                    ),
                    runner.model_spec("RES", "xml", (out_dir / paths.JSIM_RESULT).resolve()),
                ],
                [runner.model_spec("TABLE", "emf", table.resolve(), paths.TABLE_ECORE)],
                None,
                tmp,
            )
        )
        log.runner_call(runner.validate(table.resolve(), paths.TABLE_ECORE, tmp))
    return table


def step_table2report(plant: Path | str, out_dir: Path | str, seed: int, log: RunLog) -> Path:
    """`report.write_report` of `<out>/table.xmi`; returns `<out>/report.md`."""
    out_dir = Path(out_dir)
    report_md = out_dir / paths.REPORT_MD
    with _step("table2report", out_dir, log):
        report.write_report(out_dir / paths.TABLE_XMI, report_md, plant, seed)
    return report_md


def run_chain(plant: Path | str, out_dir: Path | str, seed: int = 42) -> Path:
    """Runs the five steps in order (data-model.md §8); returns `<out>/report.md`.

    Creates the output folder (with parents). The first failing step raises `StepError`; later
    steps do not run and the outputs of the steps already done remain.
    """
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    log = RunLog(out_dir)
    step_aml2pmif(plant, out_dir, log)
    step_pmif2jsim(out_dir, seed, log)
    step_simulate(out_dir, log)
    step_results2table(out_dir, log)
    return step_table2report(plant, out_dir, seed, log)
