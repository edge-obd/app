"""Common sensor and elapsed-time hygiene for imported and legacy frames."""
import numpy as np
import pandas as pd


def measured_frame(df: pd.DataFrame) -> pd.DataFrame:
    frame = df.replace([np.inf, -np.inf], np.nan)
    if "t_s" in frame:
        t = pd.to_numeric(frame["t_s"], errors="coerce")
        valid = t.notna() & (t >= 0)
        keep = valid & (t > t.where(valid).cummax().ffill().shift(fill_value=-1).fillna(-1))
        frame = frame.loc[keep].copy()
        if not frame.empty:
            frame["t_s"] = t[keep] - t[keep].iloc[0]
    return frame.dropna(axis=1, how="all").reset_index(drop=True)
