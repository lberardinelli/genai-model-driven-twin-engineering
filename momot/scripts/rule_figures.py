#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Draws the Henshin rules of src/main/henshin/plant.henshin as object diagrams, so they cannot drift.

One figure per rule of docs/ppu-use-case.md, read from the rule itself (kernel rule, multi-rules,
negative application condition):

- docs/figs/rule-addTwin.svg: addTwinOfInput (addTwinOfTwin differs only in the marker of r);
- docs/figs/rule-removeTwin.svg: removeTwin;
- docs/figs/rule-reassignStep.svg: reassignStepSameClass (reassignStepOtherClass differs only in
  how r and r2 share a kind);
- docs/figs/rule-swapModel.svg: swapModel.

Notation, as in Henshin's integrated view: every node and edge carries its action, from the
mappings of the rule: <<preserve>> (in LHS and RHS), <<delete>> (LHS only), <<create>> (RHS only),
<<forbid>> (in the negative application condition only); an action with * belongs to a multi-rule
(applied for every match of it). An attribute with the same value in LHS and RHS is a condition
(name = v); one whose value changes reads name = old -> new. Values are rule parameters: constant
ones (upper case) are set by PlantRules, the others are matched or fresh.
Compact form: RoleRequirements, SupportedRoleClass and CAEX Attribute children are drawn as a line
in the box of their owner, with their own action when it differs from the owner's.

Usage: python3 scripts/rule_figures.py [--check | --dump]
  --check writes nothing and exits 1 when a committed figure differs from a fresh drawing;
  --dump prints the integrated rules as text.
Standard library only; the output is deterministic.
"""

from __future__ import annotations

import argparse
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path

PROJECT = Path(__file__).resolve().parent.parent
HENSHIN = PROJECT / "src" / "main" / "henshin" / "plant.henshin"
FIGS = PROJECT / "docs" / "figs"

XMI = "{http://www.omg.org/XMI}"
XSI = "{http://www.w3.org/2001/XMLSchema-instance}"
FOLDED = {"RoleRequirements", "SupportedRoleClass", "Attribute"}


def _type(element: ET.Element) -> str:
    """The last segment of the type href: class name or feature name."""
    return element.find("type").get("href").rsplit("/", 1)[-1]


@dataclass
class Node:
    key: str                     # LHS or RHS node id of the kernel (or of the multi-rule)
    name: str                    # node name, may be ""
    eclass: str
    action: str                  # preserve, delete, create, forbid
    multi: bool
    attrs: list[tuple[str, str]] = field(default_factory=list)  # (feature, shown value)
    folded: list[str] = field(default_factory=list)              # lines of folded children


@dataclass
class Edge:
    source: str
    target: str
    ref: str
    action: str
    multi: bool


@dataclass
class Rule:
    name: str
    nodes: dict[str, Node]
    edges: list[Edge]


def _graph(graph: ET.Element) -> tuple[dict[str, ET.Element], list[ET.Element]]:
    return ({n.get(XMI + "id"): n for n in graph.findall("nodes")}, graph.findall("edges"))


def _attrs(node: ET.Element) -> dict[str, str]:
    return {_type(a): a.get("value") for a in node.findall("attributes")}


def integrate(unit: ET.Element) -> Rule:
    """The integrated view of a kernel rule with its NAC and multi-rules."""
    nodes: dict[str, Node] = {}
    edges: list[Edge] = []
    alias: dict[str, str] = {}   # any node id -> key of its integrated node
    raw: dict[str, tuple[dict, dict]] = {}   # key -> (LHS attributes, RHS attributes) of the kernel
    name = unit.get("name")

    def unsupported(what: str) -> None:
        raise SystemExit(f"rule_figures.py: {name}: {what} is not drawn by this script; extend it "
                         f"before changing plant.henshin this way")

    def add_rule(rule: ET.Element, multi: bool, kernel_map: dict[str, str]) -> None:
        lhs_nodes, lhs_edges = _graph(rule.find("lhs"))
        rhs_nodes, rhs_edges = _graph(rule.find("rhs"))
        to_rhs = {m.get("origin"): m.get("image") for m in rule.findall("mappings")}
        kernel_edges = {(e.source, e.target, e.ref, e.action) for e in edges}
        # kernel nodes reused by a multi-rule: it must keep their action and may only repeat their
        # conditions, never add any
        for lid in lhs_nodes:
            if lid in kernel_map:
                rid = to_rhs.get(lid)
                kept = rid is not None and kernel_map.get(rid) == kernel_map[lid]
                if kept != (nodes[kernel_map[lid]].action == "preserve"):
                    unsupported(f"a multi-rule that changes the action of kernel node {kernel_map[lid]}")
        for rid in rhs_nodes:
            if rid in kernel_map and nodes[kernel_map[rid]].action == "preserve" and not any(
                    to_rhs.get(lid) == rid for lid in lhs_nodes if kernel_map.get(lid) == kernel_map[rid]):
                unsupported(f"a multi-rule that creates kernel node {kernel_map[rid]}")
        for side, graph in ((0, lhs_nodes), (1, rhs_nodes)):
            for nid, n in graph.items():
                if nid in kernel_map:
                    alias[nid] = kernel_map[nid]
                    if not _attrs(n).items() <= raw[alias[nid]][side].items():
                        unsupported(f"an attribute of kernel node {n.get('name') or nid} set in a multi-rule")
        for lid, n in lhs_nodes.items():
            if lid in alias:
                continue
            rid = to_rhs.get(lid)
            action = "preserve" if rid else "delete"
            old = _attrs(n)
            shown = []
            new = _attrs(rhs_nodes[rid]) if rid else {}
            for feat, val in old.items():
                if rid and feat in new and new[feat] != val:
                    shown.append((feat, f"{val} → {new[feat]}"))
                else:
                    shown.append((feat, val))
            for feat, val in new.items():
                if feat not in old:
                    shown.append((feat, f"→ {val}"))
            nodes[lid] = Node(lid, n.get("name") or "", _type(n), action, multi, shown)
            raw[lid] = (old, new)
            alias[lid] = lid
            if rid:
                alias[rid] = lid
        for rid, n in rhs_nodes.items():
            if rid in alias:
                continue
            nodes[rid] = Node(rid, n.get("name") or "", _type(n), "create", multi, list(_attrs(n).items()))
            raw[rid] = ({}, _attrs(n))
            alias[rid] = rid
        found: dict[tuple[str, str, str], str] = {}
        for e in lhs_edges:
            s, t, ref = alias[e.get("source")], alias[e.get("target")], _type(e)
            kept = any(alias[r.get("source")] == s and alias[r.get("target")] == t and _type(r) == ref
                       for r in rhs_edges)
            found.setdefault((s, t, ref), "preserve" if kept else "delete")
        for r in rhs_edges:
            found.setdefault((alias[r.get("source")], alias[r.get("target")], _type(r)), "create")
        for (s, t, ref), action in found.items():
            if multi and s in kernel_map.values() and t in kernel_map.values():
                # an edge between two kernel nodes: the multi-rule may only repeat the kernel's
                if (s, t, ref, action) not in kernel_edges:
                    unsupported(f"a multi-rule {action} of edge {ref} between kernel nodes")
                continue
            edges.append(Edge(s, t, ref, action, multi))
        # application conditions: only negative ones (a single henshin:Not), drawn as <<forbid>>
        for formula in rule.find("lhs").findall("formula"):
            nac = formula.find("child")
            if formula.get(XSI + "type") != "henshin:Not" or nac is None or nac.find("conclusion") is None:
                unsupported(f"an application condition of type {formula.get(XSI + 'type')}")
            conclusion = nac.find("conclusion")
            if conclusion.find("formula") is not None:
                unsupported("a nested application condition")
            nac_map = {m.get("image"): m.get("origin") for m in nac.findall("mappings")}
            c_nodes, c_edges = _graph(conclusion)
            for cid, n in c_nodes.items():
                if cid in nac_map:
                    alias[cid] = alias[nac_map[cid]]
                    if not _attrs(n).items() <= raw[alias[cid]][0].items():
                        unsupported(f"a forbidden attribute value on matched node {n.get('name') or cid}")
                    continue
                nodes[cid] = Node(cid, n.get("name") or "", _type(n), "forbid", multi, list(_attrs(n).items()))
                raw[cid] = (_attrs(n), {})
                alias[cid] = cid
            for e in c_edges:
                if e.get("source") in nac_map and e.get("target") in nac_map:
                    unsupported(f"a forbidden edge {_type(e)} between matched nodes")
                edges.append(Edge(alias[e.get("source")], alias[e.get("target")], _type(e), "forbid", multi))

    add_rule(unit, False, {})
    for m in unit.findall("multiRules"):
        if m.find("multiRules") is not None:
            unsupported("a nested multi-rule")
        kernel_map = {mm.get("image"): alias[mm.get("origin")] for mm in m.findall("multiMappings")}
        add_rule(m, True, kernel_map)
    return Rule(unit.get("name"), nodes, edges)


def fold(rule: Rule) -> Rule:
    """Draws RoleRequirements, SupportedRoleClass and Attribute children as lines of their owner."""
    owner = {}
    for e in rule.edges:
        if rule.nodes[e.target].eclass in FOLDED:
            if e.target in owner:
                raise SystemExit(f"rule_figures.py: {rule.name}: {e.target} has two owners; it cannot be "
                                 f"drawn as a line of one box")
            owner[e.target] = e
    for e in rule.edges:
        if e.source in owner:
            raise SystemExit(f"rule_figures.py: {rule.name}: edge {e.ref} leaves {e.source}, which is "
                             f"drawn as a line of its owner")
    for key, e in owner.items():
        if e.action != rule.nodes[key].action or e.multi != rule.nodes[key].multi:
            raise SystemExit(f"rule_figures.py: {rule.name}: {key} and the edge to it have different "
                             f"actions; it cannot be drawn as a line of its owner")
    nodes = {}
    for key, n in rule.nodes.items():
        if key in owner:
            continue
        nodes[key] = Node(n.key, n.name, n.eclass, n.action, n.multi, list(n.attrs), [])
    for key, e in owner.items():
        child, parent = rule.nodes[key], nodes[e.source]
        a = dict(child.attrs)
        shown = {"RoleRequirements": {"refBaseRoleClassPath"}, "SupportedRoleClass": {"refRoleClassPath"},
                 "Attribute": {"name", "attributeDataType", "value"}}[child.eclass]
        if set(a) - shown:
            raise SystemExit(f"rule_figures.py: {rule.name}: attribute {sorted(set(a) - shown)} of {key} is "
                             f"not drawn in the line of its owner; extend fold() first")
        if child.eclass == "RoleRequirements":
            text = f"roleRequirements: {a.get('refBaseRoleClassPath', '?')}"
        elif child.eclass == "SupportedRoleClass":
            text = f"supportedRoleClass: {a.get('refRoleClassPath', '?')}"
        else:
            text = f"attribute {a.get('name', '?')}"
            if "attributeDataType" in a:
                text += f": {a['attributeDataType']}"
            if "value" in a:
                text += f" = {a['value']}"
        act = child.action + ("*" if child.multi else "")
        if act != parent.action + ("*" if parent.multi else ""):
            text = f"«{act}» {text}"
        parent.folded.append(text)
    edges = [e for e in rule.edges if e.target not in owner]
    return Rule(rule.name, nodes, edges)


def read_rules(path: Path = HENSHIN) -> dict[str, Rule]:
    root = ET.parse(path).getroot()
    return {u.get("name"): fold(integrate(u)) for u in root.findall("units")}


def dump(rule: Rule) -> str:
    out = [f"== {rule.name}"]
    for n in rule.nodes.values():
        out.append(f"  [{n.action}{'*' if n.multi else ''}] {n.key} {n.name}:{n.eclass}")
        out += [f"      {k} = {v}" for k, v in n.attrs] + [f"      | {f}" for f in n.folded]
    for e in rule.edges:
        out.append(f"  [{e.action}{'*' if e.multi else ''}] {e.source} -{e.ref}-> {e.target}")
    return "\n".join(out)


# --- drawing ------------------------------------------------------------------------------------

FONT = 13                 # px
LINE = 17                 # px, one text line
PAD = 7                   # px, inner padding
CHAR = 0.60               # mean advance of an Arial character, in em (estimate for box widths)
INK = "#141B30"
GREY = "#55555F"
# Henshin's colours of the actions; header fill, header text, border/edge colour
ACTION = {
    "preserve": ("#D9DDE6", INK, GREY),
    "create": ("#1B7F3B", "white", "#1B7F3B"),
    "delete": ("#B3261E", "white", "#B3261E"),
    "forbid": ("#1F4E9E", "white", "#1F4E9E"),
}

# Figures: file stem -> (rule, {node id without the rule prefix: (x centre, y top)}); the canvas
# is sized from the boxes.
FIGURES = {
    "rule-swapModel": ("swapModel", {
        "lhs.c": (120, 20), "lhs.r": (540, 20), "lhs.c2": (960, 20), "lhs.exec": (540, 170)}),
    "rule-addTwin": ("addTwinOfInput", {
        "copyIn.lhs.l": (130, 20), "lhs.p": (720, 20), "copyOut.lhs.l": (1290, 20),
        "copyIn.rhs.n": (130, 170), "copyOut.rhs.n": (1290, 170),
        "lhs.r": (360, 330), "lhs.c": (740, 330), "rhs.t": (1150, 330),
        "lhs.in": (110, 540), "lhs.out": (360, 540), "lhs.exec": (600, 540),
        "rhs.tin": (880, 540), "rhs.tout": (1150, 540), "rhs.texec": (1440, 540)}),
    "rule-removeTwin": ("removeTwin", {
        "moveSteps.lhs.l": (150, 20), "lhs.p": (620, 20), "dropIn.lhs.l": (1100, 20),
        "dropOut.lhs.l": (1100, 160),
        "lhs.o": (150, 300), "lhs.t": (620, 300), "lhs.c": (1120, 300),
        "lhs.oexec": (150, 480), "lhs.in": (400, 480), "lhs.out": (660, 480), "lhs.exec": (920, 480)}),
    "rule-reassignStep": ("reassignStepSameClass", {
        "lhs.s": (130, 20), "lhs.l": (600, 20),
        "lhs.sres": (130, 170), "lhs.r": (440, 170), "lhs.r2": (900, 170),
        "lhs.rexec": (300, 340), "lhs.c": (670, 340), "lhs.r2exec": (1040, 340)}),
}

LABEL_AT = {"across": 0.5, "down": 0.78}   # where an edge label sits, from the source


def esc(s: str) -> str:
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def width(s: str) -> float:
    return len(s) * FONT * CHAR


@dataclass
class Box:
    x: float
    y: float
    w: float
    h: float

    def border(self, tx: float, ty: float) -> tuple[float, float]:
        """Point of the border on the segment from the centre towards (tx, ty)."""
        cx, cy = self.x + self.w / 2, self.y + self.h / 2
        dx, dy = tx - cx, ty - cy
        if dx == 0 and dy == 0:
            return cx, cy
        sx = (self.w / 2) / abs(dx) if dx else float("inf")
        sy = (self.h / 2) / abs(dy) if dy else float("inf")
        s = min(sx, sy)
        return cx + dx * s, cy + dy * s


def node_svg(n: Node, cx: float, top: float) -> tuple[list[str], Box]:
    fill, head_ink, edge = ACTION[n.action]
    act = f"«{n.action}{'*' if n.multi else ''}»"
    title = f"{n.name} : {n.eclass}"
    lines = [f"{k} = {v}" for k, v in n.attrs] + n.folded
    w = max([width(act), width(title)] + [width(s) for s in lines]) + 2 * PAD + 6
    head = 2 * LINE + PAD
    h = head + (len(lines) * LINE + PAD if lines else 0)
    x = cx - w / 2
    lw = 0.8 if n.action == "preserve" else 1.6
    out = []
    if n.multi:   # stacked boxes: applied for every match of its multi-rule
        for k in (2, 1):
            out.append(f'<rect x="{x + 4 * k:.1f}" y="{top - 4 * k:.1f}" width="{w:.1f}" height="{h:.1f}" '
                       f'fill="white" stroke="{edge}" stroke-width="{lw}"/>')
    out.append(f'<rect x="{x:.1f}" y="{top:.1f}" width="{w:.1f}" height="{h:.1f}" fill="white" '
               f'stroke="{edge}" stroke-width="{lw}"/>')
    out.append(f'<rect x="{x:.1f}" y="{top:.1f}" width="{w:.1f}" height="{head:.1f}" fill="{fill}" '
               f'stroke="{edge}" stroke-width="{lw}"/>')
    out.append(f'<text x="{cx:.1f}" y="{top + PAD / 2 + LINE * 0.75:.1f}" text-anchor="middle" '
               f'font-size="{FONT - 1}" font-style="italic" fill="{head_ink}">{esc(act)}</text>')
    out.append(f'<text x="{cx:.1f}" y="{top + PAD / 2 + LINE * 1.75:.1f}" text-anchor="middle" '
               f'text-decoration="underline" fill="{head_ink}">{esc(title)}</text>')
    for i, s in enumerate(lines):
        colour = INK
        for a, (_, _, c) in ACTION.items():
            if s.startswith(f"«{a}"):
                colour = c
        out.append(f'<text x="{x + PAD:.1f}" y="{top + head + PAD / 2 + LINE * (i + 0.8):.1f}" '
                   f'fill="{colour}">{esc(s)}</text>')
    return out, Box(x, top, w, h)


def edge_svg(e: Edge, boxes: dict[str, Box]) -> list[str]:
    a, b = boxes[e.source], boxes[e.target]
    ax, ay = a.border(b.x + b.w / 2, b.y + b.h / 2)
    bx, by = b.border(a.x + a.w / 2, a.y + a.h / 2)
    colour = ACTION[e.action][2]
    dash = ' stroke-dasharray="5 3"' if e.action == "forbid" else ""
    label = e.ref if e.action == "preserve" else f"«{e.action}{'*' if e.multi else ''}» {e.ref}"
    anchor = "middle" if abs(bx - ax) > abs(by - ay) else "start"
    t = LABEL_AT["across" if anchor == "middle" else "down"]
    mx, my = ax + (bx - ax) * t, ay + (by - ay) * t
    return [f'<line x1="{ax:.1f}" y1="{ay:.1f}" x2="{bx:.1f}" y2="{by:.1f}" stroke="{colour}" '
            f'stroke-width="{1.0 if e.action == "preserve" else 1.4}"{dash} marker-end="url(#a-{e.action})"/>',
            f'<text x="{mx + (0 if anchor == "middle" else 5):.1f}" y="{my - 5:.1f}" text-anchor="{anchor}" '
            f'font-size="{FONT - 1}" font-style="italic" '
            f'fill="{colour}" stroke="white" stroke-width="3" paint-order="stroke">{esc(label)}</text>']


def figure_svg(rule: Rule, layout: dict[str, tuple[float, float]]) -> str:
    prefix = rule.name + "."
    keys = {k[len(prefix):] if k.startswith(prefix) else k: k for k in rule.nodes}
    missing = sorted(set(keys) - set(layout))
    extra = sorted(set(layout) - set(keys))
    if missing or extra:
        raise SystemExit(f"rule_figures.py: layout of {rule.name} out of date: "
                         f"no position for {missing}, positions for unknown nodes {extra}")
    boxes, body = {}, []
    for short, key in keys.items():
        parts, box = node_svg(rule.nodes[key], *layout[short])
        boxes[key] = box
        body += parts
    lines, labels = [], []
    for e in rule.edges:
        line, label = edge_svg(e, boxes)
        lines.append(line)
        labels.append(label)
    w = int(max(b.x + b.w for b in boxes.values()) + 20)
    h = int(max(b.y + b.h for b in boxes.values()) + 20)
    if min(b.x for b in boxes.values()) < 10:
        raise SystemExit(f"rule_figures.py: layout of {rule.name}: a box starts left of the canvas")
    defs = "".join(
        f'<marker id="a-{a}" viewBox="0 0 10 10" refX="10" refY="5" markerWidth="7" markerHeight="7" '
        f'orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10" fill="none" stroke="{c}" stroke-width="1.5"/>'
        f'</marker>' for a, (_, _, c) in ACTION.items())
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}" '
            f'font-family="Arial, Helvetica, sans-serif" font-size="{FONT}" fill="{INK}">\n'
            f'<title>Henshin rule {esc(rule.name)} of plant.henshin</title>\n<defs>{defs}</defs>\n'
            f'<rect width="{w}" height="{h}" fill="white"/>\n'
            + "\n".join(lines) + "\n" + "\n".join(body) + "\n" + "\n".join(labels) + "\n</svg>\n")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--dump", action="store_true")
    args = parser.parse_args()
    rules = read_rules()
    if args.dump:
        print("\n".join(dump(r) for r in rules.values()))
        return 0
    stale = []
    for stem, (name, layout) in FIGURES.items():
        path = FIGS / f"{stem}.svg"
        if name not in rules:
            raise SystemExit(f"rule_figures.py: no rule {name} in {HENSHIN.name} (figure {stem})")
        svg = figure_svg(rules[name], layout)
        if args.check:
            if not path.exists() or path.read_text(encoding="utf-8") != svg:
                stale.append(path.name)
        else:
            FIGS.mkdir(parents=True, exist_ok=True)
            path.write_text(svg, encoding="utf-8")
    if stale:
        print(f"rule_figures.py: out of date: {', '.join(stale)} (run scripts/rule_figures.py)", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
