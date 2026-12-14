#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Runs every test of the project; must exit 0 after every task (constitution, Principle IV).
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

# Sandbox: every write lands inside the repository (research R-9, Principle VI).
export TMPDIR="$REPO_ROOT/build/tmp"
export PIP_CACHE_DIR="$REPO_ROOT/.venv/pip-cache"
export PIP_DISABLE_PIP_VERSION_CHECK=1
mkdir -p "$TMPDIR"

if [ ! -x .venv/bin/python ] || [ ! -x .venv/bin/pip ]; then
    /usr/bin/python3.12 -m venv --clear .venv
fi
.venv/bin/pip install -q -r requirements.txt

# T003: Maven build of the runner jar goes here.
# T021: JMT schema extraction goes here.

set +e
.venv/bin/python -m pytest
status=$?
set -e
exit "$status"
