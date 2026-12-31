"""Public entry point for read-only Replay Studio payloads."""
from __future__ import annotations

import os
from typing import Any

from .storage import list_trips, load_trip_df
from .engine_view import misfires, series
from .frames import measured_frame
from .replay.channels import read_channels
from .replay.conditions import evaluate
from .replay.derived import derive
from .replay.display import display_frames
from .replay.events import detect_events
from .replay.graphs import build_graphs
from .replay.metrics import summarize
from .replay.samples import _to_list
from .replay.sensors import SILHOUETTE_SENSORS

# Where the thermostat should begin to open. Set your own if yours is another one.
THERMOSTAT_OPENS_C = float(os.environ.get("EDGETASTIC_THERMOSTAT_C") or 89.0)
SIMULATED_OPENS_C = 82.0  # Built into the simulated drives.

__all__ = ["build_telemetry_replay", "SILHOUETTE_SENSORS"]


def build_telemetry_replay(trip_id: str | None = None, partition: str = "actual") -> dict[str, Any]:
    """Assemble full silhouette, event timeline, synchronized multi-series graphs, effectiveness & cross-correlations."""
    actual_trips = list_trips("actual")
    sample_trips = list_trips("synthetic")
    expected_crack_c = SIMULATED_OPENS_C if partition == "synthetic" else THERMOSTAT_OPENS_C

    target_trip: dict[str, Any] | None = None
    pool = {"actual": actual_trips, "synthetic": sample_trips}.get(partition, [])
    if trip_id:
        for tr in pool:
            if tr["trip_id"] == trip_id:
                target_trip = tr
                break
    elif pool:
        if partition == "synthetic":
            target_trip = next((tr for tr in pool if tr.get("scenario_label") == "normal_operation"), pool[0])
        else:
            target_trip = pool[0]

    df = load_trip_df(target_trip["trip_id"]) if target_trip is not None else None
    if df is not None:
        df = measured_frame(df)
    if target_trip is None or df is None or df.empty or "t_s" not in df:
        return {
            "has_data": False,
            "partition": partition,
            "trip": target_trip,
            "actual_trips": actual_trips,
            "sample_trips": sample_trips,
            "sensors": SILHOUETTE_SENSORS,
            "expected_crack_temp_c": expected_crack_c,
            "events": [],
            "graphs": [],
            "derived_signals": [],
            "compound_conditions": [],
            "effectiveness": None,
            "cross_correlations": [],
        }

    ch = read_channels(df)
    events, stat_open_s, stat_crack_c = detect_events(ch)
    metrics = summarize(ch, expected_crack_c, stat_open_s, stat_crack_c)
    derived = derive(ch)
    compound_conditions, spans = evaluate(ch, derived)
    graphs = build_graphs(ch, derived, metrics, events, spans, expected_crack_c)
    times_list = _to_list(ch.t, 3)

    # Per-frame values for all 20 silhouette sensors
    sensor_series: dict[str, list[float | None]] = {
        "ags": _to_list(ch.ags, 0),
        "fan": _to_list(ch.fan, 0),
        "ect": _to_list(ch.ect, 1),
        "cht": _to_list(ch.cht, 1) if ch.cht is not None else [],
        "iat": _to_list(ch.iat, 1) if ch.iat is not None else [],
        "aat": _to_list(ch.aat, 1) if ch.aat is not None else [],
        "load": _to_list(ch.load, 0),
        "vss": _to_list(ch.spd, 0),
        "rpm": _to_list(ch.rpm, 0),
        "boost": _to_list(ch.boost_act_psi, 1) if ch.boost_act_psi is not None else [],
        "hpfp": _to_list(ch.frp_act_psi, 0) if ch.frp_act_psi is not None else [],
        "knock": _to_list(ch.knock_ret, 1) if ch.knock_ret is not None else [],
        "o2_b1": _to_list(ch.fuel_trim_sum, 1) if ch.fuel_trim_sum is not None else [],
        "evap": _to_list(ch.evap_purge, 0) if ch.evap_purge is not None else [],
        "gear": _to_list(ch.gear, 0) if ch.gear is not None else [],
        "tft": _to_list(ch.tft, 1) if ch.tft is not None else [],
        "vpwr": _to_list(ch.vpwr, 2) if ch.vpwr is not None else [],
        "cat": _to_list(ch.misfire, 0) if ch.misfire is not None else [],
        "tpms": _to_list(ch.tpms_min, 1) if ch.tpms_min is not None else [],
        "wss": _to_list(ch.wss_spread, 1) if ch.wss_spread is not None else [],
    }

    non_sensorized_checks = [
        {
            "id": "oil_pressure_switch",
            "title": "Engine Oil Pressure (Analog)",
            "status": "Switch Only",
            "why": "The 2017 Edge 2.0L EcoBoost uses a binary low-pressure dummy switch: no live pressure PID exists. Check dipstick level & oil life in the dash menu.",
        },
        {
            "id": "degas_level",
            "title": "Degas Coolant Level (TSB 19-2346)",
            "status": "Visual Check",
            "why": "No electronic coolant-level sensor inside the reservoir. Mark the cold MIN/MAX line weekly on level ground.",
        },
        {
            "id": "brake_pad_thickness",
            "title": "Brake Pad Thickness",
            "status": "Physical Check",
            "why": "No electronic pad-wear wire sensors on 2017 Edge SEL. Inspect rear inner/outer pads (replace ≤3 mm).",
        },
    ]

    return display_frames({
        "has_data": True,
        "partition": target_trip.get("partition", partition),
        "is_simulated": target_trip.get("partition", partition) == "synthetic",
        "trip": target_trip,
        "actual_trips": actual_trips,
        "sample_trips": sample_trips,
        "times": times_list,
        "phases": metrics.phases,
        "speed_mph": _to_list(ch.spd, 1),
        "rpm": _to_list(ch.rpm, 0),
        "load_pct": _to_list(ch.load, 1),
        "tcc_slip_rpm": _to_list(ch.tcc_slip, 0) if ch.tcc_slip is not None else [],
        "oil_temp_c": _to_list(ch.oil_temp, 1) if ch.oil_temp is not None else [],
        "throttle_pct": _to_list(ch.throttle, 1) if ch.throttle is not None else [],
        "ags_measured": ch.ags_measured,
        "fan_measured": ch.fan_measured,
        "thermostat_open_s": stat_open_s,
        "engine": series(df),
        "misfires": (misfires(df) or {}).get("events"),
        "sensors": SILHOUETTE_SENSORS,
        "sensor_series": sensor_series,
        "non_sensorized_checks": non_sensorized_checks,
        "events": events,
        "graphs": graphs,
        "derived_signals": derived.derived_signals,
        "compound_conditions": compound_conditions,
        "effectiveness": metrics.effectiveness,
        "cross_correlations": metrics.cross_correlations,
    })
