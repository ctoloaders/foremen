"""Parser of the sheet `Dodatkowe` (group DODATKOWE): annex blocks (design B3, requirements 6.7, 6.8).

Layout: every annex is a block of columns [ILOŚĆ, JM, CENA, WARTOŚĆ] followed by a spacer/comment
column. Row 1 holds `ANEKS <n> z dnia` over the quantity column and a checkbox (cached boolean)
above the WARTOŚĆ column; the row under the header holds the declared (subtotal) sum of the block.
Rows without quantity and unit are category rows and are skipped. Check cells are read from the
cached value only (design D2).
"""
import re

import common
import headers

SHEET = "Dodatkowe"
_NUMBER = re.compile(r"(\d+)")


def _lp(value):
    if isinstance(value, bool) or value is None:
        return None
    if isinstance(value, float):
        return "%.2f" % value
    return common.clean_text(value)


def _flag(value):
    if isinstance(value, bool):
        return value
    if isinstance(value, str):
        text = common.norm(value)
        if text in ("true", "prawda", "истина"):
            return True
        if text in ("false", "falsz", "ложь"):
            return False
    return None


def _find_block(sheet, header_row, label_col, next_label_col):
    """Return (qty_col, unit_col, price_col, value_col) of the block starting at label_col."""
    last = (next_label_col - 1) if next_label_col else min(sheet.max_col, label_col + 5)
    qty = value = None
    for c in range(label_col, last + 1):
        text = common.norm(sheet.get(header_row, c))
        if qty is None and text in headers.DODATKOWE_BLOCK["qty"]:
            qty = c
        elif text in headers.DODATKOWE_BLOCK["value"]:
            value = c
            break
    if qty is None or value is None:
        return None
    return qty, qty + 1, value - 1, value


def parse(wb, ctx):
    sheet = common.open_sheet(wb, SHEET)
    if sheet is None:
        ctx.diag("sheetMissing", detail=SHEET, sheet=SHEET)
        return None
    ctx.sheet = sheet.name
    header_row, found = common.find_header_row(sheet, headers.DODATKOWE_HEADER, 2, 1, 5)
    if header_row is None:
        ctx.diag("anchorMissing", detail="header row with LP and ZAKRES")
        return None
    lp_col = found["lp"][0]
    pl_col = found["namePl"][0]
    ru_col = found["nameRu"][0] if "nameRu" in found else None
    label_row = header_row - 1
    if label_row < 1:
        ctx.diag("anchorMissing", detail="annex label row above the header")
        return None

    labels = []
    for c in range(1, sheet.max_col + 1):
        text = common.norm(sheet.get(label_row, c))
        if text.startswith(headers.DODATKOWE_LABEL[0]):
            m = _NUMBER.search(text)
            labels.append((c, int(m.group(1)) if m else len(labels) + 1))
    if not labels:
        ctx.diag("anchorMissing", detail="ANEKS labels")
        return None

    sum_row = header_row + 1
    first_line_row = header_row + 2
    annexes = []
    for idx, (label_col, no) in enumerate(labels):
        next_col = labels[idx + 1][0] if idx + 1 < len(labels) else None
        block = _find_block(sheet, header_row, label_col, next_col)
        if block is None:
            ctx.diag("annexBlockMissing", sheet.ref(label_row, label_col), "ANEKS %d" % no)
            continue
        qty_col, unit_col, price_col, value_col = block

        flag_raw = sheet.get(label_row, value_col)
        active = _flag(flag_raw)
        if active is None:
            ctx.diag("annexFlagMissing", sheet.ref(label_row, value_col), "ANEKS %d" % no)
            active = False

        date = None
        label_text = common.clean_text(sheet.get(label_row, label_col)) or ""
        m = re.search(r"(\d{1,2}[./]\d{1,2}[./]\d{4}|\d{4}-\d{2}-\d{2})", label_text)
        if m:
            date = ctx.date(m.group(1), sheet.ref(label_row, label_col))
        else:
            for c in range(label_col + 1, value_col):
                raw = sheet.get(label_row, c)
                if not common.is_blank(raw) and not isinstance(raw, bool):
                    date = ctx.date(raw, sheet.ref(label_row, c))
                    break
        declared = ctx.num(sheet.get(sum_row, value_col), sheet.ref(sum_row, value_col))

        lines = []
        for r in range(first_line_row, sheet.max_row + 1):
            qty_raw = sheet.get(r, qty_col)
            unit = common.clean_text(sheet.get(r, unit_col))
            if common.is_blank(qty_raw) and unit is None:
                continue                       # category or empty row
            qty = ctx.num(qty_raw, sheet.ref(r, qty_col))
            price = ctx.num(sheet.get(r, price_col), sheet.ref(r, price_col))
            value = ctx.num(sheet.get(r, value_col), sheet.ref(r, value_col))
            if value is None and qty is not None and price is not None:
                value = round(qty * price, 10)
            if not qty and not value:
                continue                       # no amount in this annex
            lines.append({
                "lp": _lp(sheet.get(r, lp_col)),
                "namePl": common.clean_text(sheet.get(r, pl_col)),
                "nameRu": common.clean_text(sheet.get(r, ru_col)) if ru_col else None,
                "unit": unit, "qty": qty, "price": price, "value": value,
                "comment": common.clean_text(sheet.get(r, value_col + 1)),
                "row": r})
        annexes.append({"no": no, "date": date, "active": active, "declaredSum": declared, "lines": lines})
    return {"annexes": annexes}
