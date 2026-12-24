from __future__ import annotations

from typing import Any

import numpy as np

from .channels import Channels
import math
from dataclasses import dataclass
from ..units import PSI_TO_KPA
from ..gears import ratio_slip_pct as check_6f35_ratio_slip_pct
from ..limits import (
    HEAD_HOLD_S, PRESSURE_HOLD_S, Verdict, boost_lag, head_spread, rail_shortfall,
)
from .samples import _build_spans, _to_list


@dataclass(frozen=True)
class Derived:
    cht_ect_arr: np.ndarray | None
    iat_aat_arr: np.ndarray | None
    boost_err_arr: np.ndarray | None
    hpfp_def_arr: np.ndarray | None
    ratio_slip_arr: np.ndarray | None
    tft_margin_min: float | None
    charge_stress_arr: np.ndarray | None
    lspi_spans: list[dict[str, Any]]
    pk_cht_ect: float | None
    pk_iat_aat: float | None
    pk_boost_err: float | None
    pk_hpfp_def: float | None
    pk_ratio_slip: float | None
    pk_charge_stress: float | None
    derived_signals: list[dict[str, Any]]
    head: Verdict
    boost: Verdict
    rail: Verdict


def derive(ch: Channels) -> Derived:
    # Derived critical engineering arrays (reusing single source of truth helpers)
    cht_ect_arr = (ch.cht - ch.ect) if (ch.cht is not None and ch.ect is not None) else None
    iat_aat_arr = (ch.iat - ch.aat) if (ch.iat is not None and ch.aat is not None) else None
    boost_err_arr = (
        np.maximum(0.0, (ch.boost_des - ch.boost_act) / PSI_TO_KPA)
        if (ch.boost_des is not None and ch.boost_act is not None)
        else None
    )
    hpfp_def_arr = (
        100.0 * (ch.frp_cmd - ch.frp_act) / np.where(ch.frp_cmd > 0, ch.frp_cmd, np.nan)
        if (ch.frp_cmd is not None and ch.frp_act is not None)
        else None
    )
    ratio_slip_arr: np.ndarray | None = None
    if ch.gear is not None and ch.rpm is not None and ch.spd is not None:
        ratio_slip_arr = np.array(
            [
                check_6f35_ratio_slip_pct(float(ch.rpm[i]), float(ch.spd[i]), str(int(ch.gear[i])))
                if (math.isfinite(ch.rpm[i]) and math.isfinite(ch.spd[i]) and math.isfinite(ch.gear[i]) and ch.gear[i] in (4, 5, 6) and ch.spd[i] >= 8.0 and ch.rpm[i] > 0)
                else np.nan
                for i in range(ch.n)
            ],
            dtype=float,
        )
    tft_margin_min = float(np.nanmin(96.0 - ch.tft)) if (ch.tft is not None and np.any(np.isfinite(ch.tft))) else None
    charge_stress_arr: np.ndarray | None = None
    if ch.vpwr is not None and ch.alt_duty is not None:
        stress = np.clip((13.8 - ch.vpwr) * 28.0 + ch.alt_duty * 0.42, 0.0, 100.0)
        charge_stress_arr = np.where(ch.t >= 30, stress, np.nan)

    lspi_spans = (
        _build_spans(ch.t, (ch.rpm >= 1300.0) & (ch.rpm <= 2250.0) & (ch.load >= 65.0) & (ch.boost_act_psi >= 5.0), "LSPI Risk Zone", "amber")
        if ch.boost_act_psi is not None
        else []
    )

    def _peak(arr: np.ndarray | None) -> float | None:
        if arr is None or not np.any(np.isfinite(arr)):
            return None
        return float(np.nanmax(arr))

    # Verdicts, not single peaks: see limits.py
    head = head_spread(ch.t, ch.cht, ch.ect)
    boost = boost_lag(ch.t, ch.boost_des, ch.boost_act)
    rail = rail_shortfall(ch.t, ch.frp_cmd, ch.frp_act, ch.load)
    pk_cht_ect = head.peak
    pk_iat_aat = _peak(iat_aat_arr)
    pk_boost_err = boost.peak
    pk_hpfp_def = rail.peak
    pk_ratio_slip = _peak(ratio_slip_arr)
    pk_charge_stress = _peak(charge_stress_arr)

    derived_signals: list[dict[str, Any]] = [
        {
            "id": "cht_ect_spread",
            "title": "CHT − ECT Head-Coolant Spread",
            "formula": "PCM.CHT − PCM.ECT",
            "kind": "temp_delta_c",
            "unit_us": "Δ°F",
            "unit_metric": "Δ°C",
            "values": _to_list(cht_ect_arr, 1) if cht_ect_arr is not None else [],
            "peak_val": pk_cht_ect,
            "threshold_label": f"Warm: Watch ≥+9Δ°C · Alert ≥+12Δ°C held {HEAD_HOLD_S:.0f} s · longest here {head.longest_s:.0f} s",
            "status": head.status,
            "tone": head.tone,
            "graph_id": "cooling_thermal",
            "why": "Spikes before the dash temp gauge moves when steam/air pockets or TSB 19-2346 coolant loss form around cylinders 2 & 3.",
        },
        {
            "id": "iat_aat_soak",
            "title": "Intercooler Heat Soak (IAT − AAT)",
            "formula": "PCM.IAT − PCM.AAT",
            "kind": "temp_delta_c",
            "unit_us": "Δ°F",
            "unit_metric": "Δ°C",
            "values": _to_list(iat_aat_arr, 1) if iat_aat_arr is not None else [],
            "peak_val": pk_iat_aat,
            "threshold_label": "Watch ≥+28Δ°C above ambient",
            "status": "Watch" if (pk_iat_aat is not None and pk_iat_aat >= 28.0) else ("Normal" if pk_iat_aat is not None else "Not Monitored"),
            "tone": "amber" if (pk_iat_aat is not None and pk_iat_aat >= 28.0) else ("green" if pk_iat_aat is not None else "gray"),
            "graph_id": "cooling_thermal",
            "why": "Hot charge air cuts knock margin and can force timing pull on hot climbs.",
        },
        {
            "id": "boost_error",
            "title": "Boost Error / Charge-Pipe Lag",
            "formula": "max(0, BOOST_DES − BOOST_ACT)",
            "kind": "psi",
            "unit_us": "PSI",
            "unit_metric": "kPa",
            "values": _to_list(boost_err_arr, 2) if boost_err_arr is not None else [],
            "peak_val": pk_boost_err,
            "threshold_label": f"Watch ≥1.2 PSI · Alert ≥2.2 PSI, held {PRESSURE_HOLD_S:.0f} s · longest here {boost.longest_s:.1f} s",
            "status": boost.status,
            "tone": boost.tone,
            "graph_id": "drive_load_boost",
            "why": "Separates healthy turbo spool from leaking intercooler boots, loose clamps, or wastegate issues (P0299).",
        },
        {
            "id": "hpfp_deficit",
            "title": "GDI HPFP Rail Pressure Deficit",
            "formula": "100 × (FRP_CMD − FRP_ACT) / FRP_CMD",
            "kind": "raw",
            "unit_us": "%",
            "unit_metric": "%",
            "values": _to_list(hpfp_def_arr, 1) if hpfp_def_arr is not None else [],
            "peak_val": pk_hpfp_def,
            "threshold_label": f"Alert ≥12% at ≥35% load, or ≥218 PSI, held {PRESSURE_HOLD_S:.0f} s · longest here {rail.longest_s:.1f} s",
            "status": rail.status,
            "tone": rail.tone,
            "graph_id": "fuel_hpfp_evap",
            "why": "Reveals cam-driven HPFP fatigue or low-side fuel restriction before lean misfires or P0087 occur.",
        },
        {
            "id": "trans_ratio_slip",
            "title": "6F35 Gear-Ratio Slip (4th–6th)",
            "formula": "RPM vs. 6F35 Gear Table (3.16 FD)",
            "kind": "raw",
            "unit_us": "%",
            "unit_metric": "%",
            "values": _to_list(ratio_slip_arr, 1) if ratio_slip_arr is not None else [],
            "peak_val": pk_ratio_slip,
            "threshold_label": "Alert ≥6.0% slip in gears 4–6",
            "status": "Alert" if (pk_ratio_slip is not None and pk_ratio_slip >= 6.0) else ("Normal" if pk_ratio_slip is not None else "Not Monitored"),
            "tone": "red" if (pk_ratio_slip is not None and pk_ratio_slip >= 6.0) else ("green" if pk_ratio_slip is not None else "gray"),
            "graph_id": "transmission_6f35",
            "why": "Cross-checks internal clutch & TCC slip purely from RPM/Speed/Gear even when TCM.TCC_SLIP PID isn't logged.",
        },
        {
            "id": "bms_charging_stress",
            "title": "Smart BMS Charging Stress Index",
            "formula": "(13.8 − VPWR)×28 + ALT_DUTY×0.42",
            "kind": "raw",
            "unit_us": "%",
            "unit_metric": "%",
            "values": _to_list(charge_stress_arr, 1) if charge_stress_arr is not None else [],
            "peak_val": pk_charge_stress,
            "threshold_label": "After 30 s · Watch ≥45% · Alert ≥65%",
            "status": "Alert" if (pk_charge_stress is not None and pk_charge_stress >= 65.0) else ("Watch" if (pk_charge_stress is not None and pk_charge_stress >= 45.0) else ("Normal" if pk_charge_stress is not None else "Not Monitored")),
            "tone": "red" if (pk_charge_stress is not None and pk_charge_stress >= 65.0) else ("amber" if (pk_charge_stress is not None and pk_charge_stress >= 45.0) else ("green" if pk_charge_stress is not None else "gray")),
            "graph_id": "electrical_chassis",
            "why": "Distinguishes healthy low-load Smart BMS coast-float from a sagging alternator or weak battery under heavy duty.",
        },
    ]

    for ds in derived_signals:
        if ds["peak_val"] is not None:
            ds["peak_val"] = round(ds["peak_val"], 3)
        else:
            ds["threshold_label"] = "Missing PID or no eligible readings"

    return Derived(
        cht_ect_arr=cht_ect_arr,
        iat_aat_arr=iat_aat_arr,
        boost_err_arr=boost_err_arr,
        hpfp_def_arr=hpfp_def_arr,
        ratio_slip_arr=ratio_slip_arr,
        tft_margin_min=tft_margin_min,
        charge_stress_arr=charge_stress_arr,
        lspi_spans=lspi_spans,
        pk_cht_ect=pk_cht_ect,
        pk_iat_aat=pk_iat_aat,
        pk_boost_err=pk_boost_err,
        pk_hpfp_def=pk_hpfp_def,
        pk_ratio_slip=pk_ratio_slip,
        pk_charge_stress=pk_charge_stress,
        derived_signals=derived_signals,
        head=head,
        boost=boost,
        rail=rail,
    )
