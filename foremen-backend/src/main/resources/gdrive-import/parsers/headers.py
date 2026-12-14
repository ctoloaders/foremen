"""Polish / Russian header aliases of the import parsers (design D3).

All aliases are already normalized (see common.norm): lower case, no diacritics.
This is the only place with header text; parsers refer to the keys.
"""

from common import norm


def _n(*items):
    return [norm(i) for i in items]


# --- Wymiary: metric labels in column A -> metric key --------------------------------------------
WYMIARY_METRICS = {
    "floorArea": _n("Pow podloga", "Powierzchnia podlogi", "Площадь пола"),
    "wallArea": _n("Pow sciany", "Powierzchnia scian", "Площадь стен"),
    "perimeter": _n("Obwód / obrys", "Obwod", "Периметр"),
    "doorCount": _n("Drzwi ilość", "Drzwi ilosc", "Двери количество"),
    "doorHeight": _n("Drzwi wysokość", "Двери высота"),
    "doorWidth": _n("Drzwi szerokość", "Двери ширина"),
    "doorArea": _n("Drzwi powerzchnia", "Drzwi powierzchnia", "Двери площадь"),
    "missingWall": _n("Brak ściany", "Нет стены"),
    "missingFinish": _n("Brak wykończenia", "Нет отделки"),
    "windowHeight": _n("Okno wysokość", "Окно высота"),
    "windowWidth": _n("Okno szerokość", "Окно ширина"),
    "windowArea": _n("Okno powerzchnia", "Okno powierzchnia", "Окно площадь"),
    "innerCorners": _n("Kąty wewnętrzne", "Внутренние углы"),
    "ceilingHeight": _n("Wysokość", "Высота потолка", "Высота"),
}
WYMIARY_SUM = _n("sum", "suma", "razem", "итого", "сумма")
WYMIARY_AUTO = _n("auto")

# --- Suma -----------------------------------------------------------------------------------------
SUMA_NETTO = _n("netto", "нетто")
SUMA_BRUTTO = _n("brutto", "брутто")
SUMA_TOTAL = _n("suma", "razem", "итого", "сумма")
SUMA_VERSION = _n("wersja", "версия")
SUMA_DATE = _n("data", "дата")
SUMA_VALID = _n("waznosc", "ważność", "действительно до")
SUMA_PROJECT_PREFIX = _n("inwestycja", "объект")

# --- Oferta: header row aliases (keys may repeat; parser uses the n-th occurrence) ----------------
OFERTA = {
    "lp": _n("lp", "l.p.", "№"),
    "namePl": _n("zakres"),
    "nameRu": _n("перечень работ", "наименование работ"),
    "qty": _n("ilosc", "количество"),
    "unit": _n("jm", "j.m.", "ед. изм.", "ед"),
    "price": _n("cena", "цена"),
    "value": _n("wartosc", "стоимость"),
    "comment": _n("komentarz", "комментарий"),
    "changeQty": _n("zmiana +/-", "zmiana", "изменение"),
    "changePrice": _n("cena dop"),
    "finalQty": _n("final", "финал"),
    "progressQty": _n("progres", "прогресс"),
    "progressPct": _n("%"),
    "progressValue": _n("wart progres"),
    "packageStart": _n("pakiet start"),
    "material1": _n("material 1"),
}
OFERTA_MIN_HITS = 4
OFERTA_PROJECT_PREFIX = SUMA_PROJECT_PREFIX
# --- Dodatkowe (task 3.2): annex blocks of five columns: qty, unit, price, value, spacer/comment ----
DODATKOWE_LABEL = _n("aneks")                       # row 1 cell starts with "ANEKS <n> z dnia"
DODATKOWE_HEADER = {
    "lp": _n("lp"),
    "namePl": _n("zakres"),
    "nameRu": _n("перечень работ"),
}
DODATKOWE_BLOCK = {
    "qty": _n("ilosc", "количество"),
    "unit": _n("jm", "em", "j.m.", "ед. изм."),
    "price": _n("cena", "cena dop", "цена"),
    "value": _n("wartosc", "стоимость"),
}
# --- Harmonogram prac (task 3.2) -----------------------------------------------------------------
HARM_START = _n("start")
HARM_DEADLINE = _n("deadline")
HARM_CAPACITY = _n("sila przerobowa, zl/dzien", "sila przerobowa")
HARM_CONTRACT = _n("kontrakt")
HARM_CHANGES = _n("zmiany")
HARM_TOTAL = _n("calosc")
HARM_PROGRESS = _n("zaawansowanie")
HARM_DAYS = _n("dni na wykonanie")
HARM_START_COL = _n("start")
HARM_END_COL = _n("end", "koniec")
# --- Lista pracowników and worker sheets (task 3.2) ------------------------------------------------
WORKERS_SHEET = "Lista pracowników"
WORKER_HEADER = {
    "nameRu": _n("наименование услуги", "перечень работ"),
    "unit": _n("категория", "ед. изм.", "jm"),
    "price": _n("цена", "cena"),
    "qty": _n("количество", "ilosc"),
    "sum": _n("сумма", "wartosc"),
}
WORKER_TOTAL = _n("итого:", "итого", "razem")


# --- Mat. budowlane / Mat. wykończeniowe (task 3.3) -----------------------------------------------
MATERIALS = {
    "date": _n("Data", "Дата"),
    "shop": _n("Sklep / Magazyn", "Sklep", "Магазин"),
    "description": _n("Opis", "Описание"),
    "purchaseGross": _n("Zakup Brutto", "Wart. brutto"),
    "purchaseVat": _n("Zakup VAT"),
    "net": _n("Netto", "Wartość Netto"),
    "saleVat": _n("Sprzedaż VAT", "VAT, %"),
    "saleGross": _n("Sprzedaż Brutto", "Wartość Brutto"),
    "comment": _n("Komentarz", "Комментарий"),
}
MATERIALS_MIN_HITS = 5
MATERIALS_SUM_LABELS = _n("Suma Brutto", "Suma", "Sum", "Razem", "Итого")

# --- Rozliczenie (task 3.3) -------------------------------------------------------------------------
ROZLICZENIE_COLUMNS = {
    "contract": _n("Umowa", "Договор"),
    "changes": _n("Zmiany", "Изменения"),
    "build": _n("Mat. bud", "Mat. bud.", "Mat. budowlane"),
    "finish": _n("Mat. wyk", "Mat. wyk.", "Mat. wykończeniowe"),
    "total": _n("Suma", "Razem", "Итого"),
}
ROZLICZENIE_VALUES = _n("Wartości", "Wartosci")
ROZLICZENIE_SETTLED = _n("Rozliczone")
ROZLICZENIE_REMAINING = _n("Pozostało", "Pozostalo")
ROZLICZENIE_PAYMENTS = _n("PŁATNOŚCI", "Platnosci")
ROZLICZENIE_PAYMENT_COLUMNS = {
    "paid": _n("Zapłacone", "Zaplacone", "Оплачено"),
    "issueDate": _n("Data wystawienia", "Дата выставления"),
    "plan": _n("Plan"),
    "comment": _n("Komentarz", "Комментарий"),
}
# Text that marks the rows after it as outside the project contract (furniture, other contracts).
ROZLICZENIE_OTHER_CONTRACT = _n("umowa netto", "мебель", "meble")
ROZLICZENIE_EUR = ("euro", "eur", "евро", "€")   # token prefixes (tuple for str.startswith)

# --- Harmonogram dostaw (task 3.3): two header rows, the second one holds the Russian titles ---------
DOSTAW = {
    "orderDate": _n("Data zamówienia", "Дата заказа"),
    "orderRef": _n("Zamówienie", "Zamowienie", "Заказ"),
    "location": _n("Lokalizacja", "Локализация"),
    "category": _n("Kategorja", "Kategoria", "Категория"),
    "product": _n("Produkt", "Товар"),
    "productRu": _n("Продукт"),
    "deliveryTerm": _n("Termin dostawy na budowę", "Dostawa", "Срок доставки"),
    "status": _n("Status", "Статус"),
    "model": _n("Model", "Модель"),
    "qty": _n("Ilość", "Кол-во"),
    "grossPrice23": _n("Cena brutto 23%", "cena bruto 23"),
    "netPrice": _n("Cena netto", "cena neto"),
    "grossPrice8": _n("Cena brutto 8%", "cena bruto 8"),
    "value": _n("Wartosc brutto 8%", "wartość"),
    "link": _n("Link", "Ссылка"),
    "comment": _n("Komentarz", "Комментарий"),
    "proFormaStatus": _n("Status pro forma"),
}
DOSTAW_MIN_HITS = 5
DOSTAW_SUM_LABELS = _n("sum", "suma", "razem", "итого")
# Russian-only titles of the second header row (to detect that the row is a header, not data).
DOSTAW_RU_TITLES = _n("Модель", "Кол-во", "Ссылка", "Комментарий", "Статус", "Локализация",
                      "Категория", "Товар", "Срок доставки")
