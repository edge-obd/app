#!/usr/bin/env python3
"""Small receiver for your own server. Python standard library only.

  EDGE_TOKEN=<same token as the Pi> python3 edge_receiver.py --folder /srv/edge

It listens on 127.0.0.1:8090. Put HTTPS in front of it (Caddy, nginx or a Cloudflare Tunnel).
"""
from __future__ import annotations

import argparse
import hashlib
import hmac
import json
import os
import re
import sys
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

NAME = re.compile(r"Edge_USB_[A-Za-z0-9]{1,32}_[0-9a-f]{8}\.(csv|json)")
MAX_SENT, MAX_FILE = 64 * 2**20, 256 * 2**20


def make_handler(folder: Path, token: str):
    class Handler(BaseHTTPRequestHandler):
        timeout = 120

        def reply(self, code: int, value: dict):
            body = json.dumps(value).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(body)
            self.close_connection = True

        def do_POST(self):
            if not hmac.compare_digest((self.headers.get("Authorization") or "").encode(), f"Bearer {token}".encode()):
                return self.reply(401, {"error": "token"})
            name = self.path.removeprefix("/upload/")
            size = int(self.headers.get("Content-Length") or 0)
            if not NAME.fullmatch(name):
                return self.reply(400, {"error": "name"})
            if not 0 < size <= MAX_SENT:
                return self.reply(413, {"error": "size"})
            try:
                unzip = zlib.decompressobj(31)
                raw = unzip.decompress(self.rfile.read(size), MAX_FILE)
                complete = unzip.eof
            except zlib.error:
                raw, complete = b"", False
            digest = hashlib.sha256(raw).hexdigest()
            if not complete or digest != self.headers.get("X-SHA256"):
                return self.reply(400, {"error": "damaged in transit"})
            target = folder / name
            temporary = target.with_suffix(target.suffix + ".tmp")
            with temporary.open("wb") as stream:
                stream.write(raw)
                stream.flush()
                os.fsync(stream.fileno())
            temporary.replace(target)
            self.reply(200, {"ok": True, "sha256": digest})

    return Handler


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--folder", required=True, type=Path)
    parser.add_argument("--port", type=int, default=8090)
    args = parser.parse_args()
    token = os.environ.get("EDGE_TOKEN", "")
    if len(token) < 24:
        sys.exit("Set EDGE_TOKEN to the token from the Pi (at least 24 characters).")
    args.folder.mkdir(parents=True, exist_ok=True)
    ThreadingHTTPServer(("127.0.0.1", args.port), make_handler(args.folder, token)).serve_forever()


if __name__ == "__main__":
    main()
