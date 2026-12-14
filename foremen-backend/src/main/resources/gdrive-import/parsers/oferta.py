"""Parser of the sheet `Oferta` (group OFERTA): categories, work lines, change and progress
columns and the per-room quantity columns.

Layout (found by header text, row 2 in the samples):
  LP | ZAKRES | ПЕРЕЧЕНЬ РАБОТ | ILOŚĆ | JM | CENA | WARTOŚĆ | KOMENTARZ |   contract
  ZMIANA +/- | CENA DOP | JM | WARTOŚĆ | KOMENTARZ |                          changes
  FINAŁ | JM | WARTOŚĆ |                                                      final
  Progres | % | Wart Progres |                                                progress
  <room columns> | PAKIET START ...                                           per-room quantities
`JM`, `WARTOŚĆ`, `KOMENTARZ` repeat: the n-th occurrence inside the main block is used.
"""

import re

import common
import headers

SHEET = "Oferta"
_LINE_LP = re.compile(r"^\d+\.\d+$")
_INT = re.compile(r"^\d+$")


def _classify(lp):
    """('category', int) | ('line', 'x.yy') | None."""
    if isinstance(lp, bool) or lp is None:
        return None
    if isinstance(lp, (int, float)):
        if float(lp).is_integer():
            return ("category", int(lp))
        return ("line", "%.2f" % lp)
    text = str(lp).strip().replace(",", ".")
    if _INT.match(text):
        return ("category", int(text))
    if _LINE_LP.match(text):
        head, tail = text.split(".", 1)
        return ("line", "%s.%s" % (head, (tail + "0")[:2] if len(tail) < 2 else tail))
    return None


def _nth(found, key, n):
    cols = found.get(key, [])
    return cols[n] if len(cols) > n else None


def parse(wb, ctx):
    sheet = common.open_sheet(wb, SHEET)
    if sheet is None:
        ctx.diag("sheetMissing", detail=SHEET, sheet=SHEET)
        return None
    ctx.sheet = sheet.name

    hdr, found = common.find_header_row(sheet, headers.OFERTA, headers.OFERTA_MIN_HITS, 1, 5)
    if hdr is None or "lp" not in found:
        ctx.diag("anchorMissing", detail="header row with 'LP'")
        return None

    # the main block ends at 'Wart Progres' (fallback: before the package columns); room columns follow
    block_end = _nth(found, "progressValue", 0)
    package = _nth(found, "packageStart", 0) or _nth(found, "material1", 0)
    if block_end is None:
        block_end = (package - 1) if package else sheet.max_col
        ctx.diag("progressBlockMissing", detail="no 'Wart Progres' header")
    found = {k: [c for c in cols if c <= block_end or k in ("packageStart", "material1")]
             for k, cols in found.items()}

    c_lp = _nth(found, "lp", 0)
    c_pl = _nth(found, "namePl", 0)
    c_ru = _nth(found, "nameRu", 0)
    c_qty = _nth(found, "qty", 0)
    c_price = _nth(found, "price", 0)
    c_val = _nth(found, "value", 0)
    for label, col in (("ZAKRES", c_pl), ("ILOŚĆ", c_qty), ("CENA", c_price), ("WARTOŚĆ", c_val)):
        if col is None:
            ctx.diag("anchorMissing", detail="header '%s'" % label)
            return None
    c_unit = _nth(found, "unit", 0)
    c_comment = _nth(found, "comment", 0)
    c_ch_qty = _nth(found, "changeQty", 0)
    c_ch_price = _nth(found, "changePrice", 0)
    c_ch_val = _nth(found, "value", 1)
    c_ch_comment = _nth(found, "comment", 1)
    c_fin_qty = _nth(found, "finalQty", 0)
    c_fin_val = _nth(found, "value", 2)
    c_pr_qty = _nth(found, "progressQty", 0)
    c_pr_pct = _nth(found, "progressPct", 0)
    c_pr_val = _nth(found, "progressValue", 0)
    if c_ch_val is None:
        ctx.diag("changesBlockMissing", detail="no change value column")
    if c_pr_qty is None:
        ctx.diag("progressBlockMissing", detail="no 'Progres' header")

    # per-room quantity columns: between the main block and the package columns
    room_cols = []
    if c_pr_val is not None:
        last = (package - 1) if package else sheet.max_col
        room_cols = common.assign_room_names(ctx, sheet, hdr, range(c_pr_val + 1, last + 1))

    def num(r, c):
        return ctx.num(sheet.get(r, c), sheet.ref(r, c)) if c else None

    def text(r, c):
        return common.clean_text(sheet.get(r, c)) if c else None

    # totals row: the first row under the header (project name + sums); project name sits in ZAKRES
    totals_row = hdr + 1
    project_name = None
    for r in range(hdr + 1, min(hdr + 3, sheet.max_row) + 1):
        raw = sheet.get(r, c_pl)
        if isinstance(raw, str) and ":" in raw and \
                common.norm(raw.split(":", 1)[0]) in headers.OFERTA_PROJECT_PREFIX:
            totals_row = r
            project_name = common.clean_text(raw.split(":", 1)[1])
            if project_name is None:
                ctx.diag("projectNameEmpty", sheet.ref(r, c_pl))
            break
    else:
        ctx.diag("projectNameMissing")

    data = {
        "projectName": project_name,
        "contractTotal": num(totals_row, c_val),
        "changeTotal": num(totals_row, c_ch_val),
        "finalTotal": num(totals_row, c_fin_val),
        "progressTotal": num(totals_row, c_pr_val),
        "categories": [],
        "lines": [],
        "roomColumns": [{"name": rc["name"], "column": rc["column"]} for rc in room_cols],
    }

    category = None
    for r in range(totals_row + 1, sheet.max_row + 1):
        lp_raw = sheet.get(r, c_lp)
        kind = _classify(lp_raw)
        if kind is None:
            continue
        name_pl = text(r, c_pl)
        name_ru = text(r, c_ru)
        if kind[0] == "category":
            if name_pl is None and name_ru is None:
                continue
            category = kind[1]
            data["categories"].append({
                "no": category, "name": name_pl, "nameRu": name_ru,
                "contractValue": num(r, c_val), "changeValue": num(r, c_ch_val),
                "finalValue": num(r, c_fin_val), "progressValue": num(r, c_pr_val), "row": r})
            continue
        if name_pl is None and name_ru is None:
            continue
        room_qty = {}
        for rc in room_cols:
            q = ctx.num(sheet.get(r, rc["columnIndex"]), sheet.ref(r, rc["columnIndex"]))
            if q:  # zero and empty cells carry no quantity
                room_qty[rc["name"]] = q
        data["lines"].append({
            "lp": kind[1], "category": int(kind[1].split(".")[0]) if category is None else category,
            "namePl": name_pl, "nameRu": name_ru,
            "unit": text(r, c_unit), "qty": num(r, c_qty), "price": num(r, c_price), "value": num(r, c_val),
            "comment": text(r, c_comment),
            "changeQty": num(r, c_ch_qty), "changePrice": num(r, c_ch_price), "changeValue": num(r, c_ch_val),
            "changeComment": text(r, c_ch_comment),
            "finalQty": num(r, c_fin_qty), "finalValue": num(r, c_fin_val),
            "progressQty": num(r, c_pr_qty), "progressPct": num(r, c_pr_pct), "progressValue": num(r, c_pr_val),
            "roomQty": room_qty, "row": r})
    if not data["categories"] and not data["lines"]:
        ctx.diag("anchorMissing", detail="no category or work rows")
        return None
    return data
