"""Parser of the purchase sheets `Mat. budowlane` and `Mat. wykończeniowe` (group MATERIALS).

Output `data`: {"sheets": [ {kind, sheet, total, totals, rows} ]}, one entry per sheet found.
`kind` is CONSTRUCTION or FINISHING. `total` is the gross purchase total of the sheet's sum row
(first row under the header), `totals` holds the three sum cells. Every data row keeps its 1-based
sheet row. Rows that are empty, sums, or VAT-only templates are skipped silently; a row with a
description but no gross amount is skipped with the diagnostic `materialRowNoAmount`.
"""

import common
import headers
import links

SHEETS = [("CONSTRUCTION", "Mat. budowlane"), ("FINISHING", "Mat. wykończeniowe")]


def _parse_sheet(wb, ctx, kind, name):
    sheet = common.open_sheet(wb, name)
    if sheet is None:
        ctx.diag("sheetMissing", detail=name, sheet=name)
        return None
    ctx.sheet = sheet.name
    hdr_row, found = common.find_header_row(sheet, headers.MATERIALS, headers.MATERIALS_MIN_HITS, 1, 5)
    if hdr_row is None:
        ctx.diag("anchorMissing", detail="header row of purchases")
        return None
    cols = {key: found[key][0] for key in found}
    for key in ("description", "purchaseGross"):
        if key not in cols:
            ctx.diag("anchorMissing", detail=key)
            return None
    link_map = links.hyperlinks(wb, sheet.name)

    def cell(row, key):
        col = cols.get(key)
        return (sheet.get(row, col), sheet.ref(row, col)) if col else (None, None)

    def money(row, key):
        raw, ref = cell(row, key)
        return ctx.num(raw, ref)

    totals = {"purchaseGross": None, "net": None, "saleGross": None}
    total = None
    first = hdr_row + 1
    # The sum row sits right under the header: no date, no shop and no description (or a "Suma" label).
    if first <= sheet.max_row:
        label = common.norm(cell(first, "description")[0])
        if (label in headers.MATERIALS_SUM_LABELS or not label) \
                and common.is_blank(cell(first, "date")[0]) and common.is_blank(cell(first, "shop")[0]) \
                and not common.is_blank(cell(first, "purchaseGross")[0]):
            totals = {"purchaseGross": money(first, "purchaseGross"),
                      "net": money(first, "net"), "saleGross": money(first, "saleGross")}
            total = totals["purchaseGross"]
            first += 1
        else:
            ctx.diag("totalRowMissing", sheet.ref(first, 1))

    rows = []
    for r in range(first, sheet.max_row + 1):
        description = common.clean_text(cell(r, "description")[0])
        shop = common.clean_text(cell(r, "shop")[0])
        date_raw = cell(r, "date")[0]
        if description is None and shop is None and common.is_blank(date_raw):
            continue  # empty row or a VAT-only template row
        if description is not None and common.norm(description) in headers.MATERIALS_SUM_LABELS:
            continue  # a sum row in the middle of the data
        gross = money(r, "purchaseGross")
        if gross is None or gross <= 0:
            ctx.diag("materialRowNoAmount", sheet.ref(r, cols["purchaseGross"]), "row %d" % r)
            continue
        comment_raw, comment_ref = cell(r, "comment")
        comment_col = cols.get("comment")
        found_links = links.cell_links(link_map, r, comment_col, comment_raw) if comment_col else []
        rows.append({
            "date": ctx.date(date_raw, sheet.ref(r, cols["date"])) if "date" in cols else None,
            "shop": shop,
            "description": description,
            "purchaseGross": gross,
            "purchaseVat": money(r, "purchaseVat"),
            "net": money(r, "net"),
            "saleVat": money(r, "saleVat"),
            "saleGross": money(r, "saleGross"),
            "link": found_links[0] if found_links else None,
            "links": found_links,
            "comment": links.strip_urls(comment_raw),
            "row": r,
        })
    return {"kind": kind, "sheet": sheet.name, "total": total, "totals": totals, "rows": rows}


def parse(wb, ctx):
    results = []
    for kind, name in SHEETS:
        parsed = _parse_sheet(wb, ctx, kind, name)
        if parsed is not None:
            results.append(parsed)
    if not results:
        return None
    return {"sheets": results}
