#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Builds the MOMoT2 jars this variant runs on (inputs/README.md) and puts them in
# inputs/momot-<commit>/plugins/:
#   scripts/fetch-momot2.sh
# Docker builds them from the official repository github.com/jku-win-se/MOMoT2 at the pinned commit
# with docker/Dockerfile.momot2; the jars are copied out and the image is removed (the Docker build
# cache stays: `docker builder prune` frees it). Does nothing when the jars are already there.
set -euo pipefail

COMMIT=a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$PROJECT_DIR/inputs/momot-$COMMIT/plugins"
IMAGE="momot2-standalone:$COMMIT"

if compgen -G "$DEST/*.jar" > /dev/null; then
    echo "fetch-momot2.sh: the MOMoT2 jars are already in $DEST"
    exit 0
fi
# An empty DEST (e.g. left by an earlier failed copy) is replaced; one with other files is not touched.
rmdir "$DEST" 2> /dev/null || true
if [ -e "$DEST" ]; then
    echo "fetch-momot2.sh: $DEST exists without jars; empty it and run again" >&2
    exit 1
fi
command -v docker > /dev/null || { echo "fetch-momot2.sh: docker not found" >&2; exit 1; }

# The Dockerfile comes from stdin: with a remote build context, -f would name a file of that context.
docker build -t "$IMAGE" -f - "https://github.com/jku-win-se/MOMoT2.git#$COMMIT" \
    < "$PROJECT_DIR/docker/Dockerfile.momot2"

# Copy into a temporary folder first, so that an interrupted copy leaves no half-filled DEST.
tmp="$(mktemp -d "$PROJECT_DIR/inputs/.fetch.XXXXXX")"
container=""
cleanup() {
    [ -z "$container" ] || docker rm "$container" > /dev/null || true
    rm -rf "$tmp"
}
trap cleanup EXIT
container="$(docker create "$IMAGE")"
docker cp "$container:/app/repository/plugins" "$tmp/plugins"
mkdir -p "$(dirname "$DEST")"
mv "$tmp/plugins" "$DEST"
docker rm "$container" > /dev/null
container=""
docker rmi "$IMAGE" > /dev/null

echo "fetch-momot2.sh: $(find "$DEST" -maxdepth 1 -name '*.jar' | wc -l) jars in $DEST"
