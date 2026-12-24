#!/usr/bin/env python3
"""Always-on, read-only drive logger for the 2017 Edge. Runs on a Raspberry Pi with an OBDLink SX.

  edge_logger.py            run for good: wait for the car, record each trip, serve the web page
  edge_logger.py --check    test the adapter, then the car if one is connected, and print readings
"""
from __future__ import annotations

import argparse
import configparser
import csv
import glob
import json
import logging
import os
import shutil
import signal
import sys
import termios
import time
from collections import deque
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Event, Lock, Thread
from uuid import uuid4

import edge_obd as obd

VERSION = "0.2.0"
HERE = Path(__file__).resolve().parent
log = logging.getLogger("edge")
DEFAULTS = {
    "data_dir": "/var/lib/edge-logger/trips",
    "port": "auto",
    "ford_reads": "yes",
    "web_port": "8080",
    "run_volts": "13.2",       # at or above this the alternator is charging
    "volt_step": "0.25",       # a change this big from rest means key-on or cranking
    "engine_off_min": "10",    # key on, engine off for this long ends a trip
    "min_free_mb": "50",
    "nap_after_min": "10",     # parked this long: processor slow, still watching voltage
    "nap_wifi": "on",          # off saves a little more but the Pi cannot be reached while napping
    "off_after_hours": "48",   # parked this long: full shutdown. 0 = never
    "off_volts": "12.1",       # battery this low for 10 minutes: full shutdown. 0 = never
    "power_file": "/run/edge-logger/power",
}
MIN_ROW_S = .04
FORD_PER_ROW = 2
EMPTY_LIMIT = 10
LOW_BATTERY_S = 600
CHECKIN_S, CHECKIN_AWAKE_S = 3600, 300  # While trips are unsent, 5 minutes of Wi-Fi each hour.


def load_config(path: str) -> dict:
    parser = configparser.ConfigParser(interpolation=None)
    parser.read_dict({"logger": DEFAULTS})
    parser.read(path, encoding="utf-8")
    return dict(parser["logger"])


def clock_ok() -> bool:
    """The Pi has no clock battery. Trust the time only after a network time sync this boot."""
    return Path("/run/systemd/timesync/synchronized").exists()


def boot_id() -> str:
    try:
        return Path("/proc/sys/kernel/random/boot_id").read_text().strip()
    except OSError:
        return "unknown"


def write_json(path: Path, value: dict):
    temporary = path.with_suffix(path.suffix + ".tmp")
    with temporary.open("w", encoding="utf-8") as stream:
        json.dump(value, stream, indent=1)
        stream.flush()
        os.fsync(stream.fileno())
    temporary.replace(path)
    folder = os.open(path.parent, os.O_RDONLY)  # The new name must also survive a power cut.
    try:
        os.fsync(folder)
    finally:
        os.close(folder)


def read_json(path: Path) -> dict:
    """A missing or damaged file counts as empty. It must not stop the logger or the sender."""
    try:
        value = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    return value if isinstance(value, dict) else {}


def recover_partials(folder: Path):
    """Finish trips cut short by power loss. Only an incomplete last line is dropped."""
    for part in folder.glob("*.csv.partial"):
        try:
            recover_partial(part)
        except OSError as exc:  # Card full or damaged. The others still count, and so does the next drive.
            log.warning("Not recovered yet: %s: %s", part.name, exc)


def recover_partial(part: Path):
    raw = part.read_bytes()
    kept = raw[:raw.rfind(b"\n") + 1]
    # A power cut can leave zero bytes where the last rows were being written.
    if b"\0" in kept:
        kept = kept[:kept.index(b"\0")]
        kept = kept[:kept.rfind(b"\n") + 1]
    if kept.count(b"\n") < 4:
        part.rename(part.with_suffix(".empty"))
        return
    if kept != raw:
        with part.open("r+b") as stream:
            stream.truncate(len(kept))
            os.fsync(stream.fileno())
    final = part.with_suffix("")
    info = final.with_suffix(".json")
    meta = read_json(info) or {"id": final.stem}
    try:
        seconds = float(kept[kept.rfind(b"\n", 0, -1) + 1:].split(b",")[0])
    except ValueError:
        seconds = None
    meta.update(ended="power lost", rows=kept.count(b"\n") - 1, seconds=seconds)
    write_json(info, meta)
    part.rename(final)
    log.info("Recovered %s", final.name)


class Logger:
    def __init__(self, config: dict):
        self.config = config
        self.folder = Path(config["data_dir"])
        self.folder.mkdir(parents=True, exist_ok=True)
        self.stop = Event()
        self.lock = Lock()
        self.state = {"phase": "starting", "message": "", "volts": None, "latest": {}, "sensors": [], "rows": 0, "seconds": 0}
        self.history: deque = deque(maxlen=900)
        self.trip: dict | None = None
        self.began = 0.0
        self.power = ""
        self.parked_since = self.web_seen = time.monotonic()
        self.low_since: float | None = None
        self.charge_try, self.charge_misses = 0.0, 0
        self.tries = 7  # Times to ask the car without a voltage reason: a few after power-up, then only after a change.

    def update(self, **changes):
        with self.lock:
            self.state.update(changes)

    def snapshot(self) -> dict:
        with self.lock:
            return {**self.state, "version": VERSION, "clock_ok": clock_ok()}

    def mark(self, note: str) -> bool:
        with self.lock:
            if not self.trip:
                return False
            self.trip["marks"].append({"t": round(time.monotonic() - self.began, 2), "note": note[:80]})
            write_json(self.folder / (self.trip["id"] + ".json"), self.trip)
            return True

    def set_power(self, wanted: str):
        """Ask the root helper for awake, nap or off. It accepts only its own few words."""
        if wanted == self.power:
            return
        self.power = wanted
        if wanted == "nap" and self.config["nap_wifi"].lower() == "off":
            wanted = "nap-dark"
        self.update(power=wanted)
        log.info("Power: %s", wanted)
        try:
            Path(self.config["power_file"]).write_text(wanted + "\n")
        except OSError as exc:
            log.warning("Power helper not available: %s", exc)

    def parked_power(self, volts: float, now: float) -> str:
        """What the Pi should be doing while the car is parked."""
        low, hours = float(self.config["off_volts"]), float(self.config["off_after_hours"])
        self.low_since = (self.low_since or now) if low and volts < low else None
        parked = now - self.parked_since
        if (self.low_since and now - self.low_since >= LOW_BATTERY_S) or (hours and parked >= hours * 3600):
            return "off"
        napping = parked - float(self.config["nap_after_min"]) * 60
        if napping < 0 or now - self.web_seen < 120:
            return "awake"
        if napping % CHECKIN_S >= CHECKIN_S - CHECKIN_AWAKE_S and \
                any(not p.with_suffix(".sent").exists() for p in self.folder.glob("*.csv")):
            return "awake"
        return "nap"

    def find_port(self) -> str | None:
        if self.config["port"] != "auto":
            return self.config["port"] if os.path.exists(self.config["port"]) else None
        named = sorted(glob.glob("/dev/serial/by-id/*OBD*")) + sorted(glob.glob("/dev/serial/by-id/*ScanTool*"))
        if named:
            return os.path.realpath(named[0])
        ports = obd.usb_ports()
        return ports[0]["port"] if ports else None

    def space_ok(self) -> bool:
        need = float(self.config["min_free_mb"]) * 1e6
        for sent in sorted(self.folder.glob("*.sent"), key=lambda p: p.stat().st_mtime):
            if shutil.disk_usage(self.folder).free >= need:
                break
            for suffix in (".csv", ".json", ".sent"):  # Only trips already delivered are removed.
                sent.with_suffix(suffix).unlink(missing_ok=True)
        return shutil.disk_usage(self.folder).free >= need

    # ---- waiting -------------------------------------------------------------
    def wait_for_car(self, port: str, first: bool) -> bool:
        """Watch battery voltage without waking the car. True means the PCM is worth asking."""
        run, step = float(self.config["run_volts"]), float(self.config["volt_step"])
        with obd.adapter(port, self.stop) as link:
            rest = None
            while not self.stop.is_set():
                volts = obd.voltage(link)
                powered = volts is not None and volts > 6
                self.update(phase="waiting", volts=volts, latest={},
                            message="Adapter OK. Waiting for the car." if powered else "Adapter OK. No car connected.")
                now = time.monotonic()
                if powered:
                    if volts < run - step:  # Not just below: a battery maintainer hovers around it.
                        self.charge_try, self.charge_misses = 0.0, 0
                    changed = rest is not None and abs(volts - rest) >= step
                    if changed:
                        self.tries = 4  # Cranking can swallow the first ask, and not every alternator then shows 13.2 V.
                    if first or changed or (volts >= run and now >= self.charge_try):
                        self.set_power("awake")
                        return True
                    rest = volts if rest is None else .9 * rest + .1 * volts
                    self.set_power(self.parked_power(volts, now))
                    if self.power == "nap":
                        self.update(message="Parked. Napping until the car wakes.")
                elif volts is not None:
                    self.parked_since = now  # On the bench: never nap or shut down.
                    self.set_power("awake")
                self.stop.wait(2)
        return False

    def run(self):
        recover_partials(self.folder)
        while not self.stop.is_set():
            port = self.find_port()
            if not port:
                self.update(phase="no adapter", message="Plug the OBDLink into a USB port.", volts=None, latest={})
                self.stop.wait(3)
                continue
            asked = False
            try:
                if not self.wait_for_car(port, self.tries > 0):
                    continue
                asked = True
                if not self.space_ok():
                    self.update(phase="error", message="Card is full of trips that have not been sent.")
                    self.stop.wait(60)
                    continue
                self.tries -= 1
                recover_partials(self.folder)  # A trip that could not be closed when the card was full.
                engine_off = self.record(port)
                self.tries = 0 if engine_off else 4  # A loose plug can end a trip while driving.
                self.parked_since, self.low_since = time.monotonic(), None
                # Key on, engine off, on a charger: the high voltage alone is no reason to ask again at once.
                self.charge_try, self.charge_misses = self.parked_since + 900 if engine_off else 0.0, 0
            except (obd.AdapterError, OSError, termios.error) as exc:
                if asked and (self.state["volts"] or 0) >= float(self.config["run_volts"]):
                    # A battery charger can hold a high voltage for days. Ask less and less often.
                    # A miss at key-on or while cranking does not count: the engine is about to run.
                    self.charge_misses += 1
                    self.charge_try = time.monotonic() + min(900, 5 * 2 ** min(self.charge_misses, 8))
                if isinstance(exc, obd.AdapterError):
                    self.update(phase="waiting", message=str(exc), latest={})
                    log.info("%s", exc)
                    self.stop.wait(2)
                else:
                    self.update(phase="no adapter", message="USB connection interrupted.", latest={})
                    log.warning("USB or file error: %s", exc)
                    self.stop.wait(3)

    # ---- recording -----------------------------------------------------------
    def record(self, port: str) -> bool:
        """One trip. True when it ended because the engine stayed off."""
        self.update(phase="connecting", message="Asking the car which sensors it has.")
        with obd.connect(port, self.stop) as (link, groups):
            ford = obd.ford_supported(link, self.stop) if self.config["ford_reads"].lower() in ("yes", "true", "1") else []
            lead, *others = groups
            have_ford = {obd.FORD[k].header for k in ford}
            sensors = [{"id": c, "header": h, "name": n, "every": g.interval}
                       for g in groups for k in g.keys for c, h, n in obd.columns(k) if h not in have_ford]
            sensors += [{"id": k, "header": obd.FORD[k].header, "name": obd.FORD[k].name, "every": obd.FORD[k].interval, "ford": True} for k in ford]
            keys = [s["id"] for s in sensors]
            bit = {key: 1 << i for i, key in enumerate(keys)}

            synced = clock_ok()
            serial_no = sum(1 for _ in self.folder.glob("*.json")) + 1
            stamp = datetime.now(timezone.utc).strftime("%Y%m%dT%H%M%SZ") if synced else f"noclock{serial_no:05d}"
            trip_id = f"Edge_USB_{stamp}_{uuid4().hex[:8]}"
            path = self.folder / (trip_id + ".csv.partial")
            with path.open("x", encoding="utf-8", newline="") as stream:
                writer = csv.writer(stream)
                writer.writerow(["Time (s)", *(s["header"] for s in sensors), "FRESHMASK (bits)"])
                start = time.monotonic()
                trip = {"id": trip_id, "logger": VERSION, "clock_ok": synced, "start_utc": time.time(),
                        "boot_id": boot_id(), "start_mono": start, "sensors": sensors, "marks": []}
                write_json(self.folder / (trip_id + ".json"), trip)
                with self.lock:
                    self.began, self.trip = start, trip
                self.history.clear()
                self.update(phase="recording", message="", sensors=sensors, trip=trip_id)
                ended = "stopped"
                try:
                    ended = self._loop(link, lead, others, ford, keys, bit, writer, stream, start)
                except (obd.AdapterError, OSError, termios.error) as exc:
                    ended = f"connection lost: {exc}"
                finally:
                    self._close(path, trip_id, ended, stream)
        if ended == "engine off":
            # Key is on but the engine has stopped. Leave the car alone until something changes.
            self.update(phase="waiting", message="Engine off. Trip saved.")
        return ended == "engine off"

    def _loop(self, link, lead, others, ford, keys, bit, writer, stream, start) -> str:
        rows = empty = 0
        held: dict = {}
        due = {**dict.fromkeys(others, 0.0), **dict.fromkeys(ford, 0.0)}
        off_since = None
        synced_at = shown_at = start
        limit = float(self.config["engine_off_min"]) * 60
        ready = True
        while not self.stop.is_set():
            before = time.monotonic()
            values: dict = {}
            try:
                if ready:
                    values = obd.read_group(link, lead, self.stop)
            except obd.AdapterError:
                pass
            now = time.monotonic()
            elapsed = round(now - start, 3)
            fresh = sum(bit[k] for k in values if k in bit)
            if values:
                late = sorted((g for g in others if now >= due[g]), key=due.get)[:1]
                late += sorted((k for k in ford if now >= due[k]), key=due.get)[:FORD_PER_ROW]
                for item in late:
                    if self.stop.is_set():
                        break
                    single = isinstance(item, str)
                    interval = obd.FORD[item].interval if single else item.interval
                    due[item] = now + interval
                    try:
                        if single:
                            value = obd.read_ford(link, item)
                            reading = {} if value is None else {item: value}
                        else:
                            reading = obd.read_group(link, item, self.stop)
                    except obd.AdapterError:
                        reading = {}
                    if not reading:
                        ready = False  # The adapter may still be busy. Resynchronize before the next request.
                        break
                    wait = min(10, now - held[item][0]) if item in held else 1
                    held[item] = now, 2.5 * max(wait, interval, .4), reading
                    fresh |= sum(bit[k] for k in reading if k in bit)
                for seen, lifetime, reading in held.values():
                    if now - seen <= lifetime:
                        values.update(reading)
                empty = 0
                rows += 1
                # Slower readings repeat between refreshes. FRESHMASK says which were read in this row.
                writer.writerow([elapsed, *(values.get(k, "") for k in keys), fresh])
                stream.flush()
                rpm = values.get("010C")
                off_since = None if rpm else (off_since or now)
                if now - shown_at >= .5:
                    shown_at = now
                    latest = {k: values[k] for k in keys if k in values}
                    self.update(rows=rows, seconds=round(elapsed), latest=latest, volts=values.get("0142"))
                    self.history.append((round(elapsed, 1), latest))
                if off_since and now - off_since > limit:
                    return "engine off"
            else:
                empty += 1
                if rows:
                    writer.writerow([elapsed, *([""] * len(keys)), 0])
                if empty >= EMPTY_LIMIT:
                    return "car went to sleep"
                held.clear()
            if not (values and ready):
                ready = obd.recover(link, self.stop)
            if now - synced_at > 5:
                synced_at = now
                os.fsync(stream.fileno())
                self.date_trip(start)
            self.stop.wait(max(0, (MIN_ROW_S if values else 1) - (time.monotonic() - before)))
        return "logger stopped"

    def date_trip(self, start: float):
        """Save the real start as soon as network time arrives. Power usually goes off with the car."""
        with self.lock:
            if self.trip and not self.trip["clock_ok"] and clock_ok():
                self.trip.update(clock_ok=True, start_utc=time.time() - (time.monotonic() - start), clock_note="set during the trip")
                write_json(self.folder / (self.trip["id"] + ".json"), self.trip)

    def _close(self, path: Path, trip_id: str, ended: str, stream):
        with self.lock:
            trip, self.trip = self.trip, None
        stream.flush()
        os.fsync(stream.fileno())
        rows = self.state["rows"] = sum(1 for _ in path.open("rb")) - 1
        trip.update(ended=ended, rows=rows, seconds=round(time.monotonic() - self.began, 1))
        if rows < 3:
            path.unlink()
            (self.folder / (trip_id + ".json")).unlink(missing_ok=True)
        else:
            write_json(self.folder / (trip_id + ".json"), trip)
            path.rename(path.with_suffix(""))
        self.update(phase="waiting", latest={}, message=f"Trip saved: {ended}.")
        log.info("Trip %s ended: %s, %d rows", trip_id, ended, rows)

    # ---- web page ------------------------------------------------------------
    def trips(self) -> list[dict]:
        found = []
        for path in sorted(self.folder.glob("*.csv"), key=lambda p: p.stat().st_mtime, reverse=True)[:100]:
            meta = read_json(path.with_suffix(".json"))
            found.append({"name": path.name, "kb": round(path.stat().st_size / 1024), "seconds": meta.get("seconds"),
                          "start_utc": meta.get("start_utc") if meta.get("clock_ok") else None,
                          "ended": meta.get("ended"), "marks": len(meta.get("marks", [])),
                          "sent": path.with_suffix(".sent").exists()})
        return found


def make_handler(logger: Logger):
    page = (HERE / "page.html").read_bytes()

    class Handler(BaseHTTPRequestHandler):
        timeout = 15

        def log_message(self, *args):
            pass

        def head(self, code: int, size: int, kind: str, extra=()):
            self.send_response(code)
            for name, value in (("Content-Type", kind), ("Content-Length", str(size)), ("Cache-Control", "no-store"),
                                ("X-Content-Type-Options", "nosniff"),
                                ("Content-Security-Policy", "default-src 'self' 'unsafe-inline'"), *extra):
                self.send_header(name, value)
            self.end_headers()

        def reply(self, code: int, body: bytes, kind="application/json"):
            self.head(code, len(body), kind)
            self.wfile.write(body)

        def json(self, value, code=200):
            self.reply(code, json.dumps(value).encode())

        def do_GET(self):
            path = self.path.split("?")[0]
            logger.web_seen = time.monotonic()  # Stay awake while someone is looking.
            if path == "/":
                self.reply(200, page, "text/html; charset=utf-8")
            elif path == "/api/live":
                self.json(logger.snapshot())
            elif path == "/api/history":
                self.json(list(logger.history))
            elif path == "/api/trips":
                self.json(logger.trips())
            elif path.startswith("/trips/"):
                # Match against the real listing, so no other file can be named.
                wanted = {p.name: p for p in logger.folder.glob("*.csv")}.get(path[7:])
                if not wanted:
                    return self.json({"error": "not found"}, 404)
                # In pieces: a long trip does not fit in memory several times, and `timeout` counts per write.
                with wanted.open("rb") as stream:
                    self.head(200, os.fstat(stream.fileno()).st_size, "text/csv; charset=utf-8",
                              (("Content-Disposition", f'attachment; filename="{wanted.name}"'),))
                    shutil.copyfileobj(stream, self.wfile, 65536)
            else:
                self.json({"error": "not found"}, 404)

        def do_POST(self):
            # The custom header keeps other websites from pressing this button.
            if self.path != "/api/mark" or self.headers.get("X-Edge") != "1":
                return self.json({"error": "not found"}, 404)
            size = max(0, min(int(self.headers.get("Content-Length") or 0), 400))
            note = self.rfile.read(size).decode("utf-8", "replace").strip() or "mark"
            self.json({"ok": logger.mark(note)})

    return Handler


def settle(link, stop: Event):
    """After a missed or unreadable reply, nothing more goes to the car until the adapter is ready again."""
    if not obd.recover(link, stop):
        raise obd.AdapterError("Adapter stopped answering. Nothing more was sent to the car.")


def check(logger: Logger) -> int:
    port = logger.find_port()
    if not port:
        print("FAIL  No USB adapter found. Try another USB port, then: ls /dev/serial/by-id")
        return 1
    print("OK    USB port:", port)
    try:
        with obd.adapter(port, logger.stop) as link:
            print("OK    Adapter answers:", " ".join(obd._exchange(link, "ATI")), "at", link.baudrate, "baud")
            volts = obd.voltage(link)
            print("      Voltage at the car plug:", volts)
    except obd.AdapterError as exc:
        print("FAIL ", exc, "Some adapters stay off until they are plugged into a car.")
        return 1
    if volts is None or volts < 6:
        print("OK    No car connected. The Pi and adapter are ready. Run this again in the car, key on.")
        return 0
    try:
        with obd.connect(port, logger.stop) as (link, groups):
            for group in groups:
                try:
                    got = obd.read_group(link, group, logger.stop)
                except obd.AdapterError:
                    got = {}
                for key in group.keys:
                    for column, header, name in obd.columns(key):
                        print(f"  std   {name:28} {header:20} {got.get(column, 'no answer')}")
                if not got:
                    settle(link, logger.stop)
            for key, spec in obd.FORD.items():
                try:
                    value = obd.read_ford(link, key)
                except obd.AdapterError:
                    value = None
                print(f"  ford  {spec.name:28} {spec.header:20} {'no answer' if value is None else value}")
                if value is None:
                    settle(link, logger.stop)
            began, n = time.monotonic(), 0
            while time.monotonic() - began < 5:
                try:
                    good = bool(obd.read_group(link, groups[0], logger.stop))
                except obd.AdapterError:
                    good = False
                if good:
                    n += 1
                else:
                    settle(link, logger.stop)
            print(f"OK    Main group: {n / 5:.1f} reads a second")
    except obd.AdapterError as exc:
        print("FAIL ", exc)
        return 1
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--config", default="/etc/edge-logger/edge.ini")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(message)s")
    logger = Logger(load_config(args.config))
    if args.check:
        return check(logger)
    for name in (signal.SIGTERM, signal.SIGINT):
        signal.signal(name, lambda *_: logger.stop.set())
    server = ThreadingHTTPServer(("", int(logger.config["web_port"])), make_handler(logger))
    server.daemon_threads = True
    Thread(target=server.serve_forever, daemon=True).start()
    logger.run()
    return 0


if __name__ == "__main__":
    sys.exit(main())
