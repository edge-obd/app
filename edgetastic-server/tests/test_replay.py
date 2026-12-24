"""What the replay may and may not say. The frames live in memory only."""
import json

import numpy as np
import pandas as pd
import pytest

from edgetastic.parsers import parse_forscan_or_logger_bytes
from edgetastic import telemetry_replay as replay


@pytest.fixture
def render(monkeypatch):
    def run(df):
        monkeypatch.setattr(replay, "list_trips", lambda p: [
            {"trip_id": "fixture", "source_filename": "fixture.csv", "partition": p, "row_count": len(df), "duration_s": 10, "distance_mi": 0}
        ] if p == "actual" else [])
        monkeypatch.setattr(replay, "load_trip_df", lambda _: df.copy())
        data = replay.build_telemetry_replay()
        json.dumps(data, allow_nan=False)
        return data
    return run


def test_missing_inputs(render):
    trip = parse_forscan_or_logger_bytes(
        b"Time,ECT,IAT,VPWR,CHT,LOAD,LTFT1\n0,99,30,14,nan,,5\n1,99,30,14,inf,,5\n2,99,30,14,-inf,,5", "partial.csv")
    d = render(trip.df)
    assert all(c["status"] == "insufficient_data" and "Clear" not in c["peak_evidence"]
               for c in d["compound_conditions"])
    assert all(s["status"] == "Not Monitored" for s in d["derived_signals"])
    assert all(c["status"] != "Normal" for c in d["cross_correlations"])
    assert not any(d["sensor_series"]["rpm"])
    assert not d["sensor_series"]["o2_b1"]
    assert not replay.build_telemetry_replay("fixture", "synthetic")["has_data"]


@pytest.mark.parametrize("hz", [1, 10])
@pytest.mark.parametrize("length", [2, 35, 70])
def test_duration_and_warm_start(render, hz, length):
    t = np.arange(0, 301 * hz) / hz
    d = render(pd.DataFrame(dict(t_s=t, ect_c=90., load_pct=30.,
                                 cht_c=np.where((t >= 121) & (t <= 121 + length), 102., 94.))))
    assert d["thermostat_open_s"] is None
    rule = d["compound_conditions"][0]
    assert rule["triggered"] == (length == 70)
    assert rule["duration_s"] == (70 if length == 70 else 0)
    if rule["triggered"]:
        assert d["times"][rule["first_idx"]] == 121


def test_dropouts_and_uneven_clock(render):
    # 50 s, a missing reading, 40 s, a pause in the log, then 61.4 s: only the last one was held.
    t = np.concatenate((np.arange(0, 91.), np.arange(120, 181.), [181.4]))
    df = pd.DataFrame(dict(t_s=t, ect_c=90., load_pct=40., cht_c=np.where(t == 50, np.nan, 103.)))
    c = render(df)["compound_conditions"][0]
    assert c["duration_s"] == 61.4 and c["first_t_s"] == 120
    df["load_pct"] = np.where(df.cht_c.isna(), 40., np.nan)
    assert render(df)["compound_conditions"][0]["status"] == "insufficient_data"


def test_parser_units_and_clock():
    rows = ["Time (ms);PCM.EOT (°F);VSS (km/h);TPMS_FL (kPa);Boost Desired (psi);Boost Actual (kPa);EQ_RAT2"]
    rows.extend(f"{t};212;80,4672;206,843;15;99;1" for t in [0, 100, 100, 90, 200])
    trip = parse_forscan_or_logger_bytes("\n".join(rows).encode("utf-16"), "log.csv")
    assert trip.df.t_s.tolist() == [0, .1, .2]
    assert trip.skipped_rows == 2
    assert "o2_lambda" not in trip.detected_channels
    assert trip.df.iloc[0][["oil_temp_c", "speed_mph", "tpms_fl_psi", "boost_des_kpa", "boost_act_kpa"]].tolist() == pytest.approx(
        [100, 50, 30, 103.421, 99], abs=.002)


def test_midnight():
    trip = parse_forscan_or_logger_bytes(b"Time,RPM\n23:59:59,700\n00:00:00,710\n00:00:01,720", "clock.csv")
    assert trip.duration_s == 2


def test_synthetic_rule_matrix():
    trips = replay.list_trips("synthetic")
    assert len(trips) == 14
    expected = {
        "gradual_coolant_loss": "head_steam_pocket",
        "thermostat_stuck_open": "thermostat_stuck_open_cond",
        "reduced_radiator_efficiency": "radiator_airflow_overheat",
        "transmission_slip": "tcc_slip_overheat",
        "charging_deterioration": "charging_sag_under_load",
        "boost_leak": "boost_leak_under_load",
        "fuel_trim_drift": "hpfp_lean_starvation",
        "intermittent_misfire": "knock_under_heat_load",
    }
    for trip in trips:
        d = replay.build_telemetry_replay(trip["trip_id"], "synthetic")
        json.dumps(d, allow_nan=False)
        label = trip["scenario_label"]
        hits = {c["id"] for c in d["compound_conditions"] if c["triggered"]}
        assert len(d["derived_signals"]) == 6 and len(d["compound_conditions"]) == 8
        if label in expected:
            assert expected[label] in hits
        else:
            assert not hits
        if label == "normal_operation":
            assert all(s["status"] == "Normal" for s in d["derived_signals"])


def test_invalid_frames(render):
    assert not render(pd.DataFrame())["has_data"]
    assert not render(pd.DataFrame({"t_s": [np.inf, np.nan]}))["has_data"]
    d = render(pd.DataFrame(dict(t_s=[0, 1, 1, .5, 2], rpm=[800, 800, 800, 800, 800],
                                 speed_mph=40., gear_act=[6, np.nan, 5, 5, 6], tcc_slip_rpm=[np.nan, 90, 40, 40, np.nan])))
    assert d["times"] == [0, 1, 2]


def test_no_inferred_airflow_or_single_trim_trigger(render):
    d = render(pd.DataFrame(dict(t_s=[0, 1, 2], ect_c=101., cht_c=105., load_pct=50.,
                                 stft1_pct=20., frp_act_kpa=3000., frp_cmd_kpa=4500.)))
    rules = {c["id"]: c for c in d["compound_conditions"]}
    for key in ("radiator_airflow_overheat", "hpfp_lean_starvation"):
        assert rules[key]["status"] == "insufficient_data"


def test_peak_before_rounding_and_no_load(render):
    d = render(pd.DataFrame(dict(t_s=[0, 1, 2], ect_c=90., cht_c=101.99,
                                 frp_cmd_kpa=4000., frp_act_kpa=4000.)))
    status = {s["id"]: s["status"] for s in d["derived_signals"]}
    assert status["cht_ect_spread"] == "Watch"
    assert status["hpfp_deficit"] == "Not Monitored"


@pytest.mark.parametrize("hz", [1, 10])
def test_thermostat_rate_invariance(render, hz):
    t = np.arange(150 * hz) / hz
    d = render(pd.DataFrame(dict(t_s=t, ect_c=np.minimum(20 + t * .6, 80), load_pct=35.)))
    assert d["thermostat_open_s"] == pytest.approx(102, abs=1)


def test_mixture_graph_only_for_drives_with_those_readings():
    from edgetastic.replay.channels import read_channels
    rows = "".join(f"{i};1.01;0.95;30;800\n" for i in range(5))
    trip = parse_forscan_or_logger_bytes(("Time (s);EQ_RAT11;EQRAT11_CMD;ACCEL_PEDAL (%);RPM\n" + rows).encode(), "x.csv")
    # The commanded ratio must never be stored as the measured one.
    assert trip.df.o2_lambda.iloc[0] == 1.01 and trip.df.lambda_cmd.iloc[0] == .95
    assert read_channels(trip.df).pedal[0] == 30
    assert read_channels(pd.DataFrame({"t_s": [0, 1]})).lambda_cmd is None
