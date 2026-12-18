#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Draws the PPU figures from the models themselves, so they cannot drift.

- docs/figs/ppu-plant.svg: the plant model examples/ppu.aml (CAEX 3.0): resources, material
  flow, products and the ordered steps of their processes.
- docs/figs/caex-icons.svg: the icon set of the AutomationML (CAEX) concepts used in the plant figure.
- docs/figs/ppu-queueing-network.svg: examples/ppu.pmif.xmi, the PMIF model that
  transformations/aml2pmif.etl produces from the plant model, with the mapping counts.
  examples/ppu.pmif.xmi is out/ppu/pmif.xmi of `scripts/run.sh examples/ppu.aml out/ppu`;
  tests/python/test_figures.py checks that it is still the chain's output.
- docs/figs/aml2pmif-mapping.svg: each rule of transformations/aml2pmif.etl on an example taken
  from the two models above.
- docs/figs/conceptual-framework.svg: the use case in terms of digital twin engineering
  (docs/conceptual-framework.md).
- docs/figs/mde-view.svg: the chain as metamodels, transformations and models, split into what
  comes from the 2016 paper (AML2PMIF and its two models) and what is new in this repository.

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
ICONS_SVG = REPO_ROOT / "docs" / "figs" / "caex-icons.svg"
MAPPING_SVG = REPO_ROOT / "docs" / "figs" / "aml2pmif-mapping.svg"
FRAMEWORK_SVG = REPO_ROOT / "docs" / "figs" / "conceptual-framework.svg"
MDE_VIEW_SVG = REPO_ROOT / "docs" / "figs" / "mde-view.svg"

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

ICON_BLUE = "#1f5fbf"
# The roles stand out: the paper (IV-A) matches each PPR role (RoleRequirements, outlined) with a
# PMIF role (SupportedRoleClass, filled), and aml2pmif.etl finds the elements to map by the latter.
ROLE_COLOUR = "#a3127f"
# Where an ExternalInterface sits on its InternalElement's box, by interface name.
INTERFACE_SIDE = {"FlowIn": "left", "FlowOut": "right", "Exec": "bottom", "Process": "right",
                  "Product": "left", "Resource": "bottom"}
# The AutomationML concepts of the legend: (acronym, concept, what it is in this figure).
CAEX_CONCEPTS = [
    ("IH", "InstanceHierarchy", "the plant model"),
    ("IE", "InternalElement", "resource, product, process, step"),
    ("ExtI", "ExternalInterface", "FlowIn, FlowOut, Exec, Process, ..."),
    ("IL", "InternalLink", "joins two ExternalInterfaces"),
    ("Attr", "Attribute", "ArrivalRate, ServiceTime"),
    ("RR", "RoleRequirements", "PPR role"),
    ("SRC", "SupportedRoleClass", "PMIF role: enables the mapping"),
    ("RC", "RoleClass", "defined in the RoleClassLibs"),
    ("IC", "InterfaceClass", "defined in the InterfaceClassLibs"),
    ("SUC", "SystemUnitClass", "not used in this model"),
]


def icon(x: float, y: float, acronym: str, size: float = 22) -> str:
    """The icon of an AutomationML concept: a square with a bold blue border and its acronym."""
    font = size * {2: 0.5, 3: 0.37}.get(len(acronym), 0.34)
    border, ground, ink = {"SRC": (ROLE_COLOUR, ROLE_COLOUR, "#ffffff"),
                           "RR": (ROLE_COLOUR, "#ffffff", ROLE_COLOUR),
                           }.get(acronym, (ICON_BLUE, "#ffffff", "#000000"))
    return (f'<rect x="{x:.1f}" y="{y:.1f}" width="{size}" height="{size}" rx="2" fill="{ground}" '
            f'stroke="{border}" stroke-width="{size / 14:.2f}"/>'
            f'<text x="{x + size / 2:.1f}" y="{y + size / 2 + font * 0.36:.1f}" font-size="{font:.1f}" '
            f'font-weight="900" fill="{ink}" text-anchor="middle">{acronym}</text>')


def labelled(x: float, y: float, acronym: str, label: str, size=13, weight="normal",
             fill="#1a1a1a") -> tuple[list[str], float]:
    """An icon followed by a label, the icon's top-left corner at (x, y); returns its width."""
    width = 22 + 6 + 0.62 * size * len(label)
    return [icon(x, y, acronym), text(x + 28, y + 16, label, size, weight, fill, "start")], width


def _roles(element: ET.Element) -> list[tuple[str, str]]:
    required = [("RR", r.get("RefBaseRoleClassPath").rsplit("/", 1)[1])
                for r in element.findall(CAEX + "RoleRequirements")]
    supported = [("SRC", r.get("RefRoleClassPath").rsplit("/", 1)[1])
                 for r in element.findall(CAEX + "SupportedRoleClass")]
    return required + supported


def _role_row(x: float, y: float, element: ET.Element) -> list[str]:
    out = []
    for acronym, role in _roles(element):
        weight = "bold" if acronym == "SRC" else "normal"
        svg, width = labelled(x, y, acronym, role, 12, weight, ROLE_COLOUR)
        out += svg
        x += width + 8
    return out


def _interface(x: float, y: float, side: str, name: str) -> tuple[list[str], tuple[float, float]]:
    """An ExtI icon centred on a box edge, its name inside the box; returns the outer end."""
    svg = [icon(x - 11, y - 11, "ExtI")]
    if side == "left":
        svg.append(text(x + 15, y + 4, name, 11, fill="#555555", anchor="start"))
        return svg, (x - 11, y)
    if side == "right":
        svg.append(text(x - 15, y + 4, name, 11, fill="#555555", anchor="end"))
        return svg, (x + 11, y)
    svg.append(text(x + 15, y + 15, name, 11, fill="#555555", anchor="start"))
    return svg, (x, y + 11)


def _curve(x1, y1, x2, y2, colour=GREY, dashed=False, arrow_end=True) -> tuple[str, tuple]:
    """A horizontal-tangent curve between two points; returns it and its midpoint."""
    bend = max(30.0, abs(x2 - x1) / 2)
    dash = ' stroke-dasharray="6 4"' if dashed else ""
    marker = ' marker-end="url(#arrow)"' if arrow_end else ""
    path = (f'<path d="M{x1:.1f},{y1:.1f} C{x1 + bend:.1f},{y1:.1f} {x2 - bend:.1f},{y2:.1f} '
            f'{x2:.1f},{y2:.1f}" fill="none" stroke="{colour}" stroke-width="1.6"{dash}{marker}/>')
    return path, ((x1 + x2) / 2, (y1 + y2) / 2)


def _elements(root: ET.Element) -> dict[str, ET.Element]:
    return {e.get("Name"): e for e in root.iter(CAEX + "InternalElement")}


def _resource(x: float, y: float, element: ET.Element) -> tuple[list[str], dict[str, tuple]]:
    """A resource centred at (x, y); returns it and the outer end of each of its interfaces."""
    hw, hh = 88, 48
    svg = [f'<rect x="{x - hw}" y="{y - hh}" width="{2 * hw}" height="{2 * hh}" rx="6" '
           f'fill="#f4f6f8" stroke="#3c3c3c" stroke-width="1.4"/>']
    svg += labelled(x - hw + 8, y - hh + 8, "IE", element.get("Name"), 14, "bold")[0]
    svg += _role_row(x - hw + 8, y - hh + 36, element)
    ends = {}
    for interface in element.findall(CAEX + "ExternalInterface"):
        name = interface.get("Name")
        side = INTERFACE_SIDE.get(name, "bottom")
        px, py = {"left": (x - hw, y + hh - 22), "right": (x + hw, y + hh - 22),
                  "bottom": (x - hw + 40, y + hh)}[side]
        drawn, ends[name] = _interface(px, py, side, name)
        svg += drawn
    return svg, ends


def _product(x: float, y: float, product: Product, element: ET.Element,
             c: str) -> tuple[list[str], tuple[float, float]]:
    """A product, its top-left corner at (x, y); returns it and the end of its Process interface."""
    svg = [f'<rect x="{x}" y="{y}" width="220" height="112" rx="6" fill="#ffffff" '
           f'stroke="{c}" stroke-width="2"/>']
    svg += labelled(x + 8, y + 8, "IE", product.name, 14, "bold", c)[0]
    svg += _role_row(x + 8, y + 36, element)
    svg += labelled(x + 8, y + 64, "Attr", f"ArrivalRate = {product.arrival_rate} 1/s", 12)[0]
    interface, end = _interface(x + 220, y + 96, "right", "Process")
    return svg + interface, end


def _process(x: float, y: float, width: float, product: Product, steps: list[Step],
             element: dict[str, ET.Element], c: str) -> tuple[list[str], tuple[float, float]]:
    """A process holding the given steps; returns it and the end of its Product interface."""
    svg = [f'<rect x="{x}" y="{y - 6}" width="{width}" height="174" '
           f'rx="8" fill="{c}" fill-opacity="0.06" stroke="{c}" stroke-width="1.4"/>']
    interface, end = _interface(x, y + 12, "left", "Product")
    svg += interface
    header, w = labelled(x + 74, y + 1, "IE", product.process, 13, "bold", c)
    svg += header + _role_row(x + 74 + w + 10, y + 1, element[product.process])
    for j, step in enumerate(steps):
        sx, sy = x + 14 + j * 146, y + 30
        svg.append(f'<rect x="{sx}" y="{sy}" width="136" height="94" rx="6" fill="#ffffff" '
                   f'stroke="{c}" stroke-width="1.2"/>')
        svg += labelled(sx + 6, sy + 6, "IE", step.name, 12, "bold")[0]
        svg += _role_row(sx + 6, sy + 32, element[step.name])
        svg += labelled(sx + 6, sy + 58, "Attr", f"ServiceTime = {fmt(step.service_time)} s",
                        11)[0]
        svg += _interface(sx + 24, sy + 94, "bottom", "Resource")[0]
        svg += labelled(sx + 6, sy + 110, "IL", f"\u2192 {step.resource}.Exec", 12, "bold")[0]
    return svg, end


def plant_svg(plant: Plant, path: Path) -> str:
    root = ET.parse(path).getroot()
    element = _elements(root)
    hierarchy = root.find(CAEX + "InstanceHierarchy")
    top_element = hierarchy.find(CAEX + "InternalElement")
    colour = colours([p.name for p in plant.products])
    width = 1240
    body = [text(30, 34, "System design model: examples/ppu.aml (AutomationML, CAEX 3.0)", 18, "bold",
                 anchor="start")]
    x = 30
    for acronym, name in (("IH", hierarchy.get("Name")), ("IE", top_element.get("Name"))):
        svg, w = labelled(x, 46, acronym, name, 13)
        body += svg
        x += w + 4
        if acronym == "IH":
            body.append(text(x, 62, "\u203a", 15, fill=GREY, anchor="start"))
            x += 16
    body.append(text(x + 4, 62, "contains the resources, products and processes below", 13,
                     fill=GREY, anchor="start"))
    body += [icon(width - 470, 18, "RR"), icon(width - 444, 18, "SRC"),
             text(width - 414, 34, "PPR role (RR) matched with a PMIF role (SRC)", 13, "bold",
                  ROLE_COLOUR, "start"),
             text(width - 414, 52, "aml2pmif.etl finds the elements to map by the PMIF role.", 13,
                  fill=ROLE_COLOUR, anchor="start")]

    # Resources, their interfaces and the material flow between them.
    layer, back = layers(plant.resources, plant.flows)
    dx = 290
    pos = place(plant.resources, layer, (width - max(layer.values()) * dx) / 2, dx, 330,
                {1: 0, 2: 150, 3: 130, 4: 120})
    body.append(text(30, 104, "Resources and the material flow between them", 14, "bold", GREY,
                     "start"))
    ends: dict[tuple[str, str], tuple[float, float]] = {}
    boxes: list[str] = []
    for r in plant.resources:
        svg, interfaces = _resource(*pos[r], element[r])
        boxes += svg
        ends.update({(r, name): end for name, end in interfaces.items()})
    links = []
    for a, b in plant.flows:
        (x1, y1), (x2, y2) = ends[(a, "FlowOut")], ends[(b, "FlowIn")]
        if (a, b) in back:
            lane = 124
            body.append(f'<path d="M{x1},{y1} H{x1 + 18} V{lane} H{x2 - 26} V{y2 - 8} '
                        f'Q{x2 - 26},{y2} {x2 - 18},{y2} H{x2}" fill="none" stroke="{GREY}" '
                        'stroke-width="1.6" marker-end="url(#arrow)"/>')
            links.append(icon((x1 + x2) / 2 - 11, lane - 11, "IL"))
        else:
            path, (mx, my) = _curve(x1, y1, x2, y2)
            body.append(path)
            links.append(icon(mx - 11, my - 11, "IL"))
    body += boxes + links

    # Products, their processes and the ordered steps.
    top = 560
    body.append(text(30, top, "Products, their processes and the ordered steps (InternalElements "
                     "nested in the process)", 14, "bold", GREY, "start"))
    for k, product in enumerate(plant.products):
        y = top + 28 + k * 192
        c = colour[product.name]
        svg, (px, py) = _product(30, y, product, element[product.name], c)
        body += svg
        svg, (qx, qy) = _process(310, y, 24 + len(product.steps) * 146, product, product.steps,
                                 element, c)
        body += svg
        path, (mx, my) = _curve(px, py, qx, qy, c, dashed=True, arrow_end=False)
        body += [path, icon(mx - 11, my - 11, "IL")]

    # Notation.
    y = top + 28 + len(plant.products) * 192 + 4
    body.append(f'<line x1="30" y1="{y}" x2="{width - 30}" y2="{y}" stroke="#d0d0d0"/>')
    body.append(text(30, y + 30, "Notation", 14, "bold", anchor="start"))
    for i, (acronym, concept, meaning) in enumerate(CAEX_CONCEPTS):
        x, yy = 130 + (i % 5) * 222, y + 14 + (i // 5) * 44
        body += [icon(x, yy, acronym, 28), text(x + 36, yy + 12, concept, 12, "bold", anchor="start"),
                 text(x + 36, yy + 27, meaning, 11, fill="#555555", anchor="start")]
    y += 110
    body.append(f'<path d="M130,{y} H180" stroke="{GREY}" stroke-width="1.6" fill="none" '
                'marker-end="url(#arrow)"/>')
    body.append(text(190, y + 4, "IL from FlowOut to FlowIn: material flow", 12, anchor="start"))
    body.append(f'<path d="M480,{y} H530" stroke="{GREY}" stroke-width="1.6" fill="none" '
                'stroke-dasharray="6 4"/>')
    body.append(text(540, y + 4, "IL between a product and its process", 12, anchor="start"))
    body += labelled(800, y - 15, "IL", "\u2192 X.Exec", 12, "bold")[0]
    body.append(text(900, y + 4, "IL from a step to the Exec interface of resource X", 12,
                     anchor="start"))
    height = y + 44
    body.append(text(30, height - 12, "Generated by scripts/figures.py from examples/ppu.aml. "
                     "Values are the specification's indicative ones (assumption A-9).", 11,
                     fill=GREY, anchor="start"))
    return document(width, height, body)


def icons_svg() -> str:
    """The icon set: one row per CAEX concept, icon, name and what it stands for in the plant figure."""
    width, row = 760, 54
    body = [text(30, 36, "AutomationML (CAEX 3.0) icons", 18, "bold", anchor="start"),
            text(30, 60, "Acronyms as in the paper (Fig. 1a and Fig. 2); used by docs/figs/ppu-plant.svg.",
                 12, fill=GREY, anchor="start")]
    for i, (acronym, concept, meaning) in enumerate(CAEX_CONCEPTS):
        y = 80 + i * row
        body += [icon(40, y, acronym, 40), text(100, y + 18, concept, 14, "bold", anchor="start"),
                 text(100, y + 36, meaning, 12, fill="#555555", anchor="start")]
    return document(width, 80 + len(CAEX_CONCEPTS) * row + 20, body)


# ---------------------------------------------------------------- figure 2: the queueing network

def _server(x: float, y: float) -> list[str]:
    """The queue and the server of a PMIF Server, centred at (x, y)."""
    svg = [f'<path d="M{x - 44},{y - 16} H{x - 6} V{y + 16} H{x - 44}" fill="#ffffff" '
           f'stroke="#3c3c3c" stroke-width="1.4"/>']
    for k in (1, 2, 3):
        svg.append(f'<line x1="{x - 6 - 9 * k}" y1="{y - 16}" x2="{x - 6 - 9 * k}" '
                   f'y2="{y + 16}" stroke="#9a9a9a" stroke-width="1"/>')
    svg.append(f'<circle cx="{x + 24}" cy="{y}" r="20" fill="#f4f6f8" stroke="#3c3c3c" '
               'stroke-width="1.4"/>')
    return svg


def _source_or_sink(x: float, y: float) -> str:
    return (f'<circle cx="{x}" cy="{y}" r="20" fill="#ffffff" stroke="#3c3c3c" '
            'stroke-width="1.4" stroke-dasharray="4 3"/>')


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
    body = [text(30, 34, "Performance analysis model: examples/ppu.pmif.xmi (queueing network, "
                 "PMIF), derived by AML2PMIF", 18, "bold", anchor="start"),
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
            body += _server(x, y)
            lines = [(r.workload, f"{r.workload} {fmt(r.service_time)} s"
                      + (f" ×{r.visits}" if r.visits > 1 else ""))
                     for r in net.requests if r.server == name]
        else:
            body.append(_source_or_sink(x, y))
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


# ---------------------------------------------------------------- figure 3: the mapping rules

def mapping_svg(plant: Plant, net: Network, path: Path) -> str:
    """One band per rule of aml2pmif.etl: an element of the plant model and what it becomes."""
    root = ET.parse(path).getroot()
    element = _elements(root)
    colour = colours([p.name for p in plant.products])
    width, left, right, label_x = 1240, 30, 890, 960
    server = plant.resources[0]
    # The request that shows most of Process2ServiceRequests: several steps on one server.
    request = max(net.requests, key=lambda r: r.visits)
    product = next(p for p in plant.products if p.name == request.workload)
    workload, rate = next(w for w in net.workloads if w[0] == product.name)
    c = colour[product.name]
    own_steps = [s for s in product.steps if s.resource == request.server]
    from_node, to_node = plant.flows[0]
    entry = next(a for a in net.arcs if a[0] == "Source")
    leave = next(a for a in net.arcs if a[1] == "Sink")
    body = [text(left, 34, "AML2PMIF, a model-to-model transformation: its rules on PPU examples", 18,
                 "bold", anchor="start"),
            icon(left, 46, "RR"), icon(left + 26, 46, "SRC"),
            text(left + 56, 62, "PPR role (RR) matched with a PMIF role (SRC): the rules find the "
                 "elements to map by the PMIF role", 13, "bold", ROLE_COLOUR, "start"),
            text(left, 100, "AutomationML (examples/ppu.aml)", 14, "bold", GREY, "start"),
            text(710, 100, "Rule (aml2pmif.etl)", 14, "bold", GREY),
            text(840, 100, "PMIF (examples/ppu.pmif.xmi)", 14, "bold", GREY, "start")]

    def band(y: float, height: float, rule: str, condition: str, role=False) -> float:
        """The separator and the rule arrow of a band; returns the y of its middle."""
        middle = y + height / 2
        body.append(f'<line x1="{left}" y1="{y}" x2="{width - 30}" y2="{y}" stroke="#d0d0d0"/>')
        body.append(f'<path d="M620,{middle} H800" stroke="{GREY}" stroke-width="1.6" fill="none" '
                    'marker-end="url(#arrow)"/>')
        body.append(text(710, middle - 10, rule, 13, "bold"))
        body.append(text(710, middle + 20, condition, 12, fill=ROLE_COLOUR if role else GREY))
        return middle

    def result(y: float, title: str, lines: list[str], fill="#1a1a1a") -> None:
        top = y - 8 * len(lines) + 4
        body.append(text(label_x, top, title, 13, "bold", fill, "start"))
        for k, line in enumerate(lines):
            body.append(text(label_x, top + 18 * (k + 1), line, 12, anchor="start"))

    y = band(112, 110, "File2QNM", "the file")
    body.append(f'<rect x="{left}" y="{y - 34}" width="250" height="68" rx="6" fill="#ffffff" '
                'stroke="#3c3c3c" stroke-width="1.4"/>')
    body.append(text(left + 8, y - 12, f"CAEXFile {root.get('FileName')}", 14, "bold",
                     anchor="start"))
    body += labelled(left + 8, y, "IH", root.find(CAEX + "InstanceHierarchy").get("Name"), 12)[0]
    for x, name in ((right - 32, "Source"), (right + 28, "Sink")):
        body += [_source_or_sink(x, y + 8), text(x, y - 20, name, 13, "bold")]
    result(y, f"QueuingNetworkModel {Path(root.get('FileName')).stem}",
           ["SourceNode Source, SinkNode Sink"])

    y = band(222, 140, "IE2Server", 'hasRole("Server")', role=True)
    body += _resource(left + 99, y - 6, element[server])[0]
    body += _server(right, y + 8) + [text(right, y - 20, server, 13, "bold")]
    result(y, f"Server {server}", ["schedulingPolicy = FCFS"])

    y = band(362, 140, "IE2OpenWorkload", 'hasRole("OpenWorkload")', role=True)
    body += _product(left, y - 56, product, element[product.name], c)[0]
    body += [_source_or_sink(right, y), text(right, y - 28, "Source", 13, "bold"),
             text(right, y + 40, f"{workload} λ = {fmt(rate)} /s", 12, "bold", c)]
    result(y, f"OpenWorkload {workload}",
           [f"arrivalParameters = {fmt(rate)} (exponential)", "arrivesAt Source, departsAt Sink",
            f"transit to {product.steps[0].resource}, the first step's server"], c)

    y = band(502, 224, "Process2ServiceRequests", 'hasRole("Process")', role=True)
    body += _process(left + 11, y - 90, max(390, 24 + len(own_steps) * 146), product, own_steps,
                     element, c)[0]
    body.append(text(left + 11, y + 98, f"Drawn: the {len(own_steps)} of {len(product.steps)} steps "
                     f"that use {request.server}; one ServiceRequest per product and server.", 12,
                     fill=GREY, anchor="start"))
    body += _server(right, y) + [
        text(right, y - 28, request.server, 13, "bold"),
        text(right, y + 40, f"{workload} {fmt(request.service_time)} s ×{request.visits}", 12,
             "bold", c)]
    result(y, f"ServiceRequest {workload}@{request.server}",
           [f"numberOfVisits = {request.visits} (steps on {request.server})",
            f"serviceTime = {fmt(request.service_time)} s (mean of these steps)",
            "transits: " + ", ".join(f"{target} p = {fmt(p)}" for target, p in request.transits)],
           c)

    y = band(726, 140, "IL2Arc", "both ends on a Server")
    first, ends_a = _resource(left + 99, y - 6, element[from_node])
    second, ends_b = _resource(left + 399, y - 6, element[to_node])
    link, (mx, my) = _curve(*ends_a["FlowOut"], *ends_b["FlowIn"])
    body += first + second + [link, icon(mx - 11, my - 11, "IL")]
    a, b = (right, y), (right + 190, y)
    body += _server(*a) + _server(*b) + [
        arrow(a, b, (46, 20), (46, 20))[0], text(a[0], y - 28, from_node, 13, "bold"),
        text(b[0], y - 28, to_node, 13, "bold"),
        text((a[0] + b[0]) / 2, y + 42, f"Arc {from_node}->{to_node}", 13, "bold")]

    y = band(866, 130, "post block", "after the rules")
    body.append(text(left, y + 4, "(no AutomationML element: PMIF needs an entry and an exit)", 13,
                     fill=GREY, anchor="start"))
    for a, b, (name_a, name_b) in (((852, y), (962, y), entry), ((1082, y), (1192, y), leave)):
        for (x, _), name in ((a, name_a), (b, name_b)):
            body += _server(x, y) if name in plant.resources else [_source_or_sink(x, y)]
            body.append(text(x, y - 28, name, 13, "bold"))
        half = [(46, 20) if n in plant.resources else (22, 22) for n in (name_a, name_b)]
        body.append(arrow(a, b, *half, dashed=True)[0])
        body.append(text((a[0] + b[0]) / 2, y + 42, f"Arc {name_a}->{name_b}", 13, "bold"))

    height = 1030
    body.append(f'<line x1="{left}" y1="996" x2="{width - 30}" y2="996" stroke="#d0d0d0"/>')
    body.append(text(left, height - 14, "Generated by scripts/figures.py from examples/ppu.aml and "
                     "examples/ppu.pmif.xmi. Icons: docs/figs/caex-icons.svg.", 11, fill=GREY,
                     anchor="start"))
    return document(width, height, body)


# ---------------------------------------------------------------- figure 5: the framework

def framework_svg(plant: Plant, net: Network) -> str:
    """The use case in the conceptual framework of Eramo et al. 2022: models and their roles."""
    width, middle = 1100, 192
    servers = sum(1 for _, kind in net.nodes if kind == "Server")
    blue, teal = CLASS_COLOURS[0], CLASS_COLOURS[2]
    boxes = [
        (40, 112, 300, 160, "System design model", "descriptive model", blue,
         ["AutomationML (AML), CAEX 3.0", "examples/ppu.aml",
          f"{len(plant.resources)} stations, {len(plant.products)} products"]),
        (510, 112, 300, 160, "Performance analysis model", "predictive model", teal,
         ["queueing network (QN), PMIF", "examples/ppu.pmif.xmi",
          f"{servers} queues, {len(net.workloads)} job classes"]),
        (910, 112, 150, 160, "Results", "per station", GREY,
         ["utilization", "throughput", "response time"]),
    ]
    body = [text(30, 34, "Model-driven digital twin engineering, design phase: the PPU use case", 20,
                 "bold", anchor="start"),
            f'<rect x="20" y="56" width="{width - 40}" height="364" rx="10" fill="#f5f8fc" '
            f'stroke="{GREY}" stroke-width="1.4"/>',
            text(40, 84, "Models and their roles in a digital twin (Eramo et al. 2022)", 16, "bold",
                 GREY, "start")]
    for x, y, w, h, title, role, colour, lines in boxes:
        body.append(f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="8" fill="#ffffff" '
                    f'stroke="{colour}" stroke-width="2"/>')
        body.append(text(x + w / 2, y + 30, title, 18, "bold"))
        body.append(text(x + w / 2, y + 54, role, 16, "normal" if colour == GREY else "bold",
                         colour))
        for k, line in enumerate(lines):
            body.append(text(x + w / 2, y + 88 + 24 * k, line, 15))
    body += [
        f'<path d="M344,{middle} H506" stroke="{GREY}" stroke-width="2" fill="none" '
        'marker-end="url(#arrow)"/>',
        text(425, middle - 14, "AML2PMIF", 18, "bold", ROLE_COLOUR),
        text(425, middle + 24, "model-to-model", 15, fill=ROLE_COLOUR),
        text(425, middle + 43, "transformation", 15, fill=ROLE_COLOUR),
        f'<path d="M814,{middle} H906" stroke="{GREY}" stroke-width="2" fill="none" '
        'marker-end="url(#arrow)"/>',
        text(860, middle - 14, "simulation", 15), text(860, middle + 24, "JMT", 15),
        f'<g stroke="#3c3c3c" stroke-width="2" fill="none"><circle cx="660" cy="318" r="10"/>'
        '<path d="M660,328 V356 M640,338 H680 M660,356 L645,378 M660,356 L675,378"/></g>',
        text(660, 402, "Engineer", 18, "bold"),
        f'<path d="M985,276 V346 H694" stroke="{GREY}" stroke-width="1.6" fill="none" '
        'stroke-dasharray="6 4" marker-end="url(#arrow)"/>',
        text(840, 368, "feedback", 15),
        f'<path d="M626,346 H190 V278" stroke="{GREY}" stroke-width="1.6" fill="none" '
        'stroke-dasharray="6 4" marker-end="url(#arrow)"/>',
        text(408, 368, "can change the AML model by hand", 15),
        f'<rect x="20" y="436" width="{width - 40}" height="84" rx="10" fill="#ffffff" '
        f'stroke="{GREY}" stroke-width="1.4" stroke-dasharray="6 4"/>',
        text(40, 464, "Not covered: the actual system and its digital shadow", 16, "bold", GREY,
             "start"),
        text(40, 496, "No plant is connected and no data is collected from one; a digital twin needs "
             "both.", 15, fill=GREY, anchor="start")]
    return document(width, 536, body)


# ---------------------------------------------------------------- figure 6: paper and repository

def mde_view_svg() -> str:
    """The chain as metamodels, transformations and models: what comes from the 2016 method
    (AML2PMIF and its two models) and what is new in this repository."""
    old, old_fill, new, new_fill = "#1f5fbf", "#e4eefa", "#b0500f", "#fdf1e6"
    ink = "#16202c"
    width, height, box, x0 = 1088, 430, 142, 46
    xs = [x0 + 172 * i + (14 if i > 1 else 0) for i in range(6)]

    def rect(x, y, w, h, fill, colour, stroke, radius=0):
        return (f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="{radius}" fill="{fill}" '
                f'stroke="{colour}" stroke-width="{stroke}"/>')

    def lines(x, y, content, size, fill=ink, weight="normal"):
        """`content` lines centred vertically on y."""
        step = size * 1.22
        top = y - step * (len(content) - 1) / 2 + size * 0.35
        return [text(x, top + i * step, line, size, weight, fill) for i, line in enumerate(content)]

    def path(points, colour, dashed=False, head=True):
        dash = ' stroke-dasharray="6 5"' if dashed else ""
        end = ' marker-end="url(#arrow)"' if head else ""
        pts = " ".join(f"{x},{y}" for x, y in points)
        return f'<polyline points="{pts}" fill="none" stroke="{colour}" stroke-width="2"{dash}{end}/>'

    body = [rect(34, 8, xs[1] + box + 12 - 34, 414, old_fill, old, 1.5, 10),
            rect(xs[2] - 12, 8, xs[5] + box + 24 - xs[2], 414, new_fill, new, 1.5, 10),
            text((34 + xs[1] + box + 12) / 2, 38, "2016 method, completed here", 18, "bold", old),
            text((xs[2] + xs[5] + box) / 2, 38, "New in this repository", 18, "bold", new)]
    for y, name in ((98, "Metamodels"), (212, "Transformations"), (340, "Models")):
        body.append(f'<text x="15" y="{y + 5}" font-size="15" font-weight="bold" fill="{GREY}" '
                    f'text-anchor="middle" transform="rotate(-90 15 {y})">{name}</text>')
    metamodels = [["CAEX 3.0", "metamodel"], ["PMIF", "metamodel"], ["JMT", "XML schema"], None,
                  ["Table", "metamodel"], None]
    models = [(["Plant", "model"], "AutomationML"), (["Queueing", "network"], "PMIF"),
              (["Simulation", "model"], "JMT"), (["Simulation", "results"], "JMT"),
              (["Results", "table"], "Table"), (["Report"], "Markdown")]
    for i, x in enumerate(xs):
        colour, centre = (old if i < 2 else new), x + box / 2
        title, kind = models[i]
        body.append(rect(x, 298, box, 92, "#ffffff", colour, 2.5))
        body += lines(centre, 331 if len(title) == 2 else 334, title, 18, weight="bold")
        body.append(text(centre, 379, kind, 16, fill=GREY))
        if metamodels[i]:
            body.append(rect(x, 66, box, 64, "#ffffff", colour, 2.5))
            body += lines(centre, 98, metamodels[i], 17)
            body.append(path([(centre, 298), (centre, 131)], GREY, dashed=True))
    body.append(text(xs[0] + box / 2 + 8, 163, "conforms to", 14, fill=GREY, anchor="start"))
    steps = [("aml2pmif", "ETL"), ("pmif2jsim", "ETL"), ("simulate", "JMT"),
             ("results2table", "ETL"), ("table2report", "Python")]
    for i, (name, tech) in enumerate(steps):
        a, b = xs[i] + box / 2, xs[i + 1] + box / 2
        mid, colour = (a + b) / 2, (old if i == 0 else new)
        body += [rect(mid - 63, 184, 126, 56, "#ffffff", colour, 2.5, 26),
                 text(mid, 209, name, 17, "bold", ink), text(mid, 229, tech, 14, fill=GREY),
                 path([(a + 36, 298), (a + 36, 268), (mid - 14, 268), (mid - 14, 241)], ink,
                      head=False),
                 path([(mid + 14, 240), (mid + 14, 268), (b - 36, 268), (b - 36, 297)], ink)]
    return document(width, height, body)


# ---------------------------------------------------------------- command line

def figures() -> dict[Path, str]:
    plant, network = read_plant(PLANT_AML), read_network(PPU_PMIF)
    return {PLANT_SVG: plant_svg(plant, PLANT_AML), ICONS_SVG: icons_svg(),
            QN_SVG: network_svg(network, plant),
            MAPPING_SVG: mapping_svg(plant, network, PLANT_AML),
            FRAMEWORK_SVG: framework_svg(plant, network), MDE_VIEW_SVG: mde_view_svg()}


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
