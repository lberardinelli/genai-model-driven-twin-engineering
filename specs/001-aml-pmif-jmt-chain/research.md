# Research: AutomationML → PMIF → JMT Performance Chain

Phase 0 output for [plan.md](plan.md). Each item: **Decision**, **Rationale**, **Alternatives
considered**. Items marked *verified* were checked on 2026-12-14 against the real artifacts in
`inputs/` (JMT jar disassembly and a headless JMT run of an M/M/1 model in a temporary folder) or
against Maven Central / PyPI metadata.

## R-1 Epsilon version and modules

- **Decision**: Epsilon **2.9.0** (latest release on Maven Central, *verified*), artifacts
  `org.eclipse.epsilon.etl.engine`, `org.eclipse.epsilon.emc.emf`,
  `org.eclipse.epsilon.emc.plainxml` (*verified* present at 2.9.0). One Maven property
  `epsilon.version=2.9.0` used by all three. EOL (pulled in by ETL) is used for helper operations
  and input checks in `transformations/aml2pmif-checks.eol`, imported by `aml2pmif.etl`.
- **Rationale**: Principle II asks for a single pinned version from Maven Central; 2.9.0 is the
  newest and works on Java 21. The plainxml driver lets ETL write and read JMT's XML directly, so no
  hand-written JSIM metamodel is needed.
- **Alternatives**: EVL for input validation (one more module and a second script language for
  the same checks — rejected for simplicity; EOL `throw` in the ETL `pre` block is enough). A JSIM
  Ecore metamodel with ExtendedMetaData to serialize XSD-shaped XML (large, duplicates the XSD —
  rejected). Epsilon's XSD-backed XML driver (`emc.emf` XSD support) for CAEX (indirect; the
  `.ecore` is already given — rejected).

## R-2 Runner shape

- **Decision**: one shaded jar `runner/target/aml2pmif-runner.jar` (maven-shade-plugin 3.6.2,
  signature files `META-INF/*.SF|*.DSA|*.RSA` filtered out), main class
  `org.aml2pmif.runner.Main` with two sub-commands, `etl` and `validate`
  ([contracts/runner-cli.md](contracts/runner-cli.md)). Models are given as
  `NAME=kind,path[,metamodel]`; script parameters as `--param name=value` (injected as EOL global
  String variables, e.g. `seed`).
- **Rationale**: a fat jar is invoked with one `java -jar`, no classpath assembly in Python. Five
  small classes keep the runner reviewable.
- **Alternatives**: `exec-maven-plugin` at run time (slow, needs Maven at run time); copying
  dependencies into `target/lib` plus a classpath string (more moving parts).

## R-3 Loading the metamodels and models in EMF

- **Decision**: the runner builds its own `ResourceSet`:
  - every `.ecore` is loaded as XMI; every contained `EPackage` (including several roots in one
    file, as in `Table.ecore`) is registered by `nsURI`; a package with an empty `nsURI` gets its
    `name` as `nsURI` **in memory only** (`Table.ecore` has no `nsURI` — *verified*; the file in
    `inputs/` is never written).
  - a data type named `String` with no `instanceClassName` gets `java.lang.String`, also **in
    memory only**: `Table.ecore`'s `PrimitiveTypes!String` (type of `Cell.content`) has none, and
    EMF then rejects every value on `eSet` and loads every value as `null` (*verified*, T026).
  - extension `aml` is bound to an `XMLResourceFactoryImpl` loading/saving with
    `OPTION_EXTENDED_META_DATA=true` (CAEX30.ecore is XSD-derived: `DocumentRoot`, element names
    such as `InternalElement`, attribute names such as `Name`, `ID`, `RefPartnerSideA`;
    `nsURI="http://www.dke.de/CAEX/300"` — *verified*); `xmi` is bound to `XMIResourceFactoryImpl`.
  - loaded resources are wrapped as `InMemoryEmfModel` for Epsilon; target resources are created
    empty, wrapped the same way, and saved after the ETL run.
- **Rationale**: Epsilon's `EmfModel` file-based metamodel loading neither fills an empty
  `nsURI` nor guarantees the ExtendedMetaData load option; owning the `ResourceSet` makes both
  explicit and testable (`MetamodelsTest`).
- **Alternatives**: editing a copy of `Table.ecore` to add an `nsURI` (a modified third-party file
  in the repo — rejected by Principle III).
- **Note**: `RoleRequirements.roleClass`, `InternalLink.partnerSideA/B` etc. are non-serialized
  references in CAEX30.ecore and stay unset after loading; the ETL resolves the string attributes
  (`refBaseRoleClassPath`, `refRoleClassPath`, `refPartnerSideA/B`) itself.

## R-4 Running JMT headless (*verified*)

- **Decision**: `java -Djava.awt.headless=true -Djava.io.tmpdir=<out>/.jmt/tmp
  -Duser.home=<out>/.jmt/home -cp inputs/JMT-singlejar-1.5.0.jar jmt.commandline.Jmt sim
  jmt-model.jsim -seed <seed>`, run with cwd = output folder, timeout 240 s. JMT writes
  `jmt-model.jsim-result.jsim` next to the model; stdout/stderr are kept as `jmt-stdout.log` and
  `jmt-stderr.log`.
- **Verified facts** (disassembly of `jmt/commandline/Jmt.class` and a real run):
  1. Usage: `jmt.commandline.Jmt [mva|sim|jsimw|jsimg] [modelfilename] [options]`; `sim` options
     `-seed N`, `-maxtime S`.
  2. The `sim` command looks up the first `sim` element (`getElementsByTagName("sim")`), so a
     plain `<sim>` document works (no `<archive>` wrapper needed).
  3. It calls `removeNamedItem("xsi:noNamespaceSchemaLocation")` on `<sim>` and **crashes with
     `DOMException NOT_FOUND_ERR` if the attribute is absent**. The model therefore carries
     `xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"` and
     `xsi:noNamespaceSchemaLocation="SIMmodeldefinition.xsd"` (still XSD-valid).
  4. The `seed` attribute of `<sim>` alone does **not** fix the random stream: a run without
     `-seed` gave a different result. The step reads the seed recorded in the model and passes it
     as `-seed` (the model still records it, FR-015).
  5. Same model + same `-seed` ⇒ byte-identical results file (two runs compared with `cmp`).
  6. JMT writes `~/JMT/JSIM.log` (hence `user.home` redirection) and a temporary
     `tempfileSim*.jsim` in `java.io.tmpdir` (deleted on exit; redirected anyway).
  7. M/M/1 (λ=0.5, μ=1) with the stopping criterion of R-7: U=0.504, X=0.502, R=2.010 in ~1.2 s.
- **Rationale**: the CLI entry point is the documented headless path; the redirections keep every
  write inside the output folder (FR-023).
- **Alternatives**: calling `simDispatcher.DispatcherJSIMschema` from Java in the runner (would mix
  JMT, GPL-2.0, into the runner's classpath and add a second Java tool — rejected).

## R-5 JMT model element shapes (*verified*)

- **Decision**: the exact XML in [contracts/jsim-model.md](contracts/jsim-model.md), taken from a
  model that validated against `SIMmodeldefinition.xsd` (libxml2) and simulated correctly.
  Section class names are bare (`RandomSource`, `ServiceTunnel`, `Router`, `Queue`, `Server`,
  `JobSink`); parameter `classPath`s use the `jmt.engine.` prefix (`SimLoader` strips
  `jmt.engine.`/`jmt.gui.`; the classes live at top-level packages such as
  `NetStrategies/…`, `random/…` in the single jar — *verified*). Aggregate measures use
  `referenceUserClass=""`, `nodeType="station"`, types `Utilization`, `Throughput`,
  `Response Time`.
- **Per-class arrays**: every array parameter at every node lists **all** classes in `userClass`
  order. A class that never visits a station gets an unused exponential service (rate 1) and
  `RandomStrategy` routing there.
- **Fixture**: the verified model becomes `tests/fixtures/jmt/mm1.jsim`, used by the first JMT
  test before `pmif2jsim.etl` exists.

## R-6 JMT results file (*verified*)

- **Decision**: parse `<solutions>/<measure>` with attributes `station`, `class`, `type`,
  `meanValue`, `lowerLimit`, `upperLimit`, `successful`. The aggregate rows have `class=""`.
- **Verified fact**: JMT 1.5.0 writes the attribute **`type`**, while its own
  `SIMmodeloutput.xsd` requires `measureType` — the real results file does **not** validate
  against `SIMmodeloutput.xsd`. Therefore the results file is checked structurally (one aggregate
  `measure` with a numeric `meanValue` for every requested (station, type)), not against that
  schema. SC-006 lists no schema for the results file, so nothing is lost.
- **`successful="false"`** (precision not reached before the sample cap) is logged as a warning
  in `run.log`; the value is still reported (the acceptance test asserts `successful="true"` on
  the PPU).

## R-7 Simulation settings (A-13)

- **Decision**: seed **42** by default (`--seed` overrides); every measure `alpha="0.01"`
  (99% confidence) and `precision="0.03"` (max relative half-width); `<sim maxSamples="1000000"
  disableStatisticStop="false">`; no `maxTime`. Values live as named constants at the top of
  `pmif2jsim.etl`, each citing A-13.
- **Rationale**: matches A-13; the M/M/1 smoke run converged with ≤ 175 k samples per measure, so
  the PPU (13 class-station pairs, U ≤ 0.42) converges far below the cap and the 5-minute bound.
- **Alternatives**: `maxTime` bound (non-deterministic wall-clock dependency — rejected; a 240 s
  subprocess timeout guards hangs instead).

## R-8 Determinism of the report (SC-003)

- **Decision**: the report contains only the plant model's base file name, the seed, the units and
  the table; numbers are formatted with exactly 4 decimals (`f"{x:.4f}"`); no timestamps, absolute
  paths or host data. `run.log` (which may hold timings) is not part of the comparison.
- **Rationale**: with R-4 fact 5, equal inputs give equal results, so equal reports.

## R-9 Sandbox (Principle VI, FR-023)

- **Decision**: `scripts/check.sh` exports `TMPDIR=<repo>/build/tmp`, `PIP_CACHE_DIR=<repo>/.venv/pip-cache`,
  `PIP_DISABLE_PIP_VERSION_CHECK=1`; runs Maven as
  `inputs/apache-maven-3.9.12/bin/mvn -q -B -Dmaven.repo.local=.m2/repository -f runner/pom.xml
  package` (surefire `argLine` sets `-Djava.io.tmpdir=${project.build.directory}/tmp`); pytest
  uses `--basetemp=build/pytest-tmp`. The chain itself redirects JMT as in R-4 and gives the runner
  `-Djava.io.tmpdir=<out>/.jmt/tmp` too. `.gitignore` adds `build/` and `runner/target/`.
- **Rationale**: every write lands inside the repository; network is used only by Maven (Central)
  and pip (PyPI).
- **Note**: `venv` and `ensurepip` are available for `/usr/bin/python3.12` (*verified*).

## R-10 Python-side validation and parsing

- **Decision**: `lxml==6.2.1` for (a) XSD validation of the JMT model with
  `build/jmt-schemas/SIMmodeldefinition.xsd`, (b) parsing the PMIF XMI for the oracle, (c) parsing
  the results XML and the Table XMI. The six files `jmt/common/xml/{SIMmodeldefinition,Archive,
  JModelGUI,Results,SIMmodeloutput,JMTmodel}.xsd` are extracted with `zipfile` because
  `SIMmodeldefinition.xsd` includes `Archive.xsd`, which includes the others (a cycle). libxml2
  handles the cycle (*verified* with `xmllint`, the same library lxml wraps).
- **Conformance to Ecore metamodels** (PMIF, Table) is checked by the runner's `validate`
  command (EMF `Diagnostician`: types, multiplicities, containment), not in Python.
- **Alternatives**: `xml.etree` + XSD validation in Java (`javax.xml.validation`) — possible, but
  the user's direction is that Python handles the JMT schemas; `xmlschema` (pure-Python) — slower,
  one more dependency.

## R-11 Python package layout and the one command

- **Decision**: `src/aml2pmif/` (src layout, not installed); `pytest.ini` sets `pythonpath = src`;
  `scripts/run.sh` runs `.venv/bin/python -m aml2pmif run "$@"` with `PYTHONPATH=src`. Modules as
  in plan.md, each < ~150 lines.
- **Rationale**: no packaging toolchain needed (`requirements.txt` only, Principle II); one
  command (Principle V).
- **Alternatives**: `pyproject.toml` + editable install (needs setuptools pin and a build step —
  rejected as unnecessary).

## R-12 PPU modelling conventions in CAEX (refines A-1, A-2, A-3, A-11)

- **Decision** (full detail in [contracts/plant-model.md](contracts/plant-model.md)):
  - Role class libraries: `PPRRoleClassLib` (`Resource`, `Product`, `Process`) and
    `PMIFRoleClassLib` with one role class per PMIF metaclass of Fig. 3 (QueuingNetworkModel,
    Workload, OpenWorkload, ClosedWorkload, Node, Server, NonServerNode, SourceNode, SinkNode,
    Arc, ServiceRequest) **plus `Process`**, the grouping role A-1 names; role classes nest after
    the metaclass hierarchy, e.g. `PMIFRoleClassLib/Workload/OpenWorkload`.
  - `hasRole(e, R)`: some `RoleRequirements.refBaseRoleClassPath` or
    `SupportedRoleClass.refRoleClassPath` of `e` starts with `PMIFRoleClassLib/` and its last
    `/`-segment is `R` (A-1, FR-004).
  - Interface class libraries: `PPRInterfaceClassLib` (`PPRConnector`) and
    `PMIFInterfaceClassLib` with one interface class per PMIF metaclass (FR-002). The mapping does
    not depend on interface classes (A-1: roles drive it).
  - Internal links reference external interfaces **by interface `ID`** (CAEX 3.0 style);
    an unresolvable reference fails `aml2pmif` naming the link.
  - Attributes: `ArrivalRate` (unit `1/s`) on each product, `ServiceTime` (unit `s`) on each
    process step, `AttributeDataType="xs:double"`; values parsed as decimal numbers.
  - The process is linked to its product, each step to its resource, by internal links (A-2);
    steps are the process's child internal elements with role `ServiceRequest`, in document order.
- **Rationale**: closes the choices the spec delegates to the plan (A-11 "names are fixed in the
  plan"); putting `Process` into the PMIF library makes FR-004/FR-007 literally applicable and keeps
  the "PPR role without PMIF role ⇒ ignored with warning" edge case consistent (processes carry
  both roles).
- **Alternatives**: detecting `Process` through the PPR library (contradicts FR-004's "of the PMIF
  role class library" and the PPR-only warning rule — rejected).

## R-13 Where each check lives

| Check | Where | Why |
|---|---|---|
| CAEX well-formed / schemaVersion `3.0` / roles / attributes / links / duplicates / unsupported roles | `aml2pmif-checks.eol`, called from the `pre` block of `aml2pmif.etl` (`throw` with element + attribute names) | the checks read the same structures the rules map; failure stops the ETL before any target is written |
| Malformed XML | runner (EMF load exception → exit 1, message with file name) | before ETL runs |
| PMIF conformance | runner `validate` after the ETL | FR-012 |
| Saturation (U ≥ 1) | `oracle.py`, called by the `pmif2jsim` step before its ETL | same formula as the acceptance oracle (FR-016, FR-024); no duplicate implementation in EOL |
| JMT model XSD validity | `jsim_check.py` after the ETL | FR-014 |
| Results completeness | `simulate.py` | US3-3 |
| Table conformance | runner `validate` after `results2table.etl` | SC-006 |

## R-14 Test strategy (Principle IV)

- **Runner (JUnit)**: argument parsing, metamodel loading (CAEX example, Table nsURI fill), ETL
  over tiny fixtures for emf→emf, emf→plainxml and plainxml→emf, error exit codes.
- **Transformations (pytest through the runner)**: each US1 acceptance scenario and each
  `aml2pmif` edge case on mutated copies of `examples/ppu.aml` (a `conftest.py` helper edits the
  XML with lxml into `tmp_path`), `pmif2jsim` on the PPU PMIF and on hand-written PMIF fixtures,
  `results2table` on `tests/fixtures/jmt/mm1-result.jsim`.
- **JMT (pytest)**: `mm1.jsim` fixture simulated twice with the same seed → identical results.
- **Chain (pytest)**: exit codes, failing-step names, output files, overwrite rules, nothing
  written outside the output folder (snapshot of the repository tree minus ignored build dirs).
- **Acceptance (pytest, last task)**: PPU end to end; SC-001 (≤ 5% on U), SC-007 (≤ 5% on X),
  oracle equals the spec table, run under 5 minutes.
- Tests that need the runner jar or JMT are not skipped silently: `check.sh` always builds the jar
  first, and `conftest.py` fails (not skips) if it is missing.
