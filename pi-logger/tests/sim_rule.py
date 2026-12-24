"""SIMULATED. Spoils every request to the car in turn and checks that ATI is the next thing sent.
"banner": a good answer, after which the adapter restarts by itself and prints its start-up text.
No hardware, and it also runs on Windows, where the other tests cannot. About half a minute on the laptop.
usage: python3 tests/sim_rule.py [folder with another edge_logger.py]"""
import sys, io, contextlib, tempfile, types
from pathlib import Path
tests = Path(__file__).resolve().parent
code = str(Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else tests.parent); tests = str(tests)
sys.dont_write_bytecode = True
for name in ("termios", "pty", "tty"): sys.modules[name] = types.ModuleType(name)
sys.modules["termios"].error = type("error", (Exception,), {})
class Clock:
    t = 100.0
    def monotonic(self): return Clock.t
    def time(self): return 1.7665e9 + Clock.t
    def sleep(self, s): Clock.t += s
class Stop:
    def __init__(self, end=None): self.f, self.end = False, end
    def is_set(self): return self.f or (self.end is not None and Clock.t >= self.end)
    def set(self): self.f = True
    def wait(self, s=0): Clock.t += max(0, s or 0); return self.is_set()
class Link:
    car = None; baudrate = 115200; timeout = 1
    in_waiting = property(lambda self: len(self.out))
    def __init__(self, *a, **k): self.out = b""
    def __enter__(self): return self
    def __exit__(self, *a): pass
    def reset_input_buffer(self): self.out = b""
    def write(self, raw):
        Clock.t += .03; cmd = raw.decode().strip(); c = Link.car; c.seen.append(cmd); at = len(c.seen) - 1
        if c.spoil is not None and at > c.spoil: c.stop.set()  # The next request is all we need to see.
        text = "\r\n".join(c.answer(cmd)) + "\r\n>"
        if at == c.spoil: text = {"?": "?\r\n>", "cut": text.replace("\r\n>", "")[:-3] + "\r\n>", "empty": "\r\n>", "silent": "", "banner": text + "\r\n\r\nELM327 v1.3a\r\n\r\n>"}[c.how]
        self.out = text.encode(); return len(raw)
    def read_until(self, *a, **k):
        out, prompt, self.out = self.out.partition(b">")
        if not prompt: Clock.t += Link.timeout
        return out + prompt
    def read(self, size): out, self.out = self.out[:size], self.out[size:]; return out
serial = types.ModuleType("serial"); serial.Serial = Link; serial.__path__ = []
tools = types.ModuleType("serial.tools"); tools.__path__ = []; lp = types.ModuleType("serial.tools.list_ports"); lp.comports = lambda: []
tools.list_ports = lp; sys.modules.update({"serial": serial, "serial.tools": tools, "serial.tools.list_ports": lp})
sys.path[:0] = [tests, code]
import edge_logger, edge_obd as obd, test_logger as t
assert Path(obd.__file__).parent.resolve() == Path(code).resolve(), obd.__file__
obd.time = edge_logger.time = Clock(); edge_logger.os.fsync = lambda *_: None
folder = Path(tempfile.mkdtemp())
edge_logger.write_json = lambda *_: None   # Linux-only folder sync and rename; no effect on what is sent
def _close(self, *a): self.trip = None
edge_logger.Logger._close = _close
def run(job, spoil=None, how="?"):
    car = t.Car.__new__(t.Car); car.ford = {**t.Car.ford, **{k[2:]: b"\x10" * s.size for k, s in obd.FORD.items() if k != "2203CA"}}; car.volts, car.awake, car.rpm, car.seen, car.spoil, car.how = "14.1V", True, 900, [], spoil, how
    car.mute = False; car.mute_at = car.garble = None; Link.car = car; Clock.t = 100.0
    log = edge_logger.Logger({**edge_logger.DEFAULTS, "data_dir": str(folder), "port": sys.executable})
    log.stop = car.stop = Stop(None if job == "check" else 130.0)
    with contextlib.redirect_stdout(io.StringIO()) as said:
        try: result = edge_logger.check(log) if job == "check" else log.record(sys.executable)
        except obd.AdapterError as e: result = e
    assert all(c in obd._ALLOWED for c in car.seen)
    return car.seen, result, said.getvalue()
import logging; logging.disable(50)
failed = 0
for job in ("record", "check"):
    seen, result, said = run(job); cars = [i for i, c in enumerate(seen) if not c.startswith("AT")]
    print(f"{job}: normal run result {result!r}, {len(cars)} car requests, resynced {seen.count('ATI')} times")
    every = cars[:150] + cars[150::23]   # all of discovery, then a sample of the steady loop
    for how in ("?", "cut", "empty", "silent", "banner"):
        broken = []
        for i in every:
            s, _, _ = run(job, i, how)
            if len(s) > i + 1 and s[i + 1] != "ATI": broken.append((s[i], s[i + 1]))
        failed += len(broken)
        print(f"   {how:6}: {len(every)} spoiled, {len(broken)} followed by something other than ATI", broken[:3])
print("SIMULATED: RULE", "BROKEN" if failed else "HELD"); sys.exit(bool(failed))
