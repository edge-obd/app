"""Reading FORScan and phone files."""
from __future__ import annotations

import pytest

from edgetastic.parsers import parse_forscan_or_logger_bytes


def test_forscan_semicolon_bom_and_bank2_ignored():
    csv_txt = "\ufeffTime (s);PCM.VSS (km/h);PCM.RPM (rpm);PCM.LTFT1 (%);PCM.LTFT2 (%)\n0;0;780;1.2;9.9\n1;32;1500;1.5;9.9\n2;64;1800;1.1;9.9\n"
    parsed = parse_forscan_or_logger_bytes(csv_txt.encode("utf-8"), "sample.csv", privacy_mode=True)
    assert "ltft1_pct" in parsed.detected_channels
    assert "ltft2_pct" not in parsed.detected_channels
    assert any("Bank 2" in w for w in parsed.warnings)
    assert parsed.df["speed_mph"].max() > 35.0


def test_forscan_utf16le():
    csv_txt = "Time (s),OBDII:RPM (rpm),OBDII:VSS (mph),PCM.ECT (°C)\n0,750,0,22\n2,800,10,25\n4,1400,25,30\n"
    raw = b"\xff\xfe" + csv_txt.encode("utf-16le")
    parsed = parse_forscan_or_logger_bytes(raw, "utf16.csv")
    assert parsed.df.shape[0] == 3
    assert "ect_c" in parsed.detected_channels


FORSCAN_US = (
    "Time(ms);RPM(1/min);VSS(MPH);ECT(°F);CHT(°F);TFT(°F);BARO(inHg);VPWR(V)\r\n"
    + "\r\n".join(f"{i * 35};800;30;185;{190 if i else '-'};180;29.5;14.1" for i in range(4))
)
