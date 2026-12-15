# SPDX-License-Identifier: Apache-2.0
"""XSD validation of a JMT model against `SIMmodeldefinition.xsd` (research R-10, FR-014).

The schemas are those extracted by `aml2pmif.jmt_schemas` into `build/jmt-schemas/`.
"""

from pathlib import Path

from lxml import etree

from aml2pmif import paths

#: Root schema of a JMT simulation model.
ROOT_SCHEMA = "SIMmodeldefinition.xsd"


class JsimInvalid(Exception):
    """The JMT model is malformed or not valid against `SIMmodeldefinition.xsd`."""

    def __init__(self, path: Path | str, line: int | None, message: str):
        where = f"line {line}" if line is not None else "unknown line"
        super().__init__(f"JMT model '{path}' is invalid at {where}: {message}")
        self.path = Path(path)
        self.line = line
        self.message = message


def load_schema(schema_dir: Path | str | None = None) -> etree.XMLSchema:
    """The `SIMmodeldefinition.xsd` schema of `schema_dir` (default `build/jmt-schemas/`)."""
    schema_dir = Path(schema_dir) if schema_dir is not None else paths.JMT_SCHEMAS
    xsd = schema_dir / ROOT_SCHEMA
    if not xsd.is_file():
        raise FileNotFoundError(
            f"JMT schema '{xsd}' not found: run 'python -m aml2pmif.jmt_schemas'"
        )
    return etree.XMLSchema(etree.parse(str(xsd)))


def validate_jsim(path: Path | str, schema_dir: Path | str | None = None) -> None:
    """Returns if `path` is valid; raises `JsimInvalid` with the first error's line and message."""
    schema = load_schema(schema_dir)
    try:
        document = etree.parse(str(path))
    except etree.XMLSyntaxError as error:
        line = error.lineno if error.lineno else None
        raise JsimInvalid(path, line, error.msg) from error
    # The included schemas declare other global elements (archive, results, node, ...), any of
    # which the XSD would accept as the root; a JMT model must be rooted at `sim`.
    root = document.getroot()
    if root.tag != "sim":
        raise JsimInvalid(path, root.sourceline, f"root element is '{root.tag}', expected 'sim'")
    if not schema.validate(document):
        first = schema.error_log[0]
        raise JsimInvalid(path, first.line, first.message)
