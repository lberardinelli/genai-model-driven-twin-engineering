#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Translates a model with catalogue for the public chain (contracts/optimize-cli.md "translate"):
#   scripts/translate.sh <with-catalogue.aml> <optimized.aml>
# Paths are relative to the caller's directory. Needs a build by scripts/check.sh.
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_ROOT="$(cd "$PROJECT_DIR/.." && pwd)"
CLASSPATH_FILE="$PROJECT_DIR/target/classpath.txt"

if [ ! -d "$PROJECT_DIR/target/classes" ] || [ ! -f "$CLASSPATH_FILE" ]; then
    echo "translate.sh: missing $PROJECT_DIR/target/classes or target/classpath.txt (run scripts/check.sh first)" >&2
    exit 1
fi

mkdir -p "$PROJECT_DIR/build/tmp"
exec java -Djava.io.tmpdir="$PROJECT_DIR/build/tmp" -Dmomot.repo.root="$REPO_ROOT" \
    -cp "$PROJECT_DIR/target/classes:$(cat "$CLASSPATH_FILE")" \
    org.momot.plant.cli.Main translate "$@"
