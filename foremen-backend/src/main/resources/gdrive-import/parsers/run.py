"""CLI of the import parsers: prints one JSON envelope on stdout (design B3).

    python3 run.py --group WYMIARY --workbook /path/file.xlsx

Exit code 0 whenever an envelope was printed (also with ok=false); 2 for bad arguments.
"""

import argparse
import json
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import common  # noqa: E402
import dostaw  # noqa: E402
import materials  # noqa: E402
import rozliczenie  # noqa: E402
import dodatkowe  # noqa: E402
import harmonogram_prac  # noqa: E402
import workers  # noqa: E402
import oferta  # noqa: E402
import suma  # noqa: E402
import wymiary  # noqa: E402

GROUPS = {
    "WYMIARY": wymiary,
    "SUMA": suma,
    "OFERTA": oferta,
    "MATERIALS": materials,
    "ROZLICZENIE": rozliczenie,
    "DOSTAW": dostaw,
    "DODATKOWE": dodatkowe,
    "HARMONOGRAM_PRAC": harmonogram_prac,
    "WORKERS": workers,
}


def run(group, workbook_path):
    """Parse one group of a workbook and return the envelope dict."""
    import openpyxl

    ctx = common.Ctx()
    module = GROUPS[group]
    try:
        wb = openpyxl.load_workbook(workbook_path, data_only=True)
    except Exception as exc:  # unreadable or not an xlsx file
        ctx.diag("workbookUnreadable", detail=type(exc).__name__)
        return common.envelope(group, None, ctx.diagnostics)
    try:
        data = module.parse(wb, ctx)
    except Exception as exc:  # a parser bug must not escape as a stack trace
        ctx.diag("parserError", detail="%s: %s" % (type(exc).__name__, exc))
        data = None
    finally:
        wb.close()
    return common.envelope(group, data, ctx.diagnostics)


def main(argv=None):
    parser = argparse.ArgumentParser(description="Foremen workbook parser")
    parser.add_argument("--group", required=True, choices=sorted(GROUPS))
    parser.add_argument("--workbook", required=True)
    args = parser.parse_args(argv)
    result = run(args.group, args.workbook)
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    sys.stdout.write(json.dumps(result, ensure_ascii=False, allow_nan=False))
    sys.stdout.write("\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
