# SPDX-License-Identifier: Apache-2.0
"""Extracts the JMT 1.5.0 XML schemas from the JMT jar (research R-10).

`SIMmodeldefinition.xsd` includes `Archive.xsd`, which includes the others (a cycle), so all six
are extracted together into `build/jmt-schemas/`. The jar under `inputs/` is only read
(Principle III). Run as `python -m aml2pmif.jmt_schemas` (done by `scripts/check.sh`).
"""

import sys
import zipfile
from pathlib import Path

from aml2pmif import paths

#: Folder of the schemas inside the JMT jar.
JAR_FOLDER = "jmt/common/xml/"

#: The six schema files needed to validate a JMT model (research R-10).
SCHEMA_NAMES = (
    "SIMmodeldefinition.xsd",
    "Archive.xsd",
    "JModelGUI.xsd",
    "Results.xsd",
    "SIMmodeloutput.xsd",
    "JMTmodel.xsd",
)


def extract(jar: Path | str | None = None, dest: Path | str | None = None) -> list[Path]:
    """Writes the six schemas of `jar` (default: the JMT jar under `inputs/`) into `dest`
    (default: `build/jmt-schemas/`) and returns their paths, in `SCHEMA_NAMES` order."""
    jar = Path(jar) if jar is not None else paths.DEFAULT_JMT_JAR
    dest = Path(dest) if dest is not None else paths.JMT_SCHEMAS
    if not jar.is_file():
        raise FileNotFoundError(f"JMT jar '{jar}' not found")
    dest.mkdir(parents=True, exist_ok=True)
    written = []
    with zipfile.ZipFile(jar) as archive:
        for name in SCHEMA_NAMES:
            try:
                data = archive.read(JAR_FOLDER + name)
            except KeyError:
                raise FileNotFoundError(f"'{JAR_FOLDER}{name}' not found in '{jar}'") from None
            target = dest / name
            target.write_bytes(data)
            written.append(target)
    return written


def main() -> int:
    try:
        written = extract()
    except (OSError, zipfile.BadZipFile) as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 1
    print(f"extracted {len(written)} JMT schemas into {paths.JMT_SCHEMAS}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
