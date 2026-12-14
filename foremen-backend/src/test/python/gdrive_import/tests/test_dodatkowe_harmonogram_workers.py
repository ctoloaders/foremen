"""Tests of the DODATKOWE, HARMONOGRAM_PRAC and WORKERS parsers (FOR-05-04b task 3.2).
Requirements: 6.7, 6.8, 8.1, 9.1, 9.3.
"""
import datetime
import json

import openpyxl
import pytest

import common
import dodatkowe
import harmonogram_prac
import workers

MONEY = 0.01


def _data(parse, group, path):
    env = parse(group, path)
    assert env["ok"] is True, env["diagnostics"]
    json.dumps(env, allow_nan=False)
    return env["data"]


def _codes(env):
    return {d["code"] for d in env["diagnostics"]}


# ---- DODATKOWE ------------------------------------------------------------------------------------
def test_annexes_lok254_flags_and_declared_sums(parse, lok254):
    annexes = {a["no"]: a for a in _data(parse, "DODATKOWE", lok254)["annexes"]}
    assert sorted(annexes) == [1, 2, 3, 4, 5]
    assert annexes[1]["active"] is True
    assert annexes[1]["declaredSum"] == pytest.approx(25550.40585)
    # annex 4: flag FALSE, but a declared sum and no lines -> reported, not created (D7)
    assert annexes[4]["active"] is False
    assert annexes[4]["declaredSum"] == pytest.approx(3788.95)
    assert annexes[4]["lines"] == []
    assert annexes[2]["active"] is False and len(annexes[2]["lines"]) == 2


def test_annexes_noakowskiego_first_three_are_active(parse, noakowskiego):
    annexes = {a["no"]: a for a in _data(parse, "DODATKOWE", noakowskiego)["annexes"]}
    assert [annexes[n]["active"] for n in (1, 2, 3)] == [True, True, True]
    assert annexes[4]["active"] is False
    assert annexes[4]["declaredSum"] == pytest.approx(929.5)
    assert len(annexes[4]["lines"]) == 3


@pytest.mark.parametrize("fixture", ["lok254", "noakowskiego"])
def test_annex_lines_sum_to_declared_sum_of_active_annexes(parse, request, fixture):
    path = request.getfixturevalue(fixture)
    for annex in _data(parse, "DODATKOWE", path)["annexes"]:
        if not annex["active"]:
            continue                      # annex 4 declares a sum without lines (reported, not created)
        total = sum(line["value"] or 0 for line in annex["lines"])
        assert total == pytest.approx(annex["declaredSum"], abs=MONEY), annex["no"]


def test_annex_line_with_text_quantity_is_read(parse, noakowskiego):
    annex = next(a for a in _data(parse, "DODATKOWE", noakowskiego)["annexes"] if a["no"] == 1)
    line = next(item for item in annex["lines"] if item["row"] == 51)   # quantity stored as text "1"
    assert line["lp"] == "3.02"
    assert (line["qty"], line["unit"], line["price"], line["value"]) == (1.0, "szt", 132.0, 132.0)
    assert line["namePl"] and line["nameRu"]
    assert all(item["lp"] and item["row"] > 3 for item in annex["lines"])


def test_annex_lp_keeps_trailing_zero(parse, noakowskiego):
    lps = {item["lp"] for a in _data(parse, "DODATKOWE", noakowskiego)["annexes"] for item in a["lines"]}
    assert any(lp.endswith("0") for lp in lps)
    assert all(len(lp.split(".")[1]) == 2 for lp in lps)


def _annex_book(tmp_path, label="ANEKS 1 z dnia", date=None, flag=True):
    wb = openpyxl.Workbook()
    ws = wb.active
    ws.title = "Dodatkowe"
    ws["E1"] = label
    if date is not None:
        ws["F1"] = date
    ws["H1"] = flag
    for col, text in zip("ABCEFGH", ["LP", "ZAKRES", "ПЕРЕЧЕНЬ РАБОТ", "ILOŚĆ", "JM", "CENA DOP", "WARTOŚĆ"]):
        ws[col + "2"] = text
    ws["H3"] = 30
    ws["A4"] = 1
    ws["B4"] = "KATEGORIA"
    ws["A5"], ws["B5"], ws["E5"], ws["F5"], ws["G5"], ws["H5"] = 1.1, "Praca", 2, "szt", 15, 30
    path = tmp_path / "annex.xlsx"
    wb.save(path)
    return str(path)


def test_annex_date_from_cell_next_to_label(parse, tmp_path):
    path = _annex_book(tmp_path, date=datetime.datetime(2025, 12, 3))
    annex = _data(parse, "DODATKOWE", path)["annexes"][0]
    assert annex["date"] == "2025-12-03"
    assert annex["lines"][0]["lp"] == "1.10"


def test_annex_date_from_label_text(parse, tmp_path):
    path = _annex_book(tmp_path, label="ANEKS 1 z dnia 03.12.2025")
    assert _data(parse, "DODATKOWE", path)["annexes"][0]["date"] == "2025-12-03"


def test_annex_missing_flag_is_inactive_with_diagnostic(parse, tmp_path):
    path = _annex_book(tmp_path, flag=None)
    env = parse("DODATKOWE", path)
    assert env["data"]["annexes"][0]["active"] is False
    assert "annexFlagMissing" in _codes(env)


def test_dodatkowe_missing_sheet(parse, tmp_path):
    wb = openpyxl.Workbook()
    wb.active.title = "X"
    wb.save(tmp_path / "x.xlsx")
    env = parse("DODATKOWE", str(tmp_path / "x.xlsx"))
    assert env["ok"] is False and "sheetMissing" in _codes(env)


# ---- HARMONOGRAM_PRAC -----------------------------------------------------------------------------
def test_harmonogram_header_lok254(parse, lok254):
    data = _data(parse, "HARMONOGRAM_PRAC", lok254)
    assert data["start"] == "2025-11-06"
    assert data["deadline"] == "2025-11-30"
    assert data["capacityPerDay"] == pytest.approx(2000.0)
    assert data["projectName"] is None            # label "Inwestycja:" is empty in this file


def test_harmonogram_project_name_noakowskiego(parse, noakowskiego):
    assert _data(parse, "HARMONOGRAM_PRAC", noakowskiego)["projectName"] == "Noakowskiego"


def test_harmonogram_categories_lok254(parse, lok254):
    cats = _data(parse, "HARMONOGRAM_PRAC", lok254)["categories"]
    assert [c["no"] for c in cats] == list(range(1, 14))
    first, glazing, extras = cats[0], cats[6], cats[11]
    assert first["name"] == "PRACE WSTĘPNE, DEMONTAŻE"
    assert first["contract"] == pytest.approx(719.862)
    assert first["changes"] == 0 and first["total"] == pytest.approx(719.862)
    assert first["progressValue"] == pytest.approx(720.06)
    assert (first["days"], first["start"], first["end"]) == (1, "2025-11-06", "2025-11-07")
    assert (glazing["days"], glazing["start"], glazing["end"]) == (10, "2025-11-13", "2025-11-23")
    assert extras["days"] == 0 and extras["start"] == extras["end"] == "2025-12-01"
    for cat in cats:
        assert cat["total"] == pytest.approx(cat["contract"] + cat["changes"], abs=MONEY)
        assert cat["start"] <= cat["end"]


def test_harmonogram_categories_noakowskiego(parse, noakowskiego):
    cats = _data(parse, "HARMONOGRAM_PRAC", noakowskiego)["categories"]
    assert len(cats) == 13
    assert cats[8]["days"] == 14 and cats[8]["end"] == "2025-12-12"


def test_harmonogram_gantt_absent_when_cells_are_only_filled(parse, lok254):
    # the sample marks days with a fill colour only, so there are no cached values to read
    assert "ganttDays" not in _data(parse, "HARMONOGRAM_PRAC", lok254)


def test_harmonogram_gantt_cells_are_returned_as_runs(parse, lok254, tmp_path):
    wb = openpyxl.load_workbook(lok254)
    ws = wb["Harmonogram prac"]
    for col in (12, 13, 15):                      # L, M, O in the first category row
        ws.cell(11, col).value = 1
    path = tmp_path / "gantt.xlsx"
    wb.save(path)
    gantt = _data(parse, "HARMONOGRAM_PRAC", str(path))["ganttDays"]
    first_day = ws.cell(10, 12).value.date()
    day = lambda n: (first_day + datetime.timedelta(days=n)).isoformat()  # noqa: E731
    assert gantt == [{"categoryNo": 1, "from": day(0), "to": day(1)},
                     {"categoryNo": 1, "from": day(3), "to": day(3)}]


def test_harmonogram_missing_header_gives_ok_false(parse, tmp_path):
    wb = openpyxl.Workbook()
    wb.active.title = "Harmonogram prac"
    wb.save(tmp_path / "h.xlsx")
    env = parse("HARMONOGRAM_PRAC", str(tmp_path / "h.xlsx"))
    assert env["ok"] is False and "anchorMissing" in _codes(env)


# ---- WORKERS ----------------------------------------------------------------------------------------
def _by_name(data):
    return {w["name"]: w for w in data["workers"]}


def test_workers_lok254_names_are_trimmed_and_matched(parse, lok254):
    data = _data(parse, "WORKERS", lok254)
    assert [w["name"] for w in data["workers"]] == [
        "Выцена", "маляр", "Женя электрик", "Павло", "Маляр разнорабочий",
        "Леша разнорабочий", "Дима", "Руслан"]
    assert data["namesWithoutSheet"] == []
    assert all(w["name"] == w["name"].strip() and w["sheet"] for w in data["workers"])


def test_workers_totals_and_lines_lok254(parse, lok254):
    painter = _by_name(_data(parse, "WORKERS", lok254))["маляр"]
    assert painter["total"] == pytest.approx(3720.0)
    assert len(painter["lines"]) == 11
    first = painter["lines"][0]
    assert (first["unit"], first["price"], first["qty"], first["sum"], first["row"]) == (
        "m2", 3.5, 39.4, pytest.approx(137.9), 3)


@pytest.mark.parametrize("fixture", ["lok254", "noakowskiego"])
def test_worker_lines_sum_to_sheet_total(parse, request, fixture):
    data = _data(parse, "WORKERS", request.getfixturevalue(fixture))
    for worker in data["workers"]:
        lines_sum = sum(line["sum"] or 0 for line in worker["lines"])
        if fixture == "lok254" and worker["name"] == "Руслан":
            # real sample quirk: the sheet total (976.5) leaves out the fuel line (sum only, 100)
            assert lines_sum == pytest.approx(worker["total"] + 100, abs=MONEY)
            assert worker["lines"][-1]["nameRu"] == "Топливо" and worker["lines"][-1]["qty"] is None
            continue
        assert lines_sum == pytest.approx(worker["total"], abs=MONEY), worker["name"]


def test_workers_noakowskiego_count_and_repeated_rows(parse, noakowskiego):
    data = _data(parse, "WORKERS", noakowskiego)
    assert len(data["workers"]) == 19
    assert data["namesWithoutSheet"] == []
    names = _by_name(data)
    assert {"Володя", "Володя 2", "Леша", "Леша 2"} <= set(names)      # similar names stay separate
    rows = [line["nameRu"] for line in names["Виталя"]["lines"]]
    assert rows.count("Шпатлевка х1 - Стены") == 2                      # repeated work rows are kept
    assert names["Виталя"]["total"] == pytest.approx(19298.5)


def test_worker_total_stored_as_text_and_error_price(parse, noakowskiego):
    env = parse("WORKERS", noakowskiego)
    volodya = _by_name(env["data"])["Володя 2"]
    assert volodya["total"] == pytest.approx(3560.2)                     # total cell holds text
    last = volodya["lines"][-1]
    assert last["price"] is None and last["sum"] is None and last["qty"] == 50.0
    assert "errorValue" in _codes(env)


def test_workers_names_without_sheet(parse, tmp_path):
    wb = openpyxl.Workbook()
    wb.active.title = "Lista pracowników"
    for i, name in enumerate(["Ivan ", "Petr", "Ghost  "], start=1):
        wb.active.cell(i, 1).value = name
    for title in ("Ivan", "Petr"):
        ws = wb.create_sheet(title)
        ws["D1"], ws["E1"] = "Итого:", 10
        for i, text in enumerate(["Наименование услуги", "Категория", "Цена", "Количество", "Сумма"], start=1):
            ws.cell(2, i).value = text
        ws.append(["Работа", "m2", 5, 2, 10])
    path = tmp_path / "w.xlsx"
    wb.save(path)
    env = parse("WORKERS", str(path))
    assert [w["name"] for w in env["data"]["workers"]] == ["Ivan", "Petr"]
    assert env["data"]["namesWithoutSheet"] == ["Ghost"]
    assert "workerSheetMissing" in _codes(env)


def test_workers_missing_list_sheet(parse, tmp_path):
    wb = openpyxl.Workbook()
    wb.active.title = "Other"
    wb.save(tmp_path / "o.xlsx")
    env = parse("WORKERS", str(tmp_path / "o.xlsx"))
    assert env["ok"] is False and "sheetMissing" in _codes(env)
