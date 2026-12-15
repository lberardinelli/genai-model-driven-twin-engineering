# SPDX-License-Identifier: Apache-2.0
"""Analytic oracle on a PMIF model (FR-016, FR-024; data-model.md §Analytic oracle).

Reads the PMIF XMI with lxml only, without trusting the simulator. For each server `k`:

    U_k = Σ_w λ_w · V_w,k · S_w,k        X_k = Σ_w λ_w · V_w,k

with `λ_w = OpenWorkload.arrivalParameters[0]`, `V_w,k = ServiceRequest.numberOfVisits` and
`S_w,k = ServiceRequest.serviceTime` of the service request (w, k), 0 when there is none.
"""

import math
from dataclasses import dataclass
from pathlib import Path

from lxml import etree

PMIF_NS = "http://aml2pmif/pmif/1.0"
XSI_TYPE = "{http://www.w3.org/2001/XMLSchema-instance}type"


class OracleError(Exception):
    """The PMIF XMI cannot be read by the oracle (malformed XML, dangling reference, bad value)."""


class SaturationError(Exception):
    """A server's analytic utilization is ≥ 1, so the open network has no steady state (FR-016)."""

    def __init__(self, server: str, utilization: float):
        super().__init__(f"server '{server}' saturated: analytic utilization {utilization:.4f} >= 1")
        self.server = server
        self.utilization = utilization


@dataclass(frozen=True)
class ServerLoad:
    """Analytic utilization `U_k` and throughput `X_k` (jobs/s) of one server."""

    name: str
    utilization: float
    throughput: float


def analyze(pmif_path: Path | str) -> list[ServerLoad]:
    """Returns `U_k` and `X_k` of every server, in PMIF server order (`QueuingNetworkModel.nodes`)."""
    root = _parse(pmif_path)
    nodes = root.findall("nodes")
    # Keyed by position in `nodes` / `workloads`: lxml element proxies have no stable identity.
    servers = [i for i, n in enumerate(nodes) if n.get(XSI_TYPE) == "pmif:Server"]
    rates = [_arrival_rate(w) for w in root.findall("workloads")]
    utilization = dict.fromkeys(servers, 0.0)
    throughput = dict.fromkeys(servers, 0.0)
    for request in root.findall("serviceRequests"):
        name = request.get("name", "?")
        server = _resolve(root, request.get("server"), "nodes", f"ServiceRequest '{name}' server")
        workload = _resolve(
            root, request.get("workload"), "workloads", f"ServiceRequest '{name}' workload"
        )
        if server not in utilization:
            raise OracleError(f"ServiceRequest '{name}': server reference is not a Server")
        rate = rates[workload]
        # EMF omits attributes equal to their default (0 for EInt and EDouble).
        visits = _number(
            request.get("numberOfVisits", "0"), f"ServiceRequest '{name}' numberOfVisits"
        )
        service = _number(request.get("serviceTime", "0"), f"ServiceRequest '{name}' serviceTime")
        throughput[server] += rate * visits
        utilization[server] += rate * visits * service
    return [ServerLoad(nodes[i].get("name", ""), utilization[i], throughput[i]) for i in servers]


def check_saturation(pmif_path: Path | str) -> list[ServerLoad]:
    """Returns `analyze(pmif_path)`; raises `SaturationError` for the first server with U ≥ 1."""
    loads = analyze(pmif_path)
    for load in loads:
        if load.utilization >= 1:
            raise SaturationError(load.name, load.utilization)
    return loads


def _parse(pmif_path: Path | str) -> etree._Element:
    try:
        root = etree.parse(str(pmif_path)).getroot()
    except (OSError, etree.XMLSyntaxError) as error:
        raise OracleError(f"cannot read PMIF model '{pmif_path}': {error}") from error
    if root.tag != f"{{{PMIF_NS}}}QueuingNetworkModel":
        raise OracleError(f"'{pmif_path}' is not a PMIF QueuingNetworkModel (root {root.tag})")
    return root


def _arrival_rate(workload: etree._Element) -> float:
    name = workload.get("name", "?")
    if workload.get(XSI_TYPE) != "pmif:OpenWorkload":
        raise OracleError(f"workload '{name}' is not an OpenWorkload (A-7)")
    params = workload.findall("arrivalParameters")
    if not params:
        raise OracleError(f"workload '{name}' has no arrivalParameters")
    return _number(params[0].text or "", f"workload '{name}' arrivalParameters[0]")


def _resolve(root: etree._Element, ref: str | None, feature: str, what: str) -> int:
    """Resolves an EMF same-document reference `//@<feature>.<index>` to its index."""
    prefix = f"//@{feature}."
    if ref is not None and ref.startswith(prefix):
        index = ref[len(prefix):]
        # `isdigit` also accepts non-ASCII digits such as '²', which `int` rejects.
        if index.isascii() and index.isdigit() and int(index) < len(root.findall(feature)):
            return int(index)
    raise OracleError(f"{what}: cannot resolve reference '{ref}' to an element of '{feature}'")


def _number(text: str, what: str) -> float:
    """A finite value >= 0: NaN would make `U_k >= 1` false and pass a saturated server."""
    try:
        value = float(text)
    except ValueError:
        raise OracleError(f"{what}: '{text}' is not a number") from None
    if not math.isfinite(value) or value < 0:
        raise OracleError(f"{what}: '{text}' is not a finite number >= 0")
    return value
