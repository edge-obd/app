"""The engine page. All drives here are SIMULATED."""
from __future__ import annotations

import gzip

import pytest
from fastapi.testclient import TestClient

from edgetastic.frames import measured_frame
from edgetastic.engine_view import misfires, series
from edgetastic.parsers import parse_forscan_or_logger_bytes
from edgetastic.server import app

client = TestClient(app, base_url="http://127.0.0.1")
HEAD = ("Time (s),RPM,MAP (kPa),VSS (km/h),RUNTIME (s),BARO (kPa),TCBP (kPa),LOAD_ABS (%),CHARGETEMP (°C),ACCEL_PEDAL (%),MISSES (count),"
        "MISSES_CYL1 (count),MISSES_CYL2 (count),MISSES_CYL3 (count),MISSES_CYL4 (count),MISFIRE_RPM (1/min)")


def app_drive() -> bytes:
    """300 s. Cylinder 3 has 2 misfires at 21 s, just after the start. Cylinder 2 has 1 at 151 s, under boost."""
    rows = [HEAD]
    for t in range(300):
        boost = 140 if 140 <= t < 160 else 100
        three, two = (2 if t >= 21 else 0), (1 if t >= 151 else 0)
        by = f"0,{two},{three},0" if t % 20 == 0 else ",,,"
        rows.append(f"{t},1500,{boost},60,{t + 1},100,{boost},50,{30 if t % 30 == 0 else ''},20,{two + three},{by},812")
    return "\n".join(rows).encode()


def test_misfires_come_with_cylinder_moment_and_condition():
    trip = parse_forscan_or_logger_bytes(app_drive(), "drive.csv")
    found = misfires(measured_frame(trip.df))
    assert [(e["t_s"], e["cylinder"], e["count"], e["state"]) for e in found["events"]] == [(21.0, 3, 2, "start"), (151.0, 2, 1, "boost")]
    assert found["turns"]["start"] == pytest.approx(60 * 25, rel=0.1) and found["turns"]["idle"] == 0
    # The running count of the app is not a count in each row, and MISFIRE_RPM is no count at all.
    assert trip.df["misfire_cnt"].sum() == 3 and trip.df["misfire_cnt"].max() == 2


def test_a_repeated_counter_is_not_a_new_reading():
    """The counter of cylinder 1 is read at 0 and 80 s and repeated between. The misfire was at 30 s."""
    rows = ["Time (s),RPM,MISSES (count),MISSES_CYL1 (count),MISSES_CYL2 (count),MISSES_CYL3 (count),MISSES_CYL4 (count),FRESHMASK (bits)"]
    for t in range(120):
        rows.append(f"{t},1500,{int(t >= 30)},{int(t >= 80)},0,0,0,{0b111111 if t in (0, 80) else 0b11}")
    df = measured_frame(parse_forscan_or_logger_bytes("\n".join(rows).encode(), "a.csv").df)
    assert [(e["t_s"], e["cylinder"]) for e in misfires(df)["events"]] == [(30.0, 1)]


def test_an_old_value_is_not_shown_as_the_present_one():
    df = measured_frame(parse_forscan_or_logger_bytes(b"Time (s),RPM,ECT (C)\n0,800,20\n3,,\n9,,\n100,900,\n200,900,\n", "a.csv").df)
    s = series(df)
    assert s["rpm"] == [800, 800, None, 900, 900]
    assert s["coolant"] == [20, 20, 20, 20, None]
    assert s["boost"] == [] and s["spark"] == []


def test_a_packed_trip_of_the_app_is_read_and_a_broken_one_refused():
    packed = gzip.compress(b'{"format":1,"app":"0","car":"edge","seconds":300,"rows":300}\n' + app_drive())
    trip = client.post("/api/trips/upload", files={"file": ("x.trip.gz", packed)}).json()
    assert trip["row_count"] == 300 and "misfire_cyl3" in trip["channels"]
    replay = client.get(f"/api/telemetry/replay?trip_id={trip['trip_id']}").json()
    assert len(replay["misfires"]) == 2 and len(replay["engine"]["rpm"]) == len(replay["times"])
    assert {21.0, 151.0} <= set(replay["times"])
    mine = next(d for d in client.get("/api/cylinders").json()["drives"] if d["trip_id"] == trip["trip_id"])
    assert mine["counts"]["start"] == [0, 0, 2, 0] and mine["counts"]["boost"] == [0, 1, 0, 0]
    assert client.post("/api/trips/upload", files={"file": ("y.trip.gz", packed[:-20])}).status_code == 400
    assert client.post("/api/trips/upload", files={"file": ("z.gz", b"nothing")}).status_code == 400


def test_drives_without_the_counters_say_so():
    assert client.get("/api/telemetry/replay?partition=synthetic").json()["misfires"] is None
    assert client.get("/api/cylinders?partition=synthetic").json()["drives"] == []
