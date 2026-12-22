#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Searches better plants for the profile capacity vs cost (contracts/optimize-cli.md "optimize"):
#   scripts/optimize.sh <plant.aml> <out> --profile capacity-cost [--seed N] [--threads N]
# Paths are relative to the caller's directory. Needs a build by scripts/check.sh.
# Leaves nothing outside <out>, wherever it starts: the JVM's temporary folder is a fresh one under
# build/tmp, removed on exit, and JMT runs under <out>/work (T036).
# MOMOT_JAVA_OPTS (optional, for tests): extra JVM options, split on blanks.
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_ROOT="$(cd "$PROJECT_DIR/.." && pwd)"
CLASSPATH_FILE="$PROJECT_DIR/target/classpath.txt"

if [ ! -d "$PROJECT_DIR/target/classes" ] || [ ! -f "$CLASSPATH_FILE" ]; then
    echo "optimize.sh: missing $PROJECT_DIR/target/classes or target/classpath.txt (run scripts/check.sh first)" >&2
    exit 1
fi

mkdir -p "$PROJECT_DIR/build/tmp"
run_tmp="$(mktemp -d "$PROJECT_DIR/build/tmp/optimize.XXXXXX")"
trap 'rm -rf "$run_tmp"' EXIT

java_opts=()
read -ra java_opts <<< "${MOMOT_JAVA_OPTS:-}"

classpath="$PROJECT_DIR/target/classes:$(cat "$CLASSPATH_FILE")"

# No exec (the EXIT trap must run after the JVM), so the JVM runs in the background and a signal
# to this script is passed on to it: it must not outlive the script and its temporary folder.
# `<&0` keeps the caller's standard input (a background command would get /dev/null).
# ${a[@]+...}: an empty array is "unbound" under `set -u` before bash 4.4.
java -Djava.io.tmpdir="$run_tmp" -Dmomot.repo.root="$REPO_ROOT" ${java_opts[@]+"${java_opts[@]}"} \
    -cp "$classpath" org.momot.plant.cli.Main optimize "$@" <&0 &
java_pid=$!
trap 'kill -TERM "$java_pid" 2>/dev/null || true' INT TERM HUP

status=0
while :; do
    wait "$java_pid" && status=0 || status=$?
    # A trapped signal interrupts `wait`: wait again until the JVM has ended.
    kill -0 "$java_pid" 2>/dev/null || break
done
exit "$status"
