"""End-to-end tests against a simulated OBDLink and car on a pseudo-terminal. No hardware."""
import csv, json, os, pty, subprocess, sys, threading, time, tty, urllib.error, urllib.request
from pathlib import Path
import pytest
ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT)); sys.path.insert(0, str(ROOT / "server"))
import edge_logger, edge_obd as obd, edge_upload


class Car:
    """Answers the way an OBDLink with headers on does. Records every request it gets."""
    ford = {"033E": (13100).to_bytes(2, "big"), "03DC": (300).to_bytes(2, "big"), "1E14": (-40).to_bytes(2, "big", signed=True),
            "1E1C": (50 * 16).to_bytes(2, "big"), "0318": (-88).to_bytes(2, "big", signed=True), "03E8": (-1638).to_bytes(2, "big", signed=True)}

    def __init__(self, volts="14.1V", awake=True):
        self.volts, self.awake, self.rpm, self.seen = volts, awake, 900, []
        self.master, slave = pty.openpty(); tty.setraw(slave); self.port = os.ttyname(slave); self.slave = slave
        threading.Thread(target=self.serve, daemon=True).start()

    def frames(self, data):
        if len(data) <= 7:
            return ["7E8 " + bytes([len(data)]).hex() + data.hex()]
        out, rest, n = [f"7E8{0x1000 | len(data):04X}" + data[:6].hex()], data[6:], 1
        while rest:
            out.append(f"7E8{0x20 | n & 15:02X}" + rest[:7].hex()); rest, n = rest[7:], n + 1
        return out

    def answer(self, cmd):
        if cmd == "ATI": return ["ELM327 v1.3a"]
        if cmd == "ATRV": return [self.volts]
        if cmd.startswith("AT"): return ["OK"]
        if not self.awake: return ["NO DATA"]
        if cmd.startswith("22"):
            value = self.ford.get(cmd[2:])
            return self.frames(b"\x62" + bytes.fromhex(cmd[2:]) + value) if value else ["7E8037F2231"]
        body = cmd[2:]
        if len(body) % 2: body = body[:-1]
        pids = [body[i:i + 2] for i in range(0, len(body), 2)]
        if pids[0] in ("00", "20", "40", "60"):
            base, bits = int(pids[0], 16), 0
            for key in obd.SIGNALS:
                n = int(key[2:], 16)
                if key not in ("0170", "016D", "015C", "0162") and base < n <= base + 32: bits |= 1 << (32 - (n - base))
            if base < 0x40: bits |= 1
            return self.frames(b"\x41" + bytes([base]) + bits.to_bytes(4, "big"))
        data = b"\x41"
        for pid in pids:
            size = obd.SIGNALS["01" + pid].size
            value = (int(self.rpm * 4)).to_bytes(2, "big") if pid == "0C" else bytes([90] * size)
            data += bytes.fromhex(pid) + value
        return self.frames(data)

    def serve(self):
        buffer = b""
        while True:
            try: buffer += os.read(self.master, 256)
            except OSError: return
            while b"\r" in buffer:
                line, buffer = buffer.split(b"\r", 1); cmd = line.decode("ascii", "replace").strip()
                self.seen.append(cmd); os.write(self.master, ("\r\n".join(self.answer(cmd)) + "\r\n>").encode())


def config(tmp_path, car, **extra):
    values = {**edge_logger.DEFAULTS, "data_dir": str(tmp_path), "port": car.port, "min_free_mb": "0", **extra}
    return values


def start(logger):
    thread = threading.Thread(target=logger.run, daemon=True); thread.start(); return thread


def until(test, seconds=20):
    end = time.time() + seconds
    while time.time() < end:
        if test(): return True
        time.sleep(.05)
    return False


def test_trip_is_complete_and_only_reads_are_sent(tmp_path):
    car = Car(); logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 60)
    assert logger.mark("Hard pull")
    logger.stop.set(); thread.join(10)
    path, = tmp_path.glob("*.csv"); rows = list(csv.DictReader(path.open(encoding="utf-8")))
    last = rows[-1]
    assert float(last["RPM"]) == 900 and float(last["TFT (°C)"]) == 50 and float(last["TC_SLIPACT (1/min)"]) == -10
    assert 99.9 < float(last["TCBP (kPa)"]) < 100 and float(last["FRP_DSD (kPa)"]) == 3000 and float(last["CAMIN_ACT (deg)"]) == -5.5
    assert "CHARGETEMP (°C)" not in last  # refused by the car, so no empty column
    masks = {int(r["FRESHMASK (bits)"]) for r in rows}; assert len(masks) > 3
    meta = json.loads(path.with_suffix(".json").read_text()); assert meta["marks"][0]["note"] == "Hard pull" and meta["rows"] == len(rows)
    assert all(c in obd._ALLOWED for c in car.seen)
    assert not [c for c in car.seen if not c.startswith(("AT", "01", "22"))]


@pytest.mark.parametrize("cmd", ["04", "14FFFFFF", "2EDD0100", "31010203", "3101", "2F033E03", "10 03", "1101", "2701", "22F190", "ATMA", "ATPP0CSV68"])
def test_anything_else_is_refused(cmd):
    with pytest.raises(ValueError): obd._exchange(None, cmd)


def test_no_car_and_sleeping_car_are_left_alone(tmp_path):
    car = Car(volts="0.0V", awake=False); logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    assert until(lambda: "No car" in logger.snapshot()["message"]); time.sleep(3)
    assert {c for c in car.seen} <= {"ATI", "ATRV"}
    assert edge_logger.check(logger) in (0, 1)
    logger.stop.set(); thread.join(10); assert not list(tmp_path.glob("*.csv*"))


def test_engine_off_ends_trip_and_restart_begins_another(tmp_path):
    car = Car(); logger = edge_logger.Logger(config(tmp_path, car, engine_off_min="0.05")); thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 20)
    car.volts, car.rpm = "12.4V", 0
    assert until(lambda: len(list(tmp_path.glob("*.csv"))) == 1)
    count = len([c for c in car.seen if not c.startswith("AT")]); time.sleep(5)
    assert len([c for c in car.seen if not c.startswith("AT")]) == count  # parked car is not polled
    car.volts, car.rpm = "14.2V", 900
    assert until(lambda: logger.snapshot()["phase"] == "recording")
    logger.stop.set(); thread.join(10)


def test_power_cut_is_recovered(tmp_path):
    car = Car(); ini = tmp_path / "e.ini"; data = tmp_path / "t"
    ini.write_text(f"[logger]\ndata_dir={data}\nport={car.port}\nweb_port=18081\nmin_free_mb=0\n")
    process = subprocess.Popen([sys.executable, str(ROOT / "edge_logger.py"), "--config", str(ini)])
    assert until(lambda: any(p.stat().st_size > 4000 for p in data.glob("*.partial")), 30)
    live = json.load(urllib.request.urlopen("http://127.0.0.1:18081/api/live")); assert live["phase"] == "recording" and live["latest"]["221E1C"] == 50
    assert urllib.request.urlopen("http://127.0.0.1:18081/").status == 200
    for bad in ("/trips/../e.ini", "/trips/%2e%2e%2fe.ini", "/etc/passwd"):
        with pytest.raises(urllib.error.HTTPError): urllib.request.urlopen("http://127.0.0.1:18081" + bad)
    process.kill(); process.wait()
    part, = data.glob("*.partial"); part.open("ab").write(b"999.9,12,3" + b"\0" * 50)
    edge_logger.recover_partials(data)
    path, = data.glob("*.csv"); rows = list(csv.reader(path.open(encoding="utf-8")))
    assert len({len(r) for r in rows}) == 1 and rows[-1][0] != "999.9"
    assert json.loads(path.with_suffix(".json").read_text())["ended"] == "power lost"


def test_upload_confirms_retries_and_refuses(tmp_path):
    from http.server import ThreadingHTTPServer
    import edge_receiver
    trips, got = tmp_path / "t", tmp_path / "server"; trips.mkdir(); got.mkdir()
    name = "Edge_USB_20261222T140000Z_0123abcd"
    (trips / f"{name}.csv").write_text("Time (s),RPM\n0,900\n" * 500); (trips / f"{name}.json").write_text('{"clock_ok": true}')
    (trips / "Edge_USB_20261222T150000Z_0123abce.csv.partial").write_text("x")
    token = "t" * 32; ini = tmp_path / "e.ini"
    def send(tok, url="http://127.0.0.1:18090"):
        ini.write_text(f"[logger]\ndata_dir={trips}\n[upload]\nserver_url={url}\nserver_token={tok}\n")
        return subprocess.run([sys.executable, str(ROOT / "edge_upload.py"), "--config", str(ini)], capture_output=True, text=True)
    assert send(token).returncode == 1 and not list(trips.glob("*.sent"))  # server down
    server = ThreadingHTTPServer(("127.0.0.1", 18090), edge_receiver.make_handler(got, token)); threading.Thread(target=server.serve_forever, daemon=True).start()
    assert send("wrong").returncode == 1 and not list(got.iterdir())
    assert send(token, "http://example.com").returncode == 1  # no token in the clear
    assert send(token).returncode == 0
    assert (got / f"{name}.csv").read_bytes() == (trips / f"{name}.csv").read_bytes() and len(list(got.iterdir())) == 2
    assert (trips / f"{name}.sent").exists() and (trips / f"{name}.csv").exists()


def test_late_clock_is_corrected(tmp_path, monkeypatch):
    monkeypatch.setattr(edge_upload, "clock_ok", lambda: True)
    path = tmp_path / "Edge_USB_noclock00001_0123abcd.csv"; path.write_text("x")
    path.with_suffix(".json").write_text(json.dumps({"clock_ok": False, "boot_id": edge_logger.boot_id(), "start_mono": time.monotonic() - 3600}))
    new = edge_upload.fix_clock(path); meta = json.loads(new.with_suffix(".json").read_text())
    assert abs(meta["start_utc"] - (time.time() - 3600)) < 5 and new.name.startswith("Edge_USB_202") and not path.exists()


def test_nap_after_parking_then_wake_with_the_car(tmp_path):
    car = Car(); power = tmp_path / "power"
    logger = edge_logger.Logger(config(tmp_path, car, engine_off_min="0.03", nap_after_min="0.05", power_file=str(power)))
    logger.web_seen = -1e9; thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 20) and power.read_text() == "awake\n"
    car.volts, car.rpm = "12.6V", 0
    assert until(lambda: power.read_text() == "nap\n")
    car.volts, car.rpm = "14.2V", 900; began = time.time()
    assert until(lambda: logger.snapshot()["phase"] == "recording") and power.read_text() == "awake\n"
    print("wake to recording", time.time() - began)
    logger.stop.set(); thread.join(10)


def test_parked_power_choices(tmp_path):
    logger = edge_logger.Logger(config(tmp_path, Car())); logger.parked_since = 0; logger.web_seen = -1e9
    choose = logger.parked_power
    assert choose(12.6, 300) == "awake" and choose(12.6, 700) == "nap"
    (tmp_path / "Edge_USB_a_0123abcd.csv").write_text("x")
    assert choose(12.6, 600 + 3400) == "awake" and choose(12.6, 600 + 3700) == "nap"  # hourly send window
    (tmp_path / "Edge_USB_a_0123abcd.sent").write_text("x"); assert choose(12.6, 600 + 3400) == "nap"
    assert choose(12.0, 5000) == "nap" and choose(12.0, 5599) == "nap" and choose(12.0, 5601) == "off"
    assert choose(12.4, 5700) == "nap" and choose(12.4, 48 * 3600) == "off"  # recovered voltage resets the timer


def test_battery_charger_does_not_keep_waking_the_car(tmp_path):
    car = Car(volts="13.6V", awake=False); logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    time.sleep(45); early = car.seen.count("0100"); logger.stop.set(); thread.join(10)
    assert logger.charge_misses >= 2 and early < 40 and logger.charge_try - time.monotonic() > 5


def test_bench_never_naps(tmp_path):
    car = Car(volts="0.0V", awake=False); power = tmp_path / "power"
    logger = edge_logger.Logger(config(tmp_path, car, nap_after_min="0", power_file=str(power))); logger.web_seen = -1e9; thread = start(logger)
    time.sleep(6); logger.stop.set(); thread.join(10); assert power.read_text() == "awake\n"


def test_wifi_profile(tmp_path, monkeypatch):
    import wifi_setup
    ran = []; monkeypatch.setattr(wifi_setup.subprocess, "run", lambda a, **k: ran.append(a))
    ini = tmp_path / "wifi.ini"; ini.write_text("[home]\nssid = a;b 1\npassword = pa ss\\w0rd%1\npriority=20\n[country]\ncode = US\n")
    wifi_setup.main(str(ini), str(tmp_path)); path = tmp_path / "edge-home.nmconnection"; text = path.read_text()
    assert path.stat().st_mode & 0o777 == 0o600 and "ssid=97;59;98;32;49;" in text and "psk=pa\\sss\\\\w0rd%1" in text and "autoconnect=true" in text
    assert ["raspi-config", "nonint", "do_wifi_country", "US"] in ran
    with pytest.raises(ValueError): wifi_setup.profile("x", "short", 1)


def test_iphone_name_is_saved_with_both_apostrophes(tmp_path, monkeypatch):
    import wifi_setup
    monkeypatch.setattr(wifi_setup.subprocess, "run", lambda *a, **k: None)
    ini = tmp_path / "wifi.ini"; ini.write_text("[home]\nssid=net\npassword=password1\n[phone]\nssid = sam_1's iPhone (2)\npassword = 87654321\n", encoding="utf-8")
    wifi_setup.main(str(ini), str(tmp_path)); found = {p.name: p.read_text() for p in tmp_path.glob("*.nmconnection")}
    assert set(found) == {"edge-home.nmconnection", "edge-phone.nmconnection", "edge-phone-curly.nmconnection"}
    want = lambda s: "ssid=" + "".join(f"{b};" for b in s.encode()) + "\n"
    assert want("sam_1's iPhone (2)") in found["edge-phone.nmconnection"] and want("sam_1\u2019s iPhone (2)") in found["edge-phone-curly.nmconnection"]
    assert all("autoconnect-retries=0" in t for t in found.values()) and len({t.split("uuid=")[1][:36] for t in found.values()}) == 3


def test_trip_gets_its_date_while_driving(tmp_path, monkeypatch):
    synced = []; monkeypatch.setattr(edge_logger, "clock_ok", lambda: bool(synced))
    car = Car(); logger = edge_logger.Logger(config(tmp_path, car)); began = time.time(); thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 20); synced.append(1)
    assert until(lambda: any(json.loads(p.read_text())["clock_ok"] for p in tmp_path.glob("*noclock*.json")))
    logger.stop.set(); thread.join(10); path, = tmp_path.glob("*.csv")
    new = edge_upload.fix_clock(path); meta = json.loads(new.with_suffix(".json").read_text())
    assert "noclock" not in new.name and 0 <= meta["start_utc"] - began < 15 and new.exists()
