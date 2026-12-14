"""Parser of the sheet `Rozliczenie` (group ROZLICZENIE): summary block and the payment rows.

Output `data`:
  summary   {contract, changes, materialsBuild, materialsFinish, total, settled, remaining,
             byColumn: {values|settled|remaining: {contract, changes, build, finish, total}}}
            (`total`, `settled`, `remaining` are the values of the `Suma` column)
  paymentsTotals {contract, changes, build, finish, total} - the sums printed on the `PŁATNOŚCI` row
  payments  [ {label, amounts{contract,changes,build,finish,total}, paid, issueDate, planPct,
               comment, notes[], kind, currency, nonProject, row} ]

`kind` helps the writer decide, it never drops a row:
  PAYMENT               a numeric total (`Suma` cell, or the sum of the amount cells)
  AMOUNT_WITHOUT_TOTAL  amount cells without a total (split rows, furniture and other contracts)
  TEXT                  no amounts, only text (label, comment, notes)
`currency` is EUR when the row's text mentions euro. `nonProject` is true from the first row that
introduces another contract (label `umowa netto`, or `мебель`/`meble`) to the end of the sheet.
`planPct` is a percent (0.1 in the `Plan` column becomes 10.0). Rows holding only an unchecked box
are dropped.
"""

import re

import common
import headers

SHEET = "Rozliczenie"
AMOUNT_KEYS = ["contract", "changes", "build", "finish", "total"]
_DATE_TEXT = re.compile(r"^\s*(\d{1,2}[./]\d{1,2}[./]\d{4}|\d{4}-\d{2}-\d{2})")


def _col_by_alias(sheet, row, groups):
    """{key: first column} for the header cells of one row."""
    result = {}
    for c in range(1, sheet.max_col + 1):
        text = common.norm(sheet.get(row, c))
        if not text:
            continue
        for key, aliases in groups.items():
            if text in aliases and key not in result:
                result[key] = c
    return result


def _is_paid(value):
    if value is True:
        return True
    return isinstance(value, str) and common.norm(value) in ("true", "tak", "так", "yes")


def parse(wb, ctx):
    sheet = common.open_sheet(wb, SHEET)
    if sheet is None:
        ctx.diag("sheetMissing", detail=SHEET, sheet=SHEET)
        return None
    ctx.sheet = sheet.name

    pay_pos = common.find_label(sheet, headers.ROZLICZENIE_PAYMENTS, 1, min(sheet.max_row, 40))
    if pay_pos is None:
        ctx.diag("anchorMissing", detail="PŁATNOŚCI")
        return None
    pay_row, label_col = pay_pos

    # amount columns: the summary header (Umowa / Zmiany / Mat. bud / Mat. wyk / Suma)
    hdr_row, found = common.find_header_row(sheet, headers.ROZLICZENIE_COLUMNS, 3, 1, 3)
    if hdr_row is None:
        amount_cols = {key: label_col + 1 + i for i, key in enumerate(AMOUNT_KEYS)}
        ctx.diag("headerFallback", detail="summary header not found, columns B..F assumed")
    else:
        amount_cols = {key: found[key][0] for key in found}
        for i, key in enumerate(AMOUNT_KEYS):
            amount_cols.setdefault(key, label_col + 1 + i)

    def amounts_of(row):
        return {key: ctx.num(sheet.get(row, col), sheet.ref(row, col)) for key, col in amount_cols.items()}

    # --- summary block -------------------------------------------------------------------------
    by_column = {}
    for name, aliases in (("values", headers.ROZLICZENIE_VALUES), ("settled", headers.ROZLICZENIE_SETTLED),
                          ("remaining", headers.ROZLICZENIE_REMAINING)):
        pos = common.find_label(sheet, aliases, 1, pay_row - 1)
        if pos is None:
            ctx.diag("labelMissing", detail=aliases[0])
            by_column[name] = {key: None for key in amount_cols}
        else:
            by_column[name] = amounts_of(pos[0])
    values = by_column["values"]
    summary = {
        "contract": values.get("contract"), "changes": values.get("changes"),
        "materialsBuild": values.get("build"), "materialsFinish": values.get("finish"),
        "total": values.get("total"),
        "settled": by_column["settled"].get("total"), "remaining": by_column["remaining"].get("total"),
        "byColumn": by_column,
    }

    # --- payment rows -----------------------------------------------------------------------------
    pay_cols = _col_by_alias(sheet, pay_row, headers.ROZLICZENIE_PAYMENT_COLUMNS)
    if "paid" not in pay_cols:
        ctx.diag("anchorMissing", detail="Zapłacone")
        return None
    known = set(amount_cols.values()) | set(pay_cols.values()) | {label_col}

    payments = []
    non_project = False
    for r in range(pay_row + 1, sheet.max_row + 1):
        content = [c for c in range(1, sheet.max_col + 1) if c != pay_cols["paid"]
                   and not common.is_blank(sheet.get(r, c))]
        if not content:
            continue  # empty row or only an unchecked box

        label = common.clean_text(sheet.get(r, label_col))
        notes = []
        for c in range(1, sheet.max_col + 1):
            if c in known:
                continue
            raw = sheet.get(r, c)
            text = common.clean_text(raw) if isinstance(raw, str) else None
            if text:
                notes.append(text)

        issue_date = None
        if "issueDate" in pay_cols:
            raw = sheet.get(r, pay_cols["issueDate"])
            ref = sheet.ref(r, pay_cols["issueDate"])
            if isinstance(raw, str) and not _DATE_TEXT.match(raw):
                text = common.clean_text(raw)
                if text:
                    notes.append(text)
            else:
                issue_date = ctx.date(raw, ref)

        plan_pct = None
        if "plan" in pay_cols:
            raw = sheet.get(r, pay_cols["plan"])
            if isinstance(raw, (int, float)) and not isinstance(raw, bool):
                plan_pct = round(float(raw) * 100.0, 6) if abs(raw) <= 1 else float(raw)
            elif isinstance(raw, str) and common.clean_text(raw):
                notes.append(common.clean_text(raw))

        comment = common.clean_text(sheet.get(r, pay_cols["comment"])) if "comment" in pay_cols else None
        amounts = amounts_of(r)
        parts = [amounts[k] for k in ("contract", "changes", "build", "finish") if amounts.get(k) is not None]
        has_amount = any(v is not None for v in amounts.values())

        text_blob = " ".join(common.norm(t) for t in [label, comment] + notes if t)
        if any(marker in text_blob for marker in headers.ROZLICZENIE_OTHER_CONTRACT):
            non_project = True
        tokens = re.findall(r"[\w€]+", text_blob)
        currency = "EUR" if any(t.startswith(headers.ROZLICZENIE_EUR) for t in tokens) else None

        if amounts.get("total") is not None:
            kind = "PAYMENT"
        elif has_amount:
            kind = "AMOUNT_WITHOUT_TOTAL"
        else:
            kind = "TEXT"
        if kind == "AMOUNT_WITHOUT_TOTAL" and not non_project and parts and amounts.get("total") is None:
            ctx.diag("paymentWithoutTotal", sheet.ref(r, amount_cols["total"]), "row %d" % r)

        payments.append({
            "label": label, "amounts": amounts,
            "paid": _is_paid(sheet.get(r, pay_cols["paid"])),
            "issueDate": issue_date, "planPct": plan_pct, "comment": comment, "notes": notes,
            "kind": kind, "currency": currency, "nonProject": non_project, "row": r,
        })

    return {
        "summary": summary,
        "paymentsTotals": amounts_of(pay_row),
        "payments": payments,
    }
