"""Property 2 (FOR-05-04c): the static check accepts a source iff every import, call and
attribute it contains is allowed and it is within the size limit.

**Validates: Requirements 4.1, 4.2, 4.3, 4.4**
"""
from hypothesis import given, settings, strategies as st

import security_check as sc

# Statement vocabulary: (source line, violated reason or None).
ALLOWED = [
    "import re",
    "import json",
    "import openpyxl",
    "import openpyxl.utils",
    "from openpyxl.utils import get_column_letter",
    "from decimal import Decimal",
    "from datetime import date",
    "import math",
    "from common import norm",
    "x = re.compile('a+')",
    "y = len([1, 2])",
    "z = d.get('k').strip()",
    "w = Decimal('1.5') + 2",
]
DISALLOWED = [
    ("import os", "forbiddenImport"),
    ("import subprocess as sp", "forbiddenImport"),
    ("from sys import path", "forbiddenImport"),
    ("import socket", "forbiddenImport"),
    ("import openpyxl, os", "forbiddenImport"),
    ("from . import sibling", "forbiddenImport"),
    ("from json import *\nimport shutil", "forbiddenImport"),
    ("eval('1')", "forbiddenCall"),
    ("exec('x = 1')", "forbiddenCall"),
    ("compile('1', 'f', 'exec')", "forbiddenCall"),
    ("__import__('o' + 's')", "forbiddenCall"),
    ("fh = open('f')", "forbiddenCall"),
    ("common.open('f')", "forbiddenCall"),
    ("x = ().__class__", "forbiddenAttribute"),
    ("x = f.__dict__", "forbiddenAttribute"),
    ("x = a.__globals__['k']", "forbiddenAttribute"),
    ("y = sys", "forbiddenAttribute"),
    ("z = subprocess", "forbiddenAttribute"),
]
DISALLOWED_REASONS = {src: reason for src, reason in DISALLOWED}


def _indent(text, prefix):
    return "\n".join(prefix + line for line in text.split("\n"))


def _wrap(kind, body):
    inner = _indent(body, "    ")
    if kind == "def":
        return "def f():\n" + inner
    if kind == "if":
        return "if True:\n" + inner + "\nelse:\n    pass"
    if kind == "for":
        return "for i in []:\n" + inner
    if kind == "try":
        return "try:\n" + inner + "\nexcept Exception:\n    pass"
    if kind == "class":
        return "class C:\n" + inner
    return body


statements = st.one_of(
    st.sampled_from(ALLOWED).map(lambda s: (s, None)),
    st.sampled_from(DISALLOWED),
)


@st.composite
def sources(draw):
    stmts = draw(st.lists(statements, min_size=0, max_size=8))
    blocks = []
    for src, reason in stmts:
        for kind in draw(st.lists(st.sampled_from(["def", "if", "for", "try", "class"]), max_size=3)):
            src = _wrap(kind, src)
        blocks.append((src, reason))
    text = "\n".join(b[0] for b in blocks) + "\n"
    reasons = {b[1] for b in blocks if b[1]}
    return text, reasons


@settings(max_examples=200, deadline=None)
@given(sources(), st.data())
def test_accepts_iff_all_allowed_and_within_size(case, data):
    text, reasons = case
    size = len(text.encode("utf-8"))
    max_size = data.draw(st.sampled_from([size, size + 1, size + 500, sc.DEFAULT_MAX_SIZE]))
    res = sc.check_source(text, max_size)
    assert res == {"ok": True} if not reasons else res["ok"] is False
    if reasons:
        assert res["reason"] in reasons
        assert res["detail"]


@settings(max_examples=100, deadline=None)
@given(sources())
def test_size_limit_boundary(case):
    text, reasons = case
    size = len(text.encode("utf-8"))
    # exactly at the limit is within it; one byte under rejects as tooLarge regardless of content
    at_limit = sc.check_source(text, size)
    assert at_limit["ok"] is (not reasons)
    over = sc.check_source(text, size - 1)
    assert over["ok"] is False and over["reason"] == "tooLarge"


@settings(max_examples=100, deadline=None)
@given(st.sampled_from(ALLOWED), st.sampled_from(DISALLOWED))
def test_single_violation_names_specific_rule(ok_stmt, bad):
    src, reason = bad
    res = sc.check_source(ok_stmt + "\n" + src + "\n")
    assert res["ok"] is False and res["reason"] == reason
