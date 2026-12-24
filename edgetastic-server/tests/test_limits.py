"""Red only when a limit is held. Made-up numbers in memory."""
import numpy as np
import pytest

from edgetastic import limits


def clock(seconds, hz=10):
    return np.arange(int(seconds * hz) + 1) / hz


def window(t, start, length, high, low):
    return np.where((t >= start) & (t <= start + length + 1e-9), high, low).astype(float)


@pytest.mark.parametrize("step", [0.03, 1, 3])
@pytest.mark.parametrize("length, status", [(35, "Watch"), (57, "Watch"), (63, "Alert")])
def test_head_spread_needs_a_minute(step, length, status):
    t = np.arange(0, 200, step)
    v = limits.head_spread(t, 80 + window(t, 60, length, 15, 6), np.full(len(t), 80.))
    assert v.status == status and v.peak == 15


def test_head_spread_is_never_normal_after_going_over():
    t = clock(100)
    assert limits.head_spread(t, 80 + window(t, 50, 0, 12, 6), np.full(len(t), 80.)).status == "Watch"
    assert limits.head_spread(t, np.full(len(t), 86.), np.full(len(t), 80.)).status == "Normal"


def test_cold_head_is_not_judged():
    t = clock(200)
    v = limits.head_spread(t, np.full(len(t), 60.), np.full(len(t), 45.))
    assert v.status == "Not Monitored" and v.peak is None and not v.held.any()


def test_coolant_sensor_in_air_still_alerts():
    """Low coolant can leave the coolant sensor in air and reading cold. The hot head must still count."""
    t = clock(200)
    assert limits.head_spread(t, np.full(len(t), 110.), np.full(len(t), 50.)).alert


def test_flicker_does_not_restart_the_clock_but_missing_time_does():
    t = clock(80)
    ect = np.full(len(t), 80.)
    flicker = np.where((t % 5) < 1, 91., 93.)
    assert limits.head_spread(t, flicker, ect).alert
    gap = np.full(len(t), 95.)
    gap[t == 40] = np.nan
    assert limits.head_spread(t, gap, ect).status == "Watch"
    paused = np.where(t > 40, t + 30, t)
    assert limits.head_spread(paused, np.full(len(t), 95.), ect).status == "Watch"


@pytest.mark.parametrize("step", [0.03, 1, 3])
def test_boost_spool_is_not_a_leak(step):
    t = np.arange(0, 60, step)
    target = window(t, 20, 15, 180, 100)
    spool = target - window(t, 20, 3.5, 50, 0)
    leak = target - window(t, 20, 15, 20, 0)
    assert limits.boost_lag(t, target, spool).status == "Normal"
    assert limits.boost_lag(t, target, leak).status == "Alert"


def test_small_steady_boost_lag_is_watch():
    t = clock(60)
    target = window(t, 20, 15, 180, 100)
    assert limits.boost_lag(t, target, target - 10).status == "Watch"


def test_short_pulls_do_not_count_as_normal():
    t = clock(60)
    target = window(t, 20, 3, 180, 100)
    assert limits.boost_lag(t, target, np.full(len(t), 100.)).status == "Not Monitored"


def test_rail_dip_and_real_shortfall():
    t = clock(60)
    target, load = np.full(len(t), 10000.), np.full(len(t), 50.)
    assert limits.rail_shortfall(t, target, target - window(t, 20, 2.9, 3000, 0), load).status == "Normal"
    assert limits.rail_shortfall(t, target, target - window(t, 20, 6, 3000, 0), load).alert
    # The absolute limit catches what is under 12 percent of a high target, and works without load.
    high = np.full(len(t), 18000.)
    assert limits.rail_shortfall(t, high, high - 1600, load).alert
    assert limits.rail_shortfall(t, high, high - 1600, None).alert
    assert limits.rail_shortfall(t, high, high, None).status == "Not Monitored"
    assert limits.rail_shortfall(t, target, target - 3000, np.full(len(t), 10.)).status == "Not Monitored"


def test_missing_signals():
    t = clock(10)
    nan = np.full(len(t), np.nan)
    for v in (limits.head_spread(t, None, nan), limits.head_spread(t, nan, nan), limits.boost_lag(t, None, nan),
              limits.boost_lag(t, nan, nan), limits.rail_shortfall(t, None, nan, nan), limits.rail_shortfall(t, nan, nan, nan)):
        assert v.status == "Not Monitored" and v.tone == "gray" and v.peak is None
