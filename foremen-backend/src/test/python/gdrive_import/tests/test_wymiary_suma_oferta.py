"""Contract and quirk tests of the WYMIARY, SUMA and OFERTA parsers (FOR-05-04b task 3.1).

Requirements: 4.1, 4.7, 5.3, 5.4, 6.1, 6.2.
"""

import datetime
import json
import os
import subprocess
import sys

import openpyxl
import pytest

import common
import run

CODES = lambda env: {d["code"] for d in env["diagnostics"]}  # noqa: E731


# ---- contract -------------------------------------------------------------------------------------

@pytest.mark.parametrize("group", ["WYMIARY", "SUMA", "OFERTA"])
def test_envelope_contract(parse, lok254, group):
    env = parse(group, lok254)
    assert env["group"] == group
    assert env["version"] == 1
    assert env["ok"] is True
    assert isinstance(env["data"], dict)
    assert isinstance(env["diagnostics"], list)
    json.dumps(env, allow_nan=False)


def test_missing_sheet_gives_ok_false_with_diagnostics(parse, tmp_path):
    path = tmp_path / "other.xlsx"
    wb = openpyxl.Workbook()
    wb.active.title = "Other"
    wb.save(path)
    env = parse("SUMA", str(path))
    assert env["ok"] is False
    assert "data" not in env
    assert env["diagnostics"][0]["code"] == "sheetMissing"


def test_unreadable_workbook_gives_ok_false(parse, tmp_path):
    path = tmp_path / "broken.xlsx"
    path.write_text("not a zip")
    env = parse("WYMIARY", str(path))
    assert env["ok"] is False
    assert env["diagnostics"][0]["code"] == "workbookUnreadable"


def test_cli_prints_one_json_object(lok254):
    script = os.path.join(os.path.dirname(run.__file__), "run.py")
    out = subprocess.run([sys.executable, script, "--group", "SUMA", "--workbook", lok254],
                         capture_output=True, text=True, timeout=60)
    assert out.returncode == 0
    assert json.loads(out.stdout)["group"] == "SUMA"


def test_cli_rejects_unknown_group(lok254):
    script = os.path.join(os.path.dirname(run.__file__), "run.py")
    out = subprocess.run([sys.executable, script, "--group", "NOPE", "--workbook", lok254],
                         capture_output=True, text=True, timeout=60)
    assert out.returncode == 2


def test_only_requested_sheets_are_read_hidden_sheets_ignored(parse, tmp_path, lok254):
    wb = openpyxl.load_workbook(lok254)
    hidden = wb.create_sheet("Suma kopia")
    hidden.sheet_state = "hidden"
    hidden["A1"] = "junk"
    path = tmp_path / "hidden.xlsx"
    wb.save(path)
    env = parse("SUMA", str(path))
    assert env["ok"] is True
    assert env["data"]["categories"][0]["name"] == "PRACE WSTĘPNE, DEMONTAŻE"


# ---- Wymiary --------------------------------------------------------------------------------------

def test_wymiary_lok254_duplicate_room_name_and_empty_columns(parse, lok254):
    env = parse("WYMIARY", lok254)
    data = env["data"]
    columns = {c["column"]: c for c in data["roomColumns"]}
    # 13 room columns C..O; AUTO (B) and sum (P) are not rooms
    assert [c["column"] for c in data["roomColumns"]] == list("CDEFGHIJKLMNO")
    assert columns["C"]["name"] == "salon"
    assert columns["F"]["name"] == "salon 2"          # duplicate name gets a suffix
    assert "duplicateRoomName" in CODES(env)
    # rooms with only zero or empty metrics are not rooms
    assert [r["column"] for r in data["rooms"]] == ["C", "D", "L"]
    assert {c["column"] for c in data["roomColumns"] if c["empty"]} == set("EFGHIJKMNO")
    assert "emptyRoomColumn" in CODES(env)
    assert len({r["name"] for r in data["rooms"]}) == len(data["rooms"])


def test_wymiary_lok254_metrics_and_totals(parse, lok254):
    data = parse("WYMIARY", lok254)["data"]
    salon = data["rooms"][0]
    assert salon["name"] == "salon"
    m = salon["metrics"]
    assert m["floorArea"] == 20.69
    assert m["wallArea"] == 53.2
    assert m["perimeter"] == 20
    assert m["doorCount"] == 3          # label 'Drzwi ilość ' has a trailing space
    assert m["windowArea"] == 6.625
    assert m["innerCorners"] == 4
    assert m["ceilingHeight"] == 2.66
    assert m["missingFinish"] == 3.1
    assert data["totals"]["floorArea"] == 39.38
    assert sum(r["metrics"]["floorArea"] or 0 for r in data["rooms"]) == pytest.approx(39.38)
    assert set(m) == {"floorArea", "wallArea", "perimeter", "doorCount", "doorHeight", "doorWidth",
                      "doorArea", "missingWall", "missingFinish", "windowHeight", "windowWidth",
                      "windowArea", "innerCorners", "ceilingHeight"}
    assert data["unmappedMetrics"] == []


def test_wymiary_noakowskiego_numeric_header(parse, noakowskiego):
    env = parse("WYMIARY", noakowskiego)
    data = env["data"]
    col_f = next(c for c in data["roomColumns"] if c["column"] == "F")
    assert col_f["name"] == "Room 4"       # generated from the position, not the numeric 0.0
    assert col_f["empty"] is True
    fallback = [d for d in env["diagnostics"] if d["code"] == "headerFallback"]
    assert fallback and fallback[0]["cell"] == "F1" and fallback[0]["detail"] == "numeric header"
    assert [r["name"] for r in data["rooms"]] == ["Sala1", "Sala2", "Wc/M", "Wc/k"]
    assert data["totals"]["floorArea"] == 137.59
    assert sum(r["metrics"]["floorArea"] for r in data["rooms"]) == pytest.approx(137.59)


def _wymiary_book(path, header, rows, sum_header="sum"):
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "Wymiary"
    for i, h in enumerate(header, start=2):
        ws.cell(1, i, h)
    ws.cell(1, 2 + len(header), sum_header)
    for r, row in enumerate(rows, start=2):
        for c, v in enumerate(row, start=1):
            ws.cell(r, c, v)
    wb.save(path)


def test_wymiary_error_values_and_text_numbers(parse, tmp_path):
    path = tmp_path / "w.xlsx"
    _wymiary_book(path, ["AUTO", "kuch", "bad"], [
        ["Pow podloga", "m2", "10,5", "#N/A", "хз"],
        ["Pow sciany", "m2", "1 200,5", "#VALUE!", None],
    ])
    env = parse("WYMIARY", str(path))
    assert env["ok"] is True
    rooms = env["data"]["rooms"]
    assert [r["name"] for r in rooms] == ["kuch"]     # header: AUTO(B) kuch(C) bad(D) sum(E)
    assert rooms[0]["metrics"]["floorArea"] == 10.5
    assert rooms[0]["metrics"]["wallArea"] == 1200.5
    codes = CODES(env)
    assert {"errorValue", "notANumber"} <= codes
    bad = next(c for c in env["data"]["roomColumns"] if c["name"] == "bad")
    assert bad["empty"] is True                       # only #N/A and free text


def test_wymiary_without_sum_anchor_fails(parse, tmp_path):
    path = tmp_path / "w.xlsx"
    wb = openpyxl.Workbook()
    wb.active.title = "Wymiary"
    wb.active["C1"] = "salon"
    wb.save(path)
    env = parse("WYMIARY", str(path))
    assert env["ok"] is False
    assert env["diagnostics"][0]["code"] == "anchorMissing"


# ---- Suma -----------------------------------------------------------------------------------------

def test_suma_lok254_empty_inwestycja(parse, lok254):
    env = parse("SUMA", lok254)
    data = env["data"]
    assert data["projectName"] is None
    assert "projectNameEmpty" in CODES(env)
    assert data["version"] == "1.0"
    assert data["date"] == "2026-05-06"
    assert data["validUntil"] == "2026-06-05"
    assert data["vatRate"] == 0.08
    assert data["netto"] == 63595.01122
    assert data["brutto"] == 68682.61212
    assert len(data["categories"]) == 13
    assert data["categories"][0] == {"no": 1, "name": "PRACE WSTĘPNE, DEMONTAŻE", "netto": 719.862,
                                     "vat": 57.58896, "brutto": 777.45096, "row": 11}
    assert data["categories"][-1]["no"] == 13
    assert sum(c["netto"] for c in data["categories"]) == pytest.approx(data["netto"])


def test_suma_noakowskiego_name_and_vat(parse, noakowskiego):
    env = parse("SUMA", noakowskiego)
    data = env["data"]
    assert data["projectName"] == "Noakowskiego"
    assert "projectNameEmpty" not in CODES(env)
    assert data["vatRate"] == 0.23
    assert data["date"] == "2026-09-15"
    assert data["netto"] == 147641.2552
    assert len(data["categories"]) == 13
    assert sum(c["netto"] for c in data["categories"]) == pytest.approx(data["netto"])


def test_suma_vat_rate_given_as_percent_and_text_date(parse, tmp_path):
    path = tmp_path / "s.xlsx"
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "Suma"
    ws["C6"] = "Inwestycja: Test"
    ws["F6"] = "15.09.2026"
    ws["G6"] = "Data"
    ws["D9"], ws["E9"], ws["F9"] = "netto", 23, "brutto"
    ws["B10"], ws["D10"], ws["E10"], ws["F10"] = "SUMA", 100, 23, 123
    ws["A11"], ws["B11"], ws["D11"], ws["E11"], ws["F11"] = 1, "PRACE", 100, 23, 123
    wb.save(path)
    env = parse("SUMA", str(path))
    assert env["ok"] is True
    assert env["data"]["vatRate"] == 0.23
    assert env["data"]["date"] == "2026-09-15"
    assert env["data"]["projectName"] == "Test"
    assert "labelMissing" in CODES(env)               # version and validity labels are absent


# ---- Oferta ---------------------------------------------------------------------------------------

def test_oferta_lok254_totals_and_categories(parse, lok254):
    env = parse("OFERTA", lok254)
    data = env["data"]
    assert data["projectName"] is None
    assert "projectNameEmpty" in CODES(env)
    assert data["contractTotal"] == 38044.60537
    assert data["changeTotal"] == 25550.40585
    assert data["finalTotal"] == 63595.01122
    assert data["progressTotal"] == 47526.14
    cat = data["categories"][1]
    assert (cat["no"], cat["name"], cat["nameRu"]) == (2, "KONSTRUKCJE I GK", "КОНСТРУКЦИИ")
    assert (cat["contractValue"], cat["changeValue"], cat["finalValue"]) == (548.9, 138.105, 687.005)
    assert cat["progressValue"] == 306.02


def test_oferta_lines_columns_changes_and_progress(parse, lok254):
    data = parse("OFERTA", lok254)["data"]
    by_lp = {l["lp"]: l for l in data["lines"]}
    line = by_lp["1.01"]
    assert line["category"] == 1 and line["row"] == 5
    assert line["namePl"].startswith("Zabezpieczenie")
    assert line["nameRu"].startswith("Защита")
    assert (line["unit"], line["qty"], line["price"], line["value"]) == ("m2", 39.38, 9.9, 389.862)
    assert (line["changeQty"], line["changePrice"], line["changeValue"]) == (0, 12.375, 0)
    assert (line["finalQty"], line["finalValue"]) == (39.38, 389.862)
    assert (line["progressQty"], line["progressPct"], line["progressValue"]) == (39.4, 1.000507872, 390.06)
    assert by_lp["1.06"]["comment"] == "do 4 mb"
    # x.10 is stored as the float 1.1 and must not collide with 1.01
    assert "1.10" in by_lp and by_lp["1.10"]["row"] == 14
    assert len(by_lp) == len(data["lines"])
    # contract value of category 1 equals the sum of its lines
    cat1 = data["categories"][0]
    assert sum(l["value"] or 0 for l in data["lines"] if l["category"] == 1) == pytest.approx(cat1["contractValue"])


def test_oferta_lok254_per_room_quantities_and_duplicate_room(parse, lok254):
    env = parse("OFERTA", lok254)
    data = env["data"]
    names = [c["name"] for c in data["roomColumns"]]
    assert names[:4] == ["salon", "sypialnia", "kuch", "salon 2"]
    assert [c["column"] for c in data["roomColumns"]][0] == "X"
    assert data["roomColumns"][-1] == {"name": "sch1", "column": "AJ"}   # spacer AK is not a room
    by_lp = {l["lp"]: l for l in data["lines"]}
    assert by_lp["1.01"]["roomQty"] == {"salon": 20.69, "sypialnia": 12.65, "laz1": 6.04}
    assert by_lp["1.02"]["roomQty"] == {}            # zero or empty room cells carry no quantity
    # names agree with Wymiary so the writer can join rooms and quantities
    wy = parse("WYMIARY", lok254)["data"]["roomColumns"]
    assert names == [c["name"] for c in wy]


def test_oferta_noakowskiego_numeric_room_header_matches_wymiary(parse, noakowskiego):
    env = parse("OFERTA", noakowskiego)
    data = env["data"]
    aa = next(c for c in data["roomColumns"] if c["column"] == "AA")
    assert aa["name"] == "Room 4"
    wy = parse("WYMIARY", noakowskiego)["data"]["roomColumns"]
    assert [c["name"] for c in data["roomColumns"]] == [c["name"] for c in wy]
    assert data["projectName"] == "Noakowskiego"
    assert data["finalTotal"] == 147641.2552
    line = next(l for l in data["lines"] if l["lp"] == "1.01")
    assert line["roomQty"] == {"Sala1": 64.0, "Sala2": 67.74, "Wc/M": 3.0, "Wc/k": 2.85}
    # row with a change but no contract quantity
    change = next(l for l in data["lines"] if l["lp"] == "1.07")
    assert change["qty"] == 0 and change["changeQty"] == 15.7 and change["finalQty"] == 15.7
    assert change["changeValue"] == 1036.2 and change["progressQty"] == 15.7


def _oferta_book(path, rows, header=None):
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "Oferta"
    header = header or ["LP", "ZAKRES", "ПЕРЕЧЕНЬ РАБОТ", "ILOŚĆ", "JM", "CENA", "WARTOŚĆ", "KOMENTARZ", None,
                        "ZMIANA +/-", "CENA DOP", "JM", "WARTOŚĆ", "KOMENTARZ", None,
                        "FINAŁ", "JM", "WARTOŚĆ", None, "Progres", "%", "Wart Progres", None,
                        "kuch", "łazienka", None, "PAKIET START"]
    for c, v in enumerate(header, start=1):
        ws.cell(2, c, v)
    for r, row in enumerate(rows, start=3):
        for c, v in enumerate(row, start=1):
            ws.cell(r, c, v)
    wb.save(path)


def test_oferta_error_values_and_string_lp(parse, tmp_path):
    path = tmp_path / "o.xlsx"
    row = lambda *vals: list(vals)  # noqa: E731
    _oferta_book(path, [
        row("1", "Inwestycja: ABC", None, None, None, None, 1000),
        row(1, "PRACE", "РАБОТЫ", None, None, None, 100),
        row("1.05", "Malowanie", "Покраска", "12,5", "m2", "#N/A", 100, None, None, None, None, None, None, None,
            None, None, None, None, None, None, None, None, None, 7.5, 5.0),
    ])
    env = parse("OFERTA", str(path))
    assert env["ok"] is True
    data = env["data"]
    assert data["projectName"] == "ABC"
    line = data["lines"][0]
    assert line["lp"] == "1.05" and line["qty"] == 12.5 and line["price"] is None
    assert any(d["code"] == "errorValue" and d["cell"] == "F5" for d in env["diagnostics"])
    assert line["roomQty"] == {"kuch": 7.5, "łazienka": 5.0}
    assert [c["name"] for c in data["roomColumns"]] == ["kuch", "łazienka"]


def test_oferta_without_lp_header_fails(parse, tmp_path):
    path = tmp_path / "o.xlsx"
    wb = openpyxl.Workbook()
    wb.active.title = "Oferta"
    wb.active["A2"] = "something else"
    wb.save(path)
    env = parse("OFERTA", str(path))
    assert env["ok"] is False
    assert env["diagnostics"][0]["code"] == "anchorMissing"


# ---- common helpers -------------------------------------------------------------------------------

@pytest.mark.parametrize("raw,expected", [
    (12, 12.0), ("1 234,5", 1234.5), ("1\u00a0234.5", 1234.5), (" 7 ", 7.0), ("-3,25", -3.25),
    (None, None), ("", None), (True, None),
])
def test_number_parsing(raw, expected):
    ctx = common.Ctx()
    assert ctx.num(raw) == expected


@pytest.mark.parametrize("raw", ["#N/A", "#VALUE!", "хз", "abc"])
def test_number_errors_become_none_with_diagnostic(raw):
    ctx = common.Ctx()
    assert ctx.num(raw, "A1") is None
    assert ctx.diagnostics and ctx.diagnostics[0]["cell"] == "A1"


def test_date_and_text_normalization():
    ctx = common.Ctx()
    assert ctx.date(datetime.datetime(2026, 5, 6)) == "2026-05-06"
    assert ctx.date("06.05.2026") == "2026-05-06"
    assert ctx.date("2026-05-06T00:00:00") == "2026-05-06"
    assert ctx.date("tomorrow") is None and ctx.diagnostics
    assert common.clean_text("  a\u00a0 b   c ") == "a b c"
    assert common.clean_text("   ") is None
    assert len(common.clean_text("x" * 5000)) == 2000
    assert common.norm("Obwód / Łazienka ") == "obwod / lazienka"
