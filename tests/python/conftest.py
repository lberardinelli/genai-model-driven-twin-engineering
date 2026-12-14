# SPDX-License-Identifier: Apache-2.0
"""Shared pytest fixtures (research R-14)."""

from pathlib import Path

import pytest

from aml2pmif import paths


@pytest.fixture(scope="session")
def repo_root() -> Path:
    """The repository root."""
    return paths.REPO_ROOT


@pytest.fixture(scope="session")
def runner_jar() -> Path:
    """The runner jar built by `scripts/check.sh`; a missing jar fails the tests, never skips them."""
    if not paths.RUNNER_JAR.is_file():
        pytest.fail(
            f"runner jar {paths.RUNNER_JAR} is missing: run scripts/check.sh to build it",
            pytrace=False,
        )
    return paths.RUNNER_JAR
