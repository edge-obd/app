"""Thermal & Longitudinal Baseline Analytics Engine.

Compares a selected trip against either:
- Synthetic partition: the `normal_operation` baseline trip.
- Actual partition: the median fingerprint across other uploaded scans (requires 2+ scans).

Also computes an up-to-8x8 symmetric Pearson correlation matrix over core telemetry
channels for cross-subsystem inspection.

Honesty rule: Never fabricates live vehicle readings or baselines; returns `has_data: False`
for empty partitions and `no_baseline` when fewer than 2 actual scans exist.
"""

from __future__ import annotations

import math
from typing import Any

import numpy as np
import pandas as pd

from .storage import list_trips, load_trip_df
from .frames import measured_frame
from .limits import boost_lag, head_spread
from .telemetry_replay import build_telemetry_replay

MAX_FINGERPRINTS = 16
MIN_CORR_PAIRS = 10
MIN_STD = 1e-6
KPA_PER_PSI = 6.89476

CORR_CHANNELS: list[tuple[str, str]] = [
    ("speed_mph", "Speed"),
    ("load_pct", "Load"),
    ("ect_c", "ECT"),
    ("cht_c", "CHT"),
    ("boost_act_kpa", "Boost"),
    ("tft_c", "TFT"),
    ("stft1_pct", "STFT1"),
    ("vpwr_v", "Volt"),
]

_BASELINE_METRICS: list[tuple[str, str, str]] = [
    ("thermostat_crack_temp_c", "Thermostat Crack Temp", "temp_c"),
    ("thermal_rejection_score_pct", "Thermal Rejection Score", "pct"),
    ("cht_ect_max_spread_c", "Max CHT–ECT Spread", "temp_delta_c"),
    ("max_boost_lag_psi", "Peak Boost Lag", "psi"),
    ("peak_tcc_slip_rpm", "Peak 6th-Gear TCC Slip", "rpm"),
    ("min_running_vpwr_v", "Min Running Voltage", "volt"),
]

_CORR_MEANINGS: dict[frozenset[str], tuple[str, str]] = {
    frozenset(("ect_c", "cht_c")): (
        "Head metal temperature tracks liquid coolant closely: healthy thermal coupling.",
        "Head metal and coolant diverged inversely: inspect cooling flow or sensors.",
    ),
    frozenset(("speed_mph", "load_pct")): (
        "Engine load rises naturally with road speed and aerodynamic drag.",
        "Higher speed coincided with lower load (likely downhill or decel coasting).",
    ),
    frozenset(("speed_mph", "boost_act_kpa")): (
        "Turbo boost builds proportionally with highway cruising speed.",
        "Boost dropped as speed climbed: check charge-air demand or wastegate control.",
    ),
    frozenset(("load_pct", "boost_act_kpa")): (
        "Twin-scroll turbo delivers manifold pressure in step with engine load demand.",
        "Boost fell while load rose: possible charge-pipe leak or boost control lag.",
    ),
    frozenset(("ect_c", "tft_c")): (
        "Coolant and 6F35 transmission fluid warmed up together through shared thermal load.",
        "Coolant and transmission temp moved in opposite directions during this trip.",
    ),
    frozenset(("cht_c", "tft_c")): (
        "Cylinder head heat and 6F35 fluid temperature rose together over the drive cycle.",
        "Cylinder head temp and transmission temp moved inversely.",
    ),
    frozenset(("speed_mph", "tft_c")): (
        "6F35 fluid temperature climbed during sustained higher-speed driving.",
        "6F35 fluid cooled down at higher speeds via added radiator airflow.",
    ),
    frozenset(("load_pct", "tft_c")): (
        "Higher engine load increased heat rejection into the 6F35 transmission fluid.",
        "Transmission temp moved opposite to engine load across this drive.",
    ),
    frozenset(("load_pct", "ect_c")): (
        "Engine load pushed coolant temperature higher: watch cooling margin on grades.",
        "Coolant stayed cooler under higher load thanks to increased airflow/fan cooling.",
    ),
    frozenset(("load_pct", "cht_c")): (
        "Cylinder head temperature responded directly to combustion load.",
        "Head temperature fell as load rose: verify airflow or sensor continuity.",
    ),
    frozenset(("speed_mph", "ect_c")): (
        "Coolant warmed up as driving progressed into faster cruising phases.",
        "Added highway airflow helped pull coolant temperature downward.",
    ),
    frozenset(("speed_mph", "cht_c")): (
        "Head temperature rose along with sustained highway cruising.",
        "Increased highway airflow reduced cylinder head temperature.",
    ),
    frozenset(("load_pct", "stft1_pct")): (
        "Bank 1 short-term fuel trim moved positive with load: monitor for lean supply.",
        "Bank 1 short-term fuel trim shifted richer as load increased.",
    ),
    frozenset(("speed_mph", "vpwr_v")): (
        "Charging voltage held stronger at higher speeds / RPM.",
        "Smart-charge voltage tapered at highway cruise (normal BMS strategy if ≥12.8 V).",
    ),
    frozenset(("ect_c", "vpwr_v")): (
        "System voltage rose as engine warmed up after cold-start draw.",
        "Charging voltage stepped lower once warmed up (normal BMS float if ≥12.8 V).",
    ),
    frozenset(("cht_c", "vpwr_v")): (
        "System voltage increased alongside engine warm-up.",
        "System voltage stepped lower as the engine reached operating heat.",
    ),
    frozenset(("tft_c", "vpwr_v")): (
        "Charging voltage trended upward over the course of the warm-up.",
        "Charging voltage tapered as transmission and battery temperatures stabilized.",
    ),
    frozenset(("boost_act_kpa", "tft_c")): (
        "Boosted driving correlated with warmer 6F35 transmission fluid.",
        "Transmission temperature stayed lower during boosted phases.",
    ),
    frozenset(("boost_act_kpa", "ect_c")): (
        "Boost pressure and coolant temperature climbed together during drive phases.",
        "Coolant temperature dropped during higher-boost cruise intervals.",
    ),
    frozenset(("boost_act_kpa", "cht_c")): (
        "Boost pressure drove higher cylinder head temperatures.",
        "Head temperature declined as boost increased: check airflow or data alignment.",
    ),
}


def _safe_float(val: Any, ndigits: int | None = None) -> float | None:
    if val is None or isinstance(val, bool):
        return None
    try:
        fv = float(val)
    except (TypeError, ValueError):
        return None
    if not math.isfinite(fv):
        return None
    return round(fv, ndigits) if ndigits is not None else fv


def _safe_int(val: Any) -> int | None:
    fv = _safe_float(val)
    return int(round(fv)) if fv is not None else None


def _col(df: pd.DataFrame, name: str) -> np.ndarray | None:
    if name not in df.columns:
        return None
    return pd.to_numeric(df[name], errors="coerce").to_numpy(dtype=float)


def _trip_label(trip: dict[str, Any]) -> str:
    sc = trip.get("scenario_label")
    if sc:
        return str(sc).replace("_", " ").title()
    fname = str(trip.get("source_filename") or trip.get("trip_id") or "Trip")
    return fname.rsplit(".", 1)[0]


def _safe_pearson(x: np.ndarray, y: np.ndarray) -> float | None:
    if len(x) < MIN_CORR_PAIRS or len(y) < MIN_CORR_PAIRS or len(x) != len(y):
        return None
    mask = np.isfinite(x) & np.isfinite(y)
    if int(mask.sum()) < MIN_CORR_PAIRS:
        return None
    xm = x[mask]
    ym = y[mask]
    if float(np.std(xm)) < MIN_STD or float(np.std(ym)) < MIN_STD:
        return None
    r = float(np.corrcoef(xm, ym)[0, 1])
    if not math.isfinite(r):
        return None
    r_clamped = max(-1.0, min(1.0, r))
    return round(r_clamped, 2)


def _extract_df_metrics(df: pd.DataFrame | None) -> dict[str, float | None]:
    if df is None or len(df) == 0:
        return {
            "max_boost_lag_psi": None,
            "peak_tcc_slip_rpm": None,
            "max_abs_fuel_trim_pct": None,
            "min_running_vpwr_v": None,
        }

    # Time axis matching telemetry_replay fallback
    t_arr = _col(df, "t_s")
    if t_arr is None or not np.any(np.isfinite(t_arr)) or float(np.nanmax(t_arr)) <= 0.0:
        t_arr = np.arange(len(df), dtype=float) * 3.0

    # Peak requested-minus-actual boost lag (PSI)
    max_boost_lag_psi: float | None = None
    boost_des = _col(df, "boost_des_kpa")
    boost_act = _col(df, "boost_act_kpa")
    if boost_des is not None and boost_act is not None:
        lag_psi = (boost_des - boost_act) / KPA_PER_PSI
        if np.any(np.isfinite(lag_psi)):
            max_boost_lag_psi = _safe_float(float(np.nanmax(lag_psi)), 2)

    # Peak 6th-gear TCC slip (RPM)
    peak_tcc_slip_rpm: float | None = None
    gear = _col(df, "gear_act")
    tcc_slip = _col(df, "tcc_slip_rpm")
    if gear is not None and tcc_slip is not None:
        hwy_mask = np.isfinite(gear) & (gear >= 5.5) & np.isfinite(tcc_slip)
        if np.any(hwy_mask):
            peak_tcc_slip_rpm = _safe_float(float(np.nanmax(tcc_slip[hwy_mask])), 0)

    # Max absolute combined Bank 1 fuel trim (%)
    max_abs_fuel_trim_pct: float | None = None
    stft1 = _col(df, "stft1_pct")
    ltft1 = _col(df, "ltft1_pct")
    fuel_sum: np.ndarray | None = None
    if stft1 is not None and ltft1 is not None:
        fuel_sum = stft1 + ltft1
    elif ltft1 is not None:
        fuel_sum = ltft1
    elif stft1 is not None:
        fuel_sum = stft1
    if fuel_sum is not None and np.any(np.isfinite(fuel_sum)):
        max_abs_fuel_trim_pct = _safe_float(float(np.nanmax(np.abs(fuel_sum))), 1)

    # Minimum running system voltage (t >= 30 s)
    min_running_vpwr_v: float | None = None
    vpwr = _col(df, "vpwr_v")
    if vpwr is not None:
        run_mask = np.isfinite(t_arr) & (t_arr >= 30.0) & np.isfinite(vpwr)
        if np.any(run_mask):
            min_running_vpwr_v = _safe_float(float(np.nanmin(vpwr[run_mask])), 2)

    return {
        "max_boost_lag_psi": max_boost_lag_psi,
        "peak_tcc_slip_rpm": peak_tcc_slip_rpm,
        "max_abs_fuel_trim_pct": max_abs_fuel_trim_pct,
        "min_running_vpwr_v": min_running_vpwr_v,
    }


def _extract_fingerprint(
    trip: dict[str, Any],
    partition: str,
) -> tuple[dict[str, Any], pd.DataFrame | None]:
    tid = str(trip["trip_id"])
    replay = build_telemetry_replay(trip_id=tid, partition=partition)
    eff = replay.get("effectiveness") or {}
    driving = eff.get("driving_style") or {}
    cooling = eff.get("cooling") or {}

    df = load_trip_df(tid)
    df_metrics = _extract_df_metrics(df)

    fp: dict[str, Any] = {
        "trip_id": tid,
        "label": _trip_label(trip),
        "scenario_label": trip.get("scenario_label"),
        "ambient_c": _safe_float(driving.get("ambient_c"), 1),
        "driving_style": str(driving.get("style_label") or "Unknown"),
        "thermostat_crack_temp_c": _safe_float(cooling.get("thermostat_crack_temp_c"), 1),
        "thermostat_open_s": _safe_float(cooling.get("thermostat_open_s"), 1),
        "normalized_warmup_rate": _safe_float(cooling.get("normalized_warmup_rate"), 2),
        "cht_ect_max_spread_c": _safe_float(cooling.get("cht_ect_max_spread_c"), 1),
        "thermal_rejection_score_pct": _safe_int(cooling.get("thermal_rejection_score_pct")),
        "max_boost_lag_psi": df_metrics["max_boost_lag_psi"],
        "peak_tcc_slip_rpm": df_metrics["peak_tcc_slip_rpm"],
        "max_abs_fuel_trim_pct": df_metrics["max_abs_fuel_trim_pct"],
        "min_running_vpwr_v": df_metrics["min_running_vpwr_v"],
    }
    return fp, df


def _limit_verdicts(df: pd.DataFrame | None) -> dict[str, str]:
    """Same verdicts as the replay page. A peak alone does not say whether a limit was held."""
    if df is None or "t_s" not in df:
        return {}
    df = measured_frame(df)
    if df.empty or "t_s" not in df:
        return {}
    t = df["t_s"].to_numpy(dtype=float)
    return {
        "cht_ect_max_spread_c": head_spread(t, _col(df, "cht_c"), _col(df, "ect_c")).status,
        "max_boost_lag_psi": boost_lag(t, _col(df, "boost_des_kpa"), _col(df, "boost_act_kpa")).status,
    }


def _format_delta(delta: float, kind: str) -> str:
    if kind in ("temp_c", "temp_delta_c"):
        return f"{delta:+.1f} °C"
    if kind == "pct":
        return f"{delta:+.0f}%"
    if kind == "psi":
        return f"{delta:+.2f} PSI"
    if kind == "rpm":
        return f"{delta:+.0f} RPM"
    if kind == "volt":
        return f"{delta:+.2f} V"
    return f"{delta:+.2f}"


def _evaluate_metric(
    metric_id: str,
    current_val: float | None,
    baseline_val: float | None,
    delta_val: float | None,
    verdict: str | None = None,
) -> tuple[str, str]:
    """Return (status, plain_meaning) using vehicle-specific EcoBoost / 6F35 thresholds."""
    if metric_id == "thermostat_crack_temp_c":
        if current_val is None and baseline_val is not None:
            return (
                "watch",
                "Thermostat opening inflection was not detected: watch for a stuck-open thermostat (P0128) if coolant stayed cold.",
            )
        if current_val is None or baseline_val is None or delta_val is None:
            return (
                "no_baseline",
                "No cold-start thermostat comparison available for this trip.",
            )
        ad = abs(delta_val)
        if ad >= 7.0:
            return (
                "alert",
                f"Crack temperature shifted {delta_val:+.1f} °C vs baseline (it opens near the temperature stamped on it): inspect thermostat behavior.",
            )
        if ad >= 4.0:
            return (
                "watch",
                f"Crack temperature drifted {delta_val:+.1f} °C from baseline: verify on the next comparable cold start.",
            )
        return (
            "normal",
            "Thermostat cracked open right near baseline .",
        )

    if current_val is None:
        return ("no_baseline", "Required PID not present in this scan.")

    if metric_id == "thermal_rejection_score_pct":
        if current_val < 55:
            return (
                "alert",
                "Cooling rejection dropped sharply: check radiator airflow/fouling, fan operation, coolant level, and degas bottle.",
            )
        if current_val < 78:
            return (
                "watch",
                "Cooling effectiveness is marginal vs healthy window: monitor ECT stability and warm-up pattern.",
            )
        return (
            "normal",
            "Radiator and coolant loop held healthy temperature margin throughout warm operation.",
        )

    if metric_id == "cht_ect_max_spread_c":
        if verdict == "Alert":
            return (
                "alert",
                "Head metal stayed ≥12 °C above coolant: classic air/steam pocket or coolant-loss watch (TSB 19-2346). Check cold degas bottle.",
            )
        if verdict == "Watch":
            return (
                "watch",
                "Head ran hotter against the coolant than expected, but did not stay there long enough for an alert: keep an eye on cold coolant level marks.",
            )
        return (
            "normal",
            "Cylinder head and coolant temperatures tracked closely with healthy margin.",
        )

    if metric_id == "max_boost_lag_psi":
        if verdict == "Alert":
            return (
                "alert",
                "Actual boost trailed requested pressure noticeably: inspect charge pipes, clamps, and intercooler hoses (P0299).",
            )
        if verdict == "Watch":
            return (
                "watch",
                "Mild boost lag observed under load: re-check under steady acceleration on future logs.",
            )
        return (
            "normal" if verdict == "Normal" else "no_baseline",
            "Boost caught up with its target. Short spool-up lag is not counted."
            if verdict == "Normal" else "No boost pull was long enough to judge the lag.",
        )

    if metric_id == "peak_tcc_slip_rpm":
        if current_val >= 80.0:
            return (
                "alert",
                "6th-gear torque converter slip spiked ≥80 RPM (healthy locked <40 RPM): watch 6F35 heat and converter health (P0741).",
            )
        if current_val >= 45.0:
            return (
                "watch",
                "Elevated 6th-gear TCC slip: monitor MERCON LV fluid condition and highway slip trend.",
            )
        return (
            "normal",
            "6F35 torque converter clutch stayed firmly locked during 6th-gear cruising.",
        )

    if metric_id == "min_running_vpwr_v":
        if current_val < 12.4:
            return (
                "alert",
                "Running voltage sagged below 12.4 V: load-test the battery, grounds and alternator.",
            )
        if current_val < 12.8:
            return (
                "watch",
                "Voltage dipped slightly below the 12.8–14.8 V running window: confirm BMS target vs battery state of charge.",
            )
        return (
            "normal",
            "Battery and charging system stayed solidly within 12.8–14.8 V running range.",
        )

    return ("normal", "Within expected operating band.")


def _build_baseline_comparison(
    partition: str,
    selected_fp: dict[str, Any],
    fingerprints: list[dict[str, Any]],
    all_trips: list[dict[str, Any]],
    verdicts: dict[str, str] | None = None,
) -> dict[str, Any]:
    has_baseline = False
    baseline_label: str | None = None
    baseline_vals: dict[str, float | None] = {}
    message = ""

    if partition == "synthetic":
        normal_fp = next(
            (fp for fp in fingerprints if fp.get("scenario_label") == "normal_operation"),
            None,
        )
        if normal_fp is None:
            normal_trip = next(
                (t for t in all_trips if t.get("scenario_label") == "normal_operation"),
                None,
            )
            if normal_trip is not None:
                normal_fp, _ = _extract_fingerprint(normal_trip, partition)

        if normal_fp is not None:
            has_baseline = True
            baseline_label = "Normal Operation (Baseline)"
            message = "Comparing selected synthetic scenario against the normal_operation baseline."
            for key, _, _ in _BASELINE_METRICS:
                baseline_vals[key] = _safe_float(normal_fp.get(key))
        else:
            has_baseline = False
            message = "No normal_operation baseline trip found in synthetic partition."
    else:
        if len(all_trips) >= 2:
            other_fps = [fp for fp in fingerprints if fp["trip_id"] != selected_fp["trip_id"]]
            if not other_fps:
                other_trip = next((t for t in all_trips if t["trip_id"] != selected_fp["trip_id"]), None)
                if other_trip is not None:
                    other_fp, _ = _extract_fingerprint(other_trip, partition)
                    other_fps = [other_fp]
            if other_fps:
                has_baseline = True
                if len(other_fps) == 1:
                    baseline_label = f"Baseline ({other_fps[0]['label']})"
                    message = f"Comparing against {other_fps[0]['label']} from your uploaded scans."
                else:
                    baseline_label = f"Median of {len(other_fps)} Other Scans"
                    message = f"Comparing against median baseline across {len(other_fps)} other uploaded scans."
                for key, _, _ in _BASELINE_METRICS:
                    vals = [
                        float(v)
                        for v in (fp.get(key) for fp in other_fps)
                        if v is not None and math.isfinite(float(v))
                    ]
                    baseline_vals[key] = float(np.median(vals)) if vals else None
        else:
            has_baseline = False
            baseline_label = None
            message = "Upload 2+ scans to build your own car's baseline."

    rows: list[dict[str, Any]] = []
    for metric_id, label, kind in _BASELINE_METRICS:
        digits = 0 if kind in ("pct", "rpm") else (2 if kind in ("psi", "volt") else 1)
        curr_raw = _safe_float(selected_fp.get(metric_id))
        curr_val = round(curr_raw, digits) if curr_raw is not None else None

        if not has_baseline:
            rows.append(
                {
                    "id": metric_id,
                    "label": label,
                    "kind": kind,
                    "current_val": curr_val,
                    "baseline_val": None,
                    "delta_val": None,
                    "delta_text": "No baseline",
                    "status": "no_baseline",
                    "plain_meaning": message,
                }
            )
            continue

        base_raw = _safe_float(baseline_vals.get(metric_id))
        base_val = round(base_raw, digits) if base_raw is not None else None

        if curr_val is not None and base_val is not None:
            delta_val: float | None = round(curr_val - base_val, digits)
            delta_text = _format_delta(delta_val, kind)
        elif curr_val is None and base_val is not None:
            delta_val = None
            delta_text = "Missing"
        else:
            delta_val = None
            delta_text = "No baseline"

        status, meaning = _evaluate_metric(metric_id, curr_val, base_val, delta_val, (verdicts or {}).get(metric_id))
        rows.append(
            {
                "id": metric_id,
                "label": label,
                "kind": kind,
                "current_val": curr_val,
                "baseline_val": base_val,
                "delta_val": delta_val,
                "delta_text": delta_text,
                "status": status,
                "plain_meaning": meaning,
            }
        )

    return {
        "has_baseline": has_baseline,
        "baseline_label": baseline_label,
        "message": message,
        "rows": rows,
    }


def _correlation_meaning(id_a: str, id_b: str, label_a: str, label_b: str, r: float) -> str:
    pair_key = frozenset((id_a, id_b))
    if pair_key in _CORR_MEANINGS:
        pos_msg, neg_msg = _CORR_MEANINGS[pair_key]
        return pos_msg if r >= 0 else neg_msg
    strength = "strongly" if abs(r) >= 0.7 else ("moderately" if abs(r) >= 0.4 else "mildly")
    relation = "rose and fell together" if r >= 0 else "moved in opposite directions"
    return f"{label_a} and {label_b} {strength} {relation} (r = {r:+.2f})."


def _build_correlation_matrix(df: pd.DataFrame | None) -> dict[str, Any]:
    if df is None or len(df) < MIN_CORR_PAIRS:
        return {"channels": [], "matrix": [], "top_insights": []}

    present: list[tuple[str, str, np.ndarray]] = []
    for col_id, short_label in CORR_CHANNELS:
        arr = _col(df, col_id)
        if arr is None:
            continue
        if int(np.isfinite(arr).sum()) >= MIN_CORR_PAIRS:
            present.append((col_id, short_label, arr))

    k = len(present)
    if k == 0:
        return {"channels": [], "matrix": [], "top_insights": []}

    channels = [{"id": col_id, "label": short_label} for col_id, short_label, _ in present]
    matrix: list[list[float | None]] = [[None for _ in range(k)] for _ in range(k)]
    candidates: list[tuple[float, int, int, float]] = []

    for i in range(k):
        matrix[i][i] = 1.0
        for j in range(i + 1, k):
            r = _safe_pearson(present[i][2], present[j][2])
            matrix[i][j] = r
            matrix[j][i] = r
            if r is not None and abs(r) >= 0.1:
                candidates.append((abs(r), i, j, r))

    candidates.sort(key=lambda item: (-item[0], item[1], item[2]))
    top_insights: list[dict[str, Any]] = []
    for _, i, j, r in candidates[:3]:
        id_i, label_i, _ = present[i]
        id_j, label_j, _ = present[j]
        top_insights.append(
            {
                "pair": f"{label_i} ↔ {label_j}",
                "r_value": r,
                "direction": "positive" if r >= 0 else "negative",
                "meaning": _correlation_meaning(id_i, id_j, label_i, label_j, r),
            }
        )

    return {
        "channels": channels,
        "matrix": matrix,
        "top_insights": top_insights,
    }


def build_longitudinal_analysis(
    trip_id: str | None = None,
    partition: str = "actual",
) -> dict[str, Any]:
    """Build longitudinal trip fingerprints, baseline comparison, and correlation matrix."""
    trips = list_trips(partition)
    if not trips:
        empty_msg = (
            "Upload 2+ scans to build your own car's baseline."
            if partition == "actual"
            else "No trips available in this partition."
        )
        return {
            "has_data": False,
            "partition": partition,
            "selected_trip_id": None,
            "trip_fingerprints": [],
            "baseline_comparison": {
                "has_baseline": False,
                "baseline_label": None,
                "message": empty_msg,
                "rows": [],
            },
            "correlation_matrix": {
                "channels": [],
                "matrix": [],
                "top_insights": [],
            },
        }

    # Select target trip strictly within the requested partition
    selected_trip: dict[str, Any] | None = None
    if trip_id:
        selected_trip = next((t for t in trips if t["trip_id"] == trip_id), None)
    if selected_trip is None:
        if partition == "synthetic":
            selected_trip = next(
                (t for t in trips if t.get("scenario_label") == "normal_operation"),
                trips[0],
            )
        else:
            selected_trip = trips[0]

    selected_id = str(selected_trip["trip_id"])
    capped_trips = trips[:MAX_FINGERPRINTS]

    fingerprints: list[dict[str, Any]] = []
    selected_fp: dict[str, Any] | None = None
    selected_df: pd.DataFrame | None = None

    for tr in capped_trips:
        fp, df = _extract_fingerprint(tr, partition)
        fingerprints.append(fp)
        if fp["trip_id"] == selected_id:
            selected_fp = fp
            selected_df = df

    if selected_fp is None:
        selected_fp, selected_df = _extract_fingerprint(selected_trip, partition)

    baseline_comparison = _build_baseline_comparison(
        partition=partition,
        selected_fp=selected_fp,
        fingerprints=fingerprints,
        all_trips=trips,
        verdicts=_limit_verdicts(selected_df),
    )
    correlation_matrix = _build_correlation_matrix(selected_df)

    return {
        "has_data": True,
        "partition": partition,
        "selected_trip_id": selected_id,
        "trip_fingerprints": fingerprints,
        "baseline_comparison": baseline_comparison,
        "correlation_matrix": correlation_matrix,
    }
