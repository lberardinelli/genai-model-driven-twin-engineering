# SPDX-License-Identifier: Apache-2.0
"""Repository hygiene: license file, ignored build outputs, SPDX headers (task T002)."""

from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]

SPDX_TAG = "SPDX-License-Identifier: Apache-2.0"

# Directories whose files must all carry the SPDX tag (Principle VII).
SPDX_DIRS = [
    "scripts",
    "src",
    "runner/src",
    "transformations",
    "metamodels",
    "tests/python",
]

# Generated files that live inside SPDX_DIRS but are not sources.
GENERATED_DIR_NAMES = {"__pycache__"}
GENERATED_SUFFIXES = {".pyc"}

# Build and tool outputs that must never be committed (research R-9).
IGNORED_ENTRIES = ["build/", "runner/target/", ".m2/", ".venv/", "out/"]


def test_license_is_apache_2():
    text = (REPO_ROOT / "LICENSE").read_text(encoding="utf-8")
    assert "Apache License" in text
    assert "Version 2.0" in text


def test_gitignore_ignores_build_outputs():
    lines = {
        line.strip()
        for line in (REPO_ROOT / ".gitignore").read_text(encoding="utf-8").splitlines()
    }
    missing = [entry for entry in IGNORED_ENTRIES if entry not in lines]
    assert missing == []


def _source_files():
    for name in SPDX_DIRS:
        root = REPO_ROOT / name
        if not root.is_dir():
            continue
        for path in sorted(root.rglob("*")):
            if not path.is_file():
                continue
            if GENERATED_DIR_NAMES.intersection(path.relative_to(REPO_ROOT).parts):
                continue
            if path.suffix in GENERATED_SUFFIXES:
                continue
            yield path


def test_scan_covers_existing_sources():
    # Guards the scan below against silently checking nothing.
    scanned = {p.relative_to(REPO_ROOT).as_posix() for p in _source_files()}
    assert "scripts/check.sh" in scanned
    assert "tests/python/test_repo_hygiene.py" in scanned


def test_every_source_file_has_spdx_tag():
    missing = [
        path.relative_to(REPO_ROOT).as_posix()
        for path in _source_files()
        if SPDX_TAG not in path.read_text(encoding="utf-8", errors="replace")
    ]
    assert missing == []
