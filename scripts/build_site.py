#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Builds the project page (GitHub Pages) from site/ into build/site.

The numbers and the model excerpts of the page are read from the repository, so they cannot drift:
- the plant of the interactive example and the calculated utilization: examples/ppu.aml;
- the excerpts of the Crane: examples/ppu.aml and examples/ppu.pmif.xmi;
- the simulated utilization and response time: the result table of README.md;
- the number of tasks: specs/001-aml-pmif-jmt-chain/tasks.md;
- the number of transformation rules: transformations/aml2pmif.etl.

Usage: python3 scripts/build_site.py [OUTPUT]
Standard library only. .github/workflows/pages.yml runs it on every push to main.
"""

from __future__ import annotations

import json
import re
import shutil
import sys
from html import escape
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import figures  # noqa: E402  (scripts/figures.py reads the two models)

REPO_ROOT = figures.REPO_ROOT
SITE = REPO_ROOT / "site"
# the start page and its three paths: model-driven engineering, performance, how AI agents built it
PAGES = ("index.html", "model-driven.html", "performance.html", "how-it-was-built.html")
TASKS = REPO_ROOT / "specs" / "001-aml-pmif-jmt-chain" / "tasks.md"
RULES = REPO_ROOT / "transformations" / "aml2pmif.etl"
STATION = "Crane"  # the station the page follows
WORKLOAD = "PWT"  # the product of the service request in the excerpt


def utilization(plant: figures.Plant) -> dict[str, float]:
    """Calculated share of busy time per station: sum of arrival rate x service time."""
    share = dict.fromkeys(plant.resources, 0.0)
    for product in plant.products:
        for step in product.steps:
            share[step.resource] += float(product.arrival_rate) * float(step.service_time)
    return share


def simulated(readme: str, stations: list[str], column: int) -> dict[str, float]:
    """One column of the result table of the README: 1 = simulated utilization, 3 = response time."""
    return {s: float(re.search(rf"^\| {re.escape(s)} (?:\| [\d.]+ ){{{column - 1}}}\| ([\d.]+) \|",
                               readme, re.MULTILINE)[1]) for s in stations}


def analyst_rows(plant: figures.Plant, readme: str) -> str:
    """Input and results of every station: analytic (product-form network) and simulated."""
    busy, rows = utilization(plant), []
    measured, response = (simulated(readme, plant.resources, column) for column in (1, 3))
    for station in plant.resources:
        times = {float(s.service_time) for p in plant.products for s in p.steps if s.resource == station}
        if len(times) != 1:
            raise ValueError(f"not in product form: the products need {station} for different times")
        service = times.pop()
        cells = (f"{service:g}", f"{busy[station] / service:.3f}", f"{busy[station]:.3f}",
                 f"{measured[station]:.3f}", f"{service / (1 - busy[station]):.1f}",
                 f"{response[station]:.1f}")
        rows.append(f'<tr{" class=top" if station == STATION else ""}><th scope="row">{escape(station)}'
                    f'</th>{"".join(f"<td>{cell}</td>" for cell in cells)}</tr>')
    return "".join(rows)


def excerpt(source: str, pattern: str, keep: str, highlight: list[str]) -> str:
    """The lines of the first match that contain `keep`, as HTML, with some words highlighted."""
    block = re.search(pattern, source, re.MULTILINE | re.DOTALL)[0].splitlines()
    lines = [line for line in block if re.search(keep, line)]
    indent = min(len(line) - len(line.lstrip()) for line in lines)
    html = escape("\n".join(line[indent:] for line in lines), quote=False)
    for word in highlight:
        html = html.replace(word, f"<mark>{word}</mark>")
    return html


def fields() -> dict[str, str]:
    """The value of every double-brace field of the pages."""
    plant = figures.read_plant(figures.PLANT_AML)
    network = figures.read_network(figures.PPU_PMIF)
    readme = (REPO_ROOT / "README.md").read_text(encoding="utf-8")
    calculated, measured = utilization(plant), simulated(readme, plant.resources, 1)
    if max(calculated, key=calculated.get) != STATION:
        raise ValueError(f"the page says that {STATION} is the busiest station, and it is not")
    request = next(r for r in network.requests if (r.workload, r.server) == (WORKLOAD, STATION))
    aml = figures.PLANT_AML.read_text(encoding="utf-8")
    pmif = figures.PPU_PMIF.read_text(encoding="utf-8")
    return {
        "CRANE_PERCENT": f"{calculated[STATION] * 100:.0f}",
        "CRANE_SIMULATED": f"{measured[STATION] * 100:.0f}",
        "CAPACITY": f"{1 / calculated[STATION]:.2f}",
        "PWT_CRANE_TIME": figures.fmt(request.service_time),
        "AML_CRANE": excerpt(aml, rf'^ *<InternalElement Name="{STATION}".*?</InternalElement>',
                             r"InternalElement|RoleClass", [f'"{STATION}"', "Node/Server"]),
        "PMIF_CRANE": "\n".join([
            excerpt(pmif, rf'^ *<nodes [^>]*name="{STATION}"/>', "", [f'"{STATION}"', "pmif:Server"]),
            excerpt(pmif, rf'^ *<serviceRequests name="{WORKLOAD}@{STATION}".*?</serviceRequests>', "",
                    [f'"{WORKLOAD}@{STATION}"', f'serviceTime="{request.service_time}"'])]),
        "RULES": str(len(re.findall(r"^rule \w+", RULES.read_text(encoding="utf-8"), re.MULTILINE))),
        "TASKS": str(len(re.findall(r"^- \[.\] T\d+", TASKS.read_text(encoding="utf-8"),
                                    re.MULTILINE))),
        "RESULT_ROWS": "".join(
            f'<tr{" class=top" if s == STATION else ""}><th scope="row">{escape(s)}</th>'
            f"<td>{measured[s] * 100:.1f}%</td><td>{calculated[s] * 100:.1f}%</td></tr>"
            for s in plant.resources),
        "ANALYST_ROWS": analyst_rows(plant, readme),
        "PLANT_JSON": json.dumps({
            "stations": plant.resources,
            "flows": plant.flows,
            "products": [{"name": p.name, "rate": float(p.arrival_rate),
                          "steps": [[s.resource, float(s.service_time)] for s in p.steps]}
                         for p in plant.products]}),
    }


def build(output: Path) -> None:
    values = fields()
    shutil.rmtree(output, ignore_errors=True)
    shutil.copytree(SITE, output)
    for name in PAGES:
        page = re.sub(r"\{\{([A-Z_]+)\}\}", lambda match: values[match[1]],
                      (SITE / name).read_text(encoding="utf-8"))
        (output / name).write_text(page, encoding="utf-8", newline="\n")
    for video in ("demo.mp4", "how-it-was-built.mp4"):
        shutil.copy(REPO_ROOT / "docs" / "media" / video, output)


if __name__ == "__main__":
    target = Path(sys.argv[1]) if len(sys.argv) > 1 else REPO_ROOT / "build" / "site"
    build(target)
    print(f"built: {target}")
