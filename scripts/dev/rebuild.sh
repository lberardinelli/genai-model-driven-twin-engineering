#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Maintainers only: runs the open tasks of the specification again with speckit-loop, the
# private task runner pinned in tools/speckit-loop.version. Arguments are passed to
# `speckit_loop.py run` (e.g. --dry-run, --max-tasks N). Not needed to build, test or run
# aml2pmif: for that, see the README.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$REPO_ROOT"

url="$(sed -n 's/^url=//p' tools/speckit-loop.version)"
commit="$(sed -n 's/^commit=//p' tools/speckit-loop.version)"
dest=.tools/speckit-loop

if [ ! -d "$dest/.git" ]; then
    mkdir -p .tools
    if ! GIT_TERMINAL_PROMPT=0 git -c credential.interactive=never clone -q --no-checkout \
            "$url" "$dest" >/dev/null 2>&1; then
        rm -rf "$dest"
        echo "speckit-loop is the maintainers' private task runner; it is not needed to build,"
        echo "test or run aml2pmif. See the README: scripts/fetch_inputs.sh, scripts/check.sh,"
        echo "scripts/run.sh."
        exit 0
    fi
fi
git -C "$dest" -c advice.detachedHead=false checkout -q "$commit"

exec python3 "$dest/speckit_loop.py" run \
    --tasks specs/001-aml-pmif-jmt-chain/tasks.md \
    --test "bash scripts/check.sh" \
    --timeout-min 60 \
    --permission-mode dontAsk \
    --allowed-tools "Bash,Read,Edit,Write,Glob,Grep,Skill,TodoWrite,Agent" \
    "$@"
