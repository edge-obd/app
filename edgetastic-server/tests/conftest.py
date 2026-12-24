"""Tests use a data folder of their own, filled with the SIMULATED drives. Your drives are never touched."""
import os
import sys
import tempfile
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
_folder = tempfile.TemporaryDirectory(prefix="edgetastic-test-")
os.environ["EDGETASTIC_DATA"] = _folder.name


@pytest.fixture(scope="session", autouse=True)
def simulated_drives():
    from edgetastic.synthetic import make_simulated_drives
    make_simulated_drives()
