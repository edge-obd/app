"""Read-only link to the Edge PCM: from an earlier program for the PC, adapted for Linux, plus fixed Ford reads.

Only requests in _ALLOWED can be sent: adapter setup, Mode 01 reads, and the Mode 22
(read data) identifiers in FORD. There is no write, clear, routine or programming request here.
"""
from __future__ import annotations

import re
import time
from contextlib import contextmanager
from dataclasses import dataclass
from itertools import combinations
from threading import Event

import serial
from serial.tools import list_ports


@dataclass(frozen=True)
class Part:
    """One reading inside a reply that carries several, with its own support bit."""
    column: str
    bit: int
    at: int
    header: str
    name: str
    scale: float


@dataclass(frozen=True)
class Signal:
    header: str
    name: str
    size: int = 1
    scale: float = 1
    offset: float = 0
    used: int | None = None  # leading bytes that hold the value, when not all of them
    parts: tuple[Part, ...] = ()


# Numeric results stay in the units on these CSV headers. The normal importer
# performs canonical unit conversion and assigns the existing internal names.
SIGNALS = {
    "010C": Signal("RPM", "Engine speed", 2, .25),
    "0104": Signal("LOAD (%)", "Engine load", scale=100 / 255),
    "010B": Signal("MAP (kPa)", "Manifold pressure"),
    "010E": Signal("SPARKADV (deg)", "Spark timing", scale=.5, offset=-64),
    "0111": Signal("TP (%)", "Throttle", scale=100 / 255),
    "0106": Signal("STFT1 (%)", "Short-term fuel trim", scale=100 / 128, offset=-100),
    "010D": Signal("VSS (km/h)", "Speed"),
    "0123": Signal("FRP (kPa)", "Fuel rail pressure", 2, 10),
    "0134": Signal("EQ_RAT11 (ratio)", "Air/fuel ratio", 4, 1 / 32768, used=2),
    "0144": Signal("LAMBDA_CMD (ratio)", "Air/fuel target", 2, 1 / 32768),
    "012E": Signal("EVAP_PCT (%)", "Vapor purge", scale=100 / 255),
    "0149": Signal("ACCEL_PEDAL (%)", "Accelerator pedal", scale=100 / 255),
    "0170": Signal("", "Boost control", 10, parts=(
        Part("0170.1", 0, 1, "BOOST_DES (kPa)", "Boost target", 1 / 32),
        Part("0170.2", 1, 3, "BOOST_ACT (kPa)", "Boost actual", 1 / 32))),
    "016D": Signal("", "Fuel pressure control", 11, parts=(
        Part("016D.1", 0, 1, "FRP_DSD (kPa)", "Fuel rail target", 10),)),
    "0105": Signal("ECT (°C)", "Coolant", offset=-40),
    "0107": Signal("LTFT1 (%)", "Long-term fuel trim", scale=100 / 128, offset=-100),
    "0103": Signal("FUEL_SYS (code)", "Fuel loop status", 2, used=1),
    "015C": Signal("EOT (°C)", "Oil temperature", offset=-40),
    "0142": Signal("VPWR (V)", "Voltage", 2, .001),
    "0162": Signal("TORQUE_ACT (%)", "Engine torque", offset=-125),
    "010F": Signal("IAT (°C)", "Intake air", offset=-40),
    "0115": Signal("O2S12 (V)", "Rear O2 sensor", 2, .005, used=1),
    "013C": Signal("CATEMP11 (°C)", "Catalyst temperature", 2, .1, -40),
    "0146": Signal("AAT (°C)", "Outside air", offset=-40),
    "0133": Signal("BARO (kPa)", "Barometer"),
    "012F": Signal("FUEL_LEVEL (%)", "Fuel level", scale=100 / 255),
}
# CAN allows six PIDs in one Mode 01 request. Each group has its own refresh
# interval in seconds: 0 is every row, the others are slower-moving readings.
# Every reading has one place here. Keep the first group short: it sets the row rate.
_GROUPS = (
    (0, ("010C", "0104", "010B", "010E", "0111", "0106")),
    (.2, ("010D", "0123", "0134", "0144", "012E", "0149")),
    (.2, ("0170",)),
    (.5, ("016D",)),
    (1, ("0105", "0107", "0103", "015C", "0142", "0162")),
    (1, ("010F", "0115", "013C")),
    (10, ("0146", "0133", "012F")),
)


def columns(key: str) -> list[tuple[str, str, str]]:
    """(id, CSV header, display name) for each reading a PID provides."""
    spec = SIGNALS[key]
    return [(p.column, p.header, p.name) for p in spec.parts] or [(key, spec.header, spec.name)]


# Adapter configuration only. Disable protocol memory, use 11-bit HS-CAN,
# preserve response headers, and request the engine controller explicitly.
_SETUP = ("ATE0", "ATM0", "ATTP6", "ATCAF1", "ATH1", "ATSH7E0")
_PAGES = ("0100", "0120", "0140", "0160")
# Every permitted request, spelled out in advance. The optional last digit
# only tells the adapter how many replies to wait for. It is not sent to the car.
_GROUPED = frozenset(
    "01" + "".join(k[2:] for k in subset) + count
    for _, keys in _GROUPS for n in range(1, 7) for subset in combinations(keys, n)
    for count in ("", "1", "2", "3", "4")
)


@dataclass(frozen=True)
class Ford:
    """One Ford enhanced reading (Mode 22). Codes and scales: OBDb Ford-Edge and Ford lists, Ford Edge Forum.

    They are for the Edge in general. Run `edge_logger.py --check` with FORScan
    readings beside it before trusting a value on this car.
    """
    header: str
    name: str
    interval: float
    size: int = 2
    scale: float = 1
    offset: float = 0
    signed: bool = False


FORD = {
    "22033E": Ford("TCBP (kPa)", "Throttle inlet pressure", .5, scale=.0076285),
    "220466": Ford("TCBP_DSD (kPa)", "Throttle inlet pressure target", .5, scale=.0076285),
    "2203DC": Ford("FRP_DSD (kPa)", "Fuel rail target", .5, scale=10),
    "221E14": Ford("TC_SLIPACT (1/min)", "Converter slip", .5, scale=.25, signed=True),
    "221E12": Ford("GEARCODE (code)", "Gear code", 1, size=1),
    "220318": Ford("CAMIN_ACT (deg)", "Intake cam", 1, scale=1 / 16, signed=True),
    "2203BC": Ford("CAMIN_DSD (deg)", "Intake cam target", 1, scale=1 / 16, signed=True),
    "220319": Ford("CAMEX_ACT (deg)", "Exhaust cam", 1, scale=1 / 16, signed=True),
    "2203BB": Ford("CAMEX_DSD (deg)", "Exhaust cam target", 1, scale=1 / 16, signed=True),
    "220307": Ford("LPFP_DUTY (%)", "Low-pressure fuel pump duty", 1, scale=.0030517578),
    "220548": Ford("LPFP_ACT (kPa)", "Low-pressure fuel", 1, scale=.5, signed=True),
    "220462": Ford("WGDC (%)", "Wastegate duty", 1, scale=.0030517578),
    "2203BD": Ford("LAMBDA_CORR (ratio)", "Closed-loop fuel correction", 1, scale=1 / 8192, signed=True),
    "22041F": Ford("LPFP_DSD (kPa)", "Low-pressure fuel target", 2, size=1, scale=3),
    "2205FC": Ford("CHT2 (°C)", "Cylinder head, sensor 2", 2, scale=1 / 64, signed=True),
    "2203CA": Ford("CHARGETEMP (°C)", "Manifold charge temperature", 2, size=1),
    "221E1C": Ford("TFT (°C)", "Transmission fluid", 2, scale=1 / 16, signed=True),
    "220334": Ford("CHT_CORR (°C)", "Cylinder head, corrected", 5, scale=1 / 64, signed=True),
    "2203E8": Ford("OCTADJ (ratio)", "Octane adjust ratio", 5, scale=1 / 16384, signed=True),
}
_ALLOWED = frozenset(("ATI", "ATRV", *_SETUP, *_PAGES, *SIGNALS, *FORD)) | _GROUPED


@dataclass(frozen=True)
class Group:
    interval: float
    keys: tuple[str, ...]
    command: str | None = None  # None reads the keys one at a time


class AdapterError(Exception):
    pass


class Unreadable(AdapterError):
    """A reply came, but not one that can be trusted. Call recover() before anything else goes to the car."""


def usb_ports() -> list[dict[str, str]]:
    return [
        {"port": p.device, "label": p.description or p.device}
        for p in list_ports.comports()
        if p.vid is not None and p.pid is not None and re.fullmatch(r"/dev/tty(USB|ACM)\d+", p.device)
    ]


# Goes before every request to the car. The adapter ignores spaces (STN1100 manual, section 4). Should it be busy after
# all and lose the first characters, it loses these, and not the "01" that keeps "0104" from being "04", clear codes.
_SPARE = " " * 8

# After a longer silence than this the adapter is asked for its voltage before the car is asked anything. It may have
# restarted meanwhile and wake up halfway through the next request, and then the car would get only the end of it.
# The end of "ATRV" never goes to the car.
_SILENCE_S = .015


def _exchange(link: serial.Serial, command: str) -> list[str]:
    # This is the only serial transmit site. No raw commands from the UI or files.
    if command not in _ALLOWED:
        raise ValueError("Request outside read-only allowlist")
    if not command.startswith("AT") and time.monotonic() - getattr(link, "answered", 0) > _SILENCE_S and voltage(link) is None:
        raise Unreadable("The adapter did not answer. It may have restarted.")
    # A stray prompt or start-up banner would pass for the answer. Before ATI it is dropped. Before anything
    # else it means the adapter may have restarted without its setup, so nothing is sent.
    if command == "ATI":
        link.reset_input_buffer()
    elif (waiting := link.in_waiting) and link.read(waiting).strip(b"\0\r\n "):
        raise Unreadable("The adapter spoke by itself. It may have restarted.")
    request = (("" if command.startswith("AT") else _SPARE) + command + "\r").encode("ascii")
    if link.write(request) != len(request):
        raise AdapterError("Incomplete USB transmission.")
    reply = link.read_until(b">", size=1024)
    if not reply.endswith(b">"):
        raise AdapterError("Adapter stopped responding. Check cable and ignition.")
    link.answered = time.monotonic()
    # ELM chips can emit stray NUL bytes that are not part of the reply.
    lines = reply[:-1].replace(b"\0", b"").decode("ascii", errors="replace").upper().splitlines()
    return [line.strip() for line in lines if line.strip() and line.strip() != command]


def _judge(link: serial.Serial, lines: list[str], mode: str, understood: bool):
    """Raises Unreadable unless the reply was an answer, or a readable "no", to this request.

    A "no" is NO DATA or a negative response. "Not ready yet" (78) alone is not a "no": the answer may still come.
    """
    lines = [line.replace(" ", "") for line in lines]
    link.fill = max(-3, min(3, _fill(link) + _filling(lines)))
    readable = all(line == "NODATA" or re.fullmatch(r"[0-9A-F]+", line) for line in lines)
    answers = [line for line in lines if not line.startswith(f"7E8037F{mode}78")]
    refused = bool(answers) and all(
        line == "NODATA" or re.fullmatch(rf"7E8037F{mode}(?:[0-9A-F]{{2}}){{1,5}}", line) for line in answers)
    if not readable or not (understood or refused):
        raise Unreadable("The adapter's reply could not be read.")


def _read(link: serial.Serial, command: str) -> bytes | None:
    """The data, or None when the car says no. Raises Unreadable for anything else."""
    # 7E8 04 41 0C 1A F8 [padding]. Ignore echoes, other controllers,
    # wrong PIDs, negative responses, malformed lengths and short frames.
    size = 4 if command in _PAGES else SIGNALS[command].size
    lines = _exchange(link, command)
    data = _payload(lines, _fill(link))
    good = len(data) == size + 2 and data[:2] == bytes((65, int(command[2:], 16)))
    _judge(link, lines, "01", good)
    return data[2:] if good else None


def _fill(link: serial.Serial) -> int:
    """Above 0 when frames come filled up to 8 bytes, below 0 when cut to size. Counts to 3, so that one damaged reply does not change it."""
    return getattr(link, "fill", 0)


def _filling(lines: list[str]) -> int:
    """Whether this reply shows frames filled up to 8 bytes (1), cut to size (-1), or neither (0)."""
    for line in lines:
        if re.fullmatch(r"7E8(?:[0-9A-F]{2}){2,8}", line) and 1 <= (length := int(line[3:5], 16)) <= 6:
            size = (len(line) - 3) // 2
            return 1 if size == 8 else -1 if size == 1 + length else 0
    return 0


def _fits(size: int, cut: int, fill: int) -> bool:
    """Whether a frame has the right length: 8 bytes when filled, `cut` when not, either when it is not known yet."""
    return (fill >= 0 and size == 8) or (fill <= 0 and size == cut)


def _payload(lines: list[str], fill: int = 0) -> bytes:
    """Join one PCM reply, which may span several CAN frames (ISO 15765-2).

    An adapter prints frames either always filled up to 8 bytes (`fill` above 0) or cut to size (below 0). Any other
    length means that characters were lost or doubled on the way, and then a wrong byte could pass for a reading.
    """
    data, length, sequence = b"", 0, 0
    for line in lines:
        frame = line.replace(" ", "")
        if not re.fullmatch(r"7E8(?:[0-9A-F]{2}){2,8}", frame):
            continue
        raw = bytes.fromhex(frame[3:])
        kind = raw[0] >> 4
        if kind == 0 and raw[1] == 0x7F:
            continue  # "Not ready yet" may be followed by the real answer.
        if kind == 0 and not length:
            whole = _fits(len(raw), 1 + raw[0], fill)
            return raw[1:1 + raw[0]] if whole and 0 < raw[0] < len(raw) else b""
        if kind == 1 and not length:
            if len(raw) != 8:
                return b""
            length, data, sequence = (raw[0] & 15) << 8 | raw[1], raw[2:], 1
        elif kind == 2 and length:
            if raw[0] & 15 != sequence & 15:
                return b""  # A lost frame would shift every later value.
            if not _fits(len(raw), min(8, 1 + length - len(data)), fill):
                return b""
            data, sequence = data + raw[1:], sequence + 1
            if len(data) >= length:
                return data[:length]
    return b""


def _decode_group(lines: list[str], keys: tuple[str, ...], fill: int = 0) -> dict[str, float]:
    """All requested readings, or none. A partly understood reply is never trusted."""
    data = _payload(lines, fill)
    if data[:1] != b"\x41":
        return {}
    wanted = {int(k[2:], 16): k for k in keys}
    readings, at = {}, 1
    while at < len(data) and wanted:
        key = wanted.pop(data[at], None)
        if key is None:
            return {}
        value = data[at + 1:at + 1 + SIGNALS[key].size]
        if len(value) != SIGNALS[key].size:
            return {}
        readings.update(_values(key, value))
        at += 1 + len(value)
    return {} if wanted or at != len(data) else readings


def _values(key: str, data: bytes) -> dict[str, float]:
    spec = SIGNALS[key]
    if spec.parts:
        # The first byte says which of the readings this PCM really provides.
        return {p.column: round(int.from_bytes(data[p.at:p.at + 2], "big") * p.scale, 4)
                for p in spec.parts if data[0] >> p.bit & 1}
    raw = int.from_bytes(data[:spec.used or spec.size], "big")
    return {key: round(raw * spec.scale + spec.offset, 4)}


def _identify(link: serial.Serial) -> bool:
    # A probe at the wrong speed leaves junk in the adapter's line buffer, so the
    # first request at the right speed is answered "?". Ask once more in that case.
    # A silent port raises AdapterError on the first try and is not asked again.
    return any(
        re.match(r"^(ELM327|STN\d+|OBDLINK)\b", line)
        for _ in range(2) for line in _exchange(link, "ATI")
    )


def _configure(link: serial.Serial, stop: Event):
    for cmd in _SETUP:
        if stop.is_set():
            raise AdapterError("Connection cancelled.")
        if _exchange(link, cmd) != ["OK"]:
            raise AdapterError(f"Adapter did not accept {cmd}. Check ELM327 compatibility.")


def recover(link: serial.Serial, stop: Event) -> bool:
    """Resynchronize after a missed reply, using the same fixed setup commands. True when the adapter is ready.

    Until then nothing may be sent to the car: a busy adapter drops the first characters of what it
    is sent, and what is left can be another request ("0104" would become "04", clear codes).

    Engine cranking can reset the adapter, which turns response headers off again.
    Losing the USB port raises OSError and still ends the recording.
    """
    for _ in range(2):
        try:
            # An answer still on its way would be taken for the answer to the next request.
            stop.wait(.1)
            link.reset_input_buffer()
            if _identify(link):
                _configure(link, stop)
                return True
        except AdapterError:
            pass
    return False  # The recorder's empty-sweep limit decides when to give up.


def _read_page(link: serial.Serial, page: str, stop: Event) -> int | None:
    # The first request after ignition-on is often lost. A miss here would
    # silently remove sensors for the whole drive.
    for _ in range(3):
        if stop.is_set():
            break
        try:
            bits = _read(link, page)
        except Unreadable:
            if not recover(link, stop):
                raise
            continue
        if bits is not None:
            return int.from_bytes(bits, "big")
    return None


def _still_there(link: serial.Serial, stop: Event):
    """Cranking silences the engine computer for a second or two. A reading missed then would be
    left out for the whole drive, so give up here and let the recorder ask everything again."""
    if _read_page(link, "0100", stop) is None:
        raise AdapterError("The car stopped answering. Engine starting?")


def _supported(link: serial.Serial, stop: Event) -> list[str]:
    supported = set()
    for page in _PAGES:
        if stop.is_set():
            return []
        bits = _read_page(link, page, stop)
        if bits is None:
            if supported:
                _still_there(link, stop)
            break
        base = int(page[2:], 16)
        supported.update(base + i for i in range(1, 33) if bits & (1 << (32 - i)))
        if not bits & 1:
            break
    return [key for key in SIGNALS if int(key[2:], 16) in supported]


def _plan(link: serial.Serial, keys: tuple[str, ...], interval: float, stop: Event) -> Group:
    """Find the fastest grouped request this adapter and PCM answer completely."""
    size = 1 + sum(1 + SIGNALS[k].size for k in keys)
    frames = 1 if size <= 7 else 1 + -(-(size - 6) // 7)
    base = "01" + "".join(k[2:] for k in keys)
    best = None
    for count in dict.fromkeys(("", str(frames), "1")):
        began = time.monotonic()
        try:
            complete = True
            for _ in range(3):
                if stop.is_set():
                    raise AdapterError("Connection cancelled.")
                if not _read_group(link, base + count, keys):
                    complete = False
                    break
        except AdapterError:
            if stop.is_set() or not recover(link, stop):
                raise
            complete = False
        took = time.monotonic() - began
        if complete:
            if best is None or took < best[0]:
                best = took, base + count
        else:
            # Let frames from an early cut-off arrive, then discard them.
            stop.wait(.1)
            link.reset_input_buffer()
            _still_there(link, stop)
    return Group(interval, keys, best[1] if best else None)


def plan(link: serial.Serial, supported: list[str], stop: Event) -> list[Group]:
    groups = [(interval, tuple(k for k in keys if k in supported)) for interval, keys in _GROUPS]
    planned = [_plan(link, keys, interval, stop) for interval, keys in groups if keys]
    # A multi-part PID can be listed as supported yet provide none of our readings.
    return [g for g in planned if g.command or not all(SIGNALS[k].parts for k in g.keys)]


def read_group(link: serial.Serial, group: Group, stop: Event) -> dict[str, float]:
    if group.command is None:
        return sample(link, list(group.keys), stop)
    return _read_group(link, group.command, group.keys)


def _read_group(link: serial.Serial, command: str, keys: tuple[str, ...]) -> dict[str, float]:
    lines = _exchange(link, command)
    readings = _decode_group(lines, keys, _fill(link))
    _judge(link, lines, "01", bool(readings))
    return readings


BAUDS = (115200, 38400, 9600, 57600)  # OBDLink SX powers up at 115200.


def read_ford(link: serial.Serial, key: str) -> float | None:
    """One Ford reading, or None when the car says no. The reply must name the same code and have the exact length."""
    spec = FORD[key]
    lines = _exchange(link, key)
    data = _payload(lines, _fill(link))
    good = len(data) == 3 + spec.size and data[:3] == b"\x62" + bytes.fromhex(key[2:])
    _judge(link, lines, "22", good)
    if not good:
        return None
    return round(int.from_bytes(data[3:], "big", signed=spec.signed) * spec.scale + spec.offset, 4)


def ford_supported(link: serial.Serial, stop: Event) -> list[str]:
    found = []
    for key in FORD:
        for _ in range(2):
            if stop.is_set():
                return []
            try:
                if read_ford(link, key) is not None:
                    found.append(key)
                    break
            except AdapterError:
                if not recover(link, stop):
                    raise
        else:
            _still_there(link, stop)
    return found


@contextmanager
def adapter(port: str, stop: Event):
    """Talk to the adapter alone. Nothing is sent to the car."""
    for baud in BAUDS:
        if stop.is_set():
            break
        with serial.Serial(port, baudrate=baud, timeout=1.2, write_timeout=1) as link:
            link.reset_input_buffer()
            try:
                if not _identify(link):
                    continue
            except AdapterError:
                continue
            yield link
            return
    raise AdapterError("Adapter plugged in but not answering.")


def voltage(link: serial.Serial) -> float | None:
    """Car battery voltage measured by the adapter itself. Not a request to the car."""
    for line in _exchange(link, "ATRV"):
        found = re.fullmatch(r"(\d+(?:\.\d+)?)V?", line)
        if found:
            return float(found[1])
    return None


@contextmanager
def connect(port: str, stop: Event):
    for baud in BAUDS:
        if stop.is_set():
            raise AdapterError("Connection cancelled.")
        with serial.Serial(port, baudrate=baud, timeout=1.2, write_timeout=1) as link:
            link.reset_input_buffer()
            try:
                if not _identify(link):
                    continue
            except AdapterError:
                continue
            _configure(link, stop)
            link.timeout = 3
            keys = _supported(link, stop)
            if not keys:
                raise AdapterError("No supported PCM readings. Check ignition and HS-CAN switch. "
                                   "If another scan app was used, unplug the adapter from the car and USB, then reconnect.")
            link.timeout = 1.5
            yield link, plan(link, keys, stop)
            return
    raise AdapterError("No ELM response. Check the port, cable and USB driver.")


def sample(link: serial.Serial, keys: list[str], stop: Event) -> dict[str, float]:
    readings = {}
    for key in keys:
        if stop.is_set():
            break
        try:
            raw = _read(link, key)
        except Unreadable:
            if not recover(link, stop):
                raise
            continue
        if raw is not None:
            readings.update(_values(key, raw))
    return readings
