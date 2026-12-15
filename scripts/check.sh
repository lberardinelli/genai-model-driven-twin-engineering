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

# Maven build of the runner jar (T003, research R-9). Maven's own JVM and the surefire JVM keep
# their temporary files inside the repository.
export MAVEN_OPTS="-Djava.io.tmpdir=$TMPDIR"
mvn_args=(-q -B -Dmaven.repo.local=.m2/repository)
# Maven ignores the https_proxy variable that pip honours; when one is set, hand it to Maven via
# a generated settings file (credentials stay in the environment, read through ${env.*}).
proxy_url="${https_proxy:-${HTTPS_PROXY:-}}"
if [ -n "$proxy_url" ]; then
    # Percent-decodes URL userinfo (backslashes are escaped first so printf %b only sees \xHH).
    url_decode() { local s="${1//\\/\\\\}"; printf '%b' "${s//%/\\x}"; }
    proxy_scheme=http
    proxy_rest="$proxy_url"
    if [[ "$proxy_rest" == *://* ]]; then
        proxy_scheme="${proxy_rest%%://*}"
        proxy_rest="${proxy_rest#*://}"
    fi
    proxy_user="" proxy_pass=""
    if [[ "$proxy_rest" == *@* ]]; then
        proxy_auth="${proxy_rest%@*}"
        proxy_rest="${proxy_rest##*@}"
        proxy_user="$(url_decode "${proxy_auth%%:*}")"
        if [[ "$proxy_auth" == *:* ]]; then
            proxy_pass="$(url_decode "${proxy_auth#*:}")"
        fi
    fi
    proxy_rest="${proxy_rest%%/*}"
    if [[ "$proxy_rest" =~ ^(.*):([0-9]+)$ ]]; then
        proxy_host="${BASH_REMATCH[1]}" proxy_port="${BASH_REMATCH[2]}"
    else
        proxy_host="$proxy_rest" proxy_port=80
        if [ "$proxy_scheme" = https ]; then proxy_port=443; fi
    fi
    export AML2PMIF_PROXY_USER="$proxy_user" AML2PMIF_PROXY_PASS="$proxy_pass"
    mkdir -p build
    cat > build/maven-settings.xml <<EOF
<settings><proxies><proxy>
  <id>env-proxy</id><active>true</active><protocol>${proxy_scheme}</protocol>
  <host>${proxy_host}</host><port>${proxy_port}</port>
  <username>\${env.AML2PMIF_PROXY_USER}</username><password>\${env.AML2PMIF_PROXY_PASS}</password>
</proxy></proxies></settings>
EOF
    # Parallel downloads race the proxy's authentication handshake (HTTP 407); fetch one at a time.
    mvn_args+=(-s build/maven-settings.xml -Daether.connector.basic.threads=1 -Dmaven.artifact.threads=1)
fi
mkdir -p runner/target/tmp
inputs/apache-maven-3.9.12/bin/mvn "${mvn_args[@]}" -f runner/pom.xml package

# JMT XML schemas into build/jmt-schemas/ for the XSD validation of JMT models (T021, R-10).
PYTHONPATH=src .venv/bin/python -m aml2pmif.jmt_schemas

set +e
.venv/bin/python -m pytest
status=$?
set -e
exit "$status"
