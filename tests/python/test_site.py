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


PAGES = ("index.html", "model-driven.html", "performance.html", "how-it-was-built.html")
# release 1.1: its one page, copied as it is
RELEASE_PAGES = ("release-1.1.html",)


@pytest.fixture(scope="module")
def pages(site):
    return {name: (site / name).read_text(encoding="utf-8") for name in PAGES}


@pytest.fixture(scope="module")
def release_pages(site):
    return {name: (site / name).read_text(encoding="utf-8") for name in RELEASE_PAGES}


def test_every_field_is_filled(pages):
    for name, html in pages.items():
        assert "{{" not in html, name


def test_every_page_links_to_the_others(pages):
    for name, html in pages.items():
        assert f'<a href="{name}" aria-current="page">' in html, name
        for other in PAGES:
            assert f'href="{other}"' in html, (name, other)


def test_numbers_agree_with_the_readme(pages):
    readme = (paths.REPO_ROOT / "README.md").read_text(encoding="utf-8")
    rows = re.findall(r"^\| ([\w ]+) \| (0\.\d{4}) \| (0\.\d{3}) \| [\d.]+ \| [\d.]+ \|$", readme,
                      re.MULTILINE)
    assert len(rows) == 7
    for station, simulated, calculated in rows:
        assert (f'<th scope="row">{station}</th><td>{float(simulated) * 100:.1f}%</td>'
                f"<td>{float(calculated) * 100:.1f}%</td>") in pages["performance.html"]


def test_interactive_plant_has_the_calculated_utilization(pages):
    data = json.loads(re.search(r'<script id="plant-data"[^>]*>(.*?)</script>', pages["performance.html"])[1])
    crane = sum(p["rate"] * time for p in data["products"]
                for station, time in p["steps"] if station == "Crane")
    assert crane == pytest.approx(0.42)


def test_every_rule_of_the_transformation_is_on_the_page(pages):
    etl = (paths.REPO_ROOT / "transformations" / "aml2pmif.etl").read_text(encoding="utf-8")
    rules = re.findall(r"^rule (\w+)", etl, re.MULTILINE)
    assert f"<b>{len(rules)} rules</b>" in pages["model-driven.html"]
    for rule in rules:
        assert f"<code>{rule}</code>" in pages["model-driven.html"], rule


def test_local_files_exist_and_nothing_loads_from_other_sites(site, pages):
    css = "".join((site / name).read_text(encoding="utf-8") for name in ("style.css", "paths.css"))
    loaded = re.findall(r'url\("([^"]+)"\)', css)
    for html in pages.values():
        loaded += re.findall(r'(?:src|poster)="([^"]+)"', html)
        loaded += re.findall(r'<link rel="(?:icon|preload|stylesheet)" href="([^"]+)"', html)
        loaded += re.findall(r'href="([^"/]+\.pdf)"', html)
        loaded.append(re.search(r'og:image" content="https://[^/]+/genai-model-driven-twin-engineering/([^"]+)"', html)[1])
    for target in loaded:
        assert "//" not in target
        assert (site / target).is_file(), target


def test_slides_can_be_downloaded(pages):
    for name, pdf in (("performance.html", "performance-slides.pdf"), ("how-it-was-built.html", "genai-slides.pdf")):
        assert f'href="{pdf}" download' in pages[name], name


def test_links_to_repository_files_exist(pages):
    for target in re.findall(rf'"{re.escape(REPOSITORY_FILE)}([^"#]+)', "".join(pages.values())):
        assert (paths.REPO_ROOT / target).is_file(), target


def test_every_page_links_to_release_1_1(pages, release_pages):
    for name, html in {**pages, **release_pages}.items():
        assert 'class="r2link" href="release-1.1.html"' in html, name
        for other in PAGES:
            assert f'href="{other}"' in html, (name, other)


def test_release_pages_load_only_local_files_and_link_to_existing_ones(site, release_pages):
    for name, html in release_pages.items():
        loaded = re.findall(r'(?:src|poster)="([^"]+)"', html)
        loaded += re.findall(r'<link rel="(?:icon|preload|stylesheet)" href="([^"]+)"', html)
        for target in loaded:
            assert "//" not in target and (site / target).is_file(), (name, target)
        for target in re.findall(r'href="([\w.-]+\.html)"', html):
            assert (site / target).is_file(), (name, target)
        for target in re.findall(rf'"{re.escape(REPOSITORY_FILE)}([^"#]+)', html):
            assert (paths.REPO_ROOT / target).is_file(), (name, target)


def test_release_pages_hold_only_release_1_1(release_pages):
    """No preview leftovers, and nothing of the search work that is not part of the release."""
    for name, html in release_pages.items():
        for word in ("noindex", "Private preview", "Release 2", "release-2", "v2.0.0", "exact front",
                     "10,368", "first tab"):
            assert word not in html, (name, word)


def test_release_page_shows_the_loop_and_both_roles(release_pages):
    """The animated loop is on the page, and each release names the two roles that close or configure it."""
    html = release_pages["release-1.1.html"]
    assert 'src="feedback-loop.mp4"' in html and 'poster="feedback-loop-poster.webp"' in html
    r1 = html[html.index('<div class="r1">'):html.index('<div class="r2">')]
    r2 = html[html.index('<div class="r2">'):html.index("</div>", html.index('<div class="r2">'))]
    for column in (r1, r2):
        assert "The performance analyst" in column and "The MDE engineer" in column


def test_every_video_plays_by_itself_muted_in_a_loop(site, pages, release_pages):
    """Muted, inline and in a loop, started by autoplay.js only on screen and never with reduced motion."""
    assert "prefers-reduced-motion" in (site / "autoplay.js").read_text(encoding="utf-8")
    videos = 0
    for name, html in {**pages, **release_pages}.items():
        tags = re.findall(r"<video[^>]*>", html)
        videos += len(tags)
        for tag in tags:
            for attribute in ("data-autoplay", "data-play-label", "muted", "loop", "playsinline", "controls"):
                assert f" {attribute}" in tag, (name, attribute)
        if tags:
            assert '<script src="autoplay.js"></script>' in html, name
    assert videos == 3
