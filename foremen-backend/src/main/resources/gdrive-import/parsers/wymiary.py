"""Parser of the sheet `Wymiary` (group WYMIARY): room dimensions, one room per column."""

import common
import headers

SHEET = "Wymiary"
_LABEL_TO_KEY = {alias: key for key, aliases in headers.WYMIARY_METRICS.items() for alias in aliases}


def _is_zero_or_none(v):
    return v is None or v == 0


def parse(wb, ctx):
    sheet = common.open_sheet(wb, SHEET)
    if sheet is None:
        ctx.diag("sheetMissing", detail=SHEET, sheet=SHEET)
        return None
    ctx.sheet = sheet.name

    header_row = None
    sum_col = None
    auto_col = None
    for r in range(1, min(3, sheet.max_row) + 1):
        for c in range(1, sheet.max_col + 1):
            text = common.norm(sheet.get(r, c))
            if text in headers.WYMIARY_SUM and sum_col is None:
                sum_col, header_row = c, r
            elif text in headers.WYMIARY_AUTO and auto_col is None:
                auto_col = c
        if header_row is not None:
            break
    if header_row is None:
        ctx.diag("anchorMissing", detail="header cell 'sum'")
        return None

    first_col = (auto_col + 1) if auto_col and auto_col < sum_col else 3
    rooms_cols = common.assign_room_names(ctx, sheet, header_row, range(first_col, sum_col))

    # metric rows: labels in column A, units in column B; stop at the first row without a unit
    metric_rows = {}
    unmapped = []
    r = header_row + 1
    while r <= sheet.max_row:
        label = common.norm(sheet.get(r, 1))
        if not label:
            break
        key = _LABEL_TO_KEY.get(label)
        unit = sheet.get(r, 2)
        if key is None:
            if common.is_blank(unit):
                break  # category cost rows start here
            unmapped.append(common.clean_text(sheet.get(r, 1)))
            ctx.diag("unmappedMetric", sheet.ref(r, 1), common.clean_text(sheet.get(r, 1)))
        elif key not in metric_rows:
            metric_rows[key] = r
        r += 1
    if "floorArea" not in metric_rows:
        ctx.diag("anchorMissing", detail="metric row 'Pow podloga'")
        return None

    def read(col, row):
        return ctx.num(sheet.get(row, col), sheet.ref(row, col))

    rooms = []
    columns = []
    for rc in rooms_cols:
        col = rc["columnIndex"]
        metrics = {key: (read(col, metric_rows[key]) if key in metric_rows else None)
                   for key in headers.WYMIARY_METRICS}
        empty = all(_is_zero_or_none(v) for v in metrics.values())
        columns.append({"name": rc["name"], "column": rc["column"], "empty": empty})
        if empty:
            ctx.diag("emptyRoomColumn", sheet.ref(header_row, col), rc["name"])
            continue
        rooms.append({"name": rc["name"], "rawName": rc["rawName"], "column": rc["column"],
                      "row": header_row, "metrics": metrics})

    totals = {key: (read(sum_col, metric_rows[key]) if key in metric_rows else None)
              for key in headers.WYMIARY_METRICS}
    return {"rooms": rooms, "totals": totals, "roomColumns": columns, "unmappedMetrics": unmapped}
