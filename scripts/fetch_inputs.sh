#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Downloads the third-party inputs that are not committed (see inputs/README.md) from their
# official sources and checks each against its published checksum. Safe to rerun: a file that
# is already present and correct is kept.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT/inputs"

fetch() {  # fetch <file> <url> <sha256>
    local file="$1" url="$2" sha="$3"
    if [ -f "$file" ] && echo "$sha  $file" | sha256sum -c --quiet - 2>/dev/null; then
        echo "ok      $file"
        return
    fi
    curl -fsSL -o "$file.part" "$url"
    echo "$sha  $file.part" | sha256sum -c --quiet -
    mv "$file.part" "$file"
    echo "fetched $file"
}

fetch JMT-singlejar-1.5.0.jar \
    https://downloads.sourceforge.net/project/jmt/jmt/JMT-1.5.0/JMT-singlejar-1.5.0.jar \
    4135177ee35663f0d7a2d8a021e390c587223c0987b728c91b5e66cd79d82e3d
fetch CAEX30.ecore \
    https://raw.githubusercontent.com/amlModeling/caex-workbench/82cf653ef56e40287f61fdb59f68cdfcd9bce72e/plugins/caex30/caex.caex30/model/CAEX30.ecore \
    2301a6ea1a1e5e70302005f5b1a9de8c953e6f2bf961ef3abd25be974c4c356f

MAVEN=apache-maven-3.9.12
if [ -x "$MAVEN/bin/mvn" ]; then
    echo "ok      $MAVEN/"
else
    base=https://archive.apache.org/dist/maven/maven-3/3.9.12/binaries
    curl -fsSL -o "$MAVEN-bin.tar.gz" "$base/$MAVEN-bin.tar.gz"
    sha512="$(curl -fsSL "$base/$MAVEN-bin.tar.gz.sha512" | cut -d' ' -f1)"
    echo "$sha512  $MAVEN-bin.tar.gz" | sha512sum -c --quiet -
    tar -xzf "$MAVEN-bin.tar.gz"
    rm "$MAVEN-bin.tar.gz"
    echo "fetched $MAVEN/"
fi

[ -f Table.ecore ] || { echo "missing inputs/Table.ecore (it is committed; restore it with git)" >&2; exit 1; }
