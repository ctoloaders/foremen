"""Tests of the MATERIALS, ROZLICZENIE and DOSTAW parsers (FOR-05-04b task 3.3).
Requirements: 11.1, 11.2, 12.1, 12.2, 12.3, 13.1, 13.3.
"""
import json

import openpyxl
import pytest

import common
import dostaw
import links

CODES = lambda env: {d["code"] for d in env["diagnostics"]}  # noqa: E731


def by_row(rows):
    return {r["row"]: r for r in rows}


def sheets_of(env):
    return {s["kind"]: s for s in env["data"]["sheets"]}


# ---- contract -------------------------------------------------------------------------------------
@pytest.mark.parametrize("group", ["MATERIALS", "ROZLICZENIE", "DOSTAW"])
@pytest.mark.parametrize("fixture", ["lok254", "noakowskiego"])
def test_envelope_contract(parse, request, group, fixture):
    env = parse(group, request.getfixturevalue(fixture))
    assert env["group"] == group and env["version"] == 1 and env["ok"] is True
    json.dumps(env, allow_nan=False)


@pytest.mark.parametrize("group", ["MATERIALS", "ROZLICZENIE", "DOSTAW"])
def test_missing_sheets_give_ok_false(parse, tmp_path, group):
    path = tmp_path / "empty.xlsx"
    wb = openpyxl.Workbook()
    wb.active.title = "Other"
    wb.save(path)
    env = parse(group, str(path))
    assert env["ok"] is False and "sheetMissing" in CODES(env)


# ---- materials ----------------------------------------------------------------------------------------
def test_materials_template_sheets_have_no_rows(parse, lok254):
    sheets = sheets_of(parse("MATERIALS", lok254))
    assert set(sheets) == {"CONSTRUCTION", "FINISHING"}
    assert all(s["rows"] == [] and s["total"] == 0 for s in sheets.values())


def test_materials_rows_skip_header_sum_and_templates(parse, noakowskiego):
    sheets = sheets_of(parse("MATERIALS", noakowskiego))
    build, finish = sheets["CONSTRUCTION"], sheets["FINISHING"]
    assert build["total"] == pytest.approx(40638.88)
    assert finish["total"] == pytest.approx(60950.95)
    assert min(r["row"] for r in build["rows"]) == 3          # header (1) and sum row (2) are not rows
    assert 89 not in by_row(build["rows"])                      # VAT-only template rows
    assert all(r["purchaseGross"] > 0 for r in build["rows"] + finish["rows"])
    # the rows add up to the sheet total (also tells that no purchase was lost)
    assert sum(r["purchaseGross"] for r in build["rows"]) == pytest.approx(build["total"], abs=1.0)
    assert sum(r["purchaseGross"] for r in finish["rows"]) == pytest.approx(finish["total"], abs=1.0)


def test_materials_fields_and_link_from_hyperlink(parse, noakowskiego):
    build = sheets_of(parse("MATERIALS", noakowskiego))["CONSTRUCTION"]
    row5 = by_row(build["rows"])[5]
    assert row5["date"] == "2026-10-06" and row5["shop"] == "castorama"
    assert row5["description"] == "masa szpachlowa 2szt"
    assert row5["purchaseGross"] == pytest.approx(179.96)
    assert row5["purchaseVat"] == 0.23 and row5["saleGross"] == pytest.approx(179.96)
    assert row5["link"].startswith("https://drive.google.com/file/d/")
    assert row5["comment"] is None                               # the cell held only the link


def test_materials_recurring_rows_without_link_or_date_are_kept(parse, noakowskiego):
    build = sheets_of(parse("MATERIALS", noakowskiego))["CONSTRUCTION"]
    rows = by_row(build["rows"])
    for r in (3, 4, 8):                                          # container rental
        assert rows[r]["description"] == "kontener" and rows[r]["purchaseGross"] == 1200.0
        assert rows[r]["link"] is None and rows[r]["date"] is None
    finish = sheets_of(parse("MATERIALS", noakowskiego))["FINISHING"]
    assert by_row(finish["rows"])[30]["shop"] == "magazyn"      # trailing space trimmed, no date, no link


def test_materials_link_in_text_and_hyperlink_with_other_text(parse, tmp_path):
    path = tmp_path / "mat.xlsx"
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "Mat. budowlane"
    ws.append(["Data", "Sklep / Magazyn", "Opis", "Zakup Brutto", "Zakup VAT", "Netto", "Sprzedaż VAT",
               "Sprzedaż Brutto", "Komentarz"])
    ws.append([None, None, "Suma Brutto", 300, None, 244, None, 300])
    ws.append([None, "obi", "plain text link", 100, 0.23, 81, 0.23, 100,
               "paragon https://drive.google.com/file/d/AAA/view?usp=sharing."])
    ws.append([None, "obi", "hyperlink with caption", 200, 0.23, 163, 0.23, 200, "zdjęcie"])
    ws["I4"].hyperlink = "https://drive.google.com/file/d/BBB/view"
    ws.append([None, None, "no amount", 0])
    wb.save(path)
    env = parse("MATERIALS", str(path))
    rows = by_row(env["data"]["sheets"][0]["rows"])
    assert rows[3]["link"] == "https://drive.google.com/file/d/AAA/view?usp=sharing"
    assert rows[3]["comment"] == "paragon"
    assert rows[4]["link"] == "https://drive.google.com/file/d/BBB/view" and rows[4]["comment"] == "zdjęcie"
    assert 5 not in rows and "materialRowNoAmount" in CODES(env)


def test_link_helpers():
    assert links.urls_in_text("a http://x.pl/a, b (https://y.pl/b)") == ["http://x.pl/a", "https://y.pl/b"]
    assert links.strip_urls("https://x.pl/a") is None
    assert links.urls_in_text(None) == []


# ---- rozliczenie --------------------------------------------------------------------------------------
def test_rozliczenie_summary_and_payments_first_file(parse, lok254):
    data = parse("ROZLICZENIE", lok254)["data"]
    assert data["summary"]["contract"] == pytest.approx(41088.1738)
    assert data["summary"]["settled"] == pytest.approx(90790.53)
    assert data["summary"]["byColumn"]["settled"]["changes"] == pytest.approx(27588.93)
    payments = by_row(data["payments"])
    assert sorted(payments) == [11, 12, 13, 14, 15, 16]
    assert all(p["kind"] == "PAYMENT" and p["currency"] is None and not p["nonProject"] for p in payments.values())
    p11, p14, p15 = payments[11], payments[14], payments[15]
    assert p11["label"] == "ZAL2026/07/10" and p11["paid"] is True and p11["issueDate"] is None
    assert p11["planPct"] == pytest.approx(10.0) and p11["amounts"]["total"] == pytest.approx(6652.8)
    assert p14["issueDate"] == "2026-12-08" and p14["comment"] == "при 50% работ"
    assert p15["paid"] is False and p15["planPct"] == pytest.approx(5.0)
    assert payments[16]["amounts"]["changes"] == pytest.approx(27588.93)
    assert payments[16]["label"] == "ZAL2026/10/11 ZAL2026/10/13"        # newline collapsed
    assert payments[16]["planPct"] is None and "Prace Dodatkowe" in payments[16]["notes"]
    assert sum(p["amounts"]["total"] for p in payments.values()) == pytest.approx(
        data["paymentsTotals"]["total"], abs=0.01)


def test_rozliczenie_eur_and_furniture_rows_second_file(parse, noakowskiego):
    data = parse("ROZLICZENIE", noakowskiego)["data"]
    payments = by_row(data["payments"])
    assert data["summary"]["total"] == pytest.approx(254333.077)
    # project invoices 1..7: paid, dated, gross total present
    for r in range(7, 14):
        assert payments[r]["kind"] == "PAYMENT" and payments[r]["paid"] is True and payments[r]["issueDate"]
        assert payments[r]["currency"] is None and not payments[r]["nonProject"]
    assert payments[7]["amounts"]["contract"] == 30000.0 and payments[7]["comment"] == "нал"
    assert payments[8]["label"] == "ZAL2026/09/22 ZAMNoakow16" and payments[8]["issueDate"] == "2026-09-28"
    # EUR rows (a split row without a label included) are marked, never dropped
    for r in (14, 15, 16):
        assert payments[r]["currency"] == "EUR" and payments[r]["paid"] is False
    assert payments[15]["label"] is None and "январь" in payments[15]["notes"]
    # an unpaid invoice with a text in the date cell
    assert payments[17]["issueDate"] is None and "к оплате" in payments[17]["notes"]
    # furniture and the other contract: amounts without a total, flagged as not project rows
    for r in (18, 19, 20, 21, 22, 24, 26, 27, 29):
        assert payments[r]["kind"] == "AMOUNT_WITHOUT_TOTAL" and payments[r]["nonProject"] is True
    assert payments[18]["label"] == "umowa netto" and "мебель" in payments[18]["notes"]
    assert payments[19]["paid"] is True and payments[19]["issueDate"] == "2026-10-07"
    assert 30 not in payments and 31 not in payments            # only an unchecked box


def test_rozliczenie_text_row_and_plan_percent(parse, tmp_path):
    path = tmp_path / "roz.xlsx"
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "Rozliczenie"
    ws.append(["BRUTTO", "Umowa", "Zmiany", "Mat. bud", "Mat. wyk", "Suma"])
    ws.append(["Wartości", 100, 0, 0, 0, 100])
    ws.append(["Rozliczone", 50, 0, 0, 0, 50])
    ws.append(["Pozostało", 50, 0, 0, 0, 50])
    ws.append([])
    ws.append(["PŁATNOŚCI", 100, 0, 0, 0, 100, "Zapłacone", "Data wystawienia", "Plan", "Komentarz"])
    ws.append(["Faktura #1", 50, None, None, None, 50, True, "05.01.2026", 0.5, "ok"])
    ws.append(["Faktura #2", "wkrótce", None, None, None, None, False, None, 0.5])
    ws.append(["tylko tekst", None, None, None, None, None, None, None, None, "uwaga"])
    wb.save(path)
    env = parse("ROZLICZENIE", str(path))
    rows = by_row(env["data"]["payments"])
    assert rows[7]["issueDate"] == "2026-01-05" and rows[7]["planPct"] == pytest.approx(50.0)
    assert rows[8]["kind"] == "TEXT" and "notANumber" in CODES(env)
    assert rows[9]["kind"] == "TEXT" and rows[9]["comment"] == "uwaga"


# ---- harmonogram dostaw ---------------------------------------------------------------------------------
def test_dostaw_layout_a(parse, lok254):
    env = parse("DOSTAW", lok254)
    data = env["data"]
    assert data["layout"] == "A"
    rows = by_row(data["rows"])
    r3 = rows[3]
    assert r3["orderRef"] == "Zamówienie 1" and r3["orderNo"] == 1 and r3["orderDate"] == "2026-10-19"
    assert r3["status"] == "Dostarczone" and r3["product"] == "Bateria prysznicowa"
    assert r3["productRu"] == "Змішувач для душу" and r3["qty"] == 1.0
    assert r3["grossPrice23"] == pytest.approx(1084.79) and r3["proFormaStatus"] == "Weryfikacja"
    assert r3["link"].startswith("https://www.lazienkaplus.pl/")
    assert 10 not in rows                                         # status and link only, no product / model
    assert 40 not in rows and 41 not in rows                      # Russian-only row and template rows
    assert rows[39]["model"] == "доставли клієнти"
    assert rows[17]["comment"] == "Poza pakietem"


def test_dostaw_quantity_parsing_layout_a(parse, lok254):
    rows = by_row(parse("DOSTAW", lok254)["data"]["rows"])
    assert (rows[11]["qty"], rows[11]["qtyNote"], rows[11]["qtyRaw"]) == (4.5, "m2 +zapas", "4.5m2 +zapas")
    assert (rows[12]["qty"], rows[12]["qtyNote"]) == (27.0, "m2 +zapas")
    assert (rows[13]["qty"], rows[13]["qtyNote"]) == (5.4, "м2 +запас")
    assert (rows[15]["qty"], rows[15]["qtyNote"]) == (2.0, "szt+ 1 rozeta")
    assert (rows[20]["qty"], rows[20]["qtyNote"]) == (34.0, "m2 + zapas")
    assert (rows[28]["qty"], rows[28]["qtyNote"]) == (4.0, "пачки")
    assert rows[16]["qty"] is None and rows[16]["qtyRaw"] is None


def test_dostaw_error_values_and_text_prices(parse, lok254):
    env = parse("DOSTAW", lok254)
    rows = by_row(env["data"]["rows"])
    assert rows[11]["value"] is None and rows[11]["netPrice"] == pytest.approx(162.504065)   # '#VALUE!'
    assert rows[14]["grossPrice23"] is None and rows[14]["netPrice"] is None                # 'хз', '#VALUE!'
    assert rows[14]["qty"] == 2.0
    assert {"errorValue", "notANumber"} <= CODES(env)


def test_dostaw_layout_b_two_header_rows(parse, noakowskiego):
    data = parse("DOSTAW", noakowskiego)["data"]
    assert data["layout"] == "B"
    rows = by_row(data["rows"])
    assert min(rows) == 3 and 2 not in rows                       # the Russian header row is not data
    r3 = rows[3]
    assert r3["orderRef"] == "1" and r3["orderNo"] == 1 and r3["location"] == "laz1"
    assert r3["category"] == "Wyposażenie łazienki" and r3["product"] == "Plytki"
    assert r3["shop"] == "leroy" and r3["status"] == "Zamowione" and r3["qty"] == 15.0
    assert r3["qtyNote"] == "opakowan" and r3["orderDate"] is None
    assert r3["model"].startswith("Glazura Cinqueterre")
    assert rows[19]["deliveryTerm"] == "2026-10-05" and rows[19]["shop"] is None
    assert (rows[19]["qty"], rows[19]["qtyNote"]) == (120.0, "м2") and rows[19]["grossPrice23"] == 99.0
    assert rows[19]["comment"] == "kod rabatowy na 20% 2804"
    assert 21 not in rows                                         # link only
    assert not any(r["row"] >= 29 for r in data["rows"])          # 'sum' and template rows
    assert data["skippedRows"] > 30


def test_dostaw_quantity_without_number_keeps_null_and_diagnostic(tmp_path):
    ctx = common.Ctx()
    assert dostaw.parse_qty(ctx, "хз", "H5") == (None, None)
    assert dostaw.parse_qty(ctx, "#VALUE!", "H6") == (None, None)
    assert dostaw.parse_qty(ctx, "5,4 м2 +запас", "H7") == (5.4, "м2 +запас")
    assert dostaw.parse_qty(ctx, 3, "H8") == (3.0, None)
    assert dostaw.parse_qty(ctx, None, "H9") == (None, None)
    assert [d["code"] for d in ctx.diagnostics] == ["qtyUnparsed", "qtyUnparsed"]
