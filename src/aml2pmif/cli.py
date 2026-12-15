# SPDX-License-Identifier: Apache-2.0
"""The one command `run <plant-model.aml> <output-folder> [--seed N]` (contracts/chain-cli.md).

Exit codes: 0 all five steps succeeded; 1 a step failed (stderr line
`aml2pmif: step '<step>' failed: <cause>`, also appended to `run.log` by the chain); 2 usage error.
"""

import argparse
import re
import sys
from collections.abc import Sequence
from pathlib import Path

from aml2pmif import chain

#: Java `long` range of the JMT seed (contracts/chain-cli.md, A-13).
LONG_MIN, LONG_MAX = -(2**63), 2**63 - 1

#: Default simulation seed (A-13).
DEFAULT_SEED = 42


#: A decimal integer as Java's `Long.parseLong` reads it: no blanks, `_` or non-ASCII digits,
#: which `int()` would accept.
_INTEGER = re.compile(r"[+-]?[0-9]+")


def _seed(text: str) -> int:
    if not _INTEGER.fullmatch(text):
        raise argparse.ArgumentTypeError(f"seed '{text}' is not an integer")
    value = int(text, 10)
    if not LONG_MIN <= value <= LONG_MAX:
        raise argparse.ArgumentTypeError(f"seed {value} is outside the Java long range")
    return value


def _parsers() -> tuple[argparse.ArgumentParser, argparse.ArgumentParser]:
    """The top-level parser and its `run` sub-parser."""
    parser = argparse.ArgumentParser(
        prog="aml2pmif", description="AutomationML -> PMIF -> JMT performance chain"
    )
    commands = parser.add_subparsers(dest="command", required=True, metavar="command")
    run = commands.add_parser("run", help="run the five steps from plant model to report")
    run.add_argument("plant", type=Path, metavar="plant-model.aml", help="CAEX 3.0 plant model")
    run.add_argument(
        "out_dir", metavar="output-folder", help="created if missing (parents too)"
    )
    run.add_argument(
        "--seed", type=_seed, default=DEFAULT_SEED, metavar="N",
        help=f"simulation seed in Java long range (default {DEFAULT_SEED})",
    )
    return parser, run


def main(argv: Sequence[str] | None = None) -> int:
    parser, run_parser = _parsers()
    # `parse_args` and `error` exit with code 2 and the usage on stderr (usage errors).
    args = parser.parse_args(argv)
    args.out_dir_text, args.out_dir = args.out_dir, Path(args.out_dir)
    if not args.plant.is_file():
        run_parser.error(f"plant model '{args.plant}' is not a file")
    # `Path("")` is `.`: an empty argument would write the outputs into the caller's folder.
    if not str(args.out_dir_text).strip():
        run_parser.error("output folder is empty")
    if args.out_dir.exists() and not args.out_dir.is_dir():
        run_parser.error(f"output folder '{args.out_dir}' is not a folder")
    try:
        chain.run_chain(args.plant, args.out_dir, args.seed)
    except chain.StepError as error:
        print(f"aml2pmif: {error}", file=sys.stderr)
        return 1
    except OSError as error:
        # Creating the output folder or writing `run.log` outside a step (e.g. no permission).
        print(f"aml2pmif: output folder '{args.out_dir}': {error}", file=sys.stderr)
        return 1
    return 0
