"""Parser of `Lista pracowników` and the worker sheets (group WORKERS; design B3, requirements 8.1, 9.3).

`Lista pracowników` holds one worker name per row in column A (names may carry trailing spaces).
Each name is matched, after normalization, to a sheet of the same name. A worker sheet has the
total next to the label `Итого:` in row 1 and a table (service, unit, price, quantity, sum).
The same work may repeat on several rows; rows are kept as they are. Names without a sheet are
returned in `namesWithoutSheet`.
"""
import common
import headers


def _parse_sheet(sheet, ctx):
    ctx.sheet = sheet.name
    hdr_row, found = common.find_header_row(sheet, headers.WORKER_HEADER, 3, 1, 5)
    if hdr_row is None:
        ctx.diag("anchorMissing", detail="worker table header")
        return None, []
    pos = common.find_label(sheet, headers.WORKER_TOTAL, 1, hdr_row)
    total = None
    if pos is None:
        ctx.diag("labelMissing", detail="total")
    else:
        raw, cell = common.value_near(sheet, *pos)
        total = ctx.num(raw, cell)
    col = {key: cols[0] for key, cols in found.items()}
    lines = []
    for r in range(hdr_row + 1, sheet.max_row + 1):
        name = common.clean_text(sheet.get(r, col["nameRu"]))
        if name is None:
            continue

        def cell(key):
            c = col.get(key)
            return ctx.num(sheet.get(r, c), sheet.ref(r, c)) if c else None
        lines.append({
            "nameRu": name,
            "unit": common.clean_text(sheet.get(r, col["unit"])) if "unit" in col else None,
            "price": cell("price"), "qty": cell("qty"), "sum": cell("sum"), "row": r})
    return total, lines


def parse(wb, ctx):
    listing = common.open_sheet(wb, headers.WORKERS_SHEET)
    if listing is None:
        ctx.diag("sheetMissing", detail=headers.WORKERS_SHEET, sheet=headers.WORKERS_SHEET)
        return None
    ctx.sheet = listing.name
    names = []
    for r in range(1, listing.max_row + 1):
        name = common.clean_text(listing.get(r, 1))
        if name:
            names.append((name, r))
    if not names:
        ctx.diag("anchorMissing", detail="worker names")
        return None

    sheets = {}
    for ws in wb.worksheets:
        if common.norm(ws.title) != common.norm(headers.WORKERS_SHEET):
            sheets.setdefault(common.norm(ws.title), ws)

    workers, without_sheet, seen = [], [], set()
    for name, row in names:
        key = common.norm(name)
        if key in seen:
            ctx.diag("duplicateWorkerName", listing.ref(row, 1), name, sheet=listing.name)
            continue
        seen.add(key)
        ws = sheets.get(key)
        if ws is None:
            ctx.diag("workerSheetMissing", listing.ref(row, 1), name, sheet=listing.name)
            without_sheet.append(name)
            continue
        total, lines = _parse_sheet(common.Sheet(ws), ctx)
        workers.append({"name": name, "sheet": ws.title, "total": total, "lines": lines})
    return {"workers": workers, "namesWithoutSheet": without_sheet}
