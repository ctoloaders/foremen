"""Parser of the sheet `Harmonogram prac` (group HARMONOGRAM_PRAC): schedule header and category bars
(design B3, requirement 9.1).

The header carries the contract start and deadline (value left of the label), the daily capacity
(value under its label) and the project name. The category table has a totals row under the header
and one row per category with contract / changes / total, progress, days and start / end dates.
The day grid (one date per column in the totals row) is optional: marked cells (cached non-empty
values) of a category row are returned as runs in `ganttDays`; fill colours are not read.
"""
import datetime as dt

import common
import headers
import suma

SHEET = "Harmonogram prac"


def _is_number(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool)


def _dated(value):
    return isinstance(value, (dt.datetime, dt.date))


def parse(wb, ctx):
    sheet = common.open_sheet(wb, SHEET)
    if sheet is None:
        ctx.diag("sheetMissing", detail=SHEET, sheet=SHEET)
        return None
    ctx.sheet = sheet.name

    hdr_row, found = common.find_header_row(sheet, {
        "contract": headers.HARM_CONTRACT, "changes": headers.HARM_CHANGES,
        "total": headers.HARM_TOTAL, "progress": headers.HARM_PROGRESS,
        "days": headers.HARM_DAYS}, 3, 1, 15)
    if hdr_row is None:
        ctx.diag("anchorMissing", detail="header cells 'Kontrakt', 'Zmiany', 'Całość'")
        return None
    c_contract, c_changes, c_total = found["contract"][0], found["changes"][0], found["total"][0]
    c_progress = found["progress"][0] if "progress" in found else c_total + 1
    c_days = found["days"][0] if "days" in found else None
    c_start = c_end = None
    for c in range(1, sheet.max_col + 1):
        text = common.norm(sheet.get(hdr_row, c))
        if c_days and c > c_days and text in headers.HARM_START_COL and c_start is None:
            c_start = c
        elif c_days and c > c_days and text in headers.HARM_END_COL and c_end is None:
            c_end = c
    if c_start is None or c_end is None:
        ctx.diag("anchorMissing", detail="header cells 'Start' and 'End' of the category table")
        return None
    c_progress_value = c_progress + 1 if common.is_blank(sheet.get(hdr_row, c_progress + 1)) else None

    def labelled_date(aliases):
        pos = common.find_label(sheet, aliases, 1, hdr_row - 1)
        if pos is None:
            ctx.diag("labelMissing", detail=aliases[0])
            return None
        raw, cell = common.value_near(sheet, *pos)
        return ctx.date(raw, cell)

    capacity = None
    pos = common.find_label(sheet, headers.HARM_CAPACITY, 1, hdr_row - 1)
    if pos is None:
        ctx.diag("labelMissing", detail="capacityPerDay")
    else:
        capacity = ctx.num(sheet.get(pos[0] + 1, pos[1]), sheet.ref(pos[0] + 1, pos[1]))

    data = {
        "projectName": suma._project_name(sheet, ctx),
        "start": labelled_date(headers.HARM_START),
        "deadline": labelled_date(headers.HARM_DEADLINE),
        "capacityPerDay": capacity,
        "categories": [],
    }

    # optional day grid: one date per column to the right of the End column, in the totals row
    grid = {}
    grid_row = hdr_row + 1
    for c in range(c_end + 1, sheet.max_col + 1):
        raw = sheet.get(grid_row, c)
        if _dated(raw):
            grid[c] = ctx.date(raw, sheet.ref(grid_row, c))

    gantt = []
    r = hdr_row + 2
    while r <= sheet.max_row:
        raw_no = sheet.get(r, 1)
        if not _is_number(raw_no):
            if common.is_blank(raw_no) and common.is_blank(sheet.get(r, 2)):
                break
            r += 1
            continue
        no = int(raw_no)
        name = common.clean_text(sheet.get(r, 2))
        days = ctx.num(sheet.get(r, c_days), sheet.ref(r, c_days)) if c_days else None
        data["categories"].append({
            "no": no, "name": name,
            "contract": ctx.num(sheet.get(r, c_contract), sheet.ref(r, c_contract)),
            "changes": ctx.num(sheet.get(r, c_changes), sheet.ref(r, c_changes)),
            "total": ctx.num(sheet.get(r, c_total), sheet.ref(r, c_total)),
            "progressPct": ctx.num(sheet.get(r, c_progress), sheet.ref(r, c_progress)),
            "progressValue": (ctx.num(sheet.get(r, c_progress_value), sheet.ref(r, c_progress_value))
                              if c_progress_value else None),
            "days": int(days) if days is not None and float(days).is_integer() else days,
            "start": ctx.date(sheet.get(r, c_start), sheet.ref(r, c_start)),
            "end": ctx.date(sheet.get(r, c_end), sheet.ref(r, c_end)),
            "row": r})
        run_from = run_to = None
        for c in sorted(grid):
            marked = not common.is_blank(sheet.get(r, c)) and sheet.get(r, c) not in (0, False)
            if marked and run_from is not None and c == run_to_col + 1:
                run_to, run_to_col = grid[c], c
            elif marked:
                if run_from is not None:
                    gantt.append({"categoryNo": no, "from": run_from, "to": run_to})
                run_from, run_to, run_to_col = grid[c], grid[c], c
            elif run_from is not None:
                gantt.append({"categoryNo": no, "from": run_from, "to": run_to})
                run_from = run_to = None
        if run_from is not None:
            gantt.append({"categoryNo": no, "from": run_from, "to": run_to})
        r += 1

    if not data["categories"]:
        ctx.diag("anchorMissing", detail="category rows")
        return None
    if gantt:
        data["ganttDays"] = gantt
    return data
