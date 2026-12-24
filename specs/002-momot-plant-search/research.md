# Research: MOMoT search of plant models, capacity vs cost

Phase 0 of [plan.md](plan.md). Each entry: **Decision**, **Rationale**, **Alternatives considered**.
Paths are relative to `momot/`; "FR-", "SC-", "A-" refer to [spec.md](spec.md).

Facts this research rests on, read in this session:

- The MOMoT jars (`inputs/momot-a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a/plugins/`) were **not
  present** in this session: `inputs/` holds only `README.md`. Every statement below about their
  content is therefore an expectation, and each one is turned into an assertion of the first
  implementation task (R-1, R-2, R-3), which must stop and report if one fails.
- Epsilon 2.9.0 on Maven Central (`epsilon-plain-parent-2.9.0.pom`) manages EMF at
  `org.eclipse.emf.common` 2.21.0, `org.eclipse.emf.ecore` 2.23.0, `org.eclipse.emf.ecore.change`
  2.14.0, plus `org.eclipse.emf.ecore.xmi` and `org.eclipse.xsd`; Henshin is not on Maven Central.
- The public runner (`../runner/`) loads CAEX 3.0 with its class `org.aml2pmif.runner.Metamodels`
  (in-memory completions of `CAEX30.ecore`); its unshaded jar
  `../runner/target/original-aml2pmif-runner.jar` exists (the public chain is built).
- `../transformations/aml2pmif.etl` imports `aml2pmif-checks.eol`, whose `pre` block throws on
  the first invalid element, including a missing connector between consecutive steps
  (`checkConnectors`), and requires a positive `ServiceTime` on every step.
- In `../inputs/CAEX30.ecore` (nsURI `http://www.dke.de/CAEX/300`): `CAEXObject` has `iD` and
  `name`; `Attribute.value` is a string; `InternalLink` has string `refPartnerSideA/B`;
  `InternalElement` has the string `refBaseSystemUnitPath` and a plain (non-transient,
  non-containment) reference `baseSystemUnit : SystemUnitClass` that the XML loader never fills.
- `/usr/bin/java`, `javac` and `jar` are OpenJDK 21.0.13.
- In the sandbox, Bash commands of the agent session could not write to `momot/` at all
  ("Read-only file system"), while the file tools could; the task runner's sessions are expected to
  have write access there (constitution, M7). This does not change the design.

---

## R-1 One classpath for MOMoT, Henshin, EMF and Epsilon (the known risk, resolved first)

**Decision**: one JVM, one flat classpath, **one copy of every EMF bundle**, taken from the MOMoT
`plugins/` folder; Epsilon 2.9.0 comes from Maven Central with its `org.eclipse.emf:*` dependencies
excluded in the POM for every EMF bundle the folder provides.

Concretely:

1. `scripts/check.sh` lists `plugins/*.jar` and reads each jar's `Bundle-SymbolicName` and
   `Bundle-Version` (manifest) into `build/momot-bundles.txt` (one line per jar, sorted by file
   name, so the order is reproducible).
2. The POM declares Epsilon (`etl.engine`, `emc.emf`) with `<exclusions>` on
   `org.eclipse.emf:org.eclipse.emf.common`, `org.eclipse.emf.ecore`, `org.eclipse.emf.ecore.xmi`,
   `org.eclipse.emf.ecore.change` (the four EMF artifacts Epsilon's `emc.emf` brings).
   `org.eclipse.xsd` and every non-EMF Epsilon dependency stay from Maven Central.
3. The MOMoT jars enter as described in R-2; a jar of the folder whose bundle is **also** on the
   Maven classpath as a non-EMF library (for example Guava or `org.antlr.runtime`, if present) is
   left out of the MOMoT classpath jar, so that the Maven copy (the one Epsilon was built with) is
   the only one. The exact list of left-out jars is written by `check.sh` to
   `build/momot-excluded.txt` and asserted by the classpath test.
4. If the folder **does not** provide one of the four EMF artifacts (for example
   `org.eclipse.emf.ecore.change`), that artifact is not excluded and comes from Maven Central.

**Rationale**:

- Henshin 1.8.1 and MOMoT were compiled and tested by the maintainer against the EMF of their p2
  target, which is newer than the EMF 2.21/2.23 that Epsilon 2.9.0 pins (Epsilon 2.9.0 runs today in
  the public runner on whatever newer EMF Maven resolved, e.g. `emf.common` 2.47.0). EMF keeps binary
  backward compatibility across 2.x, so the **newer** EMF serves both; keeping the older one would
  risk `NoSuchMethodError` in Henshin or MOMoT.
- Two copies of `org.eclipse.emf.ecore` on one classpath give two `EObject` / `EPackage.Registry`
  classes only if they are loaded by different class loaders; on a flat classpath the first one wins
  silently, class by class, which can mix versions inside one bundle. Excluding in the POM makes
  the single copy explicit and testable.
- No OSGi container: Henshin's interpreter, EMF and Epsilon all run standalone (the public runner
  and MOMoT's "headless" build prove it for EMF/Epsilon and for MOMoT respectively).

**Proof (first implementation task, `ClasspathTest`)**, in one JVM run by surefire:

1. `EObject.class`, `EPackage.class` and `ResourceSetImpl.class` are each found exactly once on the
   classpath (`ClassLoader.getResources` of their `.class` file returns one URL) and come from the
   MOMoT folder (unless rule 4 applied, which the test then reads from `build/momot-bundles.txt`).
2. `CAEX30.ecore` is loaded from `../inputs/` and `../examples/what-if/ppu-high-demand.aml` is
   read with the public `Metamodels` (R-4).
3. `../transformations/aml2pmif.etl` runs on it in memory (R-8) and the PMIF model has 7 servers
   with the analytic utilizations of `../examples/what-if/README.md` (Crane 0.966, Conveyor 0.920).
4. A Henshin rule of the project's `.henshin` file (`swapModel`, the smallest one, R-3) is applied to
   the lifted model with the Henshin interpreter and the change is visible in the EMF model.
5. A MOMoT orchestration with that module, one objective and 10 evaluations runs to completion
   (proves MOMoT + MOEA Framework load on the same classpath).

If step 1, 4 or 5 fails with a linkage error, the fallback is the opposite choice (EMF from Maven
Central at the newest release, MOMoT's EMF jars left out); the task records which one passed in
`research.md` (this section) and goes on. If neither passes, the task stops and reports: the stack
of the constitution cannot be met as pinned.

**Outcome (T002, `ClasspathTest`; green only after T003's fix below)**: the **primary** choice passed; no fallback was needed.

- EMF comes once, from the MOMoT folder: `org.eclipse.emf.common-2.24.0.jar`,
  `org.eclipse.emf.ecore-2.26.0.jar`, `org.eclipse.emf.ecore.xmi-2.16.0.jar` (`EObject`,
  `EPackage`, `ResourceSetImpl` each found exactly once, in a jar of `plugins/`).
  `org.eclipse.emf.ecore.change` is not in the folder and comes from Maven Central at 2.14.0 (rule 4).
- Jars left out by rule 3 (`build/momot-excluded.txt`): `antlr-runtime-3.2.jar` (Maven brings
  `antlr-runtime` 3.5.2 through Epsilon), `guava-31.0.1-jre.jar` (Maven: Guava 27.1-jre) and
  `listenablefuture-9999.0-empty-to-avoid-conflict-with-guava.jar`. Epsilon 2.9.0 and Henshin run
  on these Maven copies.
- Nested jars: **yes**, two bundles have a `Bundle-ClassPath` with inner jars
  (`at.ac.tuwien.big.moea`: `lib/` MOEA Framework, JMetal, commons-*, jfreechart, …;
  `org.eclipse.emf.henshin.model`: `lib/` asm 7.3.1 and `nashorn-core-15.3.jar`). Every one is
  either a javadoc jar or a library the folder (or Maven) already provides, so **none** is added to
  the classpath (`build/momot-nested.txt`).
- Henshin is **1.8.1** (`org.eclipse.emf.henshin.{model,interpreter}_1.8.1.202612111333.jar`), not
  1.8.0: 1.8.0 is no longer on the Eclipse release site.
- In the same JVM: the public `Metamodels` loads `CAEX30.ecore` and reads `ppu-high-demand.aml`;
  the public `aml2pmif.etl`, parsed in place, runs on two `InMemoryEmfModel`s and yields 7 servers
  and 3 workloads; `swapModel` of `src/main/henshin/plant.henshin`, loaded in a
  `HenshinResourceSet` whose registry holds the same CAEX `EPackage`, moves the Crane's
  `baseSystemUnit` edge from `Crane_Standard` to `Crane_Fast`. Step 5 (MOMoT orchestration) is
  not proven by T002: it is left to `MomotSmokeTest` (T003). Step 3 checks the 7 server names and
  the 3 workloads, not the utilizations (T002's scope).
- **Correction (T003)**: as T002 left it, `henshinSwapModelMovesTheClassEdge` was **red** ("swapModel
  did not apply"; surefire report of 18:45): the rule's `exec` node was typed `ExternalInterface`,
  but `SystemUnitClass.externalInterface` is typed `InterfaceClass` and the XML loader creates
  `InterfaceClass` instances for `<ExternalInterface>` elements, so the node never matched. T003
  types the node `InterfaceClass` (LHS and RHS); `ClasspathTest` is then green (4/4), and the
  rule has exactly one match on the PPU with the catalogue of step 4.
- **Gap found by T003 (MOEA Framework 5.1 runtime)**: the MOMoT folder does not hold every
  runtime dependency of `MOEAFramework-5.1.jar` (its `pom.xml` asks for commons-text 1.13.0,
  commons-io 2.18.0, commons-lang3 3.17.0, commons-cli 1.9.0, commons-math3 3.6.1, …):
  - `commons-text` is **absent**: `PRNG`'s static initializer (via `Settings` →
    `TypedProperties`) fails with `NoClassDefFoundError:
    org/apache/commons/text/translate/CharSequenceTranslator`, so no MOEA class can be used at all;
  - `commons-io` is there only as 2.4: `TransformationSearchOrchestration.createSortingPopulation`
    (MOEA's population) fails with `NoClassDefFoundError: org/apache/commons/io/input/CloseShieldReader`
    (added in commons-io 2.7).
  Probe (outside the project, on a scratch copy, nothing added to `pom.xml`): with
  `commons-text-1.12.0.jar` and `commons-io-2.16.1.jar` from the local Maven cache placed before the
  MOMoT folder on the classpath, `MomotSmokeTest` passes (twice, same result). Either jar is a
  dependency outside the stack of the constitution (M2), so the first T003 session stopped and
  asked for the constitution to list them.
- **Resolved (T003; constitution, M2)**: `pom.xml` declares `org.apache.commons:commons-text`
  1.13.0 and `commons-io:commons-io` 2.18.0 from Maven Central, before
  `build/momot-classpath.jar`. The MOMoT orchestration of `MomotSmokeTest` (NSGA-II, `swapModel`,
  one objective, length 2, population 4, 10 evaluations, seed 42) ends with a non-empty population.
  commons-text brings `org.apache.commons:commons-lang3` 3.17.0
  (the version MOEA Framework 5.1's pom also asks for) transitively. Rule 3 then leaves out of the
  classpath jar, in addition to the three jars above, `commons-io-2.4.jar`,
  `commons-lang3-3.3.2.jar` and `commons-lang3-3.4.jar` (six jars in `build/momot-excluded.txt`),
  so each of these libraries comes once, from Maven. With this, `ClasspathTest` (4/4),
  `MomotSmokeTest` (1/1) and `BuildSmokeTest` (3/3) are green in one `mvn verify`.

**Alternatives considered**:

- *EMF from Maven Central, MOMoT's left out* (kept as fallback): simplest POM, but loads Henshin and
  MOMoT on an EMF they were not built with; chosen only if the primary fails.
- *Two class loaders* (Epsilon in a child loader with its own EMF): impossible in practice, since
  the same `EObject` instances must cross from Henshin (MOMoT's graph) to Epsilon (the
  `InMemoryEmfModel`) with no copy.
- *Install each MOMoT jar into `.m2` as a Maven artifact* (`install:install-file`): one
  invocation per jar, invented coordinates, and Maven's dependency mediation would still not know
  that a bundle and an artifact are the same library. Rejected for R-2's simpler form.
- *Run the analytic evaluation in a separate JVM (the public runner)*: forbidden by FR-022 ("in the
  same process as the search") and far too slow (one JVM start per candidate).

---

## R-2 A folder of jars on the Maven classpath

**Decision**: `scripts/check.sh` writes a **classpath jar** `build/momot-classpath.jar`: an empty jar
whose `META-INF/MANIFEST.MF` has a `Class-Path` listing, as relative URLs, every jar of the
MOMoT `plugins/` folder except those left out by R-1 (sorted by file name). The POM declares it as
one dependency with `<scope>system</scope>` and
`<systemPath>${project.basedir}/build/momot-classpath.jar</systemPath>`, declared **last** among the
dependencies. The jar is built with the JDK's `jar` tool (`jar --create --manifest`), regenerated on
every `check.sh` run.

- Bundles with an inner `Bundle-ClassPath` (nested jars) are unpacked by `check.sh` into
  `build/momot-nested/<bundle>/` and the nested jars are added to the manifest list; the first task
  reports whether any exist.
- The `optimize` launcher (contracts/optimize-cli.md) runs `java` with the classpath Maven computes
  (`dependency:build-classpath`, written by the build to `target/classpath.txt`), which contains
  `build/momot-classpath.jar`; `javac`, surefire and `java` all follow a jar manifest's `Class-Path`.

**Rationale**: one stable POM line for a folder whose file names carry versions and qualifiers that
are not known in advance; nothing is copied out of `inputs/` (M4); the selection of jars
(R-1) is in one place, testable, and regenerated from the folder.

**Alternatives considered**: one `system` dependency per jar (the POM would have to be regenerated
from the folder, and Maven 3.9 warns per jar); `surefire.additionalClasspathElements` (does not
reach `javac`, so main code could not compile against MOMoT); a fat jar of the folder (copies
third-party content into the build, larger, and merges `plugin.properties`/services by hand).

---

## R-3 Henshin rules without script expressions

**Decision**: the rules of `src/main/henshin/plant.henshin` use, as attribute values, **only rule
parameters** — no string literal, no arithmetic, no concatenation. Every constant
(`"FlowIn"`, `"FlowOut"`, `"Exec"`, `"Kind"`, `"AddedBySearch"`, the role paths) and every fresh
value (the provisional name and IDs of a twin and of its links) is a parameter whose value Java
supplies: in the search through MOMoT's parameter-value hook (`ModuleManager` parameter values),
in the rule tests directly through the Henshin interpreter (`RuleApplication.setParameterValue`).
Equal parameters on two attributes express joins (e.g. a link's `refPartnerSideB` equal to an
interface's `iD`).

- Fresh values: a `FreshTokens` generator returns `"twin-" + n` for names, `"twin-" + n + ".FlowIn"`
  etc. for IDs, `n` a counter of the run. They are **provisional**: the canonical names of A-6 are
  given afterwards by Java (R-6).
- `addTwin` is two Henshin rules, `addTwinOfInput` and `addTwinOfTwin` (the twin's origin is copied
  differently, R-6), and `reassignStep` is two rules, `reassignStepSameClass` and
  `reassignStepOtherClass` (Henshin matching is injective, so "the two resources have the same
  class" and "different classes of the same kind" need two left-hand sides). Each pair is reported
  as one rule name in the output; the four rules of the spec stay four.
- Copying "every link" of a resource and deleting every link of a removed twin are Henshin
  **multi-rules** (kernel + multi-rule, one match per link).

**Proof (first task)**: the classpath test applies `swapModel` (parameter joins only); the rule
tests of User Story 5 apply each rule. The first task also records whether a JavaScript engine is
on the classpath (`new ScriptEngineManager().getEngineByName("JavaScript")`); the design does not
need one. If Henshin 1.8.1 turns out to require a script engine even for parameter references and
the MOMoT folder has none, the task stops and reports that an amendment is needed (adding
`org.openjdk.nashorn:nashorn-core` 15.7 from Maven Central would be a new dependency, M2).

**Outcome (T002)**: `swapModel` applies with parameters only (constants `RR_RESOURCE`,
`SRC_SERVER`, `EXEC`, `KIND` set by Java; `rExec`, `k` as `VAR` joins). A JavaScript engine **is**
on the classpath: `nashorn-core-15.4.jar` of the MOMoT folder (`getEngineByName("JavaScript")`
returns "OpenJDK Nashorn 15.4"), so no amendment is needed either way and no dependency is added.
Node parameters (`r`, `c`, `c2`) have kind `UNKNOWN` (optional): Henshin 1.8.1 refuses to apply
a rule whose `INOUT` parameter is not set ("INOUT Parameter r not set"), while the search and the
classpath test let the match choose the nodes.

**Rationale**: Java 21 has no built-in JavaScript engine (Nashorn was removed in Java 15); whether
the MOMoT build ships one cannot be checked in this session. Parameters work with the interpreter's
own variable binding. Provisional names also keep the rules free of naming policy, which is then in
one Java class with its own tests.

**Alternatives considered**: expressions such as `name + ".FlowIn"` in the rules (shorter rules,
but depend on an engine that may be absent); rules written in Java with the Henshin API instead of a
`.henshin` file (contradicts the stack: "Henshin rules in a .henshin file").

---

## R-4 Reading and writing CAEX 3.0 in the JVM

**Decision**: reuse **in place** the public class `org.aml2pmif.runner.Metamodels` from
`../runner/target/original-aml2pmif-runner.jar` (the unshaded jar of the public runner, holding
only the runner's own classes), declared as a second `system` dependency. It loads
`../inputs/CAEX30.ecore` with the in-memory completions the public runner needs (qualified
package, element names of the added containments) and reads/writes `.aml` files with
ExtendedMetaData. The same `ResourceSet` and `EPackage` instances serve Henshin (registered by
nsURI in the `HenshinResourceSet` before `plant.henshin` is loaded), Epsilon and the Java code.
`check.sh` fails with a clear message if the jar is missing ("run ../scripts/check.sh first").

**Rationale**: M3 wants the public chain reused in place; the completions of
`CAEX30.ecore` are subtle (R-3 of the [chain's research](../001-aml-pmif-jmt-chain/research.md)) and a second implementation could
drift from the one the public chain uses. The unshaded jar carries no EMF or Epsilon of its own, so
R-1 is unaffected.

**Alternatives considered**: re-implementing the completions in this project (duplication of public
logic, risk of divergence); putting the shaded `aml2pmif-runner.jar` on the classpath (a third copy
of EMF and Epsilon, defeating R-1).

---

## R-5 Resource → catalogue class

**Decision**: in the file, a resource refers to its class with
`RefBaseSystemUnitPath="MachineCatalogue/<Class>"` (A-2). In memory, `DModels.bind` resolves that
path and sets the existing CAEX reference `InternalElement.baseSystemUnit` to the
`SystemUnitClass`; the rules match and change **that edge** (`swapModel` moves it, `addTwin` copies
it). `DModels.unbind`, applied to the copy that is translated or saved, writes
`refBaseSystemUnitPath` from the edge and clears the edge, so no `.aml` written ever carries
`baseSystemUnit`.

**Rationale**: an edge is what Henshin matches natively; without it, relating the string path to
the class node would need string concatenation in the rule (R-3). The CAEX metamodel already has
the reference, so nothing is added to the metamodel.

**Alternatives considered**: giving each catalogue class an `ID` equal to its path (a join on equal
strings; works, but abuses `ID` and is invisible to an engineer); a `Kind` attribute duplicated on
every resource (two sources of truth for the kind).

---

## R-6 Twins: marker, origin and canonical names

**Decision**:

- **Marker (A-7)**: a twin carries `<Attribute Name="AddedBySearch" AttributeDataType="xs:string">`
  whose value is the `ID` of the **resource of the input model it descends from** (for a twin of a
  twin, the origin of the latter). Resources of the input model never carry it; the D model reader
  rejects an input that does (FR-015).
- **removeTwin (A-8)**: the steps of the removed twin are linked to the resource whose `ID` is the
  marker value: the input resource of the same kind the twin descends from. With lifted models
  (one resource per kind) this is exactly A-8; with a hand-written D model holding several input
  resources of one kind it is the origin rather than "the first in document order" (see plan,
  Complexity Tracking).
- **Canonical names (A-6)**: `Canonicalizer` runs on a copy of every candidate before it is
  translated, scored or written: twins are renamed, in document order, `"<origin name> <n>"` with
  the first free `n ≥ 2`; their interface IDs become `"<name with spaces as _>.FlowIn"` etc.; links
  touching a twin get the public naming (`"A->B"` for layout links, `"<step>-<resource>"` for step
  links) with sides rewritten to the new IDs. Resources and links of the input model are untouched.
- **Signature**: `Canonicalizer` also returns a canonical text signature of the plant (resources
  with class, step → resource, layout links), used for the evaluation cache (R-11) and for "the
  same plant is written once" (FR-028).

**Rationale**: an origin reference makes `removeTwin` a structural rule (no search among same-kind
resources, deterministic); provisional names (R-3) need one normalisation step, which also makes
outputs and scores independent of the search's token counter.

**Alternatives considered**: a boolean marker plus choosing "first in document order" (not
expressible in a Henshin match; would need Java code inside the rule application); twins recognised
by name (A-7 forbids it).

---

## R-7 The translator in Epsilon

**Decision**: EOL, not ETL: `src/main/epsilon/translate.eol` runs on an in-memory copy of the
(canonical, unbound) D model as an `InMemoryEmfModel` named `CAEX` and **adds or overwrites** the
`ServiceTime` attribute (`Unit="s"`, `AttributeDataType="xs:double"`) of every step with
`Work / Speed`, following `step.Resource → link → Exec → resource → RefBaseSystemUnitPath →
MachineCatalogue class → Speed`. It `throw`s, naming the element, on the four errors of FR-013,
before changing anything (a first pass checks, a second writes). Java class `Translator` parses the
script once and runs it with a fresh context per model; the `translate` launcher (contracts) loads a
file, runs it and saves only on success.

**Rationale**: the translated model is the D model plus one attribute per step (A-5); EOL edits in
place, while ETL would have to copy every CAEX element. EOL is "Epsilon like the public
transformations" (FR-010) and shares the CAEX helpers' style of `aml2pmif-checks.eol` (re-written,
not imported: the public helpers are for the public chain's checks and could change).

**Alternatives considered**: ETL `CAEX → CAEX` (verbose copy rules for the whole CAEX metamodel);
Java (FR-010 requires Epsilon).

---

## R-8 Running the public `aml2pmif.etl` in the JVM

**Decision**: `PmifTransformer` parses `../transformations/aml2pmif.etl` **once** from its file
(so that `import "aml2pmif-checks.eol"` resolves next to it, in place), and for each candidate runs
it with a **fresh `EtlContext`** on two `InMemoryEmfModel`s: `CAEX` (the translated copy, read-only)
and `PMIF` (an empty in-memory resource typed by `../metamodels/pmif.ecore`, never saved). The
context's output and warning streams go to an in-memory buffer (the `WARNING:` lines of
`warnPprOnly` are not shown during the search); an `EolRuntimeException` becomes an evaluation
error carrying the public message.

**Rationale**: FR-022 requires the public transformation in the same process; re-parsing per
candidate would cost more than the transformation itself. A fresh context keeps the transformation
trace of one candidate out of the next.

**Alternatives considered**: a new `EtlModule` per candidate (correct but slower, kept as fallback
if reusing the parsed module across contexts proves unreliable in Epsilon 2.9.0 — the determinism
test would show it); calling the public runner jar as a process (FR-022).

**Outcome (T006)**: the fallback is in use. A parsed `EtlModule` run a second time with a fresh
`EtlContext` (even after `clearCache()`, with Epsilon caching off) leaves the second run's nodes and
service requests outside its `QueuingNetworkModel` (23 PMIF roots instead of 1). `PmifTransformer`
therefore parses the script for every run: parsing costs about 5 ms, while executing
`aml2pmif.etl` on the PPU takes about 5 s in the test JVM (the same with Epsilon's defaults, as in
`ClasspathTest`). Two more settings are required, both models use them: `expand=false` (otherwise
`X.all` spans the whole shared resource set: other candidates, copies, the catalogue) and
`cachingEnabled=false` (with caching on, `X.all` of a new model on a copy also returned the
`CAEXFile` of the copy's source, which no model owned). The 5 s per evaluation matters for R-11's
budget of evaluations.

---

## R-9 Analytic scores

**Decision**: `AnalyticOracle` reads the in-memory PMIF model reflectively (`eGet` by feature name;
no generated PMIF classes) with the formulas of the public oracle (`src/aml2pmif/oracle.py`),
re-written in Java: `U_k = Σ_w λ_w · V_w,k · S_w,k`. Then, for profile `capacity-cost`:
capacity `1 / max_k U_k` (FR-023, FR-025), cost `Σ` catalogue `Cost` of every resource's class
(FR-023, A-10), sojourn `T_w = Σ_k V_w,k · S_w,k / (1 − U_k)` and `T = Σ_w λ_w T_w / Σ_w λ_w`
(FR-024, A-13), only when every `U_k < 1` (else reported as `inf`).

**Rationale**: the public oracle is Python; the search runs in the JVM. The formulas are those
of the spec and of the public oracle; the acceptance test cross-checks them against an independent
computation from the translated file (US1 scenario 5).

---

## R-10 Constraints and their violation measure

**Decision**: `Constraints` computes, for each candidate (canonical D model):

- **Layout coherence** (FR-019): for every product and every pair of consecutive steps, a link
  `FlowOut → FlowIn` from the resource of the first to the resource of the second. Checked in Java
  **before** translation, because the public checks would throw on the first missing connector;
  a layout-incoherent candidate is not transformed: violation = number of missing pairs,
  objectives set to their worst (capacity 0, i.e. `maxU = +∞` mapped to a large finite value, cost
  as computed).
- **Utilization** (FR-020): violation `Σ_k max(0, U_k − 0.85)`.

MOMoT receives the sum of the two as the constraint value (0 = feasible); feasibility comes first in
NSGA-II's constrained dominance.

**Rationale**: one measure that grows with distance from feasibility guides the search; checking
layout before the transformation saves the cost of an exception and of a run that cannot succeed.

---

## R-11 Search settings (A-12) and determinism (FR-003)

**Decision**:

| Setting | Value |
|---|---|
| Algorithm | NSGA-II of MOEA Framework 5.1, through MOMoT's orchestration |
| Objectives (both minimized) | `maxU = max_k U_k` (equivalent to maximizing capacity), `cost` |
| Solution length (max rule applications) | 8, with MOMoT's placeholder for shorter sequences |
| Population | 50 |
| Max evaluations | 1,000 (5,000 until 2026-12-20, R-16) |
| Runs | 1 |
| Seed | `--seed`, default 42 (A-12), set on MOEA's `PRNG` and on every random source MOMoT uses |
| Evaluation | the plants of a generation on `--threads` threads, default 16 (R-16); cache keyed by the canonical signature (R-6) |
| Units offered to the search | `addTwinOfInput`, `addTwinOfTwin`, `removeTwin`, `reassignStepSameClass`, `reassignStepOtherClass`, `swapModel` |

The settings are constants of one class (`SearchSettings`), not command options. The acceptance
test records the search time; if it exceeds SC-008's 10 minutes, the evaluations are reduced in
that class and the change is recorded here.

**Rationale**: the acceptance case needs sequences of 2 to about 6 applications (e.g. two
`swapModel`; or `addTwin(Crane)`, two `reassignStep`, `addTwin(Conveyor)`, two `reassignStep`);
8 leaves room for neutral or undone steps. The search space is small (7 resources, 14 steps, 2
classes per kind); 1,000 evaluations with a cache cover it with margin: the acceptance run of seed
42 at the former 5,000 evaluations evaluated 759 distinct plants and first met the two plants of its
front at evaluations 81 and 354 (`candidates.csv`, R-16, 2026-12-20). An in-JVM evaluation (copy,
canonicalize, translate, ETL, oracle) is expected to take tens of milliseconds on this model, well
inside the budget. Determinism needs a seeded PRNG, single-threaded evaluation and ordered
collections everywhere (`LinkedHashMap`, sorted signatures); the twice-run test (SC-006) proves it.

**To confirm in the first search task** against the jars (they were absent here): the MOMoT class
names (`TransformationSearchOrchestration`, `ModuleManager`, `IParameterValue`,
`EGraphMultiDimensionalFitnessFunction`/`AbstractEGraphFitnessDimension`, `TransformationSolution`,
`SearchExperiment`) and how MOMoT seeds its own random match selection.

**Confirmed by T003** (`javap` on `at.ac.tuwien.big.momot.core-2.0.0-SNAPSHOT.jar` and
`at.ac.tuwien.big.moea-2.0.0-SNAPSHOT.jar`; no sources in the folder):

- Class names, all present: `at.ac.tuwien.big.momot.TransformationSearchOrchestration`
  (constructor `(ModuleManager, EGraph, int solutionLength)`), `at.ac.tuwien.big.momot.ModuleManager`,
  `at.ac.tuwien.big.momot.problem.unit.parameter.IParameterValue` (with `fix.FixValue`),
  `at.ac.tuwien.big.momot.search.fitness.EGraphMultiDimensionalFitnessFunction`,
  `at.ac.tuwien.big.momot.search.fitness.dimension.AbstractEGraphFitnessDimension`
  (`(String name, IFitnessDimension.FunctionType)`, override `internalEvaluate(TransformationSolution)`;
  `solution.execute()` gives the result `EGraph`),
  `at.ac.tuwien.big.momot.problem.solution.TransformationSolution`,
  `at.ac.tuwien.big.moea.SearchExperiment`. NSGA-II comes from
  `orchestration.createEvolutionaryAlgorithmFactory(populationSize).createNSGAII(selection, variations…)`,
  with MOMoT's `TransformationPlaceholderMutation`, `TransformationVariableMutation(searchHelper, p)`
  and `TransformationPlaceholderRepairer` (set on the fitness function).
- Module and constants: `new ModuleManager()` then `addModule(Module)` (it registers the module's
  imported packages, the in-memory CAEX `EPackage`, in its own resource set; `setResourceSet` with a
  plain `HenshinResourceSet` fails, base dir `null`). Constant rule parameters are supplied as
  `moduleManager.setParameterValue(parameter, new FixValue<>(value))`; `assignParameterValues`
  sets every parameter that has a value before each rule application, the rest is left to the match.
- `SearchExperiment.run()` cannot be used: it always attaches MOEA's `Instrumenter`, whose reflective
  walk of the algorithm fails on EMF objects (`ClassCastException`: `XMLCalendar` is not
  `XMLGregorianCalendarImpl`), and it needs `setEpsilon`. The search runs the algorithm the
  orchestration registered directly: `IRegisteredAlgorithm.createAlgorithm()`, `run(maxEvaluations)`,
  `getResult()`.
- Seeding: MOMoT's own random choices (unit, match and parameter choice in `SearchHelper` via
  `CollectionUtil.getRandomElement` → `MathUtil.randomInteger`, random parameter values, MOEA's
  operators) all draw from MOEA's `org.moeaframework.core.PRNG`: `PRNG.setSeed(seed)` seeds them.
  Henshin's matcher shuffles candidate nodes with an unseeded `Collections.shuffle`
  (`DomainSlot`) unless the engine option `DETERMINISTIC` is true:
  `orchestration.setDeterministic(true)` (default `false`) makes `createEngine()` build a
  deterministic `MomotEngine`. Henshin's `UnitApplicationImpl` uses `new Random()` only for
  independent units, which the plant rules do not have. Single-threaded evaluation is the default.

**Found by T023** (`CapacityCostProblem`; javap on the MOMoT jars):

- MOMoT re-executes a solution on a fresh copy of the start graph and re-binds each node parameter
  to the element its `IEObjectEqualityHelper` calls equal; the default helper is identity, which
  finds nothing in a copy, so applications ran on the nodes of older graphs (twins piled up in
  other candidates). The search sets a helper comparing class + `ID` (class + name + container
  name for elements without `ID`, the catalogue classes).
- After a crossover an application can name a node its sequence never creates; the engine
  (subclass of `MomotEngine` through an orchestration overriding `createEngine()`) now finds no
  match when a pre-bound node is not in the graph, and MOMoT's repairer makes it a placeholder.
- `SearchHelper.findUnitApplication` picks a random unit, then the **first** match. With
  deterministic matching that is always the same resource; the engine therefore collects every
  match in a deterministic order and shuffles them with MOEA's seeded `PRNG` (reproducible, FR-003).
- Fresh parameters are MOMoT `IParameterValue`s handing out one `PlantRules.freshValues(unit)` set
  per application; constants are `FixValue`s. The result is the final population
  (`algorithm.getPopulation()`), with names converted to the canonical model's.
- Cost: an uncached evaluation runs `aml2pmif.etl` (about 5 s, R-8). The test budget (population
  10, 200 evaluations) gave 79 transformations and took about 7 min for the first run; the full
  budget is measured by T026 (SC-008).

**Measured by T026** (`DeterminismIT`, 2026-12-19, `scripts/check.sh`; JMT evaluation, 16
threads, R-16): two full searches of `ppu-high-demand.aml` (5,000 evaluations, seed 42) wrote
byte-identical folders (except `optimize.log`), 6 feasible candidates, front of 1, every front
model feasible. "search done in 1707.1 s" and "1720.0 s" (whole `optimize` run 1720.4 s and
1732.1 s, about 29 min; test 3,323 s). SC-008's 10 minutes is not met; the evaluations stay at
5,000 by the maintainer's decision recorded in R-16 (fewer would explore less), so
`SearchSettings` is unchanged. Lowered to 1,000 on 2026-12-20 (T041, R-16); the times of the full
search at 1,000 evaluations are recorded here by the maintainer after `FULL=1 scripts/check.sh`.

**Algorithm**: NSGA-II is MOMoT's default and adequate for two objectives.

---

## R-12 Building the front (FR-021, FR-028, A-9)

**Decision**: `FrontBuilder` takes the start and the plants of a `FrontBuilder.Archive` (T040,
FR-034; until then it took MOMoT's final population, and the seed-42 acceptance run lost a
non-dominated feasible plant, cost 274.0, capacity 1.630, first met at evaluation 354, that had left
it). The search offers the archive every plant when first met, with the sequence recorded for
`candidates.csv`; the archive keeps a copy of a feasible plant while no plant met dominates it on
(`maxU`, cost) or ties it and was met earlier, the cost being the one without idle twins (read from
the catalogue, no evaluation), so its size stays that of the front. Then the builder:

1. keeps feasible candidates (violation 0);
2. **prunes idle twins**: a twin with no step gets `removeTwin` appended to its rule sequence
   (applied with the Henshin interpreter, re-evaluated); the result dominates the original (same
   `maxU`, lower cost);
3. drops rule applications that changed nothing (a `reassignStep` or `swapModel` whose effect was
   undone is kept: it changed the model when applied; only placeholders and no-op applications are
   dropped, FR-028);
3a. **shortens** each sequence (T038, FR-028): for each `addTwin`, it is dropped with the later
   applications that name its twin (transitively), the shortened sequence is replayed on the start
   with the Henshin interpreter, and the drop is kept when the replayed plant has the same canonical
   signature; an `addTwin` of a twin the sequence later removes is first rewritten as the `addTwin`
   of its input origin when that keeps the signature; repeated until nothing changes. So a twin
   added and later removed is not written
   (the full search of `ppu-high-demand.aml`, seed 42, had written two such pairs in `model-01`);
4. deduplicates by canonical signature (keeps the shortest sequence, then the first found);
5. keeps the non-dominated set on (`maxU`, `cost`), of equal (`maxU`, `cost`) the first given (the
   start, then the order first met), and sorts it by cost, then by `maxU`.

The input model, when feasible, is a candidate with the empty sequence (edge case "Input already
feasible").

**Rationale**: A-9 says an idle twin is never in the front; MOMoT does not guarantee the cheaper
equivalent was sampled, so the builder makes it true.

---

## R-13 Confirmation with the public chain (FR-029, FR-030)

**Decision**: `Confirmation` runs, for every model of the front, in order,
`../scripts/run.sh <out>/model-NN/<stem>-optimized.aml <out>/model-NN/chain --seed <seed>` with
`ProcessBuilder` (inherits `TMPDIR`; timeout 600 s per run), then reads the station table of
`<out>/model-NN/chain/report.md` (public contract `chain-cli.md`: `| Station | Utilization | ... |`,
4 decimals) and writes the deviation per station to `confirmation.properties`. Exit code
non-zero if any run fails or any deviation exceeds 0.05; the front is always written first.

**Rationale**: the public `report.md` is a documented output of the public chain; reading it keeps
this project independent of the Table metamodel. Four decimals are enough for a 5% check on
utilizations ≥ 0.1.

**Alternatives considered**: reading `table.xmi` with `inputs/Table.ecore` (needs the public
in-memory fixes for that metamodel too); running JMT directly (would not be "the public chain").

---

## R-14 Build, `scripts/check.sh` and the sandbox (M7)

**Decision**: `scripts/check.sh` (of this project):

1. `cd` to `momot`; `export TMPDIR=$PWD/build/tmp`, `MAVEN_OPTS=-Djava.io.tmpdir=$TMPDIR`;
2. checks the inputs: MOMoT `plugins/` folder, `../runner/target/original-aml2pmif-runner.jar`,
   `../inputs/CAEX30.ecore`, `../metamodels/pmif.ecore`, `../transformations/aml2pmif.etl`,
   `../scripts/run.sh` and `../.venv/bin/python` — each missing one is named, exit 1;
3. writes `build/maven-settings.xml` from `https_proxy` exactly as `../scripts/check.sh` does
   (same parsing, credentials through `${env.*}`, single download thread), without touching the
   root script;
4. writes `build/momot-bundles.txt`, `build/momot-excluded.txt`, `build/momot-classpath.jar` (R-1,
   R-2);
5. runs `../inputs/apache-maven-3.9.12/bin/mvn -q -B -Dmaven.repo.local=.m2/repository
   [-s build/maven-settings.xml ...] verify` — unit and rule tests with surefire, the end-to-end
   tests (acceptance, determinism, confirmation) with failsafe in the same build;
6. exits with Maven's status.

Surefire and failsafe get `-Djava.io.tmpdir=${project.basedir}/build/tmp` and the system property
`momot.repo.root=${project.basedir}/..`; tests write only under `target/`.

**Rationale**: one script, the same arguments as the root's (M7), every test every time
(M5). The end-to-end tests are slow (one search plus a JMT run per front model, SC-008);
they run anyway, except the full searches, which run with `FULL=1` (M5).

---

## R-15 Output formats

**Decision**: no JSON or CSV library (M2): scores and confirmations are Java
`.properties` files (`java.util.Properties`, sorted keys, written with a fixed comment-free format),
rule sequences a text file with one application per line, the summary a Markdown table. Layout in
[contracts/output-folder.md](contracts/output-folder.md).

**Rationale**: readable by an engineer and parseable by the tests with the JDK alone.

---

## R-16 Idle servers in the public transformation (A-9)

**Decision**: idle twins are evaluated in the JVM like any other candidate; the rule test of
`addTwin` also runs `aml2pmif.etl` on the result and asserts that a server with no service request
is accepted (U = 0). Idle twins never reach JMT, because R-12 prunes them from the front.

**Rationale**: `IE2Server` maps every `Server` element; no public check requires a server to have a
step. Whether `pmif2jsim` and JMT accept an idle station is not needed by this feature.

## R-16 Evaluation with JMT's analytic solver, in parallel (added 2026-12-19; constitution, M9)

- **Why.** T026's first run: one full search (5,000 evaluations) took 96 min. Fifteen stack samples
  of a reduced search were all inside `PmifTransformer` (Epsilon running `aml2pmif.etl`): about 1 s
  per distinct plant; the evaluator's cache already avoided repeated plants. Translator, oracle,
  Henshin and MOEA never showed. Performance analysis is done by JMT only (constitution, M9):
  `AnalyticOracle` goes.
- **JMT mva** (spike by the maintainer's assistant): `java -Djava.awt.headless=true -cp
  inputs/JMT-singlejar-1.5.0.jar jmt.commandline.Jmt mva m.jmva` takes about 0.15 s and writes
  `m.jmva-result.jmva`, with `<solutions ok="true" solutionMethod="analytical">` and, per
  `stationresults`/`classresults`, measures `Number of Customers`, `Throughput`, `Residence time`,
  `Utilization`. Example: open classes MT (rate 0.05) and PWT (0.03); Crane: MT service 6, visits 2,
  PWT service 4, visits 1; Stamp: MT service 5, visits 1 → Crane U 0.6 (MT) + 0.12 (PWT), residence
  MT 42.857, PWT 14.286; Stamp U 0.25. Format: `jmt/common/xml/JMTmodel.xsd` in the jar.
- **Schema gap (T032).** `JMTmodel.xsd` of JMT 1.5.0 declares neither `parameters/ReferenceStation`
  nor `algParams`, which JMT writes in its own `.jmva` files and which `JmvaWriter` writes as well
  (`ReferenceStation` = the first station of each class; `algType name="MVA" tolerance="1.0E-7"`,
  `compareAlgs value="false"`). `JmvaWriterTest` checks those two elements by value and validates
  the rest of the file against the schema. Whether `Jmt mva` accepts them is shown by T033.
- **JmtMva (T033).** `Jmt mva` accepts the files of `JmvaWriter` (`JmtMvaTest` solves the one of
  `ppu-high-demand.aml`: Crane U 0.966) and reproduces the two-class example above. Its result
  is read from `solutions[ok="true"]` → `stationresults[station]` → `classresults[customerclass]` →
  `measure[measureType, meanValue]`. A saturated network makes JMT exit 1 with
  `jmt.common.exception.InputDataException: One or more resources are in saturation. Decrease
  arrival rates or service demands.` on stderr and no result file; `JmtMva` recognises it by those
  words. A non-numeric rate exits ≠ 0 with `SolverException: Error loading model from tempfile`
  (an error). A model with classes and no `stations` was not rejected by JMT (it is not a model
  `JmvaWriter` writes: it throws on a PMIF model without servers). In a saturated result
  throughputs are reported as `NaN` (the offered load is not carried) and residence times as +∞.
  Each run uses a fresh folder under the work folder, deleted after a solved or saturated run.
  T036: the work folder is given (absolute) to `JmtMva`, never relative to the current directory:
  `Optimize` uses `<out>/work/jmt-mva` (one `JmtMva` shared by the evaluators of all threads) and
  deletes `<out>/work` once the search has run to its end; tests use `@TempDir`. `OptimizeScriptIT`
  runs `scripts/optimize.sh` from the repository root with a tiny budget (test-only JVM property
  `momot.search.budget`, passed through `MOMOT_JAVA_OPTS`) and checks that nothing outside the
  output folder changed.
- **Saturation.** With MT rate 0.2 JMT exits 1 with no result ("… decrease arrival rates or service
  demands"). The search needs the size of the violation, so the rates are scaled down until JMT
  solves the network and the utilizations scaled back: utilization is proportional to the arrival
  rates (visits and service times do not depend on them), so this is exact for utilization; it is
  not for times, which stay +∞. Arithmetic on JMT's results, as capacity = 1 / max U (M9).
- **Parallel.** The machine has 32 cores; a generation of 50 candidates is independent work. One
  `Evaluator` per thread, a shared cache of scores, results in population order → output independent
  of the thread count (tested).
- **How MOEA evaluates a population (T035, read with `javap` from the jars).** MOEA Framework 5.1:
  `Algorithm.evaluateAll(Iterable<Solution>)` (a default method; `evaluateAll(Solution[])` calls
  it) calls `evaluate(Solution)` per solution, in order; `AbstractAlgorithm.evaluate` calls
  `Problem.evaluate` and counts the evaluation. `AbstractEvolutionaryAlgorithm.initialize` and
  `NSGAII.iterate` evaluate a whole generation (initial population, offspring) with one
  `evaluateAll`. MOMoT2: `EvolutionaryAlgorithmFactory.createNSGAII(selection, variations…)`
  returns an `AbstractRegisteredAlgorithm` whose `createAlgorithm()` is
  `new NSGAII(createProblem(), getPopulationSize(), createSortingPopulation(),
  createEpsilonBoxArchive(), selection, createVariation(variations), createInitialization())`; its
  problem evaluates a solution with `MultiDimensionalFitnessFunction.doEvaluate` →
  `EGraphMultiDimensionalFitnessFunction.preprocessEvaluation` (`TransformationSolution.execute()`,
  then the repairer) → each dimension → `Solution.setObjectiveValue`/`setConstraintValue`.
  `TransformationSolution.execute()` re-runs the sequence on a copy of the start graph when the
  solution is dirty, and our engine orders matches with MOEA's static `PRNG`.
- **Rejected: `org.moeaframework.parallel.DistributedProblem`.** It wraps solutions in
  `FutureSolution` (MOMoT's problem needs `TransformationSolution`) and would run all of
  `Problem.evaluate`, MOMoT's execution included, on the pool: the `PRNG` draws would interleave in
  thread order and the search would no longer be reproducible.
- **Chosen (T035).** `CapacityCostProblem` builds the `NSGAII` itself from the parts of MOMoT's
  registered algorithm (`getProblem()`, `getInitialPopulationSize()`, `getPopulation()`,
  `getArchive()`, `getVariation()`, `getInitialization()`, and the `TournamentSelection` it gave
  MOMoT), overriding `evaluateAll`: (1) on the search thread, in population order,
  `Problem.evaluate` of each solution (repair, execution) while the fitness dimensions only request
  the plant's scores (placeholder values); (2) `ParallelScoring` scores the requested plants on a
  fixed pool of `threads` threads (`java.util.concurrent.Executors.newFixedThreadPool`); (3) on the
  search thread, in population order, `evaluate` of each solution again (counted), now from the
  cache. Each pool thread has its own `CaexModels` and `Evaluator`: an EMF model cannot move between
  two sets of metamodel packages, so a plant travels as the CAEX XML of its canonical, unbound model
  (`Evaluator.canonicalize`, the key of the cache). The cache is written by the search thread alone,
  in queue order. A plant that pass 3 reaches without a score is scored on the search thread.
  `ThreadCountTest`: the reduced search (population 10, 200 evaluations, seed 42) writes
  byte-identical output with 1 and with 4 threads (except `optimize.log`). Measured in that test
  (2026-12-19, `scripts/check.sh`): "search done" in 579.9 s with 1 thread, 265.8 s with 4 threads
  (3 feasible candidates, front of 1, both runs).
- **Measured (T035, 2026-12-19, by the supervisor, from `momot/`).** One full search of
  `ppu-high-demand.aml` (NSGA-II, 5,000 evaluations, seed 42, 16 threads): "search done in
  1632.4 s" (27 min wall clock; before T031-T035: 5,768 s), same result as before (6 feasible
  candidates, front of 1). CPU 577 % (about 6 of 32 cores busy), peak memory 3.9 GB: the 16 threads
  do not scale, a bottleneck remains, not located. The 10-minute target is not met; the maintainer decided
  to keep 5,000 evaluations (fewer would explore less in a search that already finds few feasible
  plants). The bottleneck and the low number of feasible plants are not addressed by this feature.
- **Budget lowered (2026-12-20, T041).** Kept at 5,000 evaluations on 2026-12-19 (above); lowered
  to 1,000 on 2026-12-20 by the maintainer, from the `candidates.csv` of the acceptance run of seed
  42 (5,000 evaluations): 759 distinct plants evaluated, and the two plants of its front first met
  at evaluations 81 and 354. 1,000 evaluations still cover the front with margin; length 8 and
  population 50 are unchanged (R-11). This replaces the earlier "fewer would explore less": the
  measured run shows the front is reached well before 1,000.
- **Rejected.** Own formulas (M9); an own AML → JMVA transformation that skips
  `aml2pmif.etl` (it would be a second version of the public transformation, M3);
  lowering the budget alone (fewer plants explored; rejected on 2026-12-19, then lowered to 1,000 on
  2026-12-20 from the measured run, see "Budget lowered" above).
