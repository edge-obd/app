"""Where drives are kept. Nothing leaves this folder."""
import os
from pathlib import Path

HOME = Path(__file__).resolve().parents[1]
WEB = HOME / "web"
DATA = Path(os.environ.get("EDGETASTIC_DATA") or HOME / "data")
