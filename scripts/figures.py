#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Draws the two PPU figures of the README from the models themselves, so they cannot drift.

- docs/figs/ppu-plant.svg: the plant model examples/ppu.aml (CAEX 3.0): resources, material
  flow, products and the ordered steps of their processes.
- docs/figs/ppu-queueing-network.svg: examples/ppu.pmif.xmi, the PMIF model that
  transformations/aml2pmif.etl produces from the plant model, with the mapping counts.
  examples/ppu.pmif.xmi is out/ppu/pmif.xmi of `scripts/run.sh examples/ppu.aml out/ppu`;
  tests/python/test_figures.py checks that it is still the chain's output.

Usage: python3 scripts/figures.py [--check]
  --check writes nothing and exits 1 when a committed figure differs from a fresh drawing.
Standard library only; the output is deterministic.
"""

from __future__ import annotations

import argparse
import math
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path
from xml.sax.saxutils import escape

REPO_ROOT = Path(__file__).resolve().parents[1]
PLANT_AML = REPO_ROOT / "examples" / "ppu.aml"
PPU_PMIF = REPO_ROOT / "examples" / "ppu.pmif.xmi"
PLANT_SVG = REPO_ROOT / "docs" / "figs" / "ppu-plant.svg"
QN_SVG = REPO_ROOT / "docs" / "figs" / "ppu-queueing-network.svg"

CAEX = "{http://www.dke.de/CAEX/300}"
XSI_TYPE = "{http://www.w3.org/2001/XMLSchema-instance}type"
FONT = "Helvetica, Arial, sans-serif"
CLASS_COLOURS = ["#2f6db5", "#d0731c", "#2a9d8f", "#9b4dca", "#c0392b"]
GREY = "#6b6b6b"


# ---------------------------------------------------------------- models

@dataclass
class Step:
    name: str
    resource: str
    service_time: str


@dataclass
class Product:
    name: str
    arrival_rate: str
    process: str
    steps: list[Step]


@dataclass
class Plant:
    resources: list[str]
    flows: list[tuple[str, str]]
    products: list[Product]
    links: int


@dataclass
class Request:
    workload: str
    server: str
    service_time: str
    visits: int
    transits: list[tuple[str, float]]


@dataclass
class Network:
    nodes: list[tuple[str, str]]  # (name, PMIF type), document order
    workloads: list[tuple[str, str]]  # (name, arrival rate)
    arcs: list[tuple[str, str]]
    requests: list[Request]


def _has_role(element: ET.Element, suffix: str) -> bool:
    return any(role.get("RefRoleClassPath", "").endswith(suffix)
               for role in element.findall(CAEX + "SupportedRoleClass"))


def _attribute(element: ET.Element, name: str) -> str:
    value = element.find(f"{CAEX}Attribute[@Name='{name}']/{CAEX}Value")
    if value is None or value.text is None:
        raise ValueError(f"{element.get('Name')}: attribute {name} missing")
    return value.text.strip()


def read_plant(path: Path) -> Plant:
    """Resources, material flow, products and process steps of a CAEX 3.0 plant model."""
    root = ET.parse(path).getroot()
    elements = list(root.iter(CAEX + "InternalElement"))
    owner = {interface.get("ID"): element.get("Name") for element in elements
             for interface in element.findall(CAEX + "ExternalInterface")}
    resources = [e.get("Name") for e in elements if _has_role(e, "/Server")]
    links = [(owner[link.get("RefPartnerSideA")], owner[link.get("RefPartnerSideB")])
             for link in root.iter(CAEX + "InternalLink")]
    linked: dict[str, list[str]] = {}
    for a, b in links:
        linked.setdefault(a, []).append(b)
        linked.setdefault(b, []).append(a)
    processes = {e.get("Name"): e for e in elements
                 if any(_has_role(c, "/ServiceRequest") for c in e.findall(CAEX + "InternalElement"))}
    products = []
    for element in elements:
        if not _has_role(element, "/OpenWorkload"):
            continue
        name = element.get("Name")
        process = next(p for p in linked[name] if p in processes)
        steps = [Step(s.get("Name"), next(r for r in linked[s.get("Name")] if r in resources),
                      _attribute(s, "ServiceTime"))
                 for s in processes[process].findall(CAEX + "InternalElement")
                 if _has_role(s, "/ServiceRequest")]
        products.append(Product(name, _attribute(element, "ArrivalRate"), process, steps))
    flows = [(a, b) for a, b in links if a in resources and b in resources]
    return Plant(resources, flows, products, len(flows))


def read_network(path: Path) -> Network:
    """Nodes, workloads, arcs and service requests of a PMIF queueing-network model."""
    root = ET.parse(path).getroot()
    nodes = [(n.get("name"), n.get(XSI_TYPE).split(":")[-1]) for n in root.findall("nodes")]
    workload_names = [w.get("name") for w in root.findall("workloads")]

    def node(ref: str) -> str:
        return nodes[int(ref.rsplit(".", 1)[1])][0]

    workloads = [(w.get("name"), w.findtext("arrivalParameters").strip())
                 for w in root.findall("workloads")]
    arcs = [(node(a.get("fromNode")), node(a.get("toNode"))) for a in root.findall("arcs")]
    requests = [Request(workload_names[int(r.get("workload").rsplit(".", 1)[1])],
                        node(r.get("server")), r.get("serviceTime"),
                        int(r.get("numberOfVisits")),
                        [(node(t.get("target")), float(t.get("probability")))
                         for t in r.findall("transits")])
                for r in root.findall("serviceRequests")]
    return Network(nodes, workloads, arcs, requests)


# ---------------------------------------------------------------- layout and SVG helpers

def layers(nodes: list[str], edges: list[tuple[str, str]]) -> tuple[dict[str, int], set]:
    """Layer of each node (longest path from the entry nodes) and the back edges of cycles."""
    successors = {n: [b for a, b in edges if a == n] for n in nodes}
    entries = [n for n in nodes if all(b != n for _, b in edges)] or nodes[:1]
    state: dict[str, int] = {}
    back: set[tuple[str, str]] = set()

    def visit(n: str) -> None:
        state[n] = 1
        for m in successors[n]:
            if state.get(m) == 1:
                back.add((n, m))
            elif m not in state:
                visit(m)
        state[n] = 2

    for n in entries + nodes:
        if n not in state:
            visit(n)
    layer = {n: 0 for n in nodes}
    for _ in nodes:
        for a, b in edges:
            if (a, b) not in back:
                layer[b] = max(layer[b], layer[a] + 1)
    return layer, back


def place(nodes, layer, x0, dx, cy, dy) -> dict[str, tuple[float, float]]:
    """Centre of each node: one column per layer, nodes of a column in document order."""
    columns: dict[int, list[str]] = {}
    for n in nodes:
        columns.setdefault(layer[n], []).append(n)
    position = {}
    for index, members in columns.items():
        for i, n in enumerate(members):
            position[n] = (x0 + index * dx, cy + (i - (len(members) - 1) / 2) * dy[len(members)])
    return position


def fmt(value: float | str) -> str:
    number = float(value)
    return f"{number:g}"


def text(x, y, content, size=13, weight="normal", fill="#1a1a1a", anchor="middle") -> str:
    return (f'<text x="{x:.1f}" y="{y:.1f}" font-size="{size}" font-weight="{weight}" '
            f'fill="{fill}" text-anchor="{anchor}" stroke="#ffffff" stroke-width="3" '
            f'stroke-linejoin="round" paint-order="stroke">{escape(content)}</text>')


def clip(cx, cy, hw, hh, tx, ty) -> tuple[float, float]:
    """Where the segment from a box centre towards (tx, ty) leaves the box."""
    dx, dy = tx - cx, ty - cy
    t = min(hw / abs(dx) if dx else math.inf, hh / abs(dy) if dy else math.inf)
    return cx + dx * t, cy + dy * t


def arrow(a, b, half_a, half_b, offset=0.0, colour=GREY, dashed=False) -> tuple[str, tuple]:
    """An arrow between two boxes, shifted sideways by `offset`; returns it and its midpoint."""
    (ax, ay), (bx, by) = a, b
    length = math.hypot(bx - ax, by - ay)
    nx, ny = -(by - ay) / length * offset, (bx - ax) / length * offset
    x1, y1 = clip(ax + nx, ay + ny, *half_a, bx + nx, by + ny)
    x2, y2 = clip(bx + nx, by + ny, *half_b, ax + nx, ay + ny)
    dash = ' stroke-dasharray="6 4"' if dashed else ""
    line = (f'<line x1="{x1:.1f}" y1="{y1:.1f}" x2="{x2:.1f}" y2="{y2:.1f}" stroke="{colour}" '
            f'stroke-width="1.6"{dash} marker-end="url(#arrow)"/>')
    ux, uy = -(by - ay) / length, (bx - ax) / length  # unit normal, the side `offset` shifts to
    if offset == 0 and uy > 0:
        ux, uy = -ux, -uy  # an arc without a twin is labelled on its upper side
    return line, ((x1 + x2) / 2 + 14 * ux, (y1 + y2) / 2 + 14 * uy)


def document(width, height, body: list[str]) -> str:
    head = [
        '<?xml version="1.0" encoding="UTF-8"?>',
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
        f'viewBox="0 0 {width} {height}" font-family="{FONT}">',
        '<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="8" '
        f'markerHeight="8" orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10 z" fill="{GREY}"/>'
        '</marker></defs>',
        f'<rect width="{width}" height="{height}" fill="#ffffff"/>',
    ]
    return "\n".join(head + body + ["</svg>", ""])


def colours(names: list[str]) -> dict[str, str]:
    return {n: CLASS_COLOURS[i % len(CLASS_COLOURS)] for i, n in enumerate(names)}


# ---------------------------------------------------------------- figure 1: the plant

def plant_svg(plant: Plant) -> str:
    width, box = 1120, (70, 28)
    colour = colours([p.name for p in plant.products])
    layer, _ = layers(plant.resources, plant.flows)
    columns = max(layer.values())
    dx = 240
    pos = place(plant.resources, layer, (width - columns * dx) / 2, dx, 190,
                {1: 0, 2: 120, 3: 80, 4: 70, 5: 60})
    body = [text(30, 34, "Plant model: examples/ppu.aml (AutomationML, CAEX 3.0)", 18, "bold",
                 anchor="start"),
            text(30, 62, "Resources and material flow (InternalLinks between resources)", 14,
                 "bold", GREY, "start")]
    for a, b in plant.flows:
        offset = 7 if (b, a) in plant.flows else 0
        body.append(arrow(pos[a], pos[b], box, box, offset)[0])
    for r in plant.resources:
        x, y = pos[r]
        body.append(f'<rect x="{x - box[0]}" y="{y - box[1]}" width="{2 * box[0]}" '
                    f'height="{2 * box[1]}" rx="8" fill="#f4f6f8" stroke="#3c3c3c" stroke-width="1.4"/>')
        body.append(text(x, y - 4, r, 14, "bold"))
        users = [p.name for p in plant.products if any(s.resource == r for s in p.steps)]
        widths = [14 + 7 * len(name) for name in users]
        cx = x - (sum(widths) + 6 * (len(users) - 1)) / 2
        for name, w in zip(users, widths):
            body.append(f'<circle cx="{cx + 4:.1f}" cy="{y + 13:.1f}" r="4" fill="{colour[name]}"/>')
            body.append(text(cx + 11, y + 17, name, 11, fill=colour[name], anchor="start"))
            cx += w + 6
    top = 350
    body.append(text(30, top, "Products and their processes: ordered steps, the resource each "
                     "step uses and its mean service time", 14, "bold", GREY, "start"))
    for i, p in enumerate(plant.products):
        y = top + 30 + i * 70
        body.append(f'<rect x="30" y="{y}" width="120" height="46" rx="8" fill="{colour[p.name]}"/>')
        body.append(text(90, y + 20, p.name, 15, "bold", "#ffffff"))
        body.append(text(90, y + 37, f"λ = {p.arrival_rate} /s", 12, fill="#ffffff"))
        for j, step in enumerate(p.steps):
            x = 180 + j * 152
            if j:
                body.append(f'<line x1="{x - 22}" y1="{y + 23}" x2="{x - 3}" y2="{y + 23}" '
                            f'stroke="{GREY}" stroke-width="1.6" marker-end="url(#arrow)"/>')
            else:
                body.append(f'<line x1="152" y1="{y + 23}" x2="{x - 3}" y2="{y + 23}" '
                            f'stroke="{GREY}" stroke-width="1.6" marker-end="url(#arrow)"/>')
            body.append(f'<rect x="{x}" y="{y}" width="130" height="46" rx="8" fill="#ffffff" '
                        f'stroke="{colour[p.name]}" stroke-width="1.8"/>')
            body.append(text(x + 65, y + 18, step.name, 11, fill=GREY))
            body.append(text(x + 65, y + 36, f"{step.resource} · {fmt(step.service_time)} s",
                             13, "bold"))
    height = top + 30 + len(plant.products) * 70 + 30
    body.append(text(30, height - 14, "Generated by scripts/figures.py from examples/ppu.aml. "
                     "Values are the specification's indicative ones (assumption A-9).", 11, fill=GREY,
                     anchor="start"))
    return document(width, height, body)


# ---------------------------------------------------------------- figure 2: the queueing network

def network_svg(net: Network, plant: Plant) -> str:
    width = 1120
    names = [n for n, _ in net.nodes]
    kind = dict(net.nodes)
    colour = colours([w for w, _ in net.workloads])
    layer, _ = layers(names, net.arcs)
    columns = max(layer.values())
    dx = 190
    pos = place(names, layer, (width - columns * dx) / 2, dx, 250, {1: 0, 2: 200, 3: 130, 4: 110})
    half = {n: (46, 20) if kind[n] == "Server" else (22, 22) for n in names}
    body = [text(30, 34, "Queueing network: examples/ppu.pmif.xmi (PMIF), generated from the plant "
                 "model by transformations/aml2pmif.etl", 18, "bold", anchor="start"),
            text(30, 62, "Service times in s per class (× visits when more than one); "
                 "routing probabilities below 1 on the arcs", 14, "bold", GREY, "start")]
    labels = []
    for a, b in net.arcs:
        dashed = kind[a] != "Server" or kind[b] != "Server"
        offset = 7 if (b, a) in net.arcs else 0
        line, (mx, my) = arrow(pos[a], pos[b], half[a], half[b], offset, dashed=dashed)
        body.append(line)
        routed = [(r.workload, p) for r in net.requests if r.server == a
                  for target, p in r.transits if target == b and p < 1]
        for k, (workload, p) in enumerate(routed):
            labels.append(text(mx, my + 4 + 15 * k, f"{workload} p = {fmt(p)}", 12, "bold",
                               colour[workload], "start"))
    for name in names:
        x, y = pos[name]
        if kind[name] == "Server":
            body.append(f'<path d="M{x - 44},{y - 16} H{x - 6} V{y + 16} H{x - 44}" fill="#ffffff" '
                        f'stroke="#3c3c3c" stroke-width="1.4"/>')
            for k in (1, 2, 3):
                body.append(f'<line x1="{x - 6 - 9 * k}" y1="{y - 16}" x2="{x - 6 - 9 * k}" '
                            f'y2="{y + 16}" stroke="#9a9a9a" stroke-width="1"/>')
            body.append(f'<circle cx="{x + 24}" cy="{y}" r="20" fill="#f4f6f8" stroke="#3c3c3c" '
                        'stroke-width="1.4"/>')
            lines = [(r.workload, f"{r.workload} {fmt(r.service_time)} s"
                      + (f" ×{r.visits}" if r.visits > 1 else ""))
                     for r in net.requests if r.server == name]
        else:
            body.append(f'<circle cx="{x}" cy="{y}" r="20" fill="#ffffff" stroke="#3c3c3c" '
                        'stroke-width="1.4" stroke-dasharray="4 3"/>')
            lines = ([(w, f"{w} λ = {fmt(rate)} /s") for w, rate in net.workloads]
                     if kind[name] == "SourceNode" else [])
        body.append(text(x, y - 28, name, 14, "bold"))
        for k, (workload, content) in enumerate(lines):
            body.append(text(x, y + 40 + 15 * k, content, 12, "bold", colour[workload]))
    body += labels

    servers = [n for n in names if kind[n] == "Server"]
    il_arcs = [a for a in net.arcs if kind[a[0]] == "Server" and kind[a[1]] == "Server"]
    multi = [f"{r.workload}@{r.server}: {r.visits} visits" for r in net.requests if r.visits > 1]
    steps = sum(len(p.steps) for p in plant.products)
    rows = [
        (f"{len(plant.resources)} resources (role Server)", f"{len(servers)} Servers", "IE2Server"),
        (f"{len(plant.products)} products (role OpenWorkload), ArrivalRate",
         f"{len(net.workloads)} OpenWorkloads", "IE2OpenWorkload"),
        (f"{len(plant.products)} processes, {steps} ordered steps",
         f"{len(net.requests)} ServiceRequests" + (f" ({', '.join(multi)})" if multi else ""),
         "Process2ServiceRequests"),
        (f"{plant.links} InternalLinks between resources", f"{len(il_arcs)} Arcs (solid)", "IL2Arc"),
        ("(none)", f"Source, Sink and {len(net.arcs) - len(il_arcs)} Arcs (dashed)", "post block"),
    ]
    top = 480
    body.append(text(30, top, "Mapping (docs/mapping-aml2pmif.md)", 14, "bold", GREY, "start"))
    columns_x = (30, 430, 820)
    for x, header in zip(columns_x, ("AutomationML (examples/ppu.aml)",
                                     "PMIF (examples/ppu.pmif.xmi)", "Rule (aml2pmif.etl)")):
        body.append(text(x, top + 30, header, 13, "bold", anchor="start"))
    body.append(f'<line x1="30" y1="{top + 38}" x2="{width - 30}" y2="{top + 38}" stroke="#c8c8c8"/>')
    for i, row in enumerate(rows):
        for x, content in zip(columns_x, row):
            body.append(text(x, top + 60 + 24 * i, content, 13, anchor="start"))
    height = top + 60 + 24 * len(rows) + 30
    body.append(text(30, height - 14, "Generated by scripts/figures.py from examples/ppu.pmif.xmi "
                     "and examples/ppu.aml.", 11, fill=GREY, anchor="start"))
    return document(width, height, body)


# ---------------------------------------------------------------- command line

def figures() -> dict[Path, str]:
    plant = read_plant(PLANT_AML)
    return {PLANT_SVG: plant_svg(plant), QN_SVG: network_svg(read_network(PPU_PMIF), plant)}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true",
                        help="write nothing; exit 1 when a committed figure is out of date")
    args = parser.parse_args(argv)
    stale = []
    for path, content in figures().items():
        current = path.read_text(encoding="utf-8") if path.is_file() else None
        if current == content:
            continue
        stale.append(path.relative_to(REPO_ROOT))
        if not args.check:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8", newline="\n")
    for path in stale:
        print(f"{'out of date' if args.check else 'written'}: {path}")
    return 1 if args.check and stale else 0


if __name__ == "__main__":
    sys.exit(main())
