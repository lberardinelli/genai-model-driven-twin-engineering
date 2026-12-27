# Use case: searching better plants for the Pick and Place Unit with MOMoT

> **AI-generated document.** Written by Claude Code (Anthropic) under the direction of Luca
> Berardinelli, who has not reviewed it line by line. It is project documentation, not a
> peer-reviewed paper. The automated tests of the tool pass, and the bibliographic data of the
> references were checked against Crossref; the prose and the statements about the cited papers
> were not independently verified. Corrections are welcome as GitHub issues.

This document describes the running example of release 1.1 the way Fleck et al. [7, 8] and Bill et
al. [10] describe the running examples of MOMoT: the problem, the models, the transformation rules,
the objectives and constraints, the search configuration, and the results of one run. Section 2 gives the background on
performance analysis with queueing networks that the objectives rest on.

## 1. The problem

Release 1 of this repository implements the chain of Berardinelli et al. [1]: an AutomationML
plant model (CAEX 3.0) of the Pick and Place Unit (PPU) is transformed by AML2PMIF into a
queueing network in PMIF, which JMT then analyses. The PPU has seven stations (Stack, Crane,
Stamp, Conveyor and one ramp for each product) and three products, metallic (MT), white plastic
(PWT) and black plastic (PBT) tanks, whose processes have fourteen steps in total. Arrival rates
and service times are indicative values chosen by the specification of release 1, not data of the
real plant.

The what-if example of release 1 ([`examples/what-if`](../../examples/what-if/README.md)) raises
the demand to 2.3 times the plan. The Crane is then busy 96.6% of the time and the Conveyor
92.0%. An engineer who doubles the speed of the Crane finds that the Conveyor becomes the limit
and that the demand the plant can handle grows only from 2.38 to 2.50 times the plan, 5% more.
Each such attempt is a manual edit of the plant model followed by a new run of the chain. The
engineer closes this feedback loop by hand, and the plants tried are the ones the engineer thinks
of.

Release 1.1 closes the loop with search-based model transformation. MOMoT, the framework of Fleck
et al. [7, 8] that combines Henshin rules with multi-objective search, explores
sequences of Henshin rule applications on the plant model, scores every plant it reaches with the
same chain, and returns the Pareto front of the acceptable plants for capacity and cost. The
question it answers is one an engineer would ask: which changes to the machines of the plant
(faster models, second machines, steps moved between them) give the most capacity for their cost,
while every station stays below a utilization threshold? It is not clear in advance how to
combine these changes: a faster Crane, a second Crane that takes some of its steps, and a faster
Conveyor each relieve a different station at a different price.

## 2. Background: performance analysis with queueing networks

In the terms of Lazowska et al. [2], a queueing network (QN) represents a system as a set of
service centres (stations), each with a queue, visited by customers that arrive, request service
and leave. In the PPU, a station is a
machine and a customer is a product being manufactured. A multiclass network distinguishes
customer classes with their own arrival rates and routes; the PPU network has one class per
product. It is open: products arrive from outside and leave when their last step is done.

For an open network the utilization of station $k$ follows from the workload alone, by the
utilization law that Lazowska et al. [2] state:

$$U_k = \sum_{w} \lambda_w \, V_{w,k} \, S_{w,k},$$

where $\lambda_w$ is the arrival rate of class $w$, $V_{w,k}$ the mean number of visits of a
class-$w$ customer to station $k$ and $S_{w,k}$ its mean service time per visit. The network is
stable only when every station has $U_k < 1$; a station with $U_k \ge 1$ receives more work than
it can serve and its queue grows without bound. The station with the largest utilization is the
bottleneck: it saturates first when the demand grows.

Baskett et al. [3] give the conditions, known as the BCMP theorem, under which a multiclass network
is in product form, so that its mean values can be computed exactly by analytic formulas instead of
being estimated by simulation. The PPU network of release 1 meets them: Poisson arrivals, one
first-come-first-served server per station with exponential service times, the same mean service
time for all classes at a station, and no limit on the queues. For such a station the mean response
time of one visit is $S_{w,k} / (1 - U_k)$, and the residence time of class $w$ at station $k$, over
all its visits, is

$$R_{w,k} = \frac{V_{w,k} \, S_{w,k}}{1 - U_k}.$$

The utilization law, by contrast, does not need product form: it holds for every stable open
network, whatever the service time distributions and the scheduling. Product form matters for the
residence and response times only. Release 1 simulates the network with JMT and accepts the chain
when every simulated station utilization lies within 5% of the value of the utilization law, which
the chain's analytic oracle ([`oracle.py`](../../src/aml2pmif/oracle.py)) computes from the PMIF
model.

Smith et al. [4] define the Performance Model Interchange Format (PMIF), a metamodel for exchanging
QN models between tools: servers, workloads, service requests with their service times and visits,
and transits between servers. AML2PMIF, the transformation of Berardinelli et al. [1], derives a PMIF
model from the AutomationML plant model by
matching the role of each plant element with a PMIF concept: a resource becomes a server, a product
an open workload, and the ordered steps of a process become the service requests and transits of
its class ([mapping](../../docs/mapping-aml2pmif.md)). The Java Modelling Tools (JMT) of Bertoli et
al. [5] solve such a model analytically (JMVA) or by discrete-event simulation (JSIM). Release 1 simulates the
PPU with JSIM; release 1.1 scores every candidate plant with JMT's analytic solver instead.

![The PPU plant model of release 1: seven stations, the material flow and the steps of the three products.](../../docs/figs/ppu-plant.svg)

![The PPU queueing network that AML2PMIF derives from the plant model.](../../docs/figs/ppu-queueing-network.svg)

## 3. The models

**Plant model.** The input is a plant model of release 1 in CAEX 3.0, shown above: resources with
the PPR role `Resource` and the PMIF role `Server`, layout links from the `FlowOut` interface of
one resource to the `FlowIn` interface of the next, and, for each product, an ordered list of
steps, each linked to the `Exec` interface of the resource that performs it.

**Machine catalogue.** To let the search change machines, the plant model gains a machine
catalogue: a SystemUnitClassLib named `MachineCatalogue` with one SystemUnitClass per machine
model. Each class has three attributes: `Kind` (the kind of machine, e.g. Crane), `Speed` (a
factor, 1 for the reference machine) and `Cost` (in kEUR). A resource refers to its class
(`RefBaseSystemUnitPath`, the `baseSystemUnit` reference of an InternalElement), and its kind is
the kind of that class.

**Model with catalogue and translator.** In a model with catalogue every step carries its `Work`,
the seconds it takes on a reference machine, instead of a service time. A translator, written in
Epsilon like the transformations of release 1, writes on every step

$$\mathit{ServiceTime} = \mathit{Work} / \mathit{Speed},$$

with the `Speed` of the class of the step's resource. The translated model is read by the
unchanged AML2PMIF; `Work`, the catalogue and the class references stay in it and are ignored.
A faster machine model therefore shortens the service times of every step on that machine, while
the steps themselves stay as they are.

**Lifting.** A plant model of release 1, with service times and no catalogue, is read as a model
with catalogue: each service time becomes the `Work` of its step, the default catalogue is added,
and each resource refers to the standard model of its kind. The kind is the resource name, so the
PPU has seven kinds and the three ramps are distinct kinds. The default catalogue
([`default-catalogue.aml`](../src/main/resources/catalogue/default-catalogue.aml)) holds a
standard and a fast model of each kind. Its values are invented, not data of the real plant; they
were chosen so that the trade-offs are real: a fast Crane relieves the Crane to $0.966/1.5 = 0.644$
for 30 kEUR more, while a second standard Crane that takes some of its steps costs 50 kEUR.

| Kind | Standard: Speed, Cost (kEUR) | Fast: Speed, Cost (kEUR) |
|---|---|---|
| Stack | 1, 20 | 1.5, 32 |
| Crane | 1, 50 | 1.5, 80 |
| Stamp | 1, 40 | 1.5, 64 |
| Conveyor | 1, 30 | 1.5, 48 |
| MT Ramp, PWT Ramp, PBT Ramp | 1, 10 each | 1.5, 16 each |

The input of the use case is [`ppu-high-demand.aml`](../../examples/what-if/ppu-high-demand.aml),
the PPU at 2.3 times the planned demand. Lifted, it costs 170 kEUR and its analytic utilizations
are Stack 0.460, Crane 0.966, Stamp 0.460, Conveyor 0.920, MT Ramp 0.460, PWT Ramp 0.345 and
PBT Ramp 0.345. The search space is small, with seven resources, fourteen steps and two machine
models per kind, but the number of rule sequences over it grows quickly with their length.

## 4. The transformation rules

The search changes the plant through four rules, written in Henshin on the CAEX 3.0 metamodel
([`plant.henshin`](../src/main/henshin/plant.henshin)). Two of them are split into two Henshin
units each, so that the search is offered six units:

- **`addTwin(r)`** (units `addTwinOfInput` and `addTwinOfTwin`) adds a twin $t$ of resource $r$:
  a new resource under the same parent, of the same catalogue class, with the same roles, its own
  `FlowIn`, `FlowOut` and `Exec` interfaces and a copy of every layout link of $r$. The twin
  carries the attribute `AddedBySearch`, whose value is the ID of the resource of the input model
  it descends from. No step is linked to the twin yet.
- **`removeTwin(t)`** removes a twin with its interfaces and layout links, and moves each of its
  steps back to the resource it descends from. It never applies to a resource of the input model:
  installed machines stay.
- **`reassignStep(s, r, r2)`** (units `reassignStepSameClass` and `reassignStepOtherClass`) moves
  step $s$ from resource $r$ to resource $r_2$ of the same kind.
- **`swapModel(r, c, c2)`** changes the catalogue class of resource $r$ from $c$ to another class
  $c_2$ of the same kind. No step is touched.

No rule changes `Work`, service times, products, processes, the order of the steps or the demand.
The routing of each product follows from its steps and their resources, through AML2PMIF.

The figures show each rule as an object diagram in Henshin's integrated notation, generated from
`plant.henshin` by [`rule_figures.py`](../scripts/rule_figures.py); the tests fail when a figure
no longer matches the rule. Every object and link carries its action: «preserve» (grey) must be
matched and is kept, «create» (green) is added, «delete» (red) is removed and «forbid» (blue)
must not be matched (a negative application condition). An action marked with `*` belongs to a
multi-rule, applied once for every match it has alongside the kernel rule; its objects are drawn as
stacked boxes. An attribute written `name = old → new` is changed by the rule. To keep the diagrams
readable, the RoleRequirements, SupportedRoleClass and Attribute children of an element are drawn
as lines of its box. Attribute values are rule parameters: those in upper case are constants
(table below), and the rest are matched in the model or, for the IDs and names of created elements,
fresh for each application. In CAEX an InternalLink joins two interfaces by their ID strings
(`refPartnerSideA`, `refPartnerSideB`), not by references, so a link is matched through the values
of these attributes.

![Henshin rule addTwinOfInput.](figs/rule-addTwin.svg)

*Figure 1. `addTwinOfInput`: the twin $t$ of an input resource $r$, with the multi-rules `copyIn` and `copyOut`.*

In `addTwinOfInput` the negative application condition forbids a marker on $r$, so $r$ is a
resource of the input model; the parameter `origin` takes the ID of $r$ and becomes the value of
the twin's marker. The multi-rule `copyIn` creates, for every layout link that ends at the
`FlowIn` of $r$ (`refPartnerSideB = rIn`), a link from the same source to the `FlowIn` of $t$
(`inId`); `copyOut` does the same for the links that leave the `FlowOut` of $r$. The unit
`addTwinOfTwin` is analogous: it preserves a marker on $r$ instead of forbidding one, so that a
twin of a twin descends from the same input resource.

![Henshin rule removeTwin.](figs/rule-removeTwin.svg)

*Figure 2. `removeTwin`: a twin $t$ and its layout links are deleted; its steps go back to its origin $o$.*

`removeTwin` matches a twin $t$ by its marker and the resource $o$ whose ID is the marker's value.
The multi-rule `moveSteps` redirects every step link that ends at the `Exec` of $t$ to the `Exec`
of $o$, while `dropIn` and `dropOut` delete the layout links of $t$.

![Henshin rule reassignStepSameClass.](figs/rule-reassignStep.svg)

*Figure 3. `reassignStepSameClass`: the link of step $s$ moves from the `Exec` of $r$ to the `Exec` of $r_2$.*

In `reassignStepSameClass` both resources refer to the same class $c$; injective matching keeps
$r$ and $r_2$ distinct. The unit `reassignStepOtherClass` is analogous, for resources of two
classes $c_1$ and $c_2$ whose `Kind` has the same value; it allows a step to move to a twin whose
machine model has been swapped.

![Henshin rule swapModel.](figs/rule-swapModel.svg)

*Figure 4. `swapModel`: resource $r$ moves from class $c$ to class $c_2$ of the same kind $k$.*

| Constant | Value |
|---|---|
| `RR_RESOURCE` | `PPRRoleClassLib/Resource` |
| `SRC_SERVER` | `PMIFRoleClassLib/Node/Server` |
| `SRC_STEP` | `PMIFRoleClassLib/ServiceRequest` |
| `FLOW_IN`, `FLOW_OUT`, `EXEC` | `FlowIn`, `FlowOut`, `Exec` |
| `KIND` | `Kind` |
| `MARKER` | `AddedBySearch` |
| `ARC` | `PMIFInterfaceClassLib/Arc` |
| `CONNECTOR` | `PPRInterfaceClassLib/PPRConnector` |
| `XS_STRING` | `xs:string` |

All rules use injective matching and check dangling edges, except the multi-rules of `removeTwin`,
which share interface objects that the kernel rule deletes. In a solution only the rule
applications that changed the plant are reported, under the four rule names.

## 5. Objectives and constraints

The profile of this release is capacity against cost. The capacity of a plant is the factor by
which its whole demand can grow before its first station saturates:

$$\mathit{capacity} = \frac{1}{\max_k U_k}.$$

It is relative to the demand of the input model: on the use case, already at 2.3 times the plan, a
capacity of 1.5 means 3.45 times the plan. The cost is the sum of the catalogue cost of the class
of every resource of the plant, the machines of the input model included:

$$\mathit{cost} = \sum_{r} \mathit{Cost}(\mathit{class}(r)).$$

The search minimizes two objectives, $\max_k U_k$ (which maximizes the capacity) and the cost. The
mean sojourn time of a product is reported for every plant but not optimized:

$$T_w = \sum_k R_{w,k}, \qquad T = \frac{\sum_w \lambda_w T_w}{\sum_w \lambda_w},$$

where $R_{w,k}$ is the residence time of class $w$ at station $k$ over all its visits (Section 2),
as JMT computes it.

Two constraints decide whether a plant is acceptable. Layout coherence requires that, for every
product, two consecutive steps run on resources joined by a `FlowOut → FlowIn` link; positions and
space of the machines are not checked. The utilization threshold requires $U_k \le 0.85$ for every
station, which also ensures stability. In the search the two form a single constraint, whose
violation is the number of consecutive step pairs whose resources lack a layout link, plus the
excess of utilization over the threshold,
$\sum_k \max(0, U_k - 0.85)$. The lifted input violates it by $(0.966 - 0.85) + (0.920 - 0.85) =
0.186$. In the run of Section 8 the layout part never decided: each of the 500 plants evaluated is
feasible exactly when its largest utilization is at most 0.85.

## 6. Evaluation of a candidate

Every plant the search reaches is evaluated in the same Java process as the search:

1. the plant is copied and brought to a canonical form, whose signature is the key of a cache, so
   that a plant reached by different sequences is evaluated once;
2. layout coherence is checked; an incoherent plant is not transformed and counts as infeasible;
3. the translator writes `ServiceTime = Work / Speed` on every step;
4. AML2PMIF ([`aml2pmif.etl`](../../transformations/aml2pmif.etl), read in place from release 1)
   produces the PMIF model;
5. a model-to-text step writes the PMIF model as a JMVA model, with one open class per workload and
   one station per server;
6. JMT's analytic solver (`jmt.commandline.Jmt mva`, JMT 1.5.0) returns the utilization, throughput
   and residence time of every station and class.

No performance measure is computed outside JMT. When a candidate saturates a station, JMT does not
solve the network; the evaluator then divides every arrival rate by 2, 4, 8, … until JMT solves
it, and multiplies the utilizations back. This is exact, since utilizations are proportional to the
arrival rates; the residence times of such a plant are infinite. Release 1.1 does not simulate the
plants of the front: their objectives and constraint rest on the utilization law, which needs
no simulation (Section 2).

## 7. Search configuration

| Setting | Value |
|---|---|
| Algorithm | NSGA-II of Deb et al. [6], in MOEA Framework 5.1, through MOMoT's orchestration ([MOMoT2](https://github.com/jku-win-se/MOMoT2), commit `a5a5302`) |
| Objectives | $\max_k U_k$ and cost, both minimized |
| Constraint | layout violations plus utilization violation |
| Units offered | `addTwinOfInput`, `addTwinOfTwin`, `removeTwin`, `reassignStepSameClass`, `reassignStepOtherClass`, `swapModel` |
| Solution length | up to 8 rule applications (MOMoT's placeholder fills shorter sequences) |
| Population | 50 |
| Evaluations | 1,000 |
| Runs | 1 |
| Seed | 42 (`--seed`) |
| Selection | tournament of size 2 |
| Variation | one-point crossover (probability 1.0), placeholder mutation (0.15), variable mutation (0.10) |
| Evaluation threads | 16 (`--threads`); the result does not depend on their number |

The front written to the output folder is not the final population of NSGA-II. It holds the
feasible plants, among all distinct plants the search evaluated, that no other evaluated feasible
plant dominates on capacity and cost; a twin that runs no step is removed from a front plant. The
run is deterministic: the same input, profile and seed give byte-identical output. From `momot/`:

```bash
scripts/optimize.sh ../examples/what-if/ppu-high-demand.aml out/ppu-high-demand \
  --profile capacity-cost --seed 42
```

## 8. Results

The run evaluated 500 distinct plants, 73 of them feasible, with costs between 218 and 364 kEUR.
Its front has two plants:

| Plant | Cost (kEUR) | Capacity | Max utilization (station) | Mean sojourn (s) | First evaluated at |
|---|---:|---:|---|---:|---:|
| Start (lifted input, infeasible) | 170 | 1.035 | 0.966 (Crane) | 378.4 | – |
| Plant A (`model-01`) | 218 | 1.553 | 0.644 (Crane) | 60.9 | evaluation 81 |
| Plant B (`model-02`) | 274 | 1.630 | 0.613 (Conveyor) | 54.4 | evaluation 354 |

**Plant A** applies two rules:

```
swapModel(resource=Crane, from=Crane_Standard, to=Crane_Fast)
swapModel(resource=Conveyor, from=Conveyor_Standard, to=Conveyor_Fast)
```

The fast Crane and the fast Conveyor bring the two stations to 0.644 and 0.613; the other stations
keep their utilizations (Stack, Stamp and MT Ramp 0.460, PWT and PBT Ramp 0.345). Its cost is
$170 + 30 + 18 = 218$ kEUR.

**Plant B** applies five:

```
swapModel(resource=Conveyor, from=Conveyor_Standard, to=Conveyor_Fast)
swapModel(resource=PBT Ramp, from=PBT_Ramp_Standard, to=PBT_Ramp_Fast)
addTwin(resource=Crane, twin=Crane 2)
reassignStep(step=PBT_S2, from=Crane, to=Crane 2)
swapModel(resource=Crane, from=Crane_Standard, to=Crane_Fast)
```

A second, standard Crane takes the Crane step of the black plastic tanks, and the original Crane
becomes a fast one. The Crane drops to 0.506 and Crane 2 runs at 0.207, so the Conveyor, at 0.613,
becomes the most loaded station; the PBT Ramp runs at 0.230. The mean sojourn times per product
are 74.4 s (MT), 44.6 s (PWT) and 37.4 s (PBT). Its cost is $170 + 18 + 6 + 50 + 30 = 274$ kEUR.
Plant B is one the what-if of release 1 did not try: it relieves the Crane with a second machine
instead of a faster one alone.

The two plants are the trade-off the engineer chooses from: plant A gives a capacity of 1.553 for
48 kEUR more than the input, plant B 1.630 for 104 kEUR more. The search replaces the manual edits
of the feedback loop, not the decision.

Plant B also shows that the front is the best of what the search evaluated, not the exact front.
Its swap of the PBT Ramp lowers only that station, from 0.345 to 0.230, and that station is not
the most loaded one. The same plant without the swap would cost 268 kEUR with the same capacity of
1.630 and would dominate plant B, but the search never evaluated it: no evaluated plant has that
cost and capacity.

On the maintainer's machine the run took 10 min 44 s with 16 evaluation threads on 32 cores, and
the search process peaked at 4.9 GB of memory. An earlier budget of 5,000 evaluations took about
29 minutes, evaluated 759 distinct plants and met the same two front plants at the same
evaluations, 81 and 354; the budget was then lowered to 1,000.

## 9. Differences from the MOMoT papers and limitations

The MOMoT papers evaluate the search statistically. Fleck et al. [7] run NSGA-III, ε-MOEA and
Random Search 30 times each, with at most 10,000 evaluations per run, and compare them by
hypervolume and inverted generational distance. In the journal version [8] the example experiment
uses a population of 100 and 200 iterations, and adds box plots, Mann–Whitney tests at the 99%
level and Cliff's delta. Fleck et al. [9] base their results on 30 independent runs per case study
with Mann–Whitney tests, and Bill et al. [10] compare evolutionary, local-search and random search
on three case studies by hypervolume and inverted generational distance. This use case is a single
run with a fixed seed, 50 individuals and 1,000 evaluations. It reports no quality indicator, no statistical test and no Random Search baseline,
so it shows what the search finds on this example, not how well or how reliably it finds it.

Further limitations follow from the models. The catalogue values are invented. The front is
heuristic, as plant B shows. The objectives and the constraint rest on the utilization law alone,
which needs no product form; the residence and sojourn times rely on the product-form assumptions
of the release-1 network, and the rules change neither the `Work` of the steps nor the arrival
rates. Layout
coherence ignores the positions and the space of the machines. Only one profile, capacity against
cost, is offered, with a fixed utilization threshold of 0.85.

## References

1. L. Berardinelli, E. Maetzler, T. Mayerhofer, M. Wimmer, "Integrating performance modeling in
   industrial automation through AutomationML and PMIF", 2016 IEEE 14th International Conference on
   Industrial Informatics (INDIN), pp. 383–388, 2016.
   [doi:10.1109/INDIN.2016.7819190](https://doi.org/10.1109/INDIN.2016.7819190)
2. E. D. Lazowska, J. Zahorjan, K. C. Sevcik, "Computer System Performance Evaluation Using
   Queueing Network Models", Annual Review of Computer Science 1(1):107–137, 1986.
   [doi:10.1146/annurev.cs.01.060186.000543](https://doi.org/10.1146/annurev.cs.01.060186.000543)
3. F. Baskett, K. M. Chandy, R. R. Muntz, F. G. Palacios, "Open, Closed, and Mixed Networks of
   Queues with Different Classes of Customers", Journal of the ACM 22(2):248–260, 1975.
   [doi:10.1145/321879.321887](https://doi.org/10.1145/321879.321887)
4. C. U. Smith, C. M. Lladó, R. Puigjaner, "Performance Model Interchange Format (PMIF 2): A
   comprehensive approach to Queueing Network Model interoperability", Performance Evaluation
   67(7):548–568, 2010. [doi:10.1016/j.peva.2010.01.006](https://doi.org/10.1016/j.peva.2010.01.006)
5. M. Bertoli, G. Casale, G. Serazzi, "JMT: performance engineering tools for system modeling",
   ACM SIGMETRICS Performance Evaluation Review 36(4):10–15, 2009.
   [doi:10.1145/1530873.1530877](https://doi.org/10.1145/1530873.1530877)
6. K. Deb, A. Pratap, S. Agarwal, T. Meyarivan, "A fast and elitist multiobjective genetic
   algorithm: NSGA-II", IEEE Transactions on Evolutionary Computation 6(2):182–197, 2002.
   [doi:10.1109/4235.996017](https://doi.org/10.1109/4235.996017)
7. M. Fleck, J. Troya, M. Wimmer, "Search-Based Model Transformations with MOMoT", ICMT 2016,
   LNCS, pp. 79–87, 2016. [doi:10.1007/978-3-319-42064-6_6](https://doi.org/10.1007/978-3-319-42064-6_6)
8. M. Fleck, J. Troya, M. Wimmer, "Search-based model transformations", Journal of Software:
   Evolution and Process 28(12):1081–1117, 2016. [doi:10.1002/smr.1804](https://doi.org/10.1002/smr.1804)
9. M. Fleck, J. Troya, M. Kessentini, M. Wimmer, B. Alkhazi, "Model Transformation Modularization
   as a Many-Objective Optimization Problem", IEEE Transactions on Software Engineering
   43(11):1009–1032, 2017. [doi:10.1109/TSE.2017.2654255](https://doi.org/10.1109/TSE.2017.2654255)
10. R. Bill, M. Fleck, J. Troya, T. Mayerhofer, M. Wimmer, "A local and global tour on MOMoT",
    Software & Systems Modeling 18(2):1017–1046, 2019.
    [doi:10.1007/s10270-017-0644-3](https://doi.org/10.1007/s10270-017-0644-3)
