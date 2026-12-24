"""Gear steps of the Ford 6F35 with 245/60R18 tires."""

RATIOS = {"1": 4.584, "2": 2.964, "3": 1.912, "4": 1.446, "5": 1.000, "6": 0.746}
FINAL_DRIVE = 3.16
TIRE_TURNS_PER_MILE = 704.0


def expected_rpm(speed_mph: float, gear: str = "6", tcc_slip_pct: float = 0.0) -> float:
    """Engine speed with the converter locked, plus the slip given."""
    wheel_rpm = max(0.0, speed_mph) * TIRE_TURNS_PER_MILE / 60.0
    return wheel_rpm * RATIOS.get(gear, 0.746) * FINAL_DRIVE * (1.0 + max(0.0, tcc_slip_pct) / 100.0)


def ratio_slip_pct(rpm: float, speed_mph: float, gear: str = "6") -> float:
    """How much faster the engine turns than the gear asks for, in percent."""
    if speed_mph < 5.0:
        return 0.0
    expected = expected_rpm(speed_mph, gear)
    return round(100.0 * (rpm - expected) / expected, 2) if expected > 1.0 else 0.0
