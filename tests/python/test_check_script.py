# SPDX-License-Identifier: Apache-2.0
"""Smoke test for the environment set up by scripts/check.sh (task T001)."""

import os
import re
import subprocess
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]

THIRD_PARTY_INPUTS = [
    "inputs/CAEX30.ecore",
    "inputs/Table.ecore",
    "inputs/JMT-singlejar-1.5.0.jar",
    "inputs/apache-maven-3.9.12/bin/mvn",
]


def test_python_is_3_12():
    assert sys.version_info[:2] == (3, 12)


def test_lxml_is_pinned_version():
    import lxml

    assert lxml.__version__ == "6.2.1"


def test_java_is_21():
    result = subprocess.run(
        ["/usr/bin/java", "-version"], capture_output=True, text=True, check=True
    )
    match = re.search(r'version "(\d+)', result.stderr)
    assert match is not None, result.stderr
    assert match.group(1) == "21"


def test_third_party_inputs_exist():
    missing = [p for p in THIRD_PARTY_INPUTS if not (REPO_ROOT / p).is_file()]
    assert missing == []


def test_maven_launcher_is_executable():
    assert os.access(REPO_ROOT / "inputs/apache-maven-3.9.12/bin/mvn", os.X_OK)
