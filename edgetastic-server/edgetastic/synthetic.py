"""SIMULATED drives with one fault built in each, to try the pages and the rules. They never mix with real drives."""

from __future__ import annotations

import math

import numpy as np
import pandas as pd

from .parsers import parse_forscan_or_logger_bytes
from .storage import clear_simulated, store_trip
from .gears import expected_rpm as expected_rpm_for_gear

SCENARIOS: list[dict[str, str]] = [
    {"id": "normal_operation", "label": "Normal Operation (Baseline)", "expected_subsystem": "none", "expected_fault": "normal_variation"},
    {"id": "thermostat_stuck_open", "label": "Thermostat Stuck Open (P0128)", "expected_subsystem": "Cooling", "expected_fault": "thermostat_stuck_open"},
    {"id": "reduced_radiator_efficiency", "label": "Reduced Radiator Efficiency", "expected_subsystem": "Cooling", "expected_fault": "radiator_fouling"},
    {"id": "gradual_coolant_loss", "label": "Gradual Coolant Loss (TSB 19-2346 Watch)", "expected_subsystem": "Cooling", "expected_fault": "coolant_loss_intrusion_watch"},
    {"id": "intermittent_misfire", "label": "Intermittent Cold/Load Misfire", "expected_subsystem": "Ignition", "expected_fault": "misfire_detected"},
    {"id": "boost_leak", "label": "Turbo Charge-Air Boost Leak (P0299)", "expected_subsystem": "Turbocharger", "expected_fault": "boost_leak"},
    {"id": "fuel_trim_drift", "label": "Lean Fuel Trim Drift (Bank 1)", "expected_subsystem": "Fuel system", "expected_fault": "fuel_trim_drift"},
    {"id": "weak_battery", "label": "Weak 12V Battery Cranking Sag", "expected_subsystem": "Battery", "expected_fault": "weak_battery"},
    {"id": "charging_deterioration", "label": "Alternator Charging Deterioration", "expected_subsystem": "Charging", "expected_fault": "charging_deterioration"},
    {"id": "transmission_slip", "label": "6F35 Transmission / TCC Slip & High TFT", "expected_subsystem": "Transmission", "expected_fault": "transmission_slip"},
    {"id": "wheel_speed_dropout", "label": "Wheel-Speed Sensor Dropout (RL)", "expected_subsystem": "Brakes", "expected_fault": "wheel_speed_dropout"},
    {"id": "tire_pressure_loss", "label": "Gradual Tire Pressure Loss (FR)", "expected_subsystem": "Tires", "expected_fault": "tire_pressure_loss"},
    {"id": "worn_suspension", "label": "Worn Damper Vertical Oscillation", "expected_subsystem": "Suspension", "expected_fault": "worn_suspension"},
    {"id": "increasing_vibration", "label": "Increasing Rotational Vibration (NVH)", "expected_subsystem": "Wheel bearings", "expected_fault": "increasing_vibration"},
]


def _build_scenario_df(scenario_id: str, seed: int = 42) -> pd.DataFrame:
    rng = np.random.default_rng(seed)
    n = 480  # 1,440 s (24 min) sampled at 3 s interval: compact yet covers cold start -> urban -> cruise -> idle
    t = np.arange(n, dtype=float) * 3.0
    ambient_c = 20.0

    # Shared realistic drive cycle: cold soak -> urban -> highway cruise -> warm idle
    speed = np.zeros(n)
    gear = np.ones(n)
    for i, ts in enumerate(t):
        if ts < 30:
            speed[i], gear[i] = 0.0, 1
        elif ts < 300:
            speed[i] = 28.0 + 10.0 * math.sin(ts / 35.0)
            gear[i] = 4 if speed[i] > 28 else 3
        elif ts < 1050:
            speed[i] = 55.0 + 4.0 * math.sin(ts / 80.0)
            gear[i] = 6
        elif ts < 1260:
            speed[i] = 24.0 + 8.0 * math.cos(ts / 25.0)
            gear[i] = 3
        else:
            speed[i], gear[i] = 0.0, 1
    speed = np.clip(speed + rng.normal(0, 0.3, n), 0.0, 75.0)

    # RPM from 6F35 expected ratios
    rpm = np.array([
        (760.0 if s < 1.0 else expected_rpm_for_gear(float(s), str(int(g)), tcc_slip_pct=1.0))
        for s, g in zip(speed, gear)
    ]) + rng.normal(0, 12.0, n)

    load_pct = np.where(speed < 1.0, 18.0, 26.0 + 0.38 * speed + rng.normal(0, 1.5, n))
    ect = np.zeros(n)
    cht = np.zeros(n)
    ags = np.zeros(n)
    fan = np.zeros(n)
    tft = np.zeros(n)
    ect_val, tft_val = ambient_c, ambient_c
    stat_cracked = False
    crack_timer = 0
    for i, ts in enumerate(t):
        if scenario_id == "thermostat_stuck_open":
            target_ect = 63.0
            rate = 0.005
            ect_val += (target_ect - ect_val) * rate * 3.0
        else:
            # Realistic thermostat (~82 C / 180 F) crack-open physics:
            # Warm quickly in closed bypass loop, crack at ~82 C causing brief ~2.2 C radiator-mix dip
            if not stat_cracked:
                ect_val += (96.0 - ect_val) * 0.011 * 3.0
                if ect_val >= 82.0:
                    stat_cracked = True
                    crack_timer = 9  # ~27 s mixing dip
            elif crack_timer > 0:
                ect_val -= 0.28
                crack_timer -= 1
            else:
                target_ect = 84.0
                rate = 0.009
                if scenario_id == "reduced_radiator_efficiency" and ts > 650:
                    target_ect = 109.0
                    rate = 0.010
                if scenario_id == "gradual_coolant_loss" and ts > 450:
                    target_ect = 94.0 + 18.0 * ((ts - 450) / 990.0)
                    rate = 0.014
                ect_val += (target_ect - ect_val) * rate * 3.0

        target_tft = 84.0 if scenario_id != "transmission_slip" else 118.0
        tft_val += (target_tft - tft_val) * 0.003 * 3.0
        ect_s = ect_val + rng.normal(0, 0.22)
        ect[i] = ect_s
        tft[i] = tft_val + rng.normal(0, 0.3)

        # CHT: normally tracks ECT + 4.5..6.5 C; on gradual_coolant_loss, diverges +12..18 C (steam/air pocket)
        cht_offset = 5.4 + 0.02 * load_pct[i]
        if scenario_id == "gradual_coolant_loss" and ts > 450:
            cht_offset += 12.5 + 5.5 * min(1.0, (ts - 450.0) / 600.0)
        elif scenario_id == "reduced_radiator_efficiency" and ts > 650:
            cht_offset += 2.8
        cht[i] = ect_s + cht_offset + rng.normal(0, 0.28)

        # Active Grille Shutters (AGS): 0% closed during warm-up, 15% aero closed at cool cruise, 70-100% open hot/loaded
        if ect_s < 78.0:
            ags_val = 0.0
        elif scenario_id in ("reduced_radiator_efficiency", "gradual_coolant_loss") and ect_s > 92.0:
            ags_val = 100.0
        elif speed[i] > 48.0 and ect_s < 85.0 and load_pct[i] < 54.0:
            ags_val = 15.0
        elif ect_s >= 84.0 or speed[i] < 2.0:
            ags_val = 82.0
        else:
            ags_val = 65.0
        ags[i] = np.clip(ags_val + rng.normal(0, 0.8), 0.0, 100.0)

        # Radiator cooling fan duty (%)
        if scenario_id in ("reduced_radiator_efficiency", "gradual_coolant_loss") and ect_s > 93.0:
            fan_val = 94.0
        elif ect_s > 86.0 and speed[i] < 12.0:
            fan_val = 58.0
        elif ect_s > 88.0:
            fan_val = 42.0
        else:
            fan_val = 0.0
        fan[i] = np.clip(fan_val + rng.normal(0, 0.8), 0.0, 100.0)

    iat = ambient_c + 6.0 + 0.04 * speed + rng.normal(0, 0.4, n)
    baro = np.full(n, 100.8) + rng.normal(0, 0.05, n)
    boost_des = np.where(speed > 35, 118.0 + 0.45 * load_pct, 92.0)
    boost_act = boost_des + rng.normal(0, 1.2, n)
    stft1 = rng.normal(0.5, 1.4, n)
    ltft1 = rng.normal(1.2, 0.4, n)
    misfire = np.zeros(n)
    vpwr = np.where(t < 15, 12.5, 13.9) + rng.normal(0, 0.06, n)
    tcc_slip = np.where(gear == 6, rng.normal(14.0, 4.0, n), rng.normal(45.0, 12.0, n))
    wss_fl = speed + rng.normal(0, 0.15, n)
    wss_fr = speed + rng.normal(0, 0.15, n)
    wss_rl = speed + rng.normal(0, 0.15, n)
    wss_rr = speed + rng.normal(0, 0.15, n)
    tpms_fl = np.full(n, 35.0) + rng.normal(0, 0.1, n)
    tpms_fr = np.full(n, 35.0) + rng.normal(0, 0.1, n)
    tpms_rl = np.full(n, 35.0) + rng.normal(0, 0.1, n)
    tpms_rr = np.full(n, 35.0) + rng.normal(0, 0.1, n)
    accel_z = rng.normal(0.0, 0.04, n)
    vib_rms = 0.03 + 0.0007 * speed + rng.normal(0, 0.004, n)

    # New v0.6.A critical 2.0L EcoBoost / 6F35 telemetry channels (Bank 1 only)
    frp_cmd = np.clip(3800.0 + 135.0 * load_pct + 0.85 * rpm + rng.normal(0, 120.0, n), 3500.0, 18500.0)
    frp_act = frp_cmd + rng.normal(0, 160.0, n)
    evap_purge = np.where((ect > 65.0) & (speed > 12.0), np.clip(14.0 + 0.45 * load_pct + rng.normal(0, 2.5, n), 0.0, 68.0), 0.0)
    spark_adv = np.where(speed < 1.5, 10.5, np.where(load_pct > 55.0, 13.5, 28.0)) + rng.normal(0, 0.9, n)
    knock_ret = np.clip(rng.normal(0.0, 0.15, n), 0.0, 0.6)
    o2_lambda = np.where(load_pct > 62.0, 0.88, 1.00) + rng.normal(0, 0.012, n)
    throttle = np.clip(11.0 + 0.46 * load_pct + rng.normal(0, 0.9, n), 8.0, 88.0)
    oil_temp = np.zeros(n)
    eot_val = ambient_c
    for i in range(n):
        target_eot = max(ambient_c, ect[i] + 5.5 + 0.05 * load_pct[i])
        eot_val += (target_eot - eot_val) * 0.004 * 3.0
        oil_temp[i] = eot_val + rng.normal(0, 0.25)
    gear_cmd = gear.copy()
    alt_duty = np.clip(34.0 + 0.18 * (fan > 30.0).astype(float) * 100.0 + rng.normal(0, 2.0, n), 20.0, 72.0)

    # Inject scenario-specific ground-truth physics faults
    if scenario_id == "boost_leak":
        boost_act = np.where(boost_des > 110.0, boost_des - 28.0 + rng.normal(0, 2.0, n), boost_act)
        ltft1 -= 4.0
    elif scenario_id == "fuel_trim_drift":
        ltft1 = 15.8 + rng.normal(0, 0.8, n)
        stft1 = 4.2 + rng.normal(0, 1.8, n)
        frp_act = np.where(load_pct > 40.0, frp_cmd - 2200.0 + rng.normal(0, 200.0, n), frp_act)
        o2_lambda = o2_lambda + 0.05
    elif scenario_id == "intermittent_misfire":
        misfire[8:30] = rng.integers(1, 5, 22)
        misfire[210:228] = rng.integers(1, 4, 18)
        knock_ret[205:232] = np.clip(2.4 + rng.normal(0.5, 0.4, 27), 1.5, 4.5)
    elif scenario_id == "reduced_radiator_efficiency":
        knock_ret[(t > 800) & (load_pct > 40.0)] = np.clip(2.8 + rng.normal(0.4, 0.35, int(np.sum((t > 800) & (load_pct > 40.0)))), 1.6, 4.2)
    elif scenario_id == "gradual_coolant_loss":
        knock_ret[(t > 780) & (load_pct > 38.0)] = np.clip(3.2 + rng.normal(0.3, 0.35, int(np.sum((t > 780) & (load_pct > 38.0)))), 1.8, 4.8)
    elif scenario_id == "weak_battery":
        vpwr = np.where(t < 15, 11.4, np.where(t < 24, 9.1, 13.7)) + rng.normal(0, 0.08, n)
    elif scenario_id == "charging_deterioration":
        vpwr = np.where(t < 15, 12.1, 11.9 - 0.0005 * t) + rng.normal(0, 0.08, n)
        alt_duty = np.where(t >= 15, np.clip(95.0 + rng.normal(0, 1.5, n), 92.0, 99.0), alt_duty)
    elif scenario_id == "transmission_slip":
        rpm = np.where(gear == 6, rpm * 1.13, rpm)
        tcc_slip = np.where(gear == 6, rng.normal(185.0, 22.0, n), tcc_slip)
    elif scenario_id == "wheel_speed_dropout":
        drop_mask = (t >= 520) & (t <= 610) & (np.arange(n) % 3 == 0)
        wss_rl[drop_mask] = 0.0
    elif scenario_id == "tire_pressure_loss":
        tpms_fr = np.linspace(34.5, 25.2, n) + rng.normal(0, 0.1, n)
    elif scenario_id == "worn_suspension":
        accel_z = rng.normal(0.0, 0.19, n) + 0.25 * np.sin(t * 2.1) * (speed > 20)
    elif scenario_id == "increasing_vibration":
        vib_rms = 0.04 + 0.0028 * speed + 0.00018 * t + rng.normal(0, 0.006, n)

    df = pd.DataFrame({
        "Time (s)": np.round(t, 1),
        "PCM.VSS (mph)": np.round(speed, 2),
        "PCM.RPM (rpm)": np.round(rpm, 0),
        "PCM.LOAD_PCT (%)": np.round(load_pct, 1),
        "PCM.ECT (°C)": np.round(ect, 2),
        "PCM.CHT (°C)": np.round(cht, 2),
        "PCM.AGS_CMD (%)": np.round(ags, 1),
        "PCM.FAN_CMD (%)": np.round(fan, 1),
        "PCM.IAT (°C)": np.round(iat, 2),
        "PCM.AAT (°C)": np.round(np.full(n, ambient_c), 1),
        "PCM.BARO (kPa)": np.round(baro, 2),
        "PCM.MAP (kPa)": np.round(boost_act, 1),
        "PCM.BOOST_DES (kPa)": np.round(boost_des, 1),
        "PCM.BOOST_ACT (kPa)": np.round(boost_act, 1),
        "PCM.STFT1 (%)": np.round(stft1, 2),
        "PCM.LTFT1 (%)": np.round(ltft1, 2),
        "PCM.FRP_CMD (kPa)": np.round(frp_cmd, 0),
        "PCM.FRP_ACT (kPa)": np.round(frp_act, 0),
        "PCM.EVAP_PURGE (%)": np.round(evap_purge, 1),
        "PCM.SPARKADV (deg)": np.round(spark_adv, 1),
        "PCM.KNOCK_RET (deg)": np.round(knock_ret, 2),
        "PCM.EQ_RAT1 (lambda)": np.round(o2_lambda, 3),
        "PCM.TP (%)": np.round(throttle, 1),
        "PCM.EOT (°C)": np.round(oil_temp, 1),
        "PCM.MISFIRE_CNT (count)": np.round(misfire, 0),
        "TCM.TFT (°C)": np.round(tft, 2),
        "TCM.GEAR_CMD (gear)": gear_cmd.astype(int),
        "TCM.GEAR_ACT (gear)": gear.astype(int),
        "TCM.TCC_SLIP (rpm)": np.round(tcc_slip, 1),
        "PCM.VPWR (V)": np.round(vpwr, 2),
        "PCM.ALT_DUTY (%)": np.round(alt_duty, 1),
        "ABS.WSS_FL (mph)": np.round(wss_fl, 2),
        "ABS.WSS_FR (mph)": np.round(wss_fr, 2),
        "ABS.WSS_RL (mph)": np.round(wss_rl, 2),
        "ABS.WSS_RR (mph)": np.round(wss_rr, 2),
        "BCM.TPMS_FL (psi)": np.round(tpms_fl, 1),
        "BCM.TPMS_FR (psi)": np.round(tpms_fr, 1),
        "BCM.TPMS_RL (psi)": np.round(tpms_rl, 1),
        "BCM.TPMS_RR (psi)": np.round(tpms_rr, 1),
        "PHONE.ACCEL_Z (g)": np.round(accel_z, 3),
        "PHONE.VIB_RMS (g)": np.round(vib_rms, 4),
    })
    return df


def make_simulated_drives() -> None:
    clear_simulated()
    for number, scenario in enumerate(SCENARIOS):
        raw = _build_scenario_df(scenario["id"], seed=100 + number).to_csv(index=False).encode("utf-8")
        store_trip(parse_forscan_or_logger_bytes(raw, f"SIMULATED_{scenario['id']}.csv"), "synthetic", scenario_label=scenario["id"])


def simulated_months(drives: int = 16) -> list[tuple[str, pd.DataFrame]]:
    """SIMULATED: one car over eight months. From the ninth drive on it slowly loses coolant."""
    from datetime import datetime, timedelta

    out = []
    for n in range(drives):
        seed = 500 + n
        well, ill = _build_scenario_df("normal_operation", seed), _build_scenario_df("gradual_coolant_loss", seed)
        share = max(0, n - 7) / (drives - 8) * 0.6
        raw = (well * (1 - share) + ill * share).to_csv(index=False).encode("utf-8")
        at = datetime(2027, 1, 9, 8) + timedelta(days=16 * n)
        out.append((at.isoformat(), parse_forscan_or_logger_bytes(raw, "SIMULATED_months.csv").df))
    return out
