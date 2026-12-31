"""The local server. It shows drives that were recorded before. There is no code here that could reach a car."""
from __future__ import annotations

from contextlib import asynccontextmanager
from typing import Literal

from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.staticfiles import StaticFiles
from starlette.middleware.trustedhost import TrustedHostMiddleware

from . import __version__
from .engine_view import cylinders
from .longitudinal import build_longitudinal_analysis
from .parsers import parse_forscan_or_logger_bytes
from .paths import WEB
from .storage import list_trips, store_trip
from .synthetic import SCENARIOS, make_simulated_drives
from .telemetry_replay import build_telemetry_replay
from .trends import build_trends

LARGEST = 200 * 1024 * 1024
Kind = Literal["actual", "synthetic"]


@asynccontextmanager
async def start(_: FastAPI):
    if len(list_trips("synthetic")) != len(SCENARIOS):
        make_simulated_drives()
    yield


app = FastAPI(title="Edgetastic Server", version=__version__, lifespan=start)
# Another web page open in the browser must not be able to read the drives under a name of its own.
app.add_middleware(TrustedHostMiddleware, allowed_hosts=["127.0.0.1", "localhost"])


@app.get("/api/health")
def health() -> dict:
    return {"status": "ok", "version": __version__, "drives": len(list_trips("actual"))}


@app.get("/api/trips")
def trips(partition: Kind = "actual") -> dict:
    return {"trips": list_trips(partition)}


@app.post("/api/trips/upload")
def upload(file: UploadFile = File(...), privacy_mode: bool = Form(True)) -> dict:
    raw = file.file.read(LARGEST + 1)
    if len(raw) > LARGEST:
        raise HTTPException(413, "The file is larger than 200 MB.")
    try:
        parsed = parse_forscan_or_logger_bytes(raw, file.filename or "drive.csv", privacy_mode=privacy_mode)
    except ValueError as why:
        raise HTTPException(400, str(why)) from why
    # A phone log with places in it is not kept as it came: only the readings are.
    return store_trip(parsed, raw_bytes=None if parsed.privacy_redacted else raw)


@app.get("/api/telemetry/replay")
def replay(partition: Kind = "actual", trip_id: str | None = None) -> dict:
    return build_telemetry_replay(trip_id=trip_id, partition=partition)


@app.get("/api/telemetry/longitudinal")
def longitudinal(partition: Kind = "actual", trip_id: str | None = None) -> dict:
    return build_longitudinal_analysis(trip_id=trip_id, partition=partition)


@app.get("/api/cylinders")
def by_cylinder(partition: Kind = "actual") -> dict:
    return cylinders(partition)


@app.get("/api/trends")
def trends(partition: Kind = "actual") -> dict:
    return build_trends(partition)


if WEB.is_dir():
    app.mount("/", StaticFiles(directory=WEB, html=True), name="web")
