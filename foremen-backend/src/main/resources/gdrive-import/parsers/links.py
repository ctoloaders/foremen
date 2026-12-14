"""Link extraction shared by the purchase parsers (materials, deliveries).

A cell may carry a link as a hyperlink object (the cell shows any text), as a URL in its text, or
both. The hyperlink target wins; URLs found in the text follow. Only http(s) URLs are returned.
Hosts are NOT validated here: the importer decides which hosts it may fetch (design B10).
"""

import re

import common

_URL = re.compile(r"https?://[^\s<>\"']+", re.IGNORECASE)
_TRAILING = ".,;:!?)]}"
MAX_LINKS = 5


def urls_in_text(text):
    """All http(s) URLs in a text, in order, without trailing punctuation."""
    if not isinstance(text, str):
        return []
    found = []
    for match in _URL.findall(text.replace("\u00a0", " ")):
        url = match.rstrip(_TRAILING)
        if url:
            found.append(url)
    return found


def strip_urls(text):
    """The text with URLs removed, collapsed and trimmed; None when nothing is left."""
    if not isinstance(text, str):
        return common.clean_text(text)
    return common.clean_text(_URL.sub(" ", text.replace("\u00a0", " ")))


def hyperlinks(wb, sheet_name):
    """{(row, col): url} of the http(s) hyperlinks of a sheet (found by normalized name)."""
    wanted = common.norm(sheet_name)
    result = {}
    for ws in wb.worksheets:
        if common.norm(ws.title) != wanted:
            continue
        for row in ws.iter_rows():
            for cell in row:
                link = cell.hyperlink
                target = getattr(link, "target", None) if link is not None else None
                if isinstance(target, str) and target.lower().startswith(("http://", "https://")):
                    result[(cell.row, cell.column)] = target.strip()
        break
    return result


def cell_links(links_map, row, col, value):
    """Ordered distinct links of one cell: hyperlink target first, then URLs of the cell text."""
    out = []
    target = links_map.get((row, col))
    if target:
        out.append(target)
    for url in urls_in_text(value):
        if url not in out:
            out.append(url)
    return out[:MAX_LINKS]
