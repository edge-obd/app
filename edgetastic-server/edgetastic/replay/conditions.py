from __future__ import annotations

from typing import Any

import numpy as np

from .channels import Channels
from ..limits import PRESSURE_HOLD_S
from .derived import Derived
from .samples import _build_spans


def evaluate(ch: Channels, derived: Derived):
    # ===== Compound Multi-Sensor Critical Condition Rules (8 Rules) =====
    def valid(arr):
        return np.isfinite(arr) if arr is not None else np.zeros(ch.n, dtype=bool)

    # Alternative evidence paths must overlap the other inputs on the same row.
    coverage = {
        "head_steam_pocket": valid(derived.cht_ect_arr) & valid(ch.load),
        "radiator_airflow_overheat": valid(derived.cht_ect_arr) & valid(ch.fan) & valid(ch.ags),
        "thermostat_stuck_open_cond": valid(ch.ect) & valid(ch.spd) & (ch.t >= 480),
        "tcc_slip_overheat": np.isin(ch.gear, [1, 2, 3, 4, 5, 6]) & valid(ch.spd) & (valid(ch.tcc_slip) | valid(derived.ratio_slip_arr)),
        "boost_leak_under_load": valid(derived.boost_err_arr) & valid(ch.load) & valid(ch.spd),
        "hpfp_lean_starvation": valid(derived.hpfp_def_arr) & valid(ch.load) & valid(ch.fuel_trim_sum),
        "knock_under_heat_load": valid(ch.knock_ret) & (valid(ch.ect) | valid(ch.load)),
        "charging_sag_under_load": valid(ch.vpwr) & (ch.t >= 30) & (valid(ch.alt_duty) | valid(ch.rpm)),
    }

    def _eval_compound(
        cid: str,
        title: str,
        area: str,
        trigger_text: str,
        conclusion: str,
        graph_id: str,
        short_span_label: str,
        mask: np.ndarray | None,
        peak_fn,
        hold_s: float = 1.0,
    ) -> tuple[dict[str, Any], list[dict[str, Any]]]:
        observed = coverage[cid]
        monitored = mask is not None and bool(_build_spans(ch.t, observed, "", ""))
        spans = _build_spans(ch.t, mask & observed, short_span_label, "red", hold_s) if monitored else []
        active = [i for span in spans for i in range(span["start_idx"], span["end_idx"] + 1)]
        duration = sum(span["end_s"] - span["start_s"] for span in spans)
        evidence = "Clear: no sustained window" if monitored else "Not Monitored: Missing PID or insufficient overlapping time"
        if active:
            evidence = peak_fn(np.array(active))
        return {
            "id": cid, "title": title, "area": area, "trigger_text": trigger_text,
            "conclusion": conclusion, "graph_id": graph_id, "short_span_label": short_span_label,
            "triggered": bool(active),
            "status": "triggered" if active else ("clear" if monitored else "insufficient_data"),
            "first_idx": active[0] if active else None,
            "first_t_s": round(float(ch.t[active[0]]), 3) if active else None,
            "active_indices": active, "duration_s": round(duration, 3), "peak_evidence": evidence,
        }, spans

    m_head_steam = (
        (derived.head.held & (derived.cht_ect_arr >= 12.0) & (ch.ect >= 85.0) & (ch.load >= 25.0))
        if (derived.cht_ect_arr is not None and ch.ect is not None and ch.load is not None)
        else None
    )
    m_rad_overheat = (
        ((ch.ect >= 98.0) & (ch.fan >= 80.0) & (ch.ags >= 80.0) & (derived.cht_ect_arr < 12.0))
        if (ch.ect is not None and derived.cht_ect_arr is not None)
        else None
    )
    m_stat_open = (
        ((ch.t >= 480.0) & (ch.ect < 70.0) & (ch.spd >= 20.0))
        if (ch.ect is not None and ch.spd is not None)
        else None
    )
    if ch.gear is not None and ch.spd is not None and (ch.tcc_slip is not None or derived.ratio_slip_arr is not None):
        slip_any = np.zeros(ch.n, dtype=bool)
        if ch.tcc_slip is not None:
            slip_any |= ch.tcc_slip >= 80.0
        if derived.ratio_slip_arr is not None:
            slip_any |= derived.ratio_slip_arr >= 6.0
        m_tcc_slip: np.ndarray | None = slip_any & (ch.gear >= 5.0) & (ch.spd >= 40.0)
    else:
        m_tcc_slip = None
    m_boost_leak = (
        (derived.boost.held & (ch.load >= 40.0) & (ch.spd >= 25.0))
        if (derived.boost_err_arr is not None and ch.load is not None and ch.spd is not None)
        else None
    )
    m_hpfp_starve = (
        ((derived.hpfp_def_arr >= 10.0) & (ch.load >= 35.0) & (ch.fuel_trim_sum >= 8.0))
        if (derived.hpfp_def_arr is not None and ch.load is not None and ch.fuel_trim_sum is not None)
        else None
    )
    if ch.knock_ret is not None:
        heat_or_load = (ch.load >= 38.0) | ((ch.ect >= 92.0) if ch.ect is not None else np.zeros(ch.n, dtype=bool))
        m_knock: np.ndarray | None = (ch.knock_ret >= 2.0) & heat_or_load
    else:
        m_knock = None
    if ch.vpwr is not None:
        alt_or_rpm = (ch.rpm >= 1000.0) | ((ch.alt_duty >= 80.0) if ch.alt_duty is not None else np.zeros(ch.n, dtype=bool))
        m_charge_sag: np.ndarray | None = (ch.vpwr < 12.4) & (ch.t >= 30.0) & alt_or_rpm
    else:
        m_charge_sag = None

    def _safe_peak_fmt(arr: np.ndarray | None, idxs: np.ndarray, mode: str = "max") -> float:
        vals = arr[idxs]
        vals = vals[np.isfinite(vals)]
        return float(np.min(vals) if mode == "min" else np.max(vals))

    compound_specs = [
        (
            "head_steam_pocket",
            "Low coolant or trapped air",
            "water passages of the cylinder head",
            "CHT−ECT ≥12Δ°C held 60 s & ECT ≥85°C & Load ≥25%",
            "The head metal gets hotter while the coolant does not follow. That can show low coolant before the gauge on the dash moves.",
            "cooling_thermal",
            "Low coolant?",
            m_head_steam,
            lambda idxs: f"Peak CHT−ECT +{_safe_peak_fmt(derived.cht_ect_arr, idxs):.1f}Δ°C · ECT {_safe_peak_fmt(ch.ect, idxs):.0f}°C",
        ),
        (
            "radiator_airflow_overheat",
            "Radiator Heat Rejection / Airflow Deficit",
            "Radiator Core / Cooling Fan / Water Pump",
            "ECT ≥98°C & Fan ≥80% & AGS ≥80% & CHT−ECT <12Δ°C",
            "Active grille shutters are wide open and fan is near full duty yet bulk coolant keeps climbing: points to fouled radiator core, weak fan module, or reduced coolant flow.",
            "cooling_thermal",
            "Radiator Overheat",
            m_rad_overheat,
            lambda idxs: f"Peak ECT {_safe_peak_fmt(ch.ect, idxs):.0f}°C · Fan {_safe_peak_fmt(ch.fan, idxs):.0f}%",
        ),
        (
            "thermostat_stuck_open_cond",
            "Thermostat Stuck Open / Over-Cooling",
            "Thermostat Housing & Bypass Loop",
            "Time ≥8:00 & ECT <70°C & Speed ≥20 mph",
            "After 8+ min of driving, coolant still has not reached normal operating temp: suspect stuck-open thermostat (P0128).",
            "cooling_thermal",
            "Stat Stuck Open",
            m_stat_open,
            lambda idxs: f"Max ECT {_safe_peak_fmt(ch.ect, idxs):.0f}°C",
        ),
        (
            "tcc_slip_overheat",
            "6F35 Converter / Clutch Slip Under Cruise",
            "6F35 Torque Converter Clutch & MERCON LV",
            "(TCC Slip ≥80 RPM or Ratio Slip ≥6%) & Gear ≥5 & Speed ≥40 mph",
            "Possible converter or ratio slip in highway overdrive. Confirm lockup command and rule out a gear change: generates excess shear heat that accelerates MERCON LV breakdown (do NOT clear adaptive tables).",
            "transmission_6f35",
            "TCC / Ratio Slip",
            m_tcc_slip,
            lambda idxs: " · ".join(
                f"Peak {name} {_safe_peak_fmt(arr, idxs):.1f}{unit}"
                for name, arr, unit in (("slip", ch.tcc_slip, " RPM"), ("ratio", derived.ratio_slip_arr, "%"))
                if valid(arr)[idxs].any()
            ),
        ),
        (
            "boost_leak_under_load",
            "Turbo Boost Leak / Underboost Under Load",
            "Turbo Charge Pipes & Intercooler Boots",
            "Boost Error ≥2.2 PSI held 5 s & Load ≥40% & Speed ≥25 mph",
            "Actual boost is falling meaningfully behind PCM request while under load: check intercooler hoses, loose clamps, diverter valve, or wastegate (P0299).",
            "drive_load_boost",
            "Boost Leak",
            m_boost_leak,
            lambda idxs: f"Peak boost deficit {_safe_peak_fmt(derived.boost_err_arr, idxs):.1f} PSI @ {_safe_peak_fmt(ch.load, idxs):.0f}% load",
        ),
        (
            "hpfp_lean_starvation",
            "GDI High-Pressure Fuel Rail Starvation",
            "GDI HPFP & High-Pressure Fuel Rail",
            "HPFP Deficit ≥10% & Load ≥35% & (STFT1+LTFT1) ≥+8%, held 5 s",
            "Fuel rail pressure drops below commanded while Bank 1 trims add fuel under load: classic early HPFP cam-follower/plunger wear or low-side supply restriction (P0087).",
            "fuel_hpfp_evap",
            "HPFP Starvation",
            m_hpfp_starve,
            lambda idxs: f"Peak deficit {_safe_peak_fmt(derived.hpfp_def_arr, idxs):.1f}% · Trim +{_safe_peak_fmt(ch.fuel_trim_sum, idxs):.1f}%",
            PRESSURE_HOLD_S,
        ),
        (
            "knock_under_heat_load",
            "Spark Knock Pull Under Heat / Load",
            "Combustion Chambers / Spark & Knock Control",
            "Knock Retard ≥2.0° & (ECT ≥92°C or Load ≥38%)",
            "PCM is actively pulling ignition timing to suppress detonation under heat/load: monitor fuel octane (use Top Tier), plug condition, and carbon deposits.",
            "ignition_knock_rpm",
            "Knock Event",
            m_knock,
            lambda idxs: f"Peak retard {_safe_peak_fmt(ch.knock_ret, idxs):.1f}°",
        ),
        (
            "charging_sag_under_load",
            "Charging Voltage Sag Under Active Load",
            "Battery / Grounds / Alternator",
            "VPWR <12.4 V & Time ≥30s & (Alt Duty ≥80% or RPM ≥1000)",
            "System voltage sags into battery-discharge territory despite running RPM or high alternator command: inspect the grounds and battery cables, and load-test the battery.",
            "electrical_chassis",
            "Charging Sag",
            m_charge_sag,
            lambda idxs: f"Min voltage {_safe_peak_fmt(ch.vpwr, idxs, 'min'):.2f} V",
        ),
    ]

    compound_conditions: list[dict[str, Any]] = []
    compound_spans_by_graph: dict[str, list[dict[str, Any]]] = {}
    for spec in compound_specs:
        cond, spans = _eval_compound(*spec)
        compound_conditions.append(cond)
        if spans:
            compound_spans_by_graph.setdefault(cond["graph_id"], []).extend(spans)

    return compound_conditions, compound_spans_by_graph
