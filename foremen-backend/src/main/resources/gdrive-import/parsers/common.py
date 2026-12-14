"""Shared helpers of the Google Drive import parsers (FOR-05-04b, design B3).

Rules (see design B3):
* workbooks are read with cached values only (data_only=True), formulas are never evaluated;
* numbers accept numeric cells and strings with a comma decimal, thousands spaces and NBSP;
  error values (#N/A, #VALUE!) and free text (e.g. "хз") become None plus a diagnostic;
* dates accept datetime cells and dd.mm.yyyy / ISO strings and are emitted as ISO dates;
* text is trimmed, NBSP and repeated spaces are collapsed, at most 2000 characters;
* columns are found by header text; every record keeps its 1-based sheet row.
"""

import datetime as _dt
import re
import unicodedata

from openpyxl.utils import get_column_letter

CONTRACT_VERSION = 1
MAX_TEXT = 2000

_SPECIAL = {"ł": "l", "Ł": "L", "ø": "o", "đ": "d", "ß": "ss"}
_SPACES = re.compile(r"\s+")
_NUMBER = re.compile(r"^[+-]?(\d+([.,]\d*)?|[.,]\d+)$")
_DATE_DMY = re.compile(r"^(\d{1,2})[./](\d{1,2})[./](\d{4})$")
_DATE_ISO = re.compile(r"^(\d{4})-(\d{2})-(\d{2})")


def norm(value):
    """Lower case, no diacritics, NBSP and repeated spaces collapsed, trimmed."""
    if value is None:
        return ""
    text = str(value).replace("\u00a0", " ")
    text = "".join(_SPECIAL.get(ch, ch) for ch in text)
    text = unicodedata.normalize("NFKD", text)
    text = "".join(ch for ch in text if not unicodedata.combining(ch))
    return _SPACES.sub(" ", text).strip().lower()


def clean_text(value):
    """Trimmed text with NBSP and double spaces collapsed; None when empty."""
    if value is None or isinstance(value, bool):
        return None
    if isinstance(value, float) and value.is_integer():
        value = int(value)
    text = _SPACES.sub(" ", str(value).replace("\u00a0", " ")).strip()
    if not text:
        return None
    return text[:MAX_TEXT]


def is_blank(value):
    return value is None or (isinstance(value, str) and not value.strip().replace("\u00a0", ""))


def col_letter(col):
    return get_column_letter(col)


class Ctx:
    """Diagnostics collector bound to one sheet at a time."""

    def __init__(self):
        self.diagnostics = []
        self.sheet = None

    def diag(self, code, cell=None, detail=None, sheet=None):
        entry = {"code": code, "sheet": sheet or self.sheet}
        if cell is not None:
            entry["cell"] = cell
        if detail is not None:
            entry["detail"] = detail
        self.diagnostics.append(entry)

    def num(self, value, cell=None):
        """Parse a number; None for empty cells; None plus a diagnostic for bad values."""
        if value is None or isinstance(value, bool):
            return None
        if isinstance(value, (int, float)):
            return round(float(value), 10)
        if isinstance(value, str):
            text = value.replace("\u00a0", "").replace(" ", "").strip()
            if not text:
                return None
            if text.startswith("#"):
                self.diag("errorValue", cell, text)
                return None
            if _NUMBER.match(text):
                return round(float(text.replace(",", ".")), 10)
            self.diag("notANumber", cell, clean_text(value))
            return None
        self.diag("notANumber", cell, type(value).__name__)
        return None

    def date(self, value, cell=None):
        """Parse a date into an ISO string; None for empty cells."""
        if value is None or isinstance(value, bool):
            return None
        if isinstance(value, _dt.datetime):
            return value.date().isoformat()
        if isinstance(value, _dt.date):
            return value.isoformat()
        if isinstance(value, str):
            text = value.strip()
            if not text:
                return None
            m = _DATE_DMY.match(text)
            if m:
                try:
                    return _dt.date(int(m.group(3)), int(m.group(2)), int(m.group(1))).isoformat()
                except ValueError:
                    pass
            m = _DATE_ISO.match(text)
            if m:
                try:
                    return _dt.date(int(m.group(1)), int(m.group(2)), int(m.group(3))).isoformat()
                except ValueError:
                    pass
        self.diag("notADate", cell, clean_text(value))
        return None


class Sheet:
    """Cached-value snapshot of one worksheet with 1-based access."""

    def __init__(self, ws):
        self.name = ws.title
        self.state = ws.sheet_state
        self.rows = [list(r) for r in ws.iter_rows(values_only=True)]
        self.max_row = len(self.rows)
        self.max_col = max((len(r) for r in self.rows), default=0)

    def get(self, row, col):
        if row < 1 or col < 1 or row > self.max_row:
            return None
        r = self.rows[row - 1]
        return r[col - 1] if col <= len(r) else None

    def ref(self, row, col):
        return "%s%d" % (get_column_letter(col), row)

    def row_has_data(self, row, first_col=1, last_col=None):
        last_col = last_col or self.max_col
        return any(not is_blank(self.get(row, c)) for c in range(first_col, last_col + 1))


def open_sheet(wb, name):
    """Find a sheet by name (case, spaces and diacritics insensitive). None when absent."""
    wanted = norm(name)
    for ws in wb.worksheets:
        if norm(ws.title) == wanted:
            return Sheet(ws)
    return None


def find_header_row(sheet, groups, min_hits, first_row=1, last_row=5):
    """First row in [first_row, last_row] holding at least `min_hits` of the alias groups.

    `groups` maps a key to a list of normalized aliases. Returns (row, {key: [cols]}) or (None, {}).
    """
    for r in range(first_row, min(last_row, sheet.max_row) + 1):
        found = {}
        for c in range(1, sheet.max_col + 1):
            text = norm(sheet.get(r, c))
            if not text:
                continue
            for key, aliases in groups.items():
                if text in aliases:
                    found.setdefault(key, []).append(c)
        if len(found) >= min_hits:
            return r, found
    return None, {}


def find_label(sheet, aliases, first_row=1, last_row=15):
    """Locate a cell whose normalized text equals one of the aliases. Returns (row, col) or None."""
    for r in range(first_row, min(last_row, sheet.max_row) + 1):
        for c in range(1, sheet.max_col + 1):
            if norm(sheet.get(r, c)) in aliases:
                return r, c
    return None


def value_near(sheet, row, col):
    """Value next to a label: the left neighbour when filled, otherwise the right one."""
    left = sheet.get(row, col - 1) if col > 1 else None
    if not is_blank(left):
        return left, sheet.ref(row, col - 1)
    right = sheet.get(row, col + 1)
    if not is_blank(right):
        return right, sheet.ref(row, col + 1)
    return None, None


def assign_room_names(ctx, sheet, header_row, cols):
    """Unique room names for header cells of room columns.

    * blank leading/trailing header columns are dropped (spacers);
    * a numeric or blank header gets the generated name "Room <ordinal>" (diagnostic headerFallback);
    * a repeated name gets the suffix " 2", " 3" ... (diagnostic duplicateRoomName).

    The ordinal is the position among the room columns, so the same room gets the same generated
    name in `Wymiary` and in `Oferta`. Returns [{name, rawName, column, columnIndex, ordinal}].
    """
    cols = list(cols)
    while cols and is_blank(sheet.get(header_row, cols[0])):
        cols.pop(0)
    while cols and is_blank(sheet.get(header_row, cols[-1])):
        cols.pop()
    result = []
    used = set()
    for ordinal, c in enumerate(cols, start=1):
        raw = sheet.get(header_row, c)
        cell = sheet.ref(header_row, c)
        if isinstance(raw, (int, float)) and not isinstance(raw, bool):
            name = "Room %d" % ordinal
            ctx.diag("headerFallback", cell, "numeric header")
        elif is_blank(raw):
            name = "Room %d" % ordinal
            ctx.diag("headerFallback", cell, "empty header")
        else:
            name = clean_text(raw)
        base = name
        suffix = 2
        while norm(name) in used:
            name = "%s %d" % (base, suffix)
            suffix += 1
        if name != base:
            ctx.diag("duplicateRoomName", cell, base)
        used.add(norm(name))
        result.append({"name": name, "rawName": clean_text(raw) if not isinstance(raw, (int, float)) else None,
                       "column": col_letter(c), "columnIndex": c, "ordinal": ordinal})
    return result


def envelope(group, data, diagnostics):
    """The common envelope of design B3. `data` None means the anchors were not found (ok=false)."""
    out = {"group": group, "version": CONTRACT_VERSION, "ok": data is not None}
    if data is not None:
        out["data"] = data
    out["diagnostics"] = diagnostics
    return out
