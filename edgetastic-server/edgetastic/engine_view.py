"""What the engine page shows: the readings at each moment of a drive, and which cylinder misfired doing what.

Only readings the car gave. What the page works out from them (pressure and heat in a cylinder) is calculated on the page.
"""
from __future__ import annotations

from functools import lru_cache
from typing import Any

import numpy as np
import pandas as pd

from .frames import measured_frame
from .replay.samples import _col, _to_list
from .storage import list_trips, load_trip_df
from .units import PSI_TO_KPA

BRIEF, FAST, SLOW = 1.5, 5.0, 120.0  # A reading is shown until it is this old, in seconds. Temperatures are asked for less often.
SERIES = {  # name on the page: (column, digits, how long a value stays good)
    "rpm": ("rpm", 0, FAST), "map": ("map_kpa", 0, FAST), "spark": ("spark_adv_deg", 1, FAST), "lambda": ("o2_lambda", 2, FAST),
    "lambda_cmd": ("lambda_cmd", 2, FAST), "rail": ("frp_act_kpa", 0, FAST), "rail_cmd": ("frp_cmd_kpa", 0, FAST),
    "load": ("load_abs_pct", 0, BRIEF), "throttle": ("throttle_pct", 0, FAST), "speed": ("speed_mph", 0, FAST),
    "slip": ("tcc_slip_rpm", 0, FAST), "gear": ("gear_act", 0, FAST),
    "coolant": ("ect_c", 0, SLOW), "head": ("cht_c", 0, SLOW), "charge": ("charge_c", 0, SLOW), "iat": ("iat_c", 0, SLOW),
    "outside": ("aat_c", 0, SLOW), "gearbox": ("tft_c", 0, SLOW), "cat": ("cat_temp_c", 0, SLOW), "volts": ("vpwr_v", 1, SLOW),
    "shutters": ("ags_pct", 0, SLOW),
}
STATES = ("start", "boost", "pedal", "idle", "steady")
STEP = 5  # seconds


def _held(t: np.ndarray, values: np.ndarray, longest: float) -> np.ndarray:
    """The last value known at each row, if it is not too old."""
    good = np.isfinite(values)
    last = np.maximum.accumulate(np.where(good, np.arange(len(t)), -1))
    out = np.where(last >= 0, values[last], np.nan)
    out[t - t[np.maximum(last, 0)] > longest] = np.nan
    return out


def _known(df: pd.DataFrame, name: str, longest: float = SLOW) -> np.ndarray:
    return _held(df["t_s"].to_numpy(float), _col(df, name, np.nan), longest)


def series(df: pd.DataFrame) -> dict[str, list[float | None]]:
    """df: a measured frame. A reading the drive does not have is an empty list."""
    out = {name: _to_list(_known(df, column, longest), digits) if column in df else [] for name, (column, digits, longest) in SERIES.items()}
    baro = _known(df, "baro_kpa", 3600.0)
    for name, column in (("boost", "boost_act_kpa"), ("boost_cmd", "boost_des_kpa")):
        out[name] = _to_list((_known(df, column, FAST) - baro) / PSI_TO_KPA, 1) if column in df and "baro_kpa" in df else []
    return out


def _state(window: dict[str, np.ndarray], run_s: float) -> str:
    """What the car was doing in the ten seconds around a moment."""
    def spread(x):
        x = x[np.isfinite(x)]
        return x.max() - x.min() if len(x) else 0.0

    if run_s < 60:
        return "start"
    boost = window["boost"][np.isfinite(window["boost"])]
    if len(boost) and boost.max() > 9:  # kPa above the air outside
        return "boost"
    speed = window["speed"][np.isfinite(window["speed"])]
    if len(speed) and np.median(speed) < 2:
        return "idle"
    return "pedal" if spread(window["pedal"]) > 8 else "steady"


def misfires(df: pd.DataFrame) -> dict[str, Any] | None:
    """Misfires by cylinder from the car's own counters, with the moment and what the car was doing. None: not recorded."""
    names = [f"misfire_cyl{c}" for c in (1, 2, 3, 4)]
    if df.empty or any(n not in df for n in names) or "rpm" not in df:
        return None
    t = df["t_s"].to_numpy(float)
    pressure = _known(df, "boost_act_kpa", FAST) if "boost_act_kpa" in df else _known(df, "map_kpa", FAST)
    baro = _known(df, "baro_kpa", 3600.0)
    known = {"speed": _known(df, "speed_mph", FAST), "pedal": _known(df, "accel_pedal_pct", FAST),
             "boost": pressure - np.where(np.isfinite(baro), baro, 101.3)}
    rpm = np.nan_to_num(_known(df, "rpm", FAST))
    # Seconds since the engine started, from the car's own clock. Without it nothing is called a start.
    ran = (_col(df, "run_s", np.nan) - t)
    ran = float(np.nanmedian(ran)) if np.isfinite(ran).any() else 1e9

    def at(s: float) -> str:
        a, b = np.searchsorted(t, (s - 5, s + 5.001))
        return _state({k: v[a:b] for k, v in known.items()}, s + ran)

    turns = dict.fromkeys(STATES, 0.0)
    for s in np.arange(t[0] + STEP / 2, t[-1], STEP):
        a, b = np.searchsorted(t, (s - STEP / 2, s + STEP / 2))
        if b > a and rpm[a:b].mean() > 400:
            turns[at(s)] += rpm[a:b].mean() / 60 * STEP
    total = _col(df, "misfire_cnt", np.nan)
    ticks = t[total > 0]
    events = []
    for c, name in enumerate(names, 1):
        rows = np.flatnonzero(np.isfinite(_col(df, name)))
        values = _col(df, name)[rows]
        if len(rows) and 0 < values[0] < 100 and ran + t[rows[0]] < 90:
            events.append({"t_s": float(t[rows[0]]), "cylinder": c, "count": int(values[0]), "state": "start"})
        for a, b, more in zip(rows[:-1], rows[1:], np.diff(values)):
            if 0 < more < 100:  # The counters start again with every drive, and a bad reply must not count.
                # The counter by cylinder is read now and then. The counter of all cylinders says closer when it was.
                near = ticks[(ticks > t[a] - 8) & (ticks <= t[b] + 3)]
                s = float(near[-1] if len(near) else (t[a] + t[b]) / 2)
                events.append({"t_s": s, "cylinder": c, "count": int(more), "state": at(s)})
    return {"events": sorted(events, key=lambda e: (e["t_s"], e["cylinder"])), "turns": {k: round(v) for k, v in turns.items()}}


@lru_cache(maxsize=512)
def _of_trip(trip_id: str) -> dict[str, Any] | None:  # A kept drive never changes.
    df = load_trip_df(trip_id)
    return misfires(measured_frame(df)) if df is not None and "t_s" in df else None


def cylinders(partition: str = "actual") -> dict[str, Any]:
    """Every drive that has the counters: misfires by what the car was doing and by cylinder, so the page can add them up."""
    drives = []
    for trip in list_trips(partition):
        found = _of_trip(trip["trip_id"])
        if found is None:
            continue
        counts = {s: [0, 0, 0, 0] for s in STATES}
        for e in found["events"]:
            counts[e["state"]][e["cylinder"] - 1] += e["count"]
        drives.append({"trip_id": trip["trip_id"], "name": trip["source_filename"], "counts": counts, "turns": found["turns"]})
    return {"states": list(STATES), "drives": sorted(drives, key=lambda d: d["name"])}
