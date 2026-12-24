from __future__ import annotations

from typing import Any

import numpy as np

from .channels import Channels
import math
from dataclasses import dataclass
from ..units import PSI_TO_KPA
from ..limits import boost_lag, head_spread, rail_shortfall
from .samples import _safe_pearson, _build_spans


@dataclass(frozen=True)
class Metrics:
    phases: list[str]
    effectiveness: dict[str, Any]
    max_kr: float | None
    avg_lambda: float | None
    total_misfires: float | None
    min_tpms_val: float | None
    max_wss_val: float | None
    max_tcc_hwy: float | None
    cross_correlations: list[dict[str, Any]]
    enough: dict[str, bool]


def summarize(ch: Channels, expected_crack_c: float, stat_open_s: float | None,
              stat_crack_c: float | None) -> Metrics:
    # Driving phases per sample
    phases: list[str] = []
    for i in range(ch.n):
        ec = float(ch.ect[i]) if ch.ect is not None and math.isfinite(ch.ect[i]) else np.nan
        sp = float(ch.spd[i])
        if ch.t[i] < 45 and ec < 45:
            phases.append("Cold Start")
        elif ec < 74 and ch.t[i] < 600:
            phases.append("Warm-Up")
        elif not math.isfinite(sp) or not math.isfinite(ec):
            phases.append("Unknown")
        elif sp <= 1.5:
            phases.append("Warm Idle" if ec >= 74 else "Cold Idle")
        elif sp >= 42.0:
            phases.append("Highway Cruise")
        else:
            phases.append("City Driving")

    # ===== Cooling Effectiveness & Driving Style =====
    dt = np.diff(ch.t, append=ch.t[-1])
    dt[dt > 5] = 0
    total = dt.sum()

    def share(*labels):
        return round(100 * float(dt[np.isin(phases, labels)].sum()) / total, 1) if total else 0.0

    def average(a):
        mask = np.isfinite(a) & (dt > 0)
        return round(float(np.average(a[mask], weights=dt[mask])), 1) if mask.any() else None

    warm_up_pct = share("Cold Start", "Warm-Up", "Cold Idle")
    hwy_pct = share("Highway Cruise")
    city_pct = share("City Driving")
    idle_pct = share("Warm Idle")
    avg_spd, avg_load = average(ch.spd), average(ch.load)
    amb_c = round(float(np.nanmedian(ch.aat)), 1) if np.isfinite(ch.aat).any() else None
    style_label = "Highway-Dominant" if hwy_pct >= 50 else ("City / Short-Trip" if city_pct + idle_pct >= 55 else "Mixed Driving")
    if avg_spd is None or ch.ect is None:
        style_label = "Insufficient data"

    # Load-normalized warm-up rate
    norm_rate = None
    norm_status = "No Cold Start" if ch.ect is not None and ch.ect[0] >= 55 else "Insufficient data"
    norm_tone = "gray"
    if ch.ect is not None and ch.ect[0] < 55.0:
        end_i = int(np.argmax(ch.ect >= 75.0)) if np.any(ch.ect >= 75.0) else min(ch.n - 1, int(np.argmax(ch.t >= 480.0)))
        if end_i > 0 and np.isfinite(ch.ect[end_i]) and np.diff(ch.t[:end_i + 1]).max() <= 5:
            d_ect = float(ch.ect[end_i] - ch.ect[0])
            dt_min = np.diff(ch.t[: end_i + 1], prepend=ch.t[0]) / 60.0
            heat_units = float(np.sum(np.maximum(10.0, ch.load[: end_i + 1]) * np.maximum(650.0, ch.rpm[: end_i + 1]) / 1000.0 * dt_min))
            if heat_units > 1.0:
                norm_rate = round((d_ect / heat_units) * 10.0, 2)
                if norm_rate < 1.35:
                    norm_status, norm_tone = "Slow: Check Thermostat", "red"
                elif norm_rate > 5.8:
                    norm_status, norm_tone = "Fast: Watch Coolant Level", "amber"
                else:
                    norm_status, norm_tone = "Normal Warm-Up", "green"

    head = head_spread(ch.t, ch.cht, ch.ect)
    boost = boost_lag(ch.t, ch.boost_des, ch.boost_act)
    rail = rail_shortfall(ch.t, ch.frp_cmd, ch.frp_act, ch.load)
    has_spread = False
    cht_spread_max = None
    cht_status = "No CHT PID"
    cht_tone = "gray"
    if ch.cht is not None and ch.ect is not None:
        has_spread = bool(np.any(np.isfinite(ch.cht - ch.ect)))
        cht_spread_max = round(head.peak, 1) if head.peak is not None else None
        cht_status = {
            "Alert": "Alert: Air Pocket / Low Coolant?",
            "Watch": f"Watch: Over 12Δ°C for {head.longest_s:.0f} s" if head.longest_s > 0 else "Watch Spread",
            "Normal": "Normal Head Margin",
        }.get(head.status, "Engine Not Warm" if has_spread else cht_status)
        cht_tone = head.tone

    rej_score = None
    rej_status = "Insufficient Warm Data"
    rej_tone = "gray"
    if ch.ect is not None:
        warm_m = (ch.t >= 360.0) & np.isfinite(ch.ect)
        if has_spread and _build_spans(ch.t, warm_m, "", "", 30):
            avg_ect_warm = float(np.average(ch.ect[warm_m], weights=dt[warm_m]))
            excess_over_target = max(0.0, avg_ect_warm - (expected_crack_c + 6.0))
            below_target = max(0.0, 72.0 - avg_ect_warm)
            penalty = excess_over_target * 4.5 + below_target * 4.0
            if head.longest_s > 0:  # over the limit at all: keep it out of the score's best range
                penalty += 22.0
            rej_score = int(max(10, min(100, round(100.0 - penalty))))
            if rej_score >= 78:
                rej_status, rej_tone = "Healthy Cooling", "green"
            elif rej_score >= 55:
                rej_status, rej_tone = "Watch / Marginal", "amber"
            else:
                rej_status, rej_tone = "Degraded Cooling", "red"

    effectiveness = {
        "driving_style": {
            "style_label": style_label,
            "warm_up_pct": warm_up_pct,
            "city_pct": city_pct,
            "highway_pct": hwy_pct,
            "idle_pct": idle_pct,
            "avg_speed_mph": avg_spd,
            "avg_load_pct": avg_load,
            "ambient_c": amb_c,
        },
        "cooling": {
            "thermostat_detected": stat_open_s is not None,
            "thermostat_open_s": stat_open_s,
            "thermostat_crack_temp_c": stat_crack_c,
            "expected_crack_temp_c": expected_crack_c,
            "normalized_warmup_rate": norm_rate,
            "warmup_status": norm_status,
            "warmup_tone": norm_tone,
            "cht_ect_max_spread_c": cht_spread_max,
            "cht_status": cht_status,
            "cht_tone": cht_tone,
            "thermal_rejection_score_pct": rej_score,
            "rejection_status": rej_status,
            "rejection_tone": rej_tone,
            "honesty_note": "OBD cannot see reservoir level directly: confirm any tiny early seepage (~200 mL) with a physical cold degas-bottle mark.",
        },
    }

    # ===== Cross-Correlations =====
    r_load_ect = _safe_pearson(ch.load, ch.ect)
    r_load_cht = _safe_pearson(ch.load, ch.cht) if ch.cht is not None else None
    r_boost = _safe_pearson(ch.boost_des, ch.boost_act) if (ch.boost_des is not None and ch.boost_act is not None) else None
    r_spd_tft = _safe_pearson(ch.spd, ch.tft) if ch.tft is not None else None
    r_load_ft = _safe_pearson(ch.load, ch.fuel_trim_sum) if ch.fuel_trim_sum is not None else None
    r_rpm_v = _safe_pearson(ch.rpm, ch.vpwr) if ch.vpwr is not None else None
    r_frp = _safe_pearson(ch.frp_cmd, ch.frp_act) if (ch.frp_cmd is not None and ch.frp_act is not None) else None

    max_boost_lag = float(np.fmax.reduce(ch.boost_des - ch.boost_act, initial=0)) if (ch.boost_des is not None and ch.boost_act is not None) else 0.0
    max_frp_lag = float(np.fmax.reduce(ch.frp_cmd - ch.frp_act, initial=0)) if (ch.frp_cmd is not None and ch.frp_act is not None) else 0.0
    max_kr = float(np.nanmax(ch.knock_ret)) if (ch.knock_ret is not None and np.any(np.isfinite(ch.knock_ret))) else 0.0
    avg_lambda = float(np.nanmean(ch.o2_lambda)) if (ch.o2_lambda is not None and np.any(np.isfinite(ch.o2_lambda))) else None
    total_misfires = int(np.nansum(ch.misfire)) if (ch.misfire is not None and np.any(np.isfinite(ch.misfire))) else 0
    min_tpms_val = float(np.nanmin(ch.tpms_min)) if (ch.tpms_min is not None and np.any(np.isfinite(ch.tpms_min))) else None
    max_wss_val = float(np.nanmax(ch.wss_spread)) if (ch.wss_spread is not None and np.any(np.isfinite(ch.wss_spread))) else None
    max_tcc_hwy = float(np.nanmax(ch.tcc_slip[ch.gear == 6])) if (ch.gear is not None and ch.tcc_slip is not None and np.any((ch.gear == 6) & np.isfinite(ch.tcc_slip))) else 0.0
    min_vpwr_run = float(np.nanmin(ch.vpwr[ch.t >= 30.0])) if (ch.vpwr is not None and np.any((ch.t >= 30.0) & np.isfinite(ch.vpwr))) else 13.5
    max_abs_ft = float(np.fmax.reduce(np.abs(ch.fuel_trim_sum), initial=0)) if ch.fuel_trim_sum is not None else 0.0

    cross_correlations = [
        {
            "id": "load_vs_thermal",
            "pair": "Engine Load vs. Coolant & Head Temp",
            "r_value": r_load_cht if r_load_cht is not None else r_load_ect,
            "status": "Alert" if head.alert or (rej_score is not None and rej_score < 55) else ("Watch" if head.status == "Watch" or (rej_score is not None and rej_score < 78) else "Normal"),
            "tone": "red" if head.alert or (rej_score is not None and rej_score < 55) else ("amber" if head.status == "Watch" or (rej_score is not None and rej_score < 78) else "green"),
            "linked_fault": "TSB 19-2346 Coolant Loss / Radiator / Stat",
            "explanation": f"Max CHT–ECT spread: {f'{cht_spread_max:.1f}Δ°C' if cht_spread_max is not None else 'n/a'} · Load-normalized warm-up: {norm_status}.",
        },
        {
            "id": "boost_tracking",
            "pair": "Requested vs. Actual Turbo Boost",
            "r_value": r_boost,
            "status": boost.status,
            "tone": boost.tone,
            "linked_fault": "Boost Leak (P0299) / Charge Pipes",
            "explanation": f"Max target-minus-actual boost lag: {max_boost_lag / PSI_TO_KPA:.1f} PSI. Longest over 2.2 PSI: {boost.longest_s:.1f} s." if (ch.boost_des is not None and ch.boost_act is not None) else "Boost target PID not present in this scan.",
        },
        {
            "id": "speed_vs_6f35",
            "pair": "Highway Speed vs. 6F35 Temp & TCC Slip",
            "r_value": r_spd_tft,
            "status": "Alert" if max_tcc_hwy >= 80.0 else "Normal",
            "tone": "red" if max_tcc_hwy >= 80.0 else "green",
            "linked_fault": "6F35 Converter Slip (P0741) / MERCON LV",
            "explanation": f"Peak 6th-gear TCC slip: {max_tcc_hwy:.0f} RPM (healthy locked <40 RPM).",
        },
        {
            "id": "load_vs_fuel_trim",
            "pair": "Engine Load vs. Bank 1 Fuel Trim",
            "r_value": r_load_ft,
            "status": "Watch" if max_abs_ft >= 12.0 else "Normal",
            "tone": "amber" if max_abs_ft >= 12.0 else "green",
            "linked_fault": "EVAP Purge (P1450) / Vacuum / HPFP (P0087)",
            "explanation": f"Peak |STFT1+LTFT1|: {max_abs_ft:.1f}% (healthy within ±10%)." if ch.fuel_trim_sum is not None else "Bank 1 fuel trim PIDs not present.",
        },
        {
            "id": "rpm_vs_vpwr",
            "pair": "RPM / Load vs. Charging Voltage",
            "r_value": r_rpm_v,
            "status": "Alert" if min_vpwr_run < 12.4 else "Normal",
            "tone": "red" if min_vpwr_run < 12.4 else "green",
            "linked_fault": "Battery / Alternator / BMS Grounds",
            "explanation": f"Lowest running voltage: {min_vpwr_run:.2f} V (target 12.8–14.8 V).",
        },
        {
            "id": "hpfp_and_knock",
            "pair": "GDI Fuel Rail Tracking & Knock Margin",
            "r_value": r_frp,
            "status": "Alert" if (rail.alert or max_kr >= 3.0) else ("Watch" if max_kr >= 1.5 else "Normal"),
            "tone": "red" if (rail.alert or max_kr >= 3.0) else ("amber" if max_kr >= 1.5 else "green"),
            "linked_fault": "HPFP (P0087) / Knock / Heat Soak",
            "explanation": f"Max rail lag: {max_frp_lag / PSI_TO_KPA:.0f} PSI, longest over limit {rail.longest_s:.1f} s · Peak knock retard: {max_kr:.1f}°." if (ch.frp_cmd is not None or ch.knock_ret is not None) else "HPFP / knock PIDs not present.",
        },
    ]

    enough = {
        "load_vs_thermal": cht_spread_max is not None or rej_score is not None,
        "speed_vs_6f35": ch.gear is not None and ch.tcc_slip is not None and np.any((ch.gear == 6) & np.isfinite(ch.tcc_slip)),
        "rpm_vs_vpwr": ch.vpwr is not None and np.any((ch.t >= 30) & np.isfinite(ch.vpwr)),
        "hpfp_and_knock": ch.knock_ret is not None,
    }
    for corr in cross_correlations:
        if corr["r_value"] is None or not enough.get(corr["id"], True):
            corr.update(status="Not Monitored", tone="gray", explanation="Missing PID, constant signal or too few paired readings.")

    return Metrics(
        phases=phases,
        effectiveness=effectiveness,
        max_kr=max_kr,
        avg_lambda=avg_lambda,
        total_misfires=total_misfires,
        min_tpms_val=min_tpms_val,
        max_wss_val=max_wss_val,
        max_tcc_hwy=max_tcc_hwy,
        cross_correlations=cross_correlations,
        enough=enough,
    )
