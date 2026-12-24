#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Runs the tests of the MOMoT variant; must exit 0 after every task (constitution, Principle V).
# The long tests of scripts/long-tests.txt (full searches) run only with FULL=1.
# Steps 1-6 of research.md R-14: inputs, Maven proxy settings, MOMoT classpath jar (R-1, R-2),
# then `mvn verify`.
set -euo pipefail
# Byte order for globs and byte offsets for the manifest wrap, in this shell only: Maven and the
# test JVMs keep the caller's locale (a C locale would make the JVM read file names as ASCII).
LC_ALL=C
export -n LC_ALL

# 1. Work in momot; every temporary file stays under build/tmp (Principle VII).
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$PROJECT_DIR"
export TMPDIR="$PWD/build/tmp"
export MAVEN_OPTS="-Djava.io.tmpdir=$TMPDIR"
mkdir -p "$TMPDIR"

REPO_ROOT=..
PLUGINS=inputs/momot-a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a/plugins
MVN="$REPO_ROOT/inputs/apache-maven-3.9.12/bin/mvn"
RUNNER_JAR="$REPO_ROOT/runner/target/original-aml2pmif-runner.jar"

# 2. Inputs: name every missing one, then stop.
missing=0
need() {
    if [ ! -e "$1" ]; then
        echo "check.sh: missing $1${2:+ ($2)}" >&2
        missing=1
    fi
}
need "$PLUGINS" "the MOMoT jars, see inputs/README.md"
need "$RUNNER_JAR" "run ../scripts/check.sh first"
need "$REPO_ROOT/inputs/CAEX30.ecore"
need "$REPO_ROOT/metamodels/pmif.ecore"
need "$REPO_ROOT/transformations/aml2pmif.etl"
need "$REPO_ROOT/scripts/run.sh"
need "$REPO_ROOT/.venv/bin/python" "run ../scripts/check.sh first"
need "$MVN"
if [ -d "$PLUGINS" ] && ! compgen -G "$PLUGINS/*.jar" > /dev/null; then
    echo "check.sh: no jar in $PLUGINS (see inputs/README.md)" >&2
    missing=1
fi
[ "$missing" -eq 0 ] || exit 1

# 3. Maven ignores https_proxy; hand it over in build/maven-settings.xml, parsed as
#    ../scripts/check.sh does (credentials stay in the environment, read through ${env.*}).
mvn_args=(-q -B -Dmaven.repo.local=.m2/repository)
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
    export MOMOT_PROXY_USER="$proxy_user" MOMOT_PROXY_PASS="$proxy_pass"
    cat > build/maven-settings.xml <<EOF
<settings><proxies><proxy>
  <id>env-proxy</id><active>true</active><protocol>${proxy_scheme}</protocol>
  <host>${proxy_host}</host><port>${proxy_port}</port>
  <username>\${env.MOMOT_PROXY_USER}</username><password>\${env.MOMOT_PROXY_PASS}</password>
</proxy></proxies></settings>
EOF
    # Parallel downloads race the proxy's authentication handshake (HTTP 407); fetch one at a time.
    mvn_args+=(-s build/maven-settings.xml -Daether.connector.basic.threads=1 -Dmaven.artifact.threads=1)
fi

# 4. The MOMoT folder on the Maven classpath (research R-1, R-2).

# Main attributes of a jar's manifest, continuation lines joined, CRs dropped (JDK tools only).
manifest_of() {
    local dir
    dir="$(mktemp -d)"
    (cd "$dir" && jar -xf "$PROJECT_DIR/$1" META-INF/MANIFEST.MF)
    if [ -f "$dir/META-INF/MANIFEST.MF" ]; then
        tr -d '\r' < "$dir/META-INF/MANIFEST.MF" \
            | awk '/^ / { line = line substr($0, 2); next } { if (NR > 1) print line; line = $0 } END { print line }'
    fi
    rm -rf "$dir"
}
# Value of one header (first occurrence, trailing blanks trimmed; OSGi parameters kept, since a
# list header such as Bundle-ClassPath has them per entry).
header_of() {
    printf '%s\n' "$1" | sed -n "s/^$2:[[:space:]]*//p" | head -n 1 | sed 's/[[:space:]]*$//'
}
# Library name of a jar file: the file name up to its version (`guava-31.0.1-jre.jar` -> `guava`).
library_of() {
    local name="${1##*/}"
    name="${name%.jar}"
    printf '%s\n' "$name" | sed -E 's/[-_][0-9].*$//'
}

# 4a. build/momot-bundles.txt: file name, Bundle-SymbolicName or -, Bundle-Version or -.
declare -A manifests=()
: > build/momot-bundles.txt
for path in "$PLUGINS"/*.jar; do
    jar_name="${path##*/}"
    manifests[$jar_name]="$(manifest_of "$path")"
    bsn="$(header_of "${manifests[$jar_name]}" Bundle-SymbolicName)"
    bsn="${bsn%%;*}"
    version="$(header_of "${manifests[$jar_name]}" Bundle-Version)"
    echo "$jar_name ${bsn:--} ${version:--}" >> build/momot-bundles.txt
done

# 4b. build/momot-excluded.txt: jars whose library Maven also puts on the classpath through
#     Epsilon (R-1 rule 3), found by matching library names against `mvn dependency:list`.
#     The POM needs the classpath jar to exist before Maven reads it: start from an empty one.
if [ ! -f build/momot-classpath.jar ]; then
    printf 'Manifest-Version: 1.0\n' > build/momot-classpath.mf
    jar --create --file build/momot-classpath.jar --manifest build/momot-classpath.mf
fi
"$MVN" "${mvn_args[@]}" dependency:list -DoutputFile=build/maven-dependencies.txt \
    -DexcludeScope=system -DoutputAbsoluteArtifactFilename=false
declare -A maven_libraries=()
while read -r coordinates _; do
    IFS=: read -r _ artifact_id _ <<< "$coordinates"
    maven_libraries[$artifact_id]=1
done < <(grep -E '^[[:space:]]+[^:[:space:]]+:[^:[:space:]]+:' build/maven-dependencies.txt)
: > build/momot-excluded.txt
for path in "$PLUGINS"/*.jar; do
    if [ -n "${maven_libraries[$(library_of "$path")]:-}" ]; then
        echo "${path##*/}" >> build/momot-excluded.txt
    fi
done

# 4c. Nested jars of a Bundle-ClassPath, unpacked under build/momot-nested/<bundle>/. One is added
#     to the classpath only if no jar of the folder or of Maven is the same library and it is not
#     a javadoc jar; build/momot-nested.txt records each one as `<path> added|duplicate|javadoc`.
declare -A folder_libraries=()
for path in "$PLUGINS"/*.jar; do folder_libraries[$(library_of "$path")]=1; done
rm -rf build/momot-nested
: > build/momot-nested.txt
nested_entries=()
for path in "$PLUGINS"/*.jar; do
    jar_name="${path##*/}"
    bundle_classpath="$(header_of "${manifests[$jar_name]}" Bundle-ClassPath)"
    [ -n "$bundle_classpath" ] || continue
    jar_entries="$(jar -tf "$path")"
    IFS=, read -ra inner_paths <<< "$bundle_classpath"
    for inner in "${inner_paths[@]}"; do
        inner="$(printf '%s' "${inner%%;*}" | tr -d '[:space:]')"
        [[ "$inner" == *.jar ]] || continue
        grep -qxF "$inner" <<< "$jar_entries" || continue
        target="build/momot-nested/${jar_name%.jar}"
        mkdir -p "$target"
        (cd "$target" && jar -xf "$PROJECT_DIR/$path" "$inner")
        library="$(library_of "$inner")"
        if [[ "$inner" == *-javadoc.jar ]]; then
            status=javadoc
        elif [ -n "${folder_libraries[$library]:-}" ] || [ -n "${maven_libraries[$library]:-}" ]; then
            status=duplicate
        else
            status=added
            nested_entries+=("momot-nested/${jar_name%.jar}/$inner")
        fi
        echo "$target/$inner $status" >> build/momot-nested.txt
    done
done

# 4d. build/momot-classpath.jar: an empty jar whose Class-Path lists, relative to build/, every
#     jar of the folder not excluded (sorted by file name), then the added nested jars.
entries=()
for path in "$PLUGINS"/*.jar; do
    grep -qxF "${path##*/}" build/momot-excluded.txt || entries+=("../$path")
done
entries+=("${nested_entries[@]}")
# Class-Path holds space-separated URLs: escape '%' first, then blanks.
for i in "${!entries[@]}"; do
    entry="${entries[$i]//%/%25}"
    entries[$i]="${entry// /%20}"
done
class_path="Class-Path: ${entries[*]}"
{
    echo "Manifest-Version: 1.0"
    # Manifest lines hold at most 72 bytes; a continuation line starts with one space.
    echo "${class_path:0:72}"
    rest="${class_path:72}"
    while [ -n "$rest" ]; do
        echo " ${rest:0:71}"
        rest="${rest:71}"
    done
} > build/momot-classpath.mf
rm -f build/momot-classpath.jar
jar --create --file build/momot-classpath.jar --manifest build/momot-classpath.mf

# 4e. The figures of the rules (docs/figs/rule-*.svg) must match src/main/henshin/plant.henshin.
python3 scripts/rule_figures.py --check

# 5-6. The tests: surefire (*Test) and failsafe (*IT), without the long ones unless FULL=1;
#      exit with Maven's status.
test_args=()
if [ "${FULL:-0}" != 1 ]; then
    test_args+=(-Dsurefire.excludesFile=scripts/long-tests.txt -Dfailsafe.excludesFile=scripts/long-tests.txt)
fi
set +e
"$MVN" "${mvn_args[@]}" "${test_args[@]}" verify
status=$?
set -e
exit "$status"
