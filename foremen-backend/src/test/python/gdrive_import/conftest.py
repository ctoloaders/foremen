import os
import sys

import pytest

HERE = os.path.dirname(os.path.abspath(__file__))
PARSERS = os.path.abspath(os.path.join(HERE, "..", "..", "..", "main", "resources", "gdrive-import", "parsers"))
sys.path.insert(0, PARSERS)

import run as parser_run  # noqa: E402


@pytest.fixture(scope="session")
def fixtures_dir():
    path = os.path.join(HERE, "fixtures")
    if not os.path.exists(os.path.join(path, "lok254.xlsx")):
        sys.path.insert(0, os.path.join(HERE, "tools"))
        import make_fixtures
        assert make_fixtures.main() == 0
    return path


@pytest.fixture(scope="session")
def lok254(fixtures_dir):
    return os.path.join(fixtures_dir, "lok254.xlsx")


@pytest.fixture(scope="session")
def noakowskiego(fixtures_dir):
    return os.path.join(fixtures_dir, "noakowskiego.xlsx")


@pytest.fixture
def parse():
    """parse(group, path) -> envelope dict."""
    return parser_run.run
