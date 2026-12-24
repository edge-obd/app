from __future__ import annotations

from typing import Any

import numpy as np

from .channels import Channels
import math
import pandas as pd
from ..units import PSI_TO_KPA
from ..limits import HEAD_HOLD_S, boost_lag, head_spread, rail_shortfall
from .samples import _build_spans


def _detect_thermostat_event(t: np.ndarray, ect: np.ndarray, load: np.ndarray) -> tuple[dict[str, Any] | None, float | None, float | None]:
    """Estimate thermostat crack-open inflection or stuck-open alert."""
    n = len(t)
    if n < 10 or t[-1] < 60 or not math.isfinite(ect[0]) or ect[0] >= 55.0:
        return None, None, None

    # Smooth within continuous sections only.
    finite = np.isfinite(ect)
    segments = np.cumsum((np.diff(t, prepend=t[0]) > 5) | (finite != np.roll(finite, 1)))
    series = pd.Series(ect, index=pd.to_timedelta(t, unit="s"))
    ect_s = series.groupby(segments).transform(lambda x: x.rolling("7s", center=True).mean()).to_numpy()
    dt = np.diff(t, prepend=t[0])
    dt = np.where(dt > 0, dt, 1.0)
    dect = np.diff(ect_s, prepend=ect_s[0]) / dt

    # Peak warm-up slope before thermostat opens (between 35 C and 78 C)
    warm_mask = (ect_s >= 35.0) & (ect_s <= 78.0) & (dect > 0)
    peak_rate = float(np.percentile(dect[warm_mask], 85)) if int(warm_mask.sum()) >= 5 else 0.15

    crack_idx: int | None = None
    for i in range(1, n - 2):
        if not np.isfinite(ect[i:i+3]).all() or not np.isfinite(ect[i - 1]) or segments[i - 1] != segments[i + 2] or ect_s[i] < 72.0:
            continue
        # Compare the next three and six seconds, independent of sampling rate.
        near, far = np.searchsorted(t, [t[i] + 3, t[i] + 6])
        if far >= n or segments[i] != segments[far] or t[i] < 6:
            continue
        step_dip = ect_s[near] - ect_s[i] <= -0.18 or ect_s[far] - ect_s[i] <= -0.35
        slope_flat = dect[i] < max(0.02, 0.30 * peak_rate) and load[i] > 15.0
        if step_dip or slope_flat:
            crack_idx = i
            break

    if crack_idx is not None:
        ts = float(t[crack_idx])
        temp_c = float(ect[crack_idx])
        return (
            {
                "id": "thermostat_open",
                "idx": crack_idx,
                "t_s": round(ts, 1),
                "kind": "info",
                "label": "Estimated Thermostat Opening",
                "short_label": "Stat Open",
                "detail": f"Coolant crossed {temp_c:.1f}°C at {ts / 60:.1f} min and mixed cooler radiator fluid, flattening warm-up slope.",
                "sensor_id": "ect",
                "provenance": "INFERRED",
            },
            round(ts, 1),
            round(temp_c, 1),
        )

    # Check stuck-open thermostat (never reached 70 C after 8 min)
    late_mask = (t >= 480.0) & np.isfinite(ect)
    if _build_spans(t, late_mask, "", "", 12) and float(np.nanmax(ect_s[late_mask])) < 70.0:
        idx_flag = int(np.argmax(late_mask))
        temp_c = float(np.nanmax(ect_s[late_mask]))
        return (
            {
                "id": "thermostat_never_reached_target",
                "idx": idx_flag,
                "t_s": round(float(t[idx_flag]), 1),
                "kind": "alert",
                "label": "Thermostat Never Reached Target",
                "short_label": "Stat Stuck?",
                "detail": f"After 8 min driving, coolant maxed at only {temp_c:.1f}°C with no crack inflection: check for stuck-open thermostat (P0128).",
                "sensor_id": "ect",
                "provenance": "INFERRED",
            },
            None,
            None,
        )
    return None, None, None


def detect_events(ch: Channels):
    # ===== Event Detection =====
    events: list[dict[str, Any]] = []
    if ch.ect is not None and math.isfinite(ch.ect[0]) and ch.ect[0] < 45.0:
        events.append({
            "id": "cold_start",
            "idx": 0,
            "t_s": round(float(ch.t[0]), 1),
            "kind": "info",
            "label": "Cold Start",
            "short_label": "Cold Start",
            "detail": f"Started at {ch.ect[0]:.1f}°C coolant.",
            "sensor_id": "ect",
            "provenance": "MEASURED",
        })

    if ch.ags[0] <= 25.0 and ch.ect is not None and ch.ect[0] < 65.0:
        events.append({
            "id": "ags_closed_warmup",
            "idx": min(2, ch.n - 1),
            "t_s": round(float(ch.t[min(2, ch.n - 1)]), 1),
            "kind": "info",
            "label": "Front Shutters Closed (Warm-Up)",
            "short_label": "AGS Closed",
            "detail": f"Active grille shutters held closed ({ch.ags[0]:.0f}%) to block cold airflow and warm the 2.0L engine faster.",
            "sensor_id": "ags",
            "provenance": "MEASURED" if ch.ags_measured else "INFERRED",
        })

    stat_ev, stat_open_s, stat_crack_c = (None, None, None)
    if ch.ect is not None:
        stat_ev, stat_open_s, stat_crack_c = _detect_thermostat_event(ch.t, ch.ect, ch.load)
        if stat_ev:
            events.append(stat_ev)

    # AGS major transitions (debounced by >= 45 s)
    last_ags_t = -999.0
    prev_open = bool(ch.ags[0] >= 50.0)
    for i in range(1, ch.n):
        if ch.t[i] - last_ags_t < 45.0:
            continue
        if not prev_open and ch.ags[i] >= 60.0:
            prev_open = True
            last_ags_t = float(ch.t[i])
            events.append({
                "id": f"ags_open_{i}",
                "idx": i,
                "t_s": round(float(ch.t[i]), 1),
                "kind": "info",
                "label": "Front Shutters Opened",
                "short_label": "AGS Open",
                "detail": f"Shutters opened to {ch.ags[i]:.0f}% for radiator cooling airflow.",
                "sensor_id": "ags",
                "provenance": "MEASURED" if ch.ags_measured else "INFERRED",
            })
        elif prev_open and ch.ags[i] <= 28.0:
            prev_open = False
            last_ags_t = float(ch.t[i])
            events.append({
                "id": f"ags_closed_aero_{i}",
                "idx": i,
                "t_s": round(float(ch.t[i]), 1),
                "kind": "info",
                "label": "Shutters Closed (Aero Cruise)",
                "short_label": "AGS Aero",
                "detail": f"Shutters tucked back to {ch.ags[i]:.0f}% to cut drag while coolant stayed cool.",
                "sensor_id": "ags",
                "provenance": "MEASURED" if ch.ags_measured else "INFERRED",
            })

    # Fan engagement
    fan_on = np.where(ch.fan >= 35.0)[0]
    if len(fan_on) > 0:
        fi = int(fan_on[0])
        events.append({
            "id": "fan_engaged",
            "idx": fi,
            "t_s": round(float(ch.t[fi]), 1),
            "kind": "watch" if (ch.ect is not None and ch.ect[fi] >= 96.0) else "info",
            "label": "Cooling Fan Engaged",
            "short_label": "Fan On",
            "detail": f"Radiator fan ramped to {ch.fan[fi]:.0f}% duty at {ch.t[fi] / 60:.1f} min.",
            "sensor_id": "fan",
            "provenance": "MEASURED" if ch.fan_measured else "INFERRED",
        })

    # Anomaly events
    head = head_spread(ch.t, ch.cht, ch.ect)
    if head.alert or (head.longest_s > 0 and head.peak_idx is not None):
        di = head.first_idx if head.alert else head.peak_idx
        events.append({
            "id": "cht_ect_divergence",
            "idx": di,
            "t_s": round(float(ch.t[di]), 1),
            "kind": "alert" if head.alert else "watch",
            "label": "Head much hotter than coolant" if head.alert else "Head hotter than coolant for a while",
            "short_label": "CHT Alert" if head.alert else "CHT Watch",
            "detail": (
                f"CHT stayed at least 12Δ°C hotter than ECT for {head.longest_s:.0f} s on a warm engine: classic air/steam pocket or coolant-loss signature (check cold degas bottle!)."
                if head.alert else
                f"CHT peaked {head.peak:.1f}Δ°C hotter than ECT. Longest time over 12Δ°C: {head.longest_s:.0f} s, below the {HEAD_HOLD_S:.0f} s needed for an alert. A hard pull can do this. Not proof of a healthy system: check the cold degas bottle."
            ),
            "sensor_id": "cht",
            "provenance": "MEASURED",
        })

    if ch.ect is not None:
        hot_idx = np.where(ch.ect >= 99.0)[0]
        if len(hot_idx) > 0:
            hi = int(hot_idx[0])
            events.append({
                "id": "coolant_high",
                "idx": hi,
                "t_s": round(float(ch.t[hi]), 1),
                "kind": "alert",
                "label": "Coolant Running Hot",
                "short_label": "Hot ECT",
                "detail": f"Coolant reached {ch.ect[hi]:.1f}°C: above expected window for the thermostat.",
                "sensor_id": "ect",
                "provenance": "MEASURED",
            })

    if ch.boost_des is not None and ch.boost_act is not None:
        boost = boost_lag(ch.t, ch.boost_des, ch.boost_act)
        if boost.first_idx is not None:
            li = boost.first_idx
            events.append({
                "id": "boost_lag",
                "idx": li,
                "t_s": round(float(ch.t[li]), 1),
                "kind": "alert",
                "label": "Boost Lag Detected",
                "short_label": "Boost Lag",
                "detail": f"Actual boost trailed target by at least 2.2 PSI for {boost.longest_s:.0f} s: inspect charge pipes/clamps (P0299).",
                "sensor_id": "boost",
                "provenance": "MEASURED",
            })

    if ch.gear is not None and ch.tcc_slip is not None:
        slip_idx = np.where((ch.gear >= 5.5) & (ch.tcc_slip >= 80.0))[0]
        if len(slip_idx) > 0:
            si = int(slip_idx[0])
            events.append({
                "id": "tcc_slip_alert",
                "idx": si,
                "t_s": round(float(ch.t[si]), 1),
                "kind": "alert",
                "label": "6F35 Converter Slip Spike",
                "short_label": "TCC Slip",
                "detail": f"6th-gear torque converter slip hit {ch.tcc_slip[si]:.0f} RPM (healthy locked target <40 RPM).",
                "sensor_id": "tft",
                "provenance": "MEASURED",
            })

    if ch.misfire is not None:
        mis_idx = np.where(ch.misfire >= 2.0)[0]
        if len(mis_idx) > 0:
            mi = int(mis_idx[0])
            events.append({
                "id": "misfire_burst",
                "idx": mi,
                "t_s": round(float(ch.t[mi]), 1),
                "kind": "alert",
                "label": "Misfire Burst",
                "short_label": "Misfire",
                "detail": f"PCM logged {int(ch.misfire[mi])} misfire counts in this window: watch cold starts & spark plugs/coils.",
                "sensor_id": "cat",
                "provenance": "MEASURED",
            })

    if ch.vpwr is not None:
        vsag = np.where(((ch.t < 30.0) & (ch.vpwr < 9.8)) | ((ch.t >= 30.0) & (ch.vpwr < 12.4)))[0]
        if len(vsag) > 0:
            vi = int(vsag[0])
            events.append({
                "id": "voltage_sag",
                "idx": vi,
                "t_s": round(float(ch.t[vi]), 1),
                "kind": "alert",
                "label": "Low System Voltage",
                "short_label": "Low Volt",
                "detail": f"System voltage dipped to {ch.vpwr[vi]:.2f} V: load-test the battery and check the grounds first.",
                "sensor_id": "vpwr",
                "provenance": "MEASURED",
            })

    if ch.knock_ret is not None:
        kr_idx = np.where(ch.knock_ret >= 3.0)[0]
        if len(kr_idx) > 0:
            ki = int(kr_idx[0])
            events.append({
                "id": "knock_retard_spike",
                "idx": ki,
                "t_s": round(float(ch.t[ki]), 1),
                "kind": "alert",
                "label": "Knock Retard Timing Pull",
                "short_label": "Knock Pull",
                "detail": f"PCM pulled {ch.knock_ret[ki]:.1f}° ignition timing to guard against detonation: check heat soak, fuel octane (87 vs 91+), or carbon.",
                "sensor_id": "knock",
                "provenance": "MEASURED",
            })

    if ch.frp_cmd is not None and ch.frp_act is not None:
        rail = rail_shortfall(ch.t, ch.frp_cmd, ch.frp_act, ch.load)
        if rail.first_idx is not None:
            fi_p = rail.first_idx
            events.append({
                "id": "hpfp_pressure_drop",
                "idx": fi_p,
                "t_s": round(float(ch.t[fi_p]), 1),
                "kind": "alert",
                "label": "HPFP Fuel Rail Pressure Drop",
                "short_label": "HPFP Drop",
                "detail": f"Rail pressure lagged target by {(ch.frp_cmd[fi_p] - ch.frp_act[fi_p]) / PSI_TO_KPA:.0f} PSI and stayed behind for {rail.longest_s:.0f} s: watch for P0087 / HPFP wear.",
                "sensor_id": "hpfp",
                "provenance": "MEASURED",
            })

    if ch.iat is not None and ch.aat is not None:
        soak_idx = np.where((ch.iat - ch.aat) >= 28.0)[0]
        if len(soak_idx) > 0:
            ii = int(soak_idx[0])
            events.append({
                "id": "iat_heat_soak",
                "idx": ii,
                "t_s": round(float(ch.t[ii]), 1),
                "kind": "watch",
                "label": "Intercooler Heat Soak",
                "short_label": "IAT Soak",
                "detail": f"Intake air climbed {ch.iat[ii] - ch.aat[ii]:.0f}Δ°C above ambient: reduces knock margin in hot weather.",
                "sensor_id": "iat",
                "provenance": "MEASURED",
            })

    events.sort(key=lambda e: (e["t_s"], 0 if e["kind"] == "alert" else 1))

    return events, stat_open_s, stat_crack_c
