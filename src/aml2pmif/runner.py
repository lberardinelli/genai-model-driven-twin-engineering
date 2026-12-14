# SPDX-License-Identifier: Apache-2.0
"""Calls the Java ETL runner `runner/target/aml2pmif-runner.jar` (contracts/runner-cli.md).

Always as `/usr/bin/java -Djava.io.tmpdir=<tmpdir> -jar <jar> ...`, with `<tmpdir>` inside the
repository or the output folder (research R-9, FR-023).
"""

import subprocess
from collections.abc import Iterable, Mapping
from dataclasses import dataclass
from pathlib import Path

from aml2pmif import paths

JAVA = "/usr/bin/java"
KINDS = ("emf", "xml")


@dataclass(frozen=True)
class RunResult:
    """Outcome of one runner call."""

    command: list[str]
    returncode: int
    stdout: str
    stderr: str


class RunnerError(Exception):
    """The runner exited with a code other than 0.

    `message` is the runner's first `ERROR:` line (or `USAGE:` line, or a fallback naming the exit
    code when the runner printed neither).
    """

    def __init__(self, message: str, result: RunResult):
        super().__init__(message)
        self.message = message
        self.result = result
        self.command = result.command
        self.returncode = result.returncode
        self.stdout = result.stdout
        self.stderr = result.stderr


def model_spec(name: str, kind: str, path: Path | str, metamodel: Path | str | None = None) -> str:
    """Formats a `--source`/`--target` value `NAME=KIND,PATH[,METAMODEL]`."""
    if kind not in KINDS:
        raise ValueError(f"unknown model kind '{kind}' (expected emf or xml)")
    if kind == "emf" and metamodel is None:
        raise ValueError(f"model '{name}' of kind emf needs a metamodel")
    if kind == "xml" and metamodel is not None:
        raise ValueError(f"model '{name}' of kind xml takes no metamodel")
    # The runner splits the value on '=' and ',' and trims every field (ModelSpec.parse).
    if not name.strip() or "=" in name or "," in name:
        raise ValueError(f"invalid model name '{name}'")
    for field in (path, metamodel):
        text = None if field is None else str(field)
        if text is not None and ("," in text or text != text.strip() or not text):
            raise ValueError(f"model '{name}': path '{text}' cannot be passed to the runner")
    spec = f"{name}={kind},{path}"
    return spec if metamodel is None else f"{spec},{metamodel}"


def run_etl(
    script: Path | str,
    sources: Iterable[str],
    targets: Iterable[str],
    params: Mapping[str, str] | None,
    tmpdir: Path | str,
) -> RunResult:
    """Runs `etl --script ... --source ... --target ... [--param ...]`; raises `RunnerError`."""
    args = ["etl", "--script", str(script)]
    for spec in sources:
        args += ["--source", spec]
    for spec in targets:
        args += ["--target", spec]
    for name, value in (params or {}).items():
        args += ["--param", f"{name}={value}"]
    return _run(args, tmpdir)


def validate(model: Path | str, metamodel: Path | str, tmpdir: Path | str) -> RunResult:
    """Runs `validate --model ... --metamodel ...`; stdout is `OK` on success; raises `RunnerError`."""
    return _run(["validate", "--model", str(model), "--metamodel", str(metamodel)], tmpdir)


def _run(args: list[str], tmpdir: Path | str) -> RunResult:
    tmp = Path(tmpdir)
    tmp.mkdir(parents=True, exist_ok=True)
    command = [JAVA, f"-Djava.io.tmpdir={tmp}", "-jar", str(paths.RUNNER_JAR), *args]
    completed = subprocess.run(command, capture_output=True, text=True, check=False)
    result = RunResult(command, completed.returncode, completed.stdout, completed.stderr)
    if result.returncode != 0:
        raise RunnerError(_first_error(result), result)
    return result


def _first_error(result: RunResult) -> str:
    lines = result.stderr.splitlines()
    for prefix in ("ERROR:", "USAGE:"):
        for line in lines:
            if line.startswith(prefix):
                return line
    # Neither prefix: e.g. the JVM could not start or open the jar. Keep its first line.
    detail = next((line.strip() for line in lines if line.strip()), "")
    fallback = f"ERROR: runner exited with code {result.returncode}"
    return f"{fallback}: {detail}" if detail else fallback
