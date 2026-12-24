"""Keeps imported drives: a small SQLite list and one Parquet file for each drive. The original file is kept as it came."""
from __future__ import annotations

import json
import sqlite3
import uuid
from contextlib import closing
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import pandas as pd

from .parsers import ParsedTrip
from .paths import DATA

COLUMNS = ("trip_id", "partition", "scenario_label", "source_filename", "source_sha256", "source_type", "channels_json",
           "row_count", "duration_s", "distance_mi", "quality_score", "privacy_redacted", "warnings_json", "ingested_at")


def _open() -> sqlite3.Connection:
    DATA.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(DATA / "edgetastic.db")
    db.row_factory = sqlite3.Row
    db.execute(
        """CREATE TABLE IF NOT EXISTS trips (
            trip_id TEXT PRIMARY KEY, partition TEXT NOT NULL CHECK (partition IN ('actual', 'synthetic')),
            scenario_label TEXT, source_filename TEXT NOT NULL, source_sha256 TEXT NOT NULL, source_type TEXT NOT NULL,
            channels_json TEXT NOT NULL, row_count INTEGER NOT NULL, duration_s REAL NOT NULL, distance_mi REAL NOT NULL,
            quality_score REAL NOT NULL, privacy_redacted INTEGER NOT NULL, warnings_json TEXT NOT NULL,
            ingested_at TEXT NOT NULL)"""
    )
    return db


def _read(sql: str, values: tuple = ()) -> list[sqlite3.Row]:
    with closing(_open()) as db:
        return db.execute(sql, values).fetchall()


def _file(partition: str, trip_id: str) -> Path:
    return DATA / partition / f"{trip_id}.parquet"


def store_trip(parsed: ParsedTrip, partition: str = "actual", raw_bytes: bytes | None = None, scenario_label: str | None = None) -> dict[str, Any]:
    """Stores a drive once. The same file again returns the drive that is there."""
    if partition == "actual":
        known = _read("SELECT * FROM trips WHERE partition = 'actual' AND source_sha256 = ?", (parsed.source_sha256,))
        if known:
            return {**_shown(known[0]), "already_there": True}
    trip_id = f"{partition[:3]}_{uuid.uuid4().hex[:10]}"
    file = _file(partition, trip_id)
    file.parent.mkdir(parents=True, exist_ok=True)
    parsed.df.to_parquet(file, index=False)
    if raw_bytes is not None:
        (DATA / "originals").mkdir(exist_ok=True)
        (DATA / "originals" / f"{trip_id}{Path(parsed.source_filename).suffix.lower()}").write_bytes(raw_bytes)
    row = (trip_id, partition, scenario_label, parsed.source_filename, parsed.source_sha256, parsed.source_type,
           json.dumps(parsed.detected_channels), len(parsed.df), parsed.duration_s, parsed.distance_mi, parsed.quality_score,
           int(parsed.privacy_redacted), json.dumps(parsed.warnings), datetime.now(timezone.utc).isoformat())
    with closing(_open()) as db, db:
        db.execute(f"INSERT INTO trips ({', '.join(COLUMNS)}) VALUES ({', '.join('?' * len(COLUMNS))})", row)
    return next(t for t in list_trips(partition) if t["trip_id"] == trip_id)


def _shown(row: sqlite3.Row) -> dict[str, Any]:
    trip = dict(row)
    trip["channels"] = json.loads(trip.pop("channels_json"))
    trip["warnings"] = json.loads(trip.pop("warnings_json"))
    trip["privacy_redacted"] = bool(trip["privacy_redacted"])
    return trip


def list_trips(partition: str = "actual") -> list[dict[str, Any]]:
    return [_shown(r) for r in _read("SELECT * FROM trips WHERE partition = ? ORDER BY ingested_at DESC", (partition,))]


def load_trip_df(trip_id: str) -> pd.DataFrame | None:
    found = _read("SELECT partition FROM trips WHERE trip_id = ?", (trip_id,))
    if not found:
        return None
    file = _file(found[0]["partition"], trip_id)
    return pd.read_parquet(file) if file.exists() else None


def clear_simulated() -> None:
    """Only the made-up drives. Real ones are never deleted by the program."""
    with closing(_open()) as db, db:
        db.execute("DELETE FROM trips WHERE partition = 'synthetic'")
    for file in (DATA / "synthetic").glob("*.parquet"):
        file.unlink()
