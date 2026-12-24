from __future__ import annotations

from typing import Any

import numpy as np
import math
import pandas as pd


def _col(df: pd.DataFrame, name: str, default: float | None = None) -> np.ndarray | None:
    if name not in df.columns:
        return np.full(len(df), default, dtype=float) if default is not None else None
    arr = pd.to_numeric(df[name], errors="coerce").to_numpy(dtype=float)
    return arr


def _to_list(arr: np.ndarray | None, ndigits: int = 2) -> list[float | None]:
    if arr is None:
        return []
    out: list[float | None] = []
    for v in arr:
        fv = float(v)
        out.append(round(fv, ndigits) if math.isfinite(fv) else None)
    return out


def _safe_pearson(x: np.ndarray | None, y: np.ndarray | None) -> float | None:
    if x is None or y is None or len(x) < 10 or len(y) < 10:
        return None
    mask = np.isfinite(x) & np.isfinite(y)
    if int(mask.sum()) < 10:
        return None
    xm = x[mask]
    ym = y[mask]
    if float(np.std(xm)) < 1e-6 or float(np.std(ym)) < 1e-6:
        return None
    r = float(np.corrcoef(xm, ym)[0, 1])
    return round(r, 2) if math.isfinite(r) else None


def _build_spans(times: np.ndarray, mask: np.ndarray, label: str, tone: str,
                 min_seconds: float = 1.0) -> list[dict[str, Any]]:
    """Count observed elapsed time only. Missing readings and logger pauses split runs."""
    spans = []
    indices = np.flatnonzero(mask)
    if not indices.size:
        return spans
    dt = np.diff(times[indices])
    breaks = (np.diff(indices) != 1) | (dt <= 0) | (dt > 5)
    for run in np.split(indices, np.flatnonzero(breaks) + 1):
        start, end = int(run[0]), int(run[-1])
        if times[end] - times[start] >= min_seconds - 1e-9:
            spans.append({"start_idx": start, "end_idx": end, "start_s": float(times[start]),
                          "end_s": float(times[end]), "label": label, "tone": tone})
    return spans
