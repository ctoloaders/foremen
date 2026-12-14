"""Parser of the sheet `Suma` (group SUMA): offer summary, VAT and the 13 category sums."""

import common
import headers

SHEET = "Suma"


def _project_name(sheet, ctx):
    for r in range(1, min(12, sheet.max_row) + 1):
        for c in range(1, sheet.max_col + 1):
            raw = sheet.get(r, c)
            if not isinstance(raw, str):
                continue
            text = common.clean_text(raw) or ""
            head = common.norm(text.split(":", 1)[0])
            if ":" in text and head in headers.SUMA_PROJECT_PREFIX:
                name = common.clean_text(text.split(":", 1)[1])
                if name is None:
                    right = sheet.get(r, c + 1)
                    name = common.clean_text(right) if isinstance(right, str) else None
                if name is None:
                    ctx.diag("projectNameEmpty", sheet.ref(r, c))
                return name
    ctx.diag("projectNameMissing")
    return None


def parse(wb, ctx):
    sheet = common.open_sheet(wb, SHEET)
    if sheet is None:
        ctx.diag("sheetMissing", detail=SHEET, sheet=SHEET)
        return None
    ctx.sheet = sheet.name

    hdr_row, found = common.find_header_row(
        sheet, {"netto": headers.SUMA_NETTO, "brutto": headers.SUMA_BRUTTO}, 2, 1, 15)
    if hdr_row is None:
        ctx.diag("anchorMissing", detail="header cells 'netto' and 'brutto'")
        return None
    netto_col, brutto_col = found["netto"][0], found["brutto"][0]
    vat_col = netto_col + 1

    vat_rate = ctx.num(sheet.get(hdr_row, vat_col), sheet.ref(hdr_row, vat_col))
    if vat_rate is not None and vat_rate > 1:
        vat_rate = round(vat_rate / 100.0, 10)
    if vat_rate is None:
        ctx.diag("vatRateMissing", sheet.ref(hdr_row, vat_col))

    def labelled(aliases, kind):
        pos = common.find_label(sheet, aliases, 1, hdr_row)
        if pos is None:
            ctx.diag("labelMissing", detail=aliases[0])
            return None
        raw, cell = common.value_near(sheet, *pos)
        if kind == "date":
            return ctx.date(raw, cell)
        return common.clean_text(raw)

    data = {
        "projectName": _project_name(sheet, ctx),
        "version": labelled(headers.SUMA_VERSION, "text"),
        "date": labelled(headers.SUMA_DATE, "date"),
        "validUntil": labelled(headers.SUMA_VALID, "date"),
        "vatRate": vat_rate,
        "netto": None, "vat": None, "brutto": None,
        "categories": [],
    }

    def money(r, c):
        return ctx.num(sheet.get(r, c), sheet.ref(r, c))

    r = hdr_row + 1
    total_seen = False
    while r <= sheet.max_row and r <= hdr_row + 60:
        number = sheet.get(r, 1)
        label = common.norm(sheet.get(r, 2))
        if not total_seen and label in headers.SUMA_TOTAL and common.is_blank(number):
            data["netto"], data["vat"], data["brutto"] = money(r, netto_col), money(r, vat_col), money(r, brutto_col)
            total_seen = True
        elif isinstance(number, (int, float)) and not isinstance(number, bool) or (
                isinstance(number, str) and number.strip().isdigit()):
            name = next((common.clean_text(sheet.get(r, c)) for c in range(2, netto_col)
                         if isinstance(sheet.get(r, c), str) and common.clean_text(sheet.get(r, c))), None)
            if name:
                data["categories"].append({
                    "no": int(float(number)), "name": name,
                    "netto": money(r, netto_col), "vat": money(r, vat_col), "brutto": money(r, brutto_col),
                    "row": r})
        elif data["categories"] and common.is_blank(number) and common.is_blank(sheet.get(r, 2)):
            break
        r += 1
    if not total_seen:
        ctx.diag("totalRowMissing")
    if not data["categories"]:
        ctx.diag("anchorMissing", detail="category rows")
        return None
    return data
