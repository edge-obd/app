"""Reduce display traffic only after all diagnostics have used the original data."""
from typing import Any

import numpy as np


def display_frames(payload: dict[str, Any], limit: int = 240) -> dict[str, Any]:
    times = payload["times"]
    n = len(times)
    graphs = payload["graphs"]
    spans = {id(s): s for graph in graphs for s in graph["actuator_spans"]}
    series = [s for graph in graphs for s in graph["series"]] + payload["derived_signals"]
    gaps = np.flatnonzero(np.diff(times) > 5) + 1
    keep = {0, n - 1, *gaps, *(gaps - 1)}
    keep.update(event["idx"] for event in payload["events"])
    keep.update(int(np.searchsorted(times, e["t_s"]).clip(0, n - 1)) for e in payload["misfires"] or [])
    for span in spans.values():
        keep.update((span["start_idx"], span["end_idx"]))
    # Keep extrema and both sides of dropouts. Evidence takes priority over the soft budget.
    if n > limit:
        for item in series:
            vals = np.asarray(item["values"], dtype=float)
            if np.isfinite(vals).any():
                keep.update((int(np.nanargmin(vals)), int(np.nanargmax(vals))))
                changes = np.flatnonzero(np.diff(np.isfinite(vals)))
                keep.update(changes)
                keep.update(changes + 1)
        keep.update(np.linspace(0, n - 1, max(0, limit - len(keep)) + 2, dtype=int))
    else:
        keep.update(range(n))
    indices = sorted(map(int, keep))
    position = {old: new for new, old in enumerate(indices)}
    payload["gap_indices"] = [position[i] for i in gaps]
    if len(indices) == n:
        return payload

    def sample(values):
        return [values[i] for i in indices] if values else []

    for key in ("times", "phases", "speed_mph", "rpm", "load_pct", "tcc_slip_rpm", "oil_temp_c", "throttle_pct"):
        payload[key] = sample(payload[key])
    for group in ("sensor_series", "engine"):
        payload[group] = {key: sample(values) for key, values in payload[group].items()}
    for item in series:
        item["values"] = sample(item["values"])
    for event in payload["events"]:
        event["idx"] = position[event["idx"]]
    for span in spans.values():
        for key in ("start_idx", "end_idx"):
            span[key] = position[span[key]]
    for rule in payload["compound_conditions"]:
        if rule["triggered"]:
            rule["first_idx"] = position[rule["first_idx"]]
            rule["active_indices"] = [position[i] for i in rule["active_indices"] if i in position]
    return payload
