from __future__ import annotations

from typing import Any

import numpy as np
import pandas as pd
from dataclasses import dataclass

from ..units import PSI_TO_KPA
from .samples import _col


@dataclass(frozen=True)
class Channels:
    n: int
    t: np.ndarray
    spd: np.ndarray
    rpm: np.ndarray
    load: np.ndarray
    ect: np.ndarray | None
    cht: np.ndarray | None
    aat: np.ndarray
    boost_act: np.ndarray | None
    boost_des: np.ndarray | None
    iat: np.ndarray | None
    frp_act: np.ndarray | None
    frp_cmd: np.ndarray | None
    evap_purge: np.ndarray | None
    spark_adv: np.ndarray | None
    knock_ret: np.ndarray | None
    o2_lambda: np.ndarray | None
    throttle: np.ndarray | None
    oil_temp: np.ndarray | None
    misfire: np.ndarray | None
    tft: np.ndarray | None
    gear: np.ndarray | None
    tcc_slip: np.ndarray | None
    vpwr: np.ndarray | None
    alt_duty: np.ndarray | None
    ags_measured: bool
    fan_measured: bool
    ags: np.ndarray
    fan: np.ndarray
    boost_act_psi: np.ndarray | None
    boost_des_psi: np.ndarray | None
    frp_act_psi: np.ndarray | None
    frp_cmd_psi: np.ndarray | None
    fuel_trim_sum: np.ndarray | None
    tpms_min: np.ndarray | None
    wss_spread: np.ndarray | None
    stft1: np.ndarray | None
    ltft1: np.ndarray | None
    lambda_cmd: np.ndarray | None
    o2s12: np.ndarray | None
    pedal: np.ndarray | None


def read_channels(df: pd.DataFrame) -> Channels:
    n = len(df)
    t = df["t_s"].to_numpy(dtype=float)
    spd = _col(df, "speed_mph", np.nan)
    rpm = _col(df, "rpm", np.nan)
    load = _col(df, "load_pct", np.nan)
    ect = _col(df, "ect_c")
    cht = _col(df, "cht_c")
    aat = _col(df, "aat_c", np.nan)
    baro = _col(df, "baro_kpa", np.nan)
    boost_act = _col(df, "boost_act_kpa")
    boost_des = _col(df, "boost_des_kpa")
    if boost_act is None:
        boost_act = _col(df, "map_kpa")
    stft1 = _col(df, "stft1_pct")
    ltft1 = _col(df, "ltft1_pct")
    iat = _col(df, "iat_c")
    frp_act = _col(df, "frp_act_kpa")
    frp_cmd = _col(df, "frp_cmd_kpa")
    evap_purge = _col(df, "evap_purge_pct")
    spark_adv = _col(df, "spark_adv_deg")
    knock_ret = _col(df, "knock_ret_deg")
    o2_lambda = _col(df, "o2_lambda")
    throttle = _col(df, "throttle_pct")
    oil_temp = _col(df, "oil_temp_c")
    misfire = _col(df, "misfire_cnt")
    tft = _col(df, "tft_c")
    gear = _col(df, "gear_act")
    tcc_slip = _col(df, "tcc_slip_rpm")
    vpwr = _col(df, "vpwr_v")
    alt_duty = _col(df, "alt_duty_pct")

    # Do not infer actuator readings from the same heat used to diagnose them.
    ags_measured = "ags_pct" in df
    fan_measured = "fan_pct" in df
    ags = _col(df, "ags_pct", np.nan)
    fan = _col(df, "fan_pct", np.nan)

    # Derived helper arrays
    boost_act_psi = (boost_act - baro) / PSI_TO_KPA if boost_act is not None else None
    boost_des_psi = (boost_des - baro) / PSI_TO_KPA if boost_des is not None else None
    frp_act_psi = frp_act / PSI_TO_KPA if frp_act is not None else None
    frp_cmd_psi = frp_cmd / PSI_TO_KPA if frp_cmd is not None else None
    fuel_trim_sum = (stft1 + ltft1) if (stft1 is not None and ltft1 is not None) else None

    tpms_cols = [c for c in ("tpms_fl_psi", "tpms_fr_psi", "tpms_rl_psi", "tpms_rr_psi") if c in df.columns]
    tpms_min = np.fmin.reduce([df[c].to_numpy(dtype=float) for c in tpms_cols]) if tpms_cols else None

    wss_cols = [c for c in ("wss_fl_mph", "wss_fr_mph", "wss_rl_mph", "wss_rr_mph") if c in df.columns]
    wss_spread = None
    if wss_cols:
        mat = np.vstack([df[c].to_numpy(dtype=float) for c in wss_cols])
        # Suppress All-NaN warnings safely
        diff_mat = np.abs(mat - spd[None, :])
        has_valid = np.any(np.isfinite(diff_mat), axis=0)
        wss_spread = np.where(has_valid, np.nanmax(np.where(np.isfinite(diff_mat), diff_mat, 0.0), axis=0), np.nan)

    return Channels(
        n=n,
        t=t,
        spd=spd,
        rpm=rpm,
        load=load,
        ect=ect,
        cht=cht,
        aat=aat,
        boost_act=boost_act,
        boost_des=boost_des,
        iat=iat,
        frp_act=frp_act,
        frp_cmd=frp_cmd,
        evap_purge=evap_purge,
        spark_adv=spark_adv,
        knock_ret=knock_ret,
        o2_lambda=o2_lambda,
        throttle=throttle,
        oil_temp=oil_temp,
        misfire=misfire,
        tft=tft,
        gear=gear,
        tcc_slip=tcc_slip,
        vpwr=vpwr,
        alt_duty=alt_duty,
        ags_measured=ags_measured,
        fan_measured=fan_measured,
        ags=ags,
        fan=fan,
        boost_act_psi=boost_act_psi,
        boost_des_psi=boost_des_psi,
        frp_act_psi=frp_act_psi,
        frp_cmd_psi=frp_cmd_psi,
        fuel_trim_sum=fuel_trim_sum,
        tpms_min=tpms_min,
        wss_spread=wss_spread,
        stft1=stft1,
        ltft1=ltft1,
        lambda_cmd=_col(df, "lambda_cmd"),
        o2s12=_col(df, "o2s12_v"),
        pedal=_col(df, "accel_pedal_pct"),
    )
