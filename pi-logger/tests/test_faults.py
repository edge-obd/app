"""Defects found by fault injection (late replies, dead cards, damaged files, slow phones). No hardware."""
import errno, json, os, socket, subprocess, sys, termios, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import pytest
from test_logger import ROOT, Car, config, start, until
import edge_logger, edge_obd as obd

GOOD = b"Time (s),RPM,FRESHMASK (bits)\r\n" + b"".join(b"%d,900,1\r\n" % i for i in range(9))


class SlowCar(Car):
    """Holds one answer back. Characters that arrive meanwhile stop the adapter, and the first few are lost."""
    hold, lose, mute, mute_at, spoil = None, 0, False, None, None

    def answer(self, cmd):
        return super().answer(cmd) if cmd[:2] in ("AT", "01", "22") and len(cmd) > 2 else ["?"]

    def serve(self):
        import select
        buffer = b""
        while True:
            try: buffer += os.read(self.master, 256)
            except OSError: return
            while b"\r" in buffer:
                line, buffer = buffer.split(b"\r", 1); cmd = line.decode("ascii", "replace").strip(); self.seen.append(cmd)
                if cmd == self.mute_at: self.mute = True
                if self.mute: continue
                time.sleep(.003); reply = ("\r\n".join(self.answer(cmd)) + "\r\n>").encode()
                if cmd == self.spoil: self.spoil = None; reply = b"?\r\n>"
                if self.hold and cmd.startswith(self.hold[0]):
                    wait, self.hold = self.hold[1], None
                    if not self.lose: time.sleep(wait)
                    elif select.select([self.master], [], [], wait)[0]:
                        buffer = os.read(self.master, 256)[self.lose:]; reply = b"STOPPED\r\n>"
                os.write(self.master, reply)


@pytest.mark.parametrize("which", ["010C", "22"])
def test_one_late_answer_does_not_end_the_trip(tmp_path, which):
    car = SlowCar(); logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 20)
    trip = logger.trip["id"]; car.hold = which, 2.0
    assert until(lambda: car.hold is None); time.sleep(6); rows = logger.snapshot()["rows"]; time.sleep(1)
    assert logger.trip and logger.trip["id"] == trip and logger.snapshot()["rows"] > rows + 5
    logger.stop.set(); thread.join(10)


def test_busy_adapter_never_turns_a_request_into_another(tmp_path):
    # "010C040B..." with four characters lost is "040B...": Mode 04 clears the car's codes.
    car = SlowCar(); logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 20)
    for lose in (1, 2, 4):
        car.lose = lose; car.hold = "22", 5
        assert until(lambda: car.hold is None); time.sleep(3)
    logger.stop.set(); thread.join(10)
    assert {c for c in car.seen if c not in obd._ALLOWED} <= {"TI", "I", ""}  # Only a cut "ATI", which does nothing.


@pytest.mark.parametrize("last", ["2203DC", "2203E8"])
def test_check_sends_nothing_to_the_car_after_the_adapter_goes_silent(tmp_path, last):
    car = SlowCar(); car.mute_at = last
    assert edge_logger.check(edge_logger.Logger(config(tmp_path, car))) == 1
    assert set(car.seen[car.seen.index(last) + 1:]) == {"ATI"}


@pytest.mark.parametrize("spoilt", ["0100", "0120", "010C040B0E11063", "22033E", "2203E8"])
def test_adapter_is_checked_before_the_next_request_after_an_unreadable_reply(tmp_path, spoilt):
    """sim_rule.py tries this for every request and also runs on Windows."""
    car = SlowCar(); car.spoil = spoilt; logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    assert until(lambda: car.spoil is None and logger.snapshot()["rows"] > 20)
    logger.stop.set(); thread.join(10)
    assert car.seen[car.seen.index(spoilt) + 1] == "ATI"


def test_unplugged_while_resynchronizing_ends_the_trip_not_the_logger(tmp_path, monkeypatch):
    car = Car(); logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 20)
    def gone(*_): raise termios.error(errno.EIO, "Input/output error")  # What pyserial's flush raises. Not an OSError.
    with monkeypatch.context() as patch:
        patch.setattr(obd, "recover", gone); car.awake = False
        assert until(lambda: list(tmp_path.glob("*.csv")))
    car.awake = True; assert thread.is_alive()
    assert until(lambda: logger.snapshot()["phase"] == "recording")
    logger.stop.set(); thread.join(10)


def test_card_that_cannot_be_written_does_not_keep_asking_a_parked_car(tmp_path, monkeypatch):
    car = Car(volts="12.4V"); car.rpm = 0; logger = edge_logger.Logger(config(tmp_path, car)); monkeypatch.setattr(edge_logger, "write_json", lambda *_: (_ for _ in ()).throw(OSError(errno.EROFS, "read-only")))
    thread = start(logger); time.sleep(32); count = car.seen.count("0120"); time.sleep(8)
    assert 0 < count <= 7 and car.seen.count("0120") == count
    logger.stop.set(); thread.join(10)


def test_silent_adapter_does_not_delay_the_next_drive(tmp_path):
    car = SlowCar(volts="12.4V"); logger = edge_logger.Logger(config(tmp_path, car, engine_off_min="0.02")); car.rpm = 0; thread = start(logger)
    assert until(lambda: list(tmp_path.glob("*.csv")) and logger.snapshot()["phase"] == "waiting")
    car.mute = True; time.sleep(25)  # Loose plug or adapter restarting.
    car.volts, car.rpm, car.mute = "14.2V", 900, False
    assert until(lambda: logger.snapshot()["phase"] == "recording", 15)
    logger.stop.set(); thread.join(10)


def test_unreadable_voltage_does_not_restart_the_parked_timer(tmp_path):
    car = Car(volts="12.6V", awake=False); logger = edge_logger.Logger(config(tmp_path, car)); logger.parked_since = parked = -5000.0
    thread = threading.Thread(target=logger.wait_for_car, args=(car.port, False), daemon=True); thread.start()
    time.sleep(1); car.volts = "?"; time.sleep(5); logger.stop.set(); thread.join(5)
    assert logger.parked_since == parked


@pytest.mark.parametrize("damage", [b"\0" * 300, b'{"id": "x", "sens', b"[]"], ids=["zeros", "half", "list"])
def test_damaged_trip_info_does_not_stop_recovery_or_the_list(tmp_path, damage):
    for name in "ab": (tmp_path / f"Edge_USB_{name}_00000001.csv.partial").write_bytes(GOOD)
    (tmp_path / "Edge_USB_a_00000001.json").write_bytes(damage)
    (tmp_path / "Edge_USB_c_00000001.csv.partial").write_bytes(GOOD + b"\xff\xfe,1,1\r\n")
    (tmp_path / "Edge_USB_d_00000001.csv").write_bytes(GOOD); (tmp_path / "Edge_USB_d_00000001.json").write_bytes(damage)
    edge_logger.recover_partials(tmp_path)
    assert len(list(tmp_path.glob("*.csv"))) == 4 and not list(tmp_path.glob("*.partial"))
    assert len(edge_logger.Logger({**edge_logger.DEFAULTS, "data_dir": str(tmp_path)}).trips()) == 4


def test_card_filling_up_mid_trip_keeps_the_trip(tmp_path, monkeypatch):
    car = Car(); logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 40)
    def full(*_): raise OSError(errno.ENOSPC, "No space left on device")
    with monkeypatch.context() as patch:
        patch.setattr(edge_logger.os, "fsync", full)
        assert until(lambda: logger.trip is None and logger.snapshot()["phase"] == "no adapter")
    assert thread.is_alive() and len(list(tmp_path.glob("*.partial"))) == 1
    assert until(lambda: len(list(tmp_path.glob("*.csv"))) == 1 and logger.snapshot()["phase"] == "recording", 25)
    logger.stop.set(); thread.join(10)
    path, = [p for p in tmp_path.glob("*.csv") if edge_logger.read_json(p.with_suffix(".json"))["ended"] == "power lost"]
    assert path.read_bytes().count(b"\n") > 40


def test_long_trip_download_is_whole_and_not_held_in_memory(tmp_path):
    logger = edge_logger.Logger({**edge_logger.DEFAULTS, "data_dir": str(tmp_path)}); size = 30 * 2**20
    with (tmp_path / "Edge_USB_big_00000001.csv").open("wb") as stream: stream.truncate(size)
    handler = edge_logger.make_handler(logger); handler.timeout = 2
    server = ThreadingHTTPServer(("127.0.0.1", 0), handler); server.daemon_threads = True; server.handle_error = lambda *_: None
    threading.Thread(target=server.serve_forever, daemon=True).start()
    memory = lambda: int(Path("/proc/self/statm").read_text().split()[1]) * os.sysconf("SC_PAGE_SIZE")
    before = memory(); client = socket.create_connection(server.server_address)
    client.sendall(b"GET /trips/Edge_USB_big_00000001.csv HTTP/1.0\r\n\r\n"); time.sleep(.5); assert memory() - before < 10 * 2**20
    got = 0
    while data := client.recv(65536): got += len(data); time.sleep(.012)  # Slower than the limit for one write.
    assert got > size; server.shutdown()


def test_negative_length_is_not_read_forever(tmp_path):
    logger = edge_logger.Logger({**edge_logger.DEFAULTS, "data_dir": str(tmp_path)})
    server = ThreadingHTTPServer(("127.0.0.1", 0), edge_logger.make_handler(logger)); threading.Thread(target=server.serve_forever, daemon=True).start()
    client = socket.create_connection(server.server_address, 5); client.sendall(b"POST /api/mark HTTP/1.0\r\nX-Edge: 1\r\nContent-Length: -1\r\n\r\n")
    assert client.recv(100).startswith(b"HTTP/1.0 200"); server.shutdown()


def test_one_bad_trip_does_not_block_sending(tmp_path):
    import gzip, hashlib
    class Server(BaseHTTPRequestHandler):
        def log_message(self, *_): pass
        def do_POST(self):
            raw = gzip.decompress(self.rfile.read(int(self.headers["Content-Length"])))
            body = json.dumps({"sha256": "wrong" if "_a_" in self.path else hashlib.sha256(raw).hexdigest()}).encode()
            self.send_response(200); self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    server = ThreadingHTTPServer(("127.0.0.1", 0), Server); threading.Thread(target=server.serve_forever, daemon=True).start()
    trips = tmp_path / "t"; trips.mkdir(); ini = tmp_path / "e.ini"
    for name, info in (("a", "{}"), ("b", '{"clock_ok": tr'), ("c", "{}")):
        (trips / f"Edge_USB_{name}_00000001.csv").write_bytes(GOOD); (trips / f"Edge_USB_{name}_00000001.json").write_text(info)
    ini.write_text(f"[logger]\ndata_dir={trips}\n[upload]\nserver_url=http://127.0.0.1:{server.server_port}\nserver_token={'t' * 32}\n")
    for _ in range(25): subprocess.run([sys.executable, str(ROOT / "edge_upload.py"), "--config", str(ini)], capture_output=True)
    assert sorted(p.name[9] for p in trips.glob("*.sent")) == ["b", "c"]; server.shutdown()


def test_cranking_while_sensors_are_listed_loses_none(tmp_path):
    car = Car(); normal, quiet = car.answer, []
    def answer(cmd):
        if cmd.startswith("2203DC") and not quiet: quiet.append(time.monotonic() + 1)
        return ["NO DATA"] if quiet and time.monotonic() < quiet[0] and not cmd.startswith("AT") else normal(cmd)
    car.answer = answer; logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    assert until(lambda: logger.snapshot()["rows"] > 20)
    assert {"22033E", "2203DC", "221E14", "221E1C", "220318", "2203E8"} <= {s["id"] for s in logger.snapshot()["sensors"]}
    logger.stop.set(); thread.join(10)


def test_drive_is_recorded_when_the_first_ask_hits_cranking_and_voltage_stays_low(tmp_path):
    car = Car(volts="12.6V", awake=False); logger = edge_logger.Logger(config(tmp_path, car)); thread = start(logger)
    time.sleep(45)  # The asks after power-up are over.
    asked = car.seen.count("0100"); car.volts = "12.2V"
    assert until(lambda: car.seen.count("0100") > asked); time.sleep(1); car.volts, car.awake = "12.9V", True
    assert until(lambda: logger.snapshot()["phase"] == "recording", 15)
    logger.stop.set(); thread.join(10)


def test_battery_maintainer_near_the_threshold_keeps_the_long_pause(tmp_path):
    car = Car(volts="13.1V", awake=False); logger = edge_logger.Logger(config(tmp_path, car)); logger.charge_try = pause = time.monotonic() + 900
    thread = threading.Thread(target=logger.wait_for_car, args=(car.port, False), daemon=True); thread.start(); time.sleep(3)
    logger.stop.set(); thread.join(5); assert logger.charge_try == pause
