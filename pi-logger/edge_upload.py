#!/usr/bin/env python3
"""Send finished trips to cloud storage and/or your own server. Run by a timer; safe to repeat.

A trip is marked sent only after every destination has confirmed it. Nothing unsent is ever deleted.
"""
from __future__ import annotations

import argparse
import configparser
import gzip
import hashlib
import json
import logging
import random
import subprocess
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path
from urllib.parse import urlsplit

from edge_logger import DEFAULTS, boot_id, clock_ok, read_json, write_json

log = logging.getLogger("edge-upload")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None  # Never carry the token to another address.


def fix_clock(path: Path) -> Path:
    """Give a trip recorded before network time its real start, if this is still the same boot."""
    info = path.with_suffix(".json")
    meta = read_json(info)
    if meta.get("clock_ok"):
        if "_noclock" not in path.name:
            return path
        start = meta["start_utc"]
    elif meta.get("boot_id") == boot_id() and clock_ok():
        start = time.time() - (time.monotonic() - meta["start_mono"])
        meta["clock_note"] = "set after the trip, same boot"
    else:
        return path
    stamp = datetime.fromtimestamp(start, timezone.utc).strftime("%Y%m%dT%H%M%SZ")
    new = path.with_name(f"Edge_USB_{stamp}_{path.stem.rsplit('_', 1)[1]}.csv")
    meta.update(id=new.stem, start_utc=start, clock_ok=True)
    write_json(new.with_suffix(".json"), meta)
    path.rename(new)
    info.unlink()
    return new


def send_rclone(path: Path, remote: str, conf: str):
    for item in (path, path.with_suffix(".json")):
        if item.exists():
            subprocess.run(["rclone", "--config", conf, "copyto", str(item), f"{remote.rstrip('/')}/{item.name}",
                            "--timeout", "60s", "--retries", "2"], check=True, timeout=900, capture_output=True, text=True)


def send_server(path: Path, url: str, token: str):
    where = urlsplit(url)
    if where.scheme != "https" and where.hostname not in ("127.0.0.1", "localhost"):
        raise ValueError("server_url must start with https:// so the token is not sent in the clear")
    opener = urllib.request.build_opener(NoRedirect)
    for item in (path, path.with_suffix(".json")):
        if not item.exists():
            continue
        raw = item.read_bytes()
        digest = hashlib.sha256(raw).hexdigest()
        request = urllib.request.Request(f"{url.rstrip('/')}/upload/{item.name}", data=gzip.compress(raw, 6), method="POST", headers={
            "Authorization": f"Bearer {token}", "X-SHA256": digest, "Content-Type": "application/gzip"})
        with opener.open(request, timeout=120) as reply:
            if json.load(reply).get("sha256") != digest:
                raise OSError("server did not confirm the file")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", default="/etc/edge-logger/edge.ini")
    args = parser.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(message)s")
    config = configparser.ConfigParser(interpolation=None)
    config.read_dict({"logger": DEFAULTS, "upload": {"rclone_remotes": "", "rclone_conf": "/etc/edge-logger/rclone.conf", "server_url": "", "server_token": ""}})
    config.read(args.config, encoding="utf-8")
    up = config["upload"]
    remotes = [r.strip() for r in up["rclone_remotes"].split(",") if r.strip()]
    if not remotes and not up["server_url"]:
        log.info("No destination set. Trips stay on the Pi.")
        return 0
    failed = 0
    trips = list(Path(config["logger"]["data_dir"]).glob("*.csv"))
    random.shuffle(trips)  # So that one trip a destination refuses cannot hold back the others for good.
    for path in trips:
        if path.with_suffix(".sent").exists():
            continue
        try:
            path = fix_clock(path)
            for remote in remotes:
                send_rclone(path, remote, up["rclone_conf"])
            if up["server_url"]:
                send_server(path, up["server_url"], up["server_token"])
        except Exception as exc:  # Whatever a server or a damaged file brings. Never the end of all sending.
            detail = (getattr(exc, "stderr", "") or str(exc)).strip().splitlines()
            log.warning("Not sent, will retry: %s: %s", path.name, detail[-1] if detail else type(exc).__name__)
            failed += 1
            break  # Usually no network. Try again at the next run.
        path.with_suffix(".sent").write_text(datetime.now(timezone.utc).isoformat())
        log.info("Sent %s", path.name)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
