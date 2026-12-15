#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# The one command (contracts/chain-cli.md): scripts/run.sh <plant-model.aml> <output-folder> [--seed N]
# Paths are taken relative to the caller's directory; src/ and .venv are found from the repository root.
# `-P`: the caller's directory is not put on `sys.path`, so a module there cannot shadow ours.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PYTHONPATH="$REPO_ROOT/src" exec "$REPO_ROOT/.venv/bin/python" -P -m aml2pmif run "$@"
