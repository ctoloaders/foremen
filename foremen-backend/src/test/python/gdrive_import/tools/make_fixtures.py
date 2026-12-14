"""Builds trimmed fixture workbooks for the parser tests from the sample workbooks in docs/.

    python3 tools/make_fixtures.py            # from foremen-backend/src/test/python/gdrive_import

Only cached values are copied (no formulas) and only the sheets the parsers read. `Oferta` keeps
the header, the totals row and the first categories (rows 1..OFERTA_ROWS) and the columns up to
the package block. Output: fixtures/lok254.xlsx and fixtures/noakowskiego.xlsx.
"""

import os
import sys

import openpyxl

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", "..", "..", "..", "..", ".."))
OUT = os.path.abspath(os.path.join(HERE, "..", "fixtures"))

SOURCES = {
    "lok254.xlsx": "docs/lok.254, Karola Taylora 15, 02-495 Warszawa DOP (Pakiet Comfort).xlsx",
    "noakowskiego.xlsx": "docs/_Noakowskiego 16, 00-664 Warszawa.xlsx",
}
SHEETS = ["Suma", "Oferta", "Wymiary"]
SHEETS += ["Dodatkowe", "Harmonogram prac", "Lista pracowników"]   # task 3.2 (worker sheets: copy_worker_sheets)
OFERTA_ROWS = 48     # header, totals, categories 1 and 2
OFERTA_COLS = 60     # up to the material columns (BH); keeps the room and package columns


def copy_worker_sheets(src, dst):
    """Copies every sheet named in `Lista pracowników` (names matched trimmed), values only."""
    listing = src["Lista pracowników"]
    by_name = {ws.title.strip(): ws for ws in src.worksheets}
    for row in listing.iter_rows(min_col=1, max_col=1, values_only=True):
        name = row[0].strip() if isinstance(row[0], str) else None
        if not name or name not in by_name or name in dst.sheetnames:
            continue
        ws = dst.create_sheet(by_name[name].title)
        for cells in by_name[name].iter_rows():
            for cell in cells:
                if cell.value is not None:
                    ws[cell.coordinate] = cell.value
PURCHASE_SHEETS = {"Mat. budowlane": 100, "Mat. wykończeniowe": 100, "Rozliczenie": 40,
                   "Harmonogram dostaw": 70}   # task 3.3: sheet -> rows kept


def copy_purchase_sheets(src, dst):
    """Copies the purchase sheets (task 3.3) with values and hyperlink targets (they carry the links)."""
    for name, max_row in PURCHASE_SHEETS.items():
        ws_src = src[name]
        ws = dst.create_sheet(name)
        for row in ws_src.iter_rows(min_row=1, max_row=max_row):
            for cell in row:
                if cell.value is None:
                    continue
                ws[cell.coordinate] = cell.value
                target = cell.hyperlink.target if cell.hyperlink is not None else None
                if target:
                    ws[cell.coordinate].hyperlink = target


def build(src_path, dst_path):
    src = openpyxl.load_workbook(src_path, data_only=True)
    dst = openpyxl.Workbook()
    dst.remove(dst.active)
    for name in SHEETS:
        ws_src = src[name]
        ws = dst.create_sheet(name)
        max_row = OFERTA_ROWS if name == "Oferta" else ws_src.max_row
        max_col = OFERTA_COLS if name == "Oferta" else ws_src.max_column
        for row in ws_src.iter_rows(min_row=1, max_row=max_row, max_col=max_col):
            for cell in row:
                if cell.value is not None:
                    ws[cell.coordinate] = cell.value
    copy_worker_sheets(src, dst)
    copy_purchase_sheets(src, dst)
    os.makedirs(os.path.dirname(dst_path), exist_ok=True)
    dst.save(dst_path)


def main():
    for out_name, rel in SOURCES.items():
        src_path = os.path.join(ROOT, rel)
        if not os.path.exists(src_path):
            print("missing source: %s" % src_path, file=sys.stderr)
            return 1
        build(src_path, os.path.join(OUT, out_name))
        print("written %s" % os.path.join(OUT, out_name))
    return 0


if __name__ == "__main__":
    sys.exit(main())
