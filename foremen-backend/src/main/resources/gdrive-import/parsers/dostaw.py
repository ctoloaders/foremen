"""Parser of the sheet `Harmonogram dostaw` (group DOSTAW).

The sheet has two header rows: the Polish titles, then the Russian/Ukrainian ones. A column takes
its key from the first row that names it. Two layouts were seen:
  A  `Data zamówienia`, `Zamówienie N` (text), `Status`, `Produkt`, `Продукт`, `Model`, prices,
     `Dostawa`, `Link`, `Komentarz`, `Status pro forma`
  B  numeric `Zamówienie`, `Lokalizacja`, `Kategorja`, `Produkt`, `Termin dostawy na budowę`,
     `Status`, `Model`, prices, `Link`, `Komentarz`
Output `data`: {"layout": "A"|"B", "rows": [...], "skippedRows": n}. A row keeps `orderRef` (text,
e.g. "Zamówienie 2" or "4"), `orderNo` (int when the ref holds a number), the raw quantity
`qtyRaw`, the number taken from it `qty` and the rest `qtyNote` (e.g. "m2 +zapas"). A quantity that
holds no number (`хз`) or an error value gives `qty` null plus the diagnostic `qtyUnparsed`. Error
values in prices (`#VALUE!`) and free text (`хз`) give null plus a diagnostic.

Skipped silently: rows without a product and without a model, sum rows, and template rows (a product
name only: no model, no order, no quantity, no link, no price).

Planned materials (FOR-05-04d 4.1): a template row that names a room (`Lokalizacja`, layout B) is a
planned material at the earliest stage, with no product chosen yet. It is not a delivery row; it goes to
`data.plannedMaterials` as {room, materialType (the product cell), category, quantity, unit, comment,
link, row}. The list is empty when the sheet has no such rows. Sum rows (`sum` in the room column) and
rows without a room (layout A) are not planned materials.
"""

import re

import common
import headers
import links

SHEET = "Harmonogram dostaw"
_QTY = re.compile(r"^\s*([+-]?\d+(?:[.,]\d+)?)\s*(.*)$", re.DOTALL)
_DIGITS = re.compile(r"\d+")


def _header_columns(sheet, hdr_row):
    """{key: [columns]} from the header row, then the next row for columns still unnamed."""
    mapping = {}
    named = set()
    for row in (hdr_row, hdr_row + 1):
        for c in range(1, sheet.max_col + 1):
            if c in named and row != hdr_row:
                continue
            text = common.norm(sheet.get(row, c))
            if not text:
                continue
            for key, aliases in headers.DOSTAW.items():
                if text in aliases:
                    mapping.setdefault(key, []).append(c)
                    named.add(c)
                    break
    return mapping


def parse_qty(ctx, raw, cell):
    """(qty, note) from a quantity cell: the leading number, the rest as the note."""
    if raw is None or isinstance(raw, bool):
        return None, None
    if isinstance(raw, (int, float)):
        return float(raw), None
    text = common.clean_text(raw)
    if text is None:
        return None, None
    m = _QTY.match(text)
    if not m:
        ctx.diag("qtyUnparsed", cell, text)
        return None, None
    qty = float(m.group(1).replace(",", "."))
    note = common.clean_text(m.group(2))
    return qty, note


def parse(wb, ctx):
    sheet = common.open_sheet(wb, SHEET)
    if sheet is None:
        ctx.diag("sheetMissing", detail=SHEET, sheet=SHEET)
        return None
    ctx.sheet = sheet.name

    hdr_row, _ = common.find_header_row(
        sheet, {k: v for k, v in headers.DOSTAW.items()}, headers.DOSTAW_MIN_HITS, 1, 4)
    if hdr_row is None:
        ctx.diag("anchorMissing", detail="header row of deliveries")
        return None
    cols = _header_columns(sheet, hdr_row)
    if "product" not in cols and "model" not in cols:
        ctx.diag("anchorMissing", detail="product / model columns")
        return None

    if "orderDate" in cols:
        layout = "A"
    elif "location" in cols:
        layout = "B"
    else:
        layout = "A"
        ctx.diag("layoutUnknown", detail="assumed A")

    # the second header row is skipped when it holds Russian titles
    first = hdr_row + 1
    ru_hits = sum(1 for c in range(1, sheet.max_col + 1)
                  if common.norm(sheet.get(first, c)) in headers.DOSTAW_RU_TITLES)
    if ru_hits >= 2:
        first += 1

    link_map = links.hyperlinks(wb, sheet.name)

    def get(r, key, n=0):
        lst = cols.get(key) or []
        return (sheet.get(r, lst[n]), sheet.ref(r, lst[n])) if len(lst) > n else (None, None)

    def text(r, key):
        return common.clean_text(get(r, key)[0])

    def number(r, key):
        raw, ref = get(r, key)
        return ctx.num(raw, ref)

    rows = []
    planned = []
    skipped = 0
    for r in range(first, sheet.max_row + 1):
        if not sheet.row_has_data(r):
            continue
        product, model = text(r, "product"), text(r, "model")
        ref_raw = get(r, "orderRef")[0]
        order_ref = common.clean_text(ref_raw)
        markers = [common.norm(order_ref), common.norm(text(r, "location")), common.norm(text(r, "category"))]
        if any(m in headers.DOSTAW_SUM_LABELS for m in markers):
            skipped += 1
            continue
        if product is None and model is None:
            skipped += 1
            continue

        qty_raw_cell, qty_ref = get(r, "qty")
        qty_raw = qty_raw_cell if isinstance(qty_raw_cell, (int, float)) and not isinstance(qty_raw_cell, bool) \
            else common.clean_text(qty_raw_cell)
        gross23, net, gross8 = number(r, "grossPrice23"), number(r, "netPrice"), number(r, "grossPrice8")
        value = number(r, "value")

        link_col = (cols.get("link") or [None])[0]
        found_links = links.cell_links(link_map, r, link_col, sheet.get(r, link_col)) if link_col else []

        if model is None and order_ref is None and qty_raw is None and not found_links \
                and not any(v for v in (gross23, net, gross8, value)):
            # template placeholder row. With a room it is a planned material at the earliest stage
            # (room + material type, no product chosen yet): it goes to `plannedMaterials`.
            location = text(r, "location")
            if location is not None:
                planned_qty, planned_unit = parse_qty(ctx, qty_raw_cell, qty_ref)
                planned.append({
                    "room": location,
                    "materialType": product,
                    "category": text(r, "category"),
                    "quantity": planned_qty,
                    "unit": planned_unit,
                    "comment": links.strip_urls(get(r, "comment")[0]),
                    "link": None,
                    "row": r,
                })
            skipped += 1
            continue

        qty, qty_note = parse_qty(ctx, qty_raw_cell, qty_ref)
        if isinstance(qty_raw_cell, (int, float)) and not isinstance(qty_raw_cell, bool):
            qty_raw = qty_raw_cell

        # delivery term: the first date among the delivery columns; text there is a shop name (layout B)
        delivery_term, shop = None, None
        for n in range(len(cols.get("deliveryTerm") or [])):
            raw, ref = get(r, "deliveryTerm", n)
            if common.is_blank(raw):
                continue
            if delivery_term is None and (not isinstance(raw, str) or common.clean_text(raw)[:1].isdigit()):
                delivery_term = ctx.date(raw, ref)
            elif isinstance(raw, str) and shop is None:
                shop = common.clean_text(raw)

        order_no = None
        if order_ref is not None:
            digits = _DIGITS.findall(order_ref)
            order_no = int(digits[-1]) if digits else None

        rows.append({
            "orderRef": order_ref,
            "orderNo": order_no,
            "orderDate": ctx.date(get(r, "orderDate")[0], get(r, "orderDate")[1]) if "orderDate" in cols else None,
            "deliveryTerm": delivery_term,
            "status": text(r, "status"),
            "category": text(r, "category"),
            "location": text(r, "location"),
            "product": product,
            "productRu": text(r, "productRu"),
            "model": model,
            "qtyRaw": qty_raw,
            "qty": qty,
            "qtyNote": qty_note,
            "grossPrice23": gross23,
            "netPrice": net,
            "grossPrice8": gross8,
            "value": value,
            "shop": shop,
            "link": found_links[0] if found_links else None,
            "links": found_links,
            "comment": links.strip_urls(get(r, "comment")[0]),
            "proFormaStatus": text(r, "proFormaStatus"),
            "row": r,
        })
    return {"layout": layout, "rows": rows, "plannedMaterials": planned, "skippedRows": skipped}
