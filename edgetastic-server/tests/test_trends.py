"""Drive after drive. All drives here are SIMULATED."""
import numpy as np
import pytest
from fastapi.testclient import TestClient

from edgetastic import trends
from edgetastic.server import app
from edgetastic.storage import list_trips, load_trip_df
from edgetastic.trends import FEWEST, MEASURES, build_trends, judge

client = TestClient(app, base_url="http://127.0.0.1:8750")
BY_ID = {m.id: m for m in MEASURES}


def one(scenario: str) -> dict:
    trip = next(t for t in list_trips("synthetic") if scenario in t["source_filename"].lower())
    return trends.numbers(load_trip_df(trip["trip_id"]))


def test_slow_coolant_loss_is_found_and_nothing_else():
    told = client.get("/api/trends?partition=synthetic").json()
    assert told["is_simulated"] and len(told["drives"]) == 16
    assert {m["id"] for m in told["measures"] if m["state"] == "changed"} == {"head_over_coolant", "coolant_over_outside"}
    assert [f["place"] for f in told["findings"]] == ["Cylinder head, its water passages", "Coolant loop: thermostat, pump, radiator"]
    assert not told["unexplained"]


def test_a_healthy_car_gets_no_finding(monkeypatch):
    healthy = [(at, n) for at, n in trends._simulated()[:8]] * 2
    monkeypatch.setattr(trends, "_simulated", lambda: healthy)
    told = build_trends("synthetic")
    assert not told["findings"] and {m["state"] for m in told["measures"]} <= {"usual", "learning"}


@pytest.mark.parametrize("scenario, measure, way", [
    ("boost", "boost_short", 1), ("fuel_trim_drift", "trim", 1), ("charging", "volts", -1), ("slip", "slip", 1), ("thermostat", "warm_up", 1),
])
def test_each_simulated_fault_moves_its_reading(scenario, measure, way):
    usual, now = one("normal")[measure], one(scenario)[measure]
    assert way * (now - usual) > BY_ID[measure].least, (usual, now)


def test_one_odd_drive_is_no_change():
    m = BY_ID["volts"]
    calm = [14.1, 14.0, 14.1, 14.2, 14.1, 14.0, 14.1, 14.1]
    assert judge(m, calm)["state"] == "usual"
    assert judge(m, calm + [13.2])["state"] == "watch"
    assert judge(m, calm + [13.2, 14.1, 13.2])["state"] == "watch"
    assert judge(m, calm + [13.2, 13.1, 13.2])["state"] == "changed"
    assert judge(m, calm + [13.2, 15.0, 13.2])["state"] == "watch", "not on the same side"
    assert judge(m, calm[: FEWEST - 1])["state"] == "learning"
    assert judge(m, [None] * 20)["state"] == "learning"


def test_a_slow_change_does_not_hide_in_its_own_average():
    values = list(np.linspace(0, 12, 30))
    assert judge(BY_ID["trim"], values)["state"] == "changed"


def test_no_drives_is_said_and_not_filled_with_simulated_ones(monkeypatch):
    monkeypatch.setattr(trends, "list_trips", lambda partition: [])
    told = build_trends("actual")
    assert not told["has_data"] and not told["is_simulated"] and not told["findings"]
