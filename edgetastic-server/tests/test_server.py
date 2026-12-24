"""The local server, with SIMULATED drives."""
from __future__ import annotations

from fastapi.testclient import TestClient

from edgetastic.server import app

client = TestClient(app, base_url="http://127.0.0.1")



def test_telemetry_replay_normal_detects_thermostat_and_ags():
    resp = client.get("/api/telemetry/replay?partition=synthetic")
    assert resp.status_code == 200
    data = resp.json()
    assert data["has_data"] is True
    assert data["is_simulated"] is True
    assert len(data["sensors"]) == 20
    assert len(data["graphs"]) == 6
    assert len(data["cross_correlations"]) == 6
    assert len(data["non_sensorized_checks"]) == 3

    by_gid = {g["id"]: g for g in data["graphs"]}
    assert any(s["id"] == "aat" for s in by_gid["cooling_thermal"]["series"])
    for gid in ("drive_load_boost", "fuel_hpfp_evap", "ignition_knock_rpm", "transmission_6f35", "electrical_chassis"):
        assert any(s.get("axis") == "right" for s in by_gid[gid]["series"]), f"{gid} missing right Y-axis series"

    assert len(data["derived_signals"]) == 6
    for gid in ("cooling_thermal", "drive_load_boost", "fuel_hpfp_evap", "electrical_chassis"):
        assert any(s.get("provenance") == "DERIVED" for s in by_gid[gid]["series"]), f"{gid} missing DERIVED series"

    ev_ids = {e["id"] for e in data["events"]}
    assert "ags_closed_warmup" in ev_ids
    assert "thermostat_open" in ev_ids

    cool = data["effectiveness"]["cooling"]
    assert cool["thermostat_detected"] is True
    assert 72.0 <= cool["thermostat_crack_temp_c"] <= 87.0

    # Compound multi-sensor conditions: 8 rules, zero false positives on normal drive
    conds = data["compound_conditions"]
    assert len(conds) == 8
    triggered = [c for c in conds if c["triggered"]]
    assert len(triggered) == 0, f"Unexpected false positives on normal_operation: {[c['id'] for c in triggered]}"


def test_thermostat_stuck_open_and_gradual_coolant_loss_events():
    trips = client.get("/api/trips?partition=synthetic").json()["trips"]
    by_label = {t["scenario_label"]: t["trip_id"] for t in trips}

    stuck = client.get(f"/api/telemetry/replay?partition=synthetic&trip_id={by_label['thermostat_stuck_open']}").json()
    stuck_evs = {e["id"] for e in stuck["events"]}
    assert "thermostat_never_reached_target" in stuck_evs
    assert "thermostat_open" not in stuck_evs
    assert stuck["effectiveness"]["cooling"]["thermostat_detected"] is False
    stuck_cond = next(c for c in stuck["compound_conditions"] if c["id"] == "thermostat_stuck_open_cond")
    assert stuck_cond["triggered"] is True
    assert stuck_cond["first_idx"] is not None
    assert len(stuck_cond["active_indices"]) >= 2

    loss = client.get(f"/api/telemetry/replay?partition=synthetic&trip_id={by_label['gradual_coolant_loss']}").json()
    loss_evs = {e["id"] for e in loss["events"]}
    assert "cht_ect_divergence" in loss_evs
    assert loss["effectiveness"]["cooling"]["cht_ect_max_spread_c"] >= 12.0
    assert loss["effectiveness"]["cooling"]["rejection_tone"] in ("amber", "red")
    spread_sig = next(ds for ds in loss["derived_signals"] if ds["id"] == "cht_ect_spread")
    assert spread_sig["status"] == "Alert"
    assert spread_sig["peak_val"] >= 12.0
    head_cond = next(c for c in loss["compound_conditions"] if c["id"] == "head_steam_pocket")
    assert head_cond["triggered"] is True
    cool_graph = next(g for g in loss["graphs"] if g["id"] == "cooling_thermal")
    assert any(sp["tone"] == "red" and sp["label"] == "Low coolant?" for sp in cool_graph["actuator_spans"])


def test_compound_conditions_slip_boost_and_charging():
    trips = client.get("/api/trips?partition=synthetic").json()["trips"]
    by_label = {t["scenario_label"]: t["trip_id"] for t in trips}

    slip = client.get(f"/api/telemetry/replay?partition=synthetic&trip_id={by_label['transmission_slip']}").json()
    slip_cond = next(c for c in slip["compound_conditions"] if c["id"] == "tcc_slip_overheat")
    assert slip_cond["triggered"] is True
    tx_graph = next(g for g in slip["graphs"] if g["id"] == "transmission_6f35")
    assert any(sp["tone"] == "red" for sp in tx_graph["actuator_spans"])

    boost = client.get(f"/api/telemetry/replay?partition=synthetic&trip_id={by_label['boost_leak']}").json()
    boost_cond = next(c for c in boost["compound_conditions"] if c["id"] == "boost_leak_under_load")
    assert boost_cond["triggered"] is True
    boost_graph = next(g for g in boost["graphs"] if g["id"] == "drive_load_boost")
    assert any(sp["tone"] == "red" for sp in boost_graph["actuator_spans"])

    chg = client.get(f"/api/telemetry/replay?partition=synthetic&trip_id={by_label['charging_deterioration']}").json()
    chg_cond = next(c for c in chg["compound_conditions"] if c["id"] == "charging_sag_under_load")
    assert chg_cond["triggered"] is True
    el_graph = next(g for g in chg["graphs"] if g["id"] == "electrical_chassis")
    assert any(sp["tone"] == "red" for sp in el_graph["actuator_spans"])


def test_a_drive_is_kept_once_and_the_list_says_so():
    csv = b"Time (s),RPM,VSS (mph)\n0,800,0\n1,900,5\n2,1000,9\n"
    first = client.post("/api/trips/upload", files={"file": ("mine.csv", csv)}).json()
    again = client.post("/api/trips/upload", files={"file": ("other-name.csv", csv)}).json()
    assert again["trip_id"] == first["trip_id"] and again["already_there"]
    assert client.get("/api/trips").json()["trips"][0]["row_count"] == 3
    replay = client.get("/api/telemetry/replay").json()
    assert replay["has_data"] and not replay["is_simulated"]
    assert client.get("/api/telemetry/longitudinal").json()["has_data"]


def test_places_are_not_kept():
    from edgetastic.paths import DATA
    csv = b"seconds_elapsed,latitude,longitude,speed\n0,10.12345,20,0\n1,10.12346,20,3\n2,10.12347,20,6\n"
    trip = client.post("/api/trips/upload", files={"file": ("Location.csv", csv)}).json()
    assert trip["privacy_redacted"] and not list((DATA / "originals").glob(trip["trip_id"] + "*"))


def test_wrong_files_and_strange_names():
    assert client.post("/api/trips/upload", files={"file": ("a.csv", b"nothing here")}).status_code == 400
    kept = client.post("/api/trips/upload", files={"file": ("../../up.csv", b"Time,RPM\n0,1\n1,2\n2,3\n")}).json()
    assert kept["row_count"] == 3
    assert not client.get("/api/telemetry/replay?trip_id=../../x").json()["has_data"]
    assert client.get("/api/trips?partition=other").status_code == 422


def test_another_site_cannot_read_the_drives():
    assert client.get("/api/trips", headers={"host": "evil.example"}).status_code == 400


def test_nothing_in_the_program_can_reach_a_car():
    from pathlib import Path
    import edgetastic
    code = "\n".join(f.read_text(encoding="utf-8") for f in Path(edgetastic.__file__).parent.rglob("*.py"))
    for word in ("import serial", "pyserial", "import socket", "bluetooth", "ATZ", "ATSP"):
        assert word not in code
