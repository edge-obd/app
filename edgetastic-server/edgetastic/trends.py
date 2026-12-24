"""Drive after drive: the same reading, under the same conditions, compared with the car's own past.

One drive rarely says much. A reading that leaves its usual range and stays outside does. So each number here is taken
only while the car does the same thing (warm and cruising, for example), and is compared with the car's own first drives.
Nothing is compared with other cars, and nothing here is a diagnosis: it says what changed and where to look first.
"""
from __future__ import annotations

import re
from dataclasses import dataclass
from functools import lru_cache
from typing import Any, Callable

import numpy as np
import pandas as pd

from .frames import measured_frame
from .limits import PSI_TO_KPA
from .storage import list_trips, load_trip_df
from .synthetic import simulated_months

FEWEST = 8  # Drives with the reading: 5 to learn what is usual, 3 to be sure of a change.
LEARN, SURE = 5, 3
LEARN_MOST = 10
ENOUGH_S = 60.0  # Seconds under the condition. Less is no fair number.


class Drive:
    """The columns of one drive, with NaN where a reading is missing, and the seconds each row stands for."""

    def __init__(self, df: pd.DataFrame):
        self.df = measured_frame(df)
        t = self["t_s"]
        # A pause in the log counts for 5 seconds at most.
        self.seconds = np.clip(np.diff(t, append=t[-1:]), 0, 5) if len(t) else np.zeros(0)

    def __getitem__(self, name: str) -> np.ndarray:
        if name in self.df:
            return pd.to_numeric(self.df[name], errors="coerce").to_numpy(float)
        return np.full(len(self.df), np.nan)

    def typical(self, values: np.ndarray, when: np.ndarray) -> float | None:
        """The middle value over the time the condition held."""
        use = when & np.isfinite(values)
        if self.seconds[use].sum() < ENOUGH_S:
            return None
        order = np.argsort(values[use])
        share = np.cumsum(self.seconds[use][order])
        return float(values[use][order][np.searchsorted(share, share[-1] / 2)])

    @property
    def warm(self) -> np.ndarray:
        """Warm, or long enough on the road that it should be: a thermostat that stays open must not hide itself."""
        return (self["ect_c"] >= 75) | (np.isfinite(self["ect_c"]) & (self["t_s"] >= 600))

    @property
    def cruise(self) -> np.ndarray:
        return self.warm & (self["speed_mph"] >= 30)


@dataclass(frozen=True)
class Measure:
    id: str
    title: str
    when: str
    kind: str
    unit_us: str
    unit_metric: str
    digits: int
    least: float  # A change smaller than this is never called one.
    of: Callable[[Drive], float | None]


def _warm_up(d: Drive) -> float | None:
    ect, t = d["ect_c"], d["t_s"]
    if not np.isfinite(ect).any() or np.nanmin(ect) > 45 or np.nanmax(ect) < 60:
        return None
    first, last = np.argmax(ect >= 45), np.argmax(ect >= 60)
    return float((t[last] - t[first]) / 60) if last > first else None


MEASURES = [
    Measure("coolant_over_outside", "Coolant above outside air", "warm, cruising", "temp_delta_c", "Δ°F", "Δ°C", 0, 5.0,
            lambda d: d.typical(d["ect_c"] - d["aat_c"], d.cruise)),
    Measure("head_over_coolant", "Head metal above coolant", "warm, cruising", "temp_delta_c", "Δ°F", "Δ°C", 1, 2.0,
            lambda d: d.typical(d["cht_c"] - d["ect_c"], d.cruise)),
    Measure("warm_up", "Warm-up time", "cold start", "raw", "min", "min", 1, 1.5, _warm_up),
    Measure("trans_over_outside", "Transmission above outside air", "warm, cruising", "temp_delta_c", "Δ°F", "Δ°C", 0, 6.0,
            lambda d: d.typical(d["tft_c"] - d["aat_c"], d.cruise & (d["tft_c"] >= 60))),
    Measure("slip", "Converter slip", "warm, 50 mph and up", "raw", "rpm", "rpm", 0, 25.0,
            lambda d: d.typical(np.abs(d["tcc_slip_rpm"]), d.cruise & (d["speed_mph"] >= 50))),
    Measure("boost_short", "Boost below its target", "asked for boost", "psi", "PSI", "kPa", 1, 1.0,
            lambda d: d.typical((d["boost_des_kpa"] - d["boost_act_kpa"]) / PSI_TO_KPA, d["boost_des_kpa"] - _outside(d) >= 2 * PSI_TO_KPA)),
    Measure("trim", "Fuel trim, short plus long", "warm, cruising", "raw", "%", "%", 1, 3.0,
            lambda d: d.typical(d["stft1_pct"] + d["ltft1_pct"], d.cruise)),
    Measure("rail_short", "Fuel rail below its target", "warm, cruising", "raw", "%", "%", 1, 3.0,
            lambda d: d.typical(100 * (d["frp_cmd_kpa"] - d["frp_act_kpa"]) / np.where(d["frp_cmd_kpa"] > 0, d["frp_cmd_kpa"], np.nan), d.cruise)),
    Measure("volts", "System voltage", "warm, cruising", "raw", "V", "V", 2, 0.4,
            lambda d: d.typical(d["vpwr_v"], d.cruise)),
]


def _outside(d: Drive) -> np.ndarray:
    baro = d["baro_kpa"]
    return np.where(np.isfinite(baro), baro, np.nanmedian(baro) if np.isfinite(baro).any() else 101.3)


@dataclass(frozen=True)
class Pattern:
    """What changed together, and what usually lies behind it. Unproven: written from repair knowledge, not learned from data."""
    needs: dict[str, int]
    steady: tuple[str, ...]
    says: str
    place: str
    look: str


PATTERNS = [
    Pattern({"head_over_coolant": 1}, (), "The head metal gets hotter while the coolant does not carry the heat away as before.",
            "Cylinder head, its water passages", "Coolant level with the engine cold. Then traces of coolant loss, the cap, the pump."),
    Pattern({"coolant_over_outside": 1, "trans_over_outside": 1}, (), "Coolant and transmission both run hotter over the same outside air.",
            "Front of the car: radiator, coolers, shutters, fan", "Dirt between the coolers, fan and shutters working."),
    Pattern({"coolant_over_outside": 1}, ("trans_over_outside",), "The coolant runs hotter, the transmission does not.",
            "Coolant loop: thermostat, pump, radiator", "Coolant level, then thermostat and water pump."),
    Pattern({"coolant_over_outside": -1, "warm_up": 1}, (), "The engine warms up slower and stays cooler.",
            "Thermostat housing", "A thermostat that no longer closes."),
    Pattern({"trans_over_outside": 1, "slip": 1}, (), "The converter slips more and the transmission runs hotter with it.",
            "Transmission: converter clutch and fluid", "Fluid level, color and smell. Slip makes heat, and heat ages the fluid."),
    Pattern({"slip": 1}, ("trans_over_outside",), "The converter slips more at the same speed.",
            "Transmission: converter clutch", "Fluid condition."),
    Pattern({"trim": 1, "rail_short": 1}, (), "The engine adds fuel while the rail pressure falls behind its target.",
            "High-pressure fuel pump and its supply", "Low-pressure pump first, then the high-pressure pump."),
    Pattern({"trim": 1}, ("rail_short",), "The engine adds more fuel than it used to, and the fuel pressure is fine.",
            "Intake, between air filter and engine", "Loose hoses and gaskets that let in air, then the front oxygen sensor."),
    Pattern({"trim": -1}, (), "The engine takes away more fuel than it used to.",
            "Fuel vapor valve and injectors", "A purge valve that stays open, a dripping injector, fuel in the oil."),
    Pattern({"boost_short": 1}, (), "The turbo delivers less than the engine asks for.",
            "Turbo, charge pipes and intercooler", "Loose clamps and torn hoses, then the wastegate."),
    Pattern({"volts": -1}, (), "The voltage while driving is lower than it used to be.",
            "Alternator, battery and grounds", "Belt, battery test, clean grounds."),
]


@lru_cache(maxsize=4096)
def _numbers(trip_id: str) -> dict[str, float | None]:
    """A stored drive never changes, so its numbers are worked out once."""
    df = load_trip_df(trip_id)
    return numbers(df) if df is not None else {}


def numbers(df: pd.DataFrame) -> dict[str, float | None]:
    drive = Drive(df)
    with np.errstate(invalid="ignore"):
        return {m.id: m.of(drive) for m in MEASURES} if len(drive.df) else {}


def _when(trip: dict[str, Any]) -> str:
    """The app writes the start of the drive into the file name. Otherwise the day it was added."""
    m = re.search(r"(\d{4})(\d\d)(\d\d)T(\d\d)(\d\d)(\d\d)Z", trip["source_filename"])
    return "{}-{}-{}T{}:{}:{}".format(*m.groups()) if m else trip["ingested_at"][:19]


def judge(measure: Measure, values: list[float | None]) -> dict[str, Any]:
    """The first drives say what is usual. A change counts once the last three drives all lie outside on the same side."""
    known = [float(v) for v in values if v is not None]
    if len(known) < FEWEST:
        return {"state": "learning", "side": 0, "low": None, "high": None, "note": f"{len(known)} of {FEWEST} drives so far"}
    first = np.array(known[: min(LEARN_MOST, max(LEARN, len(known) // 2), len(known) - SURE)])
    middle = float(np.median(first))
    room = max(measure.least, 4 * 1.4826 * float(np.median(np.abs(first - middle))))
    low, high = middle - room, middle + room
    if measure.id in ("warm_up", "slip"):  # These cannot be less than nothing.
        low = max(0.0, low)
    sides = [(v > high) - (v < low) for v in known]
    last = sides[-SURE:]
    if last[0] and len(set(last)) == 1:
        state, note = "changed", "outside its usual range on each of the last 3 drives"
    elif sides[-1]:
        state, note = "watch", "outside once. More drives will tell"
    else:
        state, note = "usual", "as usual"
    return {"state": state, "side": int(sides[-1]), "low": low, "high": high, "note": note, "usual": middle}


def build_trends(partition: str = "actual") -> dict[str, Any]:
    if partition == "synthetic":
        drives = [{"trip_id": None, "at": at, **{"numbers": n}} for at, n in _simulated()]
    else:
        trips = sorted(({"trip_id": t["trip_id"], "at": _when(t)} for t in list_trips("actual")), key=lambda t: t["at"])
        drives = [{**t, "numbers": _numbers(t["trip_id"])} for t in trips]
    rows, sides, known = [], {}, set()
    for m in MEASURES:
        values = [d["numbers"].get(m.id) for d in drives]
        verdict = judge(m, values)
        if verdict["state"] == "changed":
            sides[m.id] = verdict["side"]
        if verdict["state"] == "usual":
            known.add(m.id)
        rows.append({"id": m.id, "title": m.title, "when": m.when, "kind": m.kind, "unit_us": m.unit_us, "unit_metric": m.unit_metric,
                     "digits": m.digits, "values": [None if v is None else round(v, 3) for v in values], **verdict})
    findings, told = [], set()
    # The pattern that explains the most comes first, and no reading is told twice.
    for p in sorted(PATTERNS, key=lambda p: -len(p.needs)):
        if told & p.needs.keys() or any(sides.get(k) != side for k, side in p.needs.items()) or any(k not in known for k in p.steady):
            continue
        told |= p.needs.keys()
        findings.append({"says": p.says, "place": p.place, "look": p.look, "measures": list(p.needs)})
    return {
        "has_data": bool(drives), "is_simulated": partition == "synthetic", "fewest": FEWEST,
        "drives": [{"trip_id": d["trip_id"], "at": d["at"]} for d in drives], "measures": rows, "findings": findings,
        "unexplained": [r["title"] for r in rows if r["state"] == "changed" and r["id"] not in told],
    }


@lru_cache(maxsize=1)
def _simulated() -> list[tuple[str, dict[str, float | None]]]:
    return [(at, numbers(df)) for at, df in simulated_months()]
