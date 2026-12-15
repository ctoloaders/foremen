# -*- coding: utf-8 -*-
"""Static allowlist check of a generated parser script (FOR-05-04c, design B4).

`check_source(source, max_size)` returns ``{"ok": True}`` or
``{"ok": False, "reason": <code>, "detail": <name>}`` with reason one of
``tooLarge``, ``syntaxError``, ``forbiddenImport``, ``forbiddenCall``, ``forbiddenAttribute``.
"""
import ast

DEFAULT_MAX_SIZE = 200 * 1024

# `suma` is allowed because the seed script harmonogram_prac imports it.
ALLOWED_IMPORTS = frozenset(
    ["openpyxl", "re", "datetime", "decimal", "json", "math", "common", "headers", "links", "suma"]
)
FORBIDDEN_CALLS = frozenset(["eval", "exec", "compile", "__import__", "open"])
FORBIDDEN_NAMES = frozenset(["os", "sys", "subprocess"])
# `re.compile` is the regex API, not the builtin; it is the only attribute call exempted.
_SAFE_ATTRIBUTE_CALLS = frozenset([("re", "compile")])


def _import_allowed(module):
    if not module:
        return False
    top = module.split(".")[0]
    if top == "openpyxl":
        return True
    return module in ALLOWED_IMPORTS


def _fail(reason, detail=""):
    return {"ok": False, "reason": reason, "detail": detail}


def check_source(source, max_size=DEFAULT_MAX_SIZE):
    data = source.encode("utf-8", "surrogatepass") if isinstance(source, str) else source
    if len(data) > max_size:
        return _fail("tooLarge", str(len(data)))
    try:
        tree = ast.parse(data)
    except (SyntaxError, ValueError, RecursionError, MemoryError) as exc:
        return _fail("syntaxError", type(exc).__name__)

    for node in ast.walk(tree):
        if isinstance(node, ast.Import):
            for alias in node.names:
                if not _import_allowed(alias.name):
                    return _fail("forbiddenImport", alias.name)
        elif isinstance(node, ast.ImportFrom):
            if node.level or not _import_allowed(node.module):
                return _fail("forbiddenImport", ("." * node.level) + (node.module or ""))
        elif isinstance(node, ast.Call):
            func = node.func
            if isinstance(func, ast.Name) and func.id in FORBIDDEN_CALLS:
                return _fail("forbiddenCall", func.id)
            if isinstance(func, ast.Attribute) and func.attr in FORBIDDEN_CALLS:
                base = func.value.id if isinstance(func.value, ast.Name) else None
                if (base, func.attr) not in _SAFE_ATTRIBUTE_CALLS:
                    return _fail("forbiddenCall", func.attr)
        elif isinstance(node, ast.Attribute):
            if len(node.attr) > 4 and node.attr.startswith("__") and node.attr.endswith("__"):
                return _fail("forbiddenAttribute", node.attr)
        elif isinstance(node, ast.Name):
            if node.id in FORBIDDEN_NAMES:
                return _fail("forbiddenAttribute", node.id)
    return {"ok": True}
