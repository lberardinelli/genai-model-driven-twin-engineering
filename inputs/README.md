# Inputs

The third-party files the project is built from. `Table.ecore` is committed unchanged (EPL-2.0);
the others are fetched from their official sources and checked by `scripts/fetch_inputs.sh`. The
paper is not distributed and is not needed to build or run the project.

| File | What | Source | Licence |
|---|---|---|---|
| `paper.pdf` | The paper whose chain this project implements: L. Berardinelli et al., "Integrating Performance Modeling in Industrial Automation through AutomationML and PMIF" (2016) | not distributed | publisher's copyright |
| `CAEX30.ecore` | AutomationML CAEX 3.0 metamodel | `https://raw.githubusercontent.com/amlModeling/caex-workbench/82cf653ef56e40287f61fdb59f68cdfcd9bce72e/plugins/caex30/caex.caex30/model/CAEX30.ecore`, sha256 `2301a6ea1a1e5e70302005f5b1a9de8c953e6f2bf961ef3abd25be974c4c356f` | none stated upstream |
| `Table.ecore` | Table metamodel (with its PrimitiveTypes package) | ATL Zoo, Eclipse ATL project; committed unchanged | EPL-2.0 |
| `JMT-singlejar-1.5.0.jar` | Java Modelling Tools 1.5.0 (simulator; its XML schemas are in `jmt/common/xml/`) | `https://downloads.sourceforge.net/project/jmt/jmt/JMT-1.5.0/JMT-singlejar-1.5.0.jar`, sha256 `4135177ee35663f0d7a2d8a021e390c587223c0987b728c91b5e66cd79d82e3d` | GPL-2.0-or-later |
| `apache-maven-3.9.12/` | Apache Maven 3.9.12 | `https://archive.apache.org/dist/maven/maven-3/3.9.12/binaries/apache-maven-3.9.12-bin.tar.gz` (sha512 from the same folder) | Apache-2.0 |
