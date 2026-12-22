# Inputs of the MOMoT variant

Third-party files this variant is built from, never committed. The inputs of the public chain
(`../inputs/`: CAEX 3.0 metamodel, JMT 1.5.0, Maven 3.9.12) are reused in place.

| Path | What | Source | Licence |
|---|---|---|---|
| `momot-a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a/plugins/` | MOMoT2 headless runtime: MOMoT core and runner, MOEA Framework 5.1, Henshin 1.8.1 (model and interpreter), EMF, OCL and their dependencies, as jars | built by `scripts/fetch-momot2.sh`, which runs `docker build -f - https://github.com/jku-win-se/MOMoT2.git#a5a5302bcf9ff9412d2a9d16d45ae2c36ff89d0a < docker/Dockerfile.momot2` (branch `standalone`; our Dockerfile is the one of that commit with Henshin 1.8.1, because the Eclipse release site no longer serves 1.8.0), then copies `/app/repository/plugins` out of the image and removes the image | EPL-2.0 (MOMoT2); each dependency under its own licence |
