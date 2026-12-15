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

from aml2pmif import jsim_check, oracle, paths, runner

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
