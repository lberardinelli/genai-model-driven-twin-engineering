# Contract: Java ETL runner

`runner/target/aml2pmif-runner.jar`, built by
`inputs/apache-maven-3.9.12/bin/mvn -B -Dmaven.repo.local=.m2/repository -f runner/pom.xml package`.
Main class `org.aml2pmif.runner.Main`. Called by the Python package only (`src/aml2pmif/runner.py`),
always as `/usr/bin/java -Djava.io.tmpdir=<dir inside repo or output folder> -jar <jar> ...`.

## `etl`

```text
java -jar aml2pmif-runner.jar etl --script <file.etl>
     --source NAME=KIND,PATH[,METAMODEL] ...   (0..n, read-only, loaded before the run)
     --target NAME=KIND,PATH[,METAMODEL] ...   (1..n, created empty, saved after a successful run)
     [--param NAME=VALUE ...]                  (EOL global String variables)
```

| KIND | PATH | METAMODEL | Epsilon model |
|---|---|---|---|
| `emf` | `.aml` (loaded with ExtendedMetaData) or `.xmi` | path to `.ecore` (required) | `InMemoryEmfModel` over the runner's own `ResourceSet` (research R-3) |
| `xml` | any XML file | — | `PlainXmlModel` |

Model names in the PPU chain:

| Step | Script | Sources | Targets | Params |
|---|---|---|---|---|
| `aml2pmif` | `transformations/aml2pmif.etl` | `CAEX=emf,<plant>.aml,inputs/CAEX30.ecore` | `PMIF=emf,<out>/pmif.xmi,metamodels/pmif.ecore` | — |
| `pmif2jsim` | `transformations/pmif2jsim.etl` | `PMIF=emf,<out>/pmif.xmi,metamodels/pmif.ecore` | `JSIM=xml,<out>/jmt-model.jsim` | `seed=<N>` |
| `results2table` | `transformations/results2table.etl` | `PMIF=emf,…/pmif.xmi,…`, `RES=xml,<out>/jmt-model.jsim-result.jsim` | `TABLE=emf,<out>/table.xmi,inputs/Table.ecore` | — |

Behaviour:
- Targets are written only if the ETL run completes without error (no partial target file).
- Text printed by the script (`println`, `errln`) is forwarded to stdout/stderr; lines starting
  with `WARNING:` are warnings.

## `validate`

```text
java -jar aml2pmif-runner.jar validate --model PATH --metamodel ECORE
```

Loads the model as in `etl` and runs EMF `Diagnostician` on every root. Prints `OK` and exits 0,
or prints one `ERROR: <diagnostic>` line per problem and exits 1.

## Exit codes and messages (both commands)

| Code | Meaning | stderr |
|---|---|---|
| 0 | success | warnings only |
| 1 | load, parse, ETL runtime error, EOL `throw`, save or validation failure | `ERROR: <message>` (first line); for EOL errors the message thrown by the script, without stack trace; for XML/EMF load errors the file name and parser message |
| 2 | usage error | `USAGE: <what is wrong>` and the synopsis |

## Tests (`runner/src/test/java/...`)

- `ModelSpecTest`: parses `NAME=KIND,PATH[,MM]`; rejects unknown kind, missing metamodel for
  `emf`, duplicate names.
- `MetamodelsTest`: `inputs/CAEX30.ecore` + `examples/ppu.aml` load, `CAEXFile.schemaVersion` is
  `3.0`; `inputs/Table.ecore` yields packages `PrimitiveTypes` and `Table` with non-empty nsURIs.
- `EtlCommandTest`: fixtures under `tests/fixtures/runner/`: emf→emf copy; emf→xml creating a root
  with ordered children, attributes and text; xml→emf; script `throw` → exit 1 with the message;
  target not written on failure; `--param` visible in the script.
- `ValidateCommandTest`: a valid and an invalid (missing required feature) model.
