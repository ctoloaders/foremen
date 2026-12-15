# -*- coding: utf-8 -*-
"""Entry point of the static check: `python3 check.py --source <candidate.py> [--max-size N]`.

Prints the `{"ok": ...}` envelope of design B4 on stdout. Exit code is 0 whenever an envelope was printed.
"""
import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import security_check  # noqa: E402


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", required=True)
    parser.add_argument("--max-size", type=int, default=security_check.DEFAULT_MAX_SIZE)
    args = parser.parse_args(argv)
    with open(args.source, "rb") as fh:
        data = fh.read(args.max_size + 1)
    result = security_check.check_source(data, args.max_size)
    sys.stdout.write(json.dumps(result, ensure_ascii=False))
    sys.stdout.write("\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
