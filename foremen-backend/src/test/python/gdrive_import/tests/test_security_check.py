import glob
import json
import os
import subprocess
import sys

import pytest

import security_check as sc
from conftest import PARSERS

SEEDS = [p for p in glob.glob(os.path.join(PARSERS, "*.py"))
         if os.path.basename(p) not in ("run.py", "check.py", "security_check.py", "common.py")]  # common.py is the shared library, not a generated candidate


@pytest.mark.parametrize("path", SEEDS, ids=os.path.basename)
def test_seed_scripts_pass(path):
    with open(path, encoding="utf-8") as fh:
        assert sc.check_source(fh.read()) == {"ok": True}


@pytest.mark.parametrize("src,reason,detail", [
    ("import os\n", "forbiddenImport", "os"),
    ("from subprocess import run\n", "forbiddenImport", "subprocess"),
    ("from . import x\n", "forbiddenImport", "."),
    ("eval('1')\n", "forbiddenCall", "eval"),
    ("x = open('f')\n", "forbiddenCall", "open"),
    ("common.open('f')\n", "forbiddenCall", "open"),
    ("__import__('os')\n", "forbiddenCall", "__import__"),
    ("x = ().__class__\n", "forbiddenAttribute", "__class__"),
    ("x = sys\n", "forbiddenAttribute", "sys"),
    ("def f(:\n", "syntaxError", "SyntaxError"),
])
def test_forbidden(src, reason, detail):
    res = sc.check_source(src)
    assert res["ok"] is False and res["reason"] == reason and res["detail"] == detail


def test_allowed_and_re_compile():
    assert sc.check_source("import re\nimport openpyxl.utils\nfrom decimal import Decimal\nre.compile('a')\n") == {"ok": True}


def test_too_large():
    assert sc.check_source("x = 1\n", max_size=3)["reason"] == "tooLarge"


def test_check_py_entry_point(tmp_path):
    src = tmp_path / "cand.py"
    src.write_text("import os\n", encoding="utf-8")
    out = subprocess.run([sys.executable, os.path.join(PARSERS, "check.py"), "--source", str(src)],
                         capture_output=True, text=True, check=True).stdout
    assert json.loads(out)["reason"] == "forbiddenImport"
    src.write_text("import re\n", encoding="utf-8")
    out = subprocess.run([sys.executable, os.path.join(PARSERS, "check.py"), "--source", str(src)],
                         capture_output=True, text=True, check=True).stdout
    assert json.loads(out) == {"ok": True}
