# SPDX-License-Identifier: Apache-2.0
"""Repository paths and the output file names of the chain (plan.md, contracts/chain-cli.md)."""

import os
from pathlib import Path

#: The repository root (this file is `src/aml2pmif/paths.py`).
REPO_ROOT = Path(__file__).resolve().parents[2]

# Third-party inputs (read-only, Principle III).
INPUTS = REPO_ROOT / "inputs"
CAEX_ECORE = INPUTS / "CAEX30.ecore"
TABLE_ECORE = INPUTS / "Table.ecore"
DEFAULT_JMT_JAR = INPUTS / "JMT-singlejar-1.5.0.jar"

# Project artefacts.
PMIF_ECORE = REPO_ROOT / "metamodels" / "pmif.ecore"
TRANSFORMATIONS = REPO_ROOT / "transformations"
RUNNER_JAR = REPO_ROOT / "runner" / "target" / "aml2pmif-runner.jar"
JMT_SCHEMAS = REPO_ROOT / "build" / "jmt-schemas"

#: Environment variable overriding the JMT jar (test-only, task T031).
JMT_JAR_ENV = "AML2PMIF_JMT_JAR"

# Output folder file names (contracts/chain-cli.md §Output folder after a successful run).
PMIF_XMI = "pmif.xmi"
JSIM = "jmt-model.jsim"
JSIM_RESULT = "jmt-model.jsim-result.jsim"
JMT_STDOUT = "jmt-stdout.log"
JMT_STDERR = "jmt-stderr.log"
TABLE_XMI = "table.xmi"
REPORT_MD = "report.md"
RUN_LOG = "run.log"
JMT_DIR = ".jmt"


def jmt_jar() -> Path:
    """The JMT jar: `$AML2PMIF_JMT_JAR` if set and non-empty, else the jar under `inputs/`."""
    override = os.environ.get(JMT_JAR_ENV)
    return Path(override) if override else DEFAULT_JMT_JAR
