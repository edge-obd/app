"""One verdict per limit, shared by every page, so the pages cannot disagree.

A limit is judged only after it has been held for a while. A single reading over a
limit is normal on a real drive: the head heats up before the coolant does in a pull,
the turbo needs a moment to spool, and the rail dips when the throttle opens.

ASSUMED hold times. They come from two short drives of one car, which is not proven
healthy. Longest time over the limit on those drives:
  head to coolant spread  35.1 s, after one hard pull (one drive has this reading)
  boost behind target      3.5 s
  rail behind target       2.9 s
The limits themselves (12 °C, 2.2 PSI, 12 %, 1500 kPa) have not been raised.
"""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np

from .units import PSI_TO_KPA

HEAD_ALERT_C = 12.0
HEAD_WATCH_C = 9.0
HEAD_HOLD_S = 60.0
# Warm is read from the head, not from the coolant: with air around the coolant
# sensor the coolant can read cold while the head is hot. That fault must still show.
HEAD_WARM_CHT_C = 85.0
# Whole-degree readings flicker around the limit. A shorter dip does not restart the clock.
HEAD_DIP_S = 2.0

BOOST_ALERT_PSI = 2.2
BOOST_WATCH_PSI = 1.2
BOOST_DEMAND_KPA = 110.0
RAIL_ALERT_PCT = 12.0
RAIL_ALERT_KPA = 1500.0
PRESSURE_HOLD_S = 5.0

MAX_GAP_S = 5.0
_TONE = {"Alert": "red", "Watch": "amber", "Normal": "green", "Not Monitored": "gray"}


@dataclass(frozen=True)
class Verdict:
    status: str             # Alert | Watch | Normal | Not Monitored
    peak: float | None      # highest judged reading
    peak_idx: int | None
    longest_s: float        # longest time over the alert limit
    first_idx: int | None   # start of the first stretch held long enough
    held: np.ndarray        # rows inside stretches held long enough

    @property
    def tone(self) -> str:
        return _TONE[self.status]

    @property
    def alert(self) -> bool:
        return self.status == "Alert"


def held_rows(t: np.ndarray, valid: np.ndarray, over: np.ndarray, hold_s: float,
              dip_s: float = 0.0) -> tuple[np.ndarray, float]:
    """Rows in stretches over a limit for at least hold_s, and the longest stretch.

    A missing reading or a pause in the log ends a stretch: time that was not measured
    is never counted. Only a measured dip of at most dip_s is bridged.
    """
    held = np.zeros(len(t), dtype=bool)
    longest = 0.0
    hits = np.flatnonzero(valid & over)
    if not hits.size:
        return held, longest
    bad = np.cumsum(~valid)
    dt = np.diff(t[hits])
    # Every logger step between two hits must be short, not only their distance.
    long_step = np.concatenate(([0], np.cumsum(~((np.diff(t) > 0) & (np.diff(t) <= MAX_GAP_S)))))
    split = ((bad[hits[1:]] != bad[hits[:-1]]) | (long_step[hits[1:]] != long_step[hits[:-1]])
             | ((np.diff(hits) != 1) & (dt > dip_s)))
    for run in np.split(hits, np.flatnonzero(split) + 1):
        length = float(t[run[-1]] - t[run[0]])
        longest = max(longest, length)
        if length >= hold_s - 1e-9:
            held[run[0]:run[-1] + 1] = True
    return held, longest


def _verdict(status: str, values: np.ndarray, judged: np.ndarray, held: np.ndarray, longest: float) -> Verdict:
    rows = np.flatnonzero(judged)
    top = int(rows[np.argmax(values[rows])]) if rows.size else None
    return Verdict(status, float(values[top]) if top is not None else None, top, longest,
                   int(np.argmax(held)) if held.any() else None, held)


def _missing(n: int) -> Verdict:
    return Verdict("Not Monitored", None, None, 0.0, None, np.zeros(n, dtype=bool))


def head_spread(t: np.ndarray, cht: np.ndarray | None, ect: np.ndarray | None) -> Verdict:
    """Head metal minus coolant, on a warm engine. Over the limit but not held is Watch, never Normal."""
    if cht is None or ect is None:
        return _missing(len(t))
    spread = cht - ect
    valid = np.isfinite(spread)
    warm = valid & (cht >= HEAD_WARM_CHT_C)
    if not warm.any():
        return _missing(len(t))
    held, longest = held_rows(t, valid, warm & (spread >= HEAD_ALERT_C), HEAD_HOLD_S, HEAD_DIP_S)
    peak = float(spread[warm].max())
    status = "Alert" if held.any() else "Watch" if peak >= HEAD_WATCH_C else "Normal"
    return _verdict(status, spread, warm, held, longest)


def boost_lag(t: np.ndarray, target: np.ndarray | None, actual: np.ndarray | None) -> Verdict:
    """Boost behind its target, in PSI, while the engine computer asks for boost."""
    if target is None or actual is None:
        return _missing(len(t))
    lag = (target - actual) / PSI_TO_KPA
    valid = np.isfinite(lag)
    if not valid.any():
        return _missing(len(t))
    demand = valid & (target > BOOST_DEMAND_KPA)
    held, longest = held_rows(t, valid, demand & (lag >= BOOST_ALERT_PSI), PRESSURE_HOLD_S)
    if held.any():
        status = "Alert"
    elif held_rows(t, valid, demand & (lag >= BOOST_WATCH_PSI), PRESSURE_HOLD_S)[0].any():
        status = "Watch"
    elif (demand & (lag >= BOOST_ALERT_PSI)).any() and not held_rows(t, valid, demand, PRESSURE_HOLD_S)[0].any():
        # Behind target, and no pull was long enough to see whether it catches up.
        status = "Not Monitored"
    else:
        status = "Normal"
    return _verdict(status, np.maximum(0.0, lag), valid, held, longest)


def rail_shortfall(t: np.ndarray, target: np.ndarray | None, actual: np.ndarray | None,
                   load: np.ndarray | None) -> Verdict:
    """High-pressure rail behind its target under load. The peak is in percent of target."""
    if target is None or actual is None:
        return _missing(len(t))
    short = target - actual
    pct = 100.0 * short / np.where(target > 0, target, np.nan)
    load = load if load is not None else np.full(len(t), np.nan)
    valid = np.isfinite(short)
    judged = np.isfinite(pct) & (load >= 35.0)
    # A big shortfall counts without a load reading, but not at a known light load.
    over = (judged & (pct >= RAIL_ALERT_PCT)) | (valid & (short >= RAIL_ALERT_KPA) & ~(load <= 30.0))
    held, longest = held_rows(t, valid, over, PRESSURE_HOLD_S)
    if held.any():
        status = "Alert"
    elif not judged.any():
        status = "Not Monitored"
    elif over.any() and not held_rows(t, valid, judged, PRESSURE_HOLD_S)[0].any():
        status = "Not Monitored"
    else:
        status = "Normal"
    return _verdict(status, pct, judged, held, longest)
