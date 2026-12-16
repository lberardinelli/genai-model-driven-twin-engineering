# SPDX-License-Identifier: Apache-2.0
"""The project page: built from the repository, complete, and free of external resources."""

import importlib.util
import json
import re
import sys

import pytest

from aml2pmif import paths

REPOSITORY_FILE = "https://github.com/lberardinelli/genai-model-driven-twin-engineering/blob/main/"


@pytest.fixture(scope="module")
def site(tmp_path_factory):
    spec = importlib.util.spec_from_file_location("build_site",
                                                  paths.REPO_ROOT / "scripts" / "build_site.py")
    module = importlib.util.module_from_spec(spec)
    sys.modules["build_site"] = module
    spec.loader.exec_module(module)
    output = tmp_path_factory.mktemp("page") / "site"
    module.build(output)
    return output


@pytest.fixture(scope="module")
def page(site):
    return (site / "index.html").read_text(encoding="utf-8")


def test_every_field_is_filled(page):
    assert "{{" not in page


def test_numbers_agree_with_the_readme(page):
    readme = (paths.REPO_ROOT / "README.md").read_text(encoding="utf-8")
    rows = re.findall(r"^\| ([\w ]+) \| (0\.\d{4}) \| (0\.\d{3}) \| [\d.]+ \| [\d.]+ \|$", readme,
                      re.MULTILINE)
    assert len(rows) == 7
    for station, simulated, calculated in rows:
        assert (f'<th scope="row">{station}</th><td>{float(simulated) * 100:.1f}%</td>'
                f"<td>{float(calculated) * 100:.1f}%</td>") in page


def test_interactive_plant_has_the_calculated_utilization(page):
    data = json.loads(re.search(r'<script id="plant-data"[^>]*>(.*?)</script>', page)[1])
    crane = sum(p["rate"] * time for p in data["products"]
                for station, time in p["steps"] if station == "Crane")
    assert crane == pytest.approx(0.42)


def test_local_files_exist_and_nothing_loads_from_other_sites(site, page):
    css = (site / "style.css").read_text(encoding="utf-8")
    loaded = re.findall(r'(?:src|poster)="([^"]+)"', page)
    loaded += re.findall(r'<link rel="(?:icon|preload|stylesheet)" href="([^"]+)"', page)
    loaded += re.findall(r'url\("([^"]+)"\)', css)
    loaded.append(re.search(r'og:image" content="https://[^/]+/genai-model-driven-twin-engineering/([^"]+)"', page)[1])
    for target in loaded:
        assert "//" not in target
        assert (site / target).is_file(), target


def test_links_to_repository_files_exist(page):
    for target in re.findall(rf'"{re.escape(REPOSITORY_FILE)}([^"#]+)', page):
        assert (paths.REPO_ROOT / target).is_file(), target
