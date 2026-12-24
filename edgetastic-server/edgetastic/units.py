"""Centralized SI <-> US engineering unit conversions.

Never duplicate unit conversion constants in downstream modules.
"""

from __future__ import annotations

G_STD = 9.80665  # m/s^2 standard gravity

# Length
INCH_TO_M = 0.0254
FT_TO_M = 0.3048
MI_TO_M = 1609.344
M_TO_FT = 1.0 / FT_TO_M
M_TO_MI = 1.0 / MI_TO_M
M_TO_INCH = 1.0 / INCH_TO_M
THIRTY_SECOND_IN_TO_MM = 25.4 / 32.0

# Velocity
MPH_TO_MS = 0.44704
KPH_TO_MS = 1.0 / 3.6
MS_TO_MPH = 1.0 / MPH_TO_MS
MS_TO_KPH = 3.6
MPH_TO_KPH = MPH_TO_MS * 3.6
KPH_TO_MPH = 1.0 / MPH_TO_KPH

# Mass & Force
LB_TO_KG = 0.45359237
KG_TO_LB = 1.0 / LB_TO_KG
N_TO_LBF = 1.0 / (LB_TO_KG * G_STD)
LBF_TO_N = LB_TO_KG * G_STD

# Pressure
PSI_TO_KPA = 6.894757293168
KPA_TO_PSI = 1.0 / PSI_TO_KPA
PSI_TO_PA = PSI_TO_KPA * 1000.0
BAR_TO_KPA = 100.0
INHG_TO_KPA = 3.386389

# Volume
US_QT_TO_L = 0.946352946
L_TO_US_QT = 1.0 / US_QT_TO_L
US_GAL_TO_L = 3.785411784

# Power & Torque
HP_TO_KW = 0.745699872
KW_TO_HP = 1.0 / HP_TO_KW
LBFT_TO_NM = 1.3558179483314
NM_TO_LBFT = 1.0 / LBFT_TO_NM

# Angles
DEG_TO_RAD = 0.017453292519943295
RAD_TO_DEG = 57.29577951308232


def mph_to_ms(v_mph: float) -> float:
    return v_mph * MPH_TO_MS


def ms_to_mph(v_ms: float) -> float:
    return v_ms * MS_TO_MPH


def kph_to_ms(v_kph: float) -> float:
    return v_kph * KPH_TO_MS


def ms_to_kph(v_ms: float) -> float:
    return v_ms * MS_TO_KPH


def lb_to_kg(mass_lb: float) -> float:
    return mass_lb * LB_TO_KG


def kg_to_lb(mass_kg: float) -> float:
    return mass_kg * KG_TO_LB


def m_to_ft(dist_m: float) -> float:
    return dist_m * M_TO_FT


def ft_to_m(dist_ft: float) -> float:
    return dist_ft * FT_TO_M


def inch_to_m(val_in: float) -> float:
    return val_in * INCH_TO_M


def m_to_inch(val_m: float) -> float:
    return val_m * M_TO_INCH


def thirty_seconds_to_mm(tread_32nds: float) -> float:
    return tread_32nds * THIRTY_SECOND_IN_TO_MM


def mm_to_thirty_seconds(tread_mm: float) -> float:
    return tread_mm / THIRTY_SECOND_IN_TO_MM


def c_to_f(temp_c: float) -> float:
    return temp_c * 9.0 / 5.0 + 32.0


def f_to_c(temp_f: float) -> float:
    return (temp_f - 32.0) * 5.0 / 9.0


def psi_to_kpa(pressure_psi: float) -> float:
    return pressure_psi * PSI_TO_KPA


def kpa_to_psi(pressure_kpa: float) -> float:
    return pressure_kpa * KPA_TO_PSI


def qt_to_l(vol_qt: float) -> float:
    return vol_qt * US_QT_TO_L


def l_to_qt(vol_l: float) -> float:
    return vol_l * L_TO_US_QT


def hp_to_kw(power_hp: float) -> float:
    return power_hp * HP_TO_KW


def lbft_to_nm(torque_lbft: float) -> float:
    return torque_lbft * LBFT_TO_NM


def rpm_to_rads(rpm: float) -> float:
    import math
    return rpm * 2.0 * math.pi / 60.0
