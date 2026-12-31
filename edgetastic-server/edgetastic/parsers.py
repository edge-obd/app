"""Read-only parsers for drives of the Edgetastic app (CSV or .trip.gz), FORScan logs, Smartphone Sensor Logger, and manual records.

Supports:
- UTF-8, UTF-8-BOM, UTF-16LE encodings
- Comma, semicolon, tab delimiters
- FORScan module prefixes (PCM.ECT, OBDII:RPM, ABS.WSS_FL, etc.)
- Unit extraction & normalization to canonical internal names
- Asynchronous gap/missing-value handling & 0-100 data quality score
- Privacy Mode redaction for smartphone GPS logs (drops exact lat/lon)
"""

from __future__ import annotations

import csv
import hashlib
import io
import math
import re
import zipfile
import zlib
from dataclasses import dataclass, field
from typing import Any

import numpy as np
import pandas as pd

from . import units

# Canonical channel regexes (never invent Bank 2!)
CHANNEL_PATTERNS: list[tuple[str, re.Pattern[str], str]] = [
    ("rpm", re.compile(r"^(?:engine[ _]?(?:speed|rpm)|rpm)\b", re.I), "rpm"),
    ("speed_mph", re.compile(r"^(?:vss\b|vehicle[ _]?speed|speed\b)", re.I), "mph"),
    ("ect_c", re.compile(r"^(?:ect\b|engine[ _]?coolant[ _]?temp|coolant[ _]?temp)", re.I), "°C"),
    ("cht_c", re.compile(r"^(?:cht2?\b|cylinder[ _]?head[ _]?temp)", re.I), "°C"),
    ("iat_c", re.compile(r"^(?:iat\b|intake[ _]?air[ _]?temp)", re.I), "°C"),
    ("aat_c", re.compile(r"^(?:aat\b|ambient[ _]?(?:air[ _]?)?temp)", re.I), "°C"),
    ("load_pct", re.compile(r"^(?:load(?:_pct)?\b|calc(?:ulated)?[ _]?load)", re.I), "%"),
    ("load_abs_pct", re.compile(r"^(?:load[ _]?abs|absolute[ _]?load)", re.I), "%"),
    ("run_s", re.compile(r"^run[ _]?time\b", re.I), "s"),
    ("charge_c", re.compile(r"^charge[ _]?(?:air[ _]?)?temp", re.I), "°C"),
    ("map_kpa", re.compile(r"^(?:map\b|manifold[ _]?(?:absolute[ _]?)?pressure)", re.I), "kPa"),
    ("baro_kpa", re.compile(r"^(?:baro\b|barometric[ _]?pressure)", re.I), "kPa"),
    ("boost_act_kpa", re.compile(r"^(?:boost[ _]?act|tcbp(?:[ _]?act)?\b|boost\b)", re.I), "kPa"),
    ("boost_des_kpa", re.compile(r"^(?:boost[ _]?des|boost[ _]?cmd|requested[ _]?boost)", re.I), "kPa"),
    ("stft1_pct", re.compile(r"^(?:shrtft1\b|stft1\b|short[ _.-]?term[ _.-]?fuel.*(?:bank[ _]?1|b1\b))", re.I), "%"),
    ("ltft1_pct", re.compile(r"^(?:longft1\b|ltft1\b|long[ _.-]?term[ _.-]?fuel.*(?:bank[ _]?1|b1\b))", re.I), "%"),
    ("frp_act_kpa", re.compile(r"^(?:frp(?:_act)?\b|fuel[ _]?rail[ _]?p(?:ress(?:ure)?)?(?:[ _]?act(?:ual)?)?)", re.I), "kPa"),
    ("frp_cmd_kpa", re.compile(r"^(?:frp[ _]?(?:cmd|des)\b|commanded[ _]?fuel[ _]?rail|desired[ _]?fuel[ _]?rail)", re.I), "kPa"),
    ("evap_purge_pct", re.compile(r"^(?:evap[ _]?purge|evap_pct\b|evapcp\b|commanded[ _]?evaporative[ _]?purge)", re.I), "%"),
    *((f"misfire_cyl{c}", re.compile(rf"^mis(?:ses|fires?)[ _]?cyl(?:inder)?[ _]?{c}\b", re.I), "count") for c in (1, 2, 3, 4)),
    # MISFIRE_RPM and its like say how the engine ran when it last misfired. They are no counts.
    ("misfire_cnt", re.compile(r"^(?:misses\b|misfires?(?![ _]?(?:rpm|load|tp|run|soak|drives|cyl))|mis_cnt|total[ _]?misfire)", re.I), "count"),
    ("tft_c", re.compile(r"^(?:tft\b|trans(?:mission)?[ _]?(?:fluid[ _]?)?temp)", re.I), "°C"),
    ("gear_cmd", re.compile(r"^(?:gear[ _]?cmd|commanded[ _]?gear)", re.I), "gear"),
    ("gear_act", re.compile(r"^(?:gear[ _]?act|actual[ _]?gear|gear\b)", re.I), "gear"),
    ("tcc_slip_rpm", re.compile(r"^(?:tcc[ _]?slip|tc_slipact\b|converter[ _]?slip|torque[ _]?converter[ _]?slip)", re.I), "rpm"),
    ("vpwr_v", re.compile(r"^(?:vpwr\b|vbat\b|control[ _]?module[ _]?volt|battery[ _]?volt|adapter[ _]?volt|voltage\b)", re.I), "V"),
    ("wss_fl_mph", re.compile(r"^(?:wss[ _]?fl|wheel[ _]?speed[ _]?fl)", re.I), "mph"),
    ("wss_fr_mph", re.compile(r"^(?:wss[ _]?fr|wheel[ _]?speed[ _]?fr)", re.I), "mph"),
    ("wss_rl_mph", re.compile(r"^(?:wss[ _]?rl|wheel[ _]?speed[ _]?rl)", re.I), "mph"),
    ("wss_rr_mph", re.compile(r"^(?:wss[ _]?rr|wheel[ _]?speed[ _]?rr)", re.I), "mph"),
    ("tpms_fl_psi", re.compile(r"^(?:tpms[ _]?fl|tire[ _]?p(?:ress(?:ure)?)?[ _]?fl)", re.I), "psi"),
    ("tpms_fr_psi", re.compile(r"^(?:tpms[ _]?fr|tire[ _]?p(?:ress(?:ure)?)?[ _]?fr)", re.I), "psi"),
    ("tpms_rl_psi", re.compile(r"^(?:tpms[ _]?rl|tire[ _]?p(?:ress(?:ure)?)?[ _]?rl)", re.I), "psi"),
    ("tpms_rr_psi", re.compile(r"^(?:tpms[ _]?rr|tire[ _]?p(?:ress(?:ure)?)?[ _]?rr)", re.I), "psi"),
    ("accel_z_g", re.compile(r"^(?:accel[ _]?z|vertical[ _]?accel|imu[ _]?z)", re.I), "g"),
    ("ac_load", re.compile(r"^(?:ac[ _]?(?:req|load|clutch))", re.I), "bool"),
    ("vib_rms_g", re.compile(r"^(?:vib[ _]?rms|nvh[ _]?rms)", re.I), "g"),
    ("alt_duty_pct", re.compile(r"^(?:alt[ _]?duty|alt[ _]?load|gen[ _]?cmd\b)", re.I), "%"),
    ("ags_pct", re.compile(r"^(?:ags(?:_(?:cmd|dcp|pos|pct))?\b|active[ _]?grille|grille[ _]?shutter|shutter[ _]?pos)", re.I), "%"),
    ("fan_pct", re.compile(r"^(?:fan(?:_(?:cmd|duty|pct|speed))?\b|cool(?:ing)?[ _]?fan)", re.I), "%"),
    ("spark_adv_deg", re.compile(r"^(?:spark[ _]?adv(?:ance)?|ign(?:ition)?[ _]?timing|timing[ _]?adv)", re.I), "deg"),
    ("knock_ret_deg", re.compile(r"^(?:knock[ _]?ret(?:ard)?|kr\b|spark[ _]?ret(?:ard)?|knk[ _]?ret)", re.I), "deg"),
    ("lambda_cmd", re.compile(r"^(?:lambda[ _]?(?:cmd|des)|eq[ _]?rat1?1?[ _]?(?:cmd|dsd))", re.I), "lambda"),
    ("o2_lambda", re.compile(r"^(?:eq[ _]?rat1?|lambda\b|o2s11[ _]?eq|afr[ _]?eq)", re.I), "lambda"),
    ("throttle_pct", re.compile(r"^(?:tp\b|thr(?:ottle)?[ _]?pos|rel[ _]?tp)", re.I), "%"),
    ("accel_pedal_pct", re.compile(r"^(?:app\b|accel(?:erator)?[ _]?pedal)", re.I), "%"),
    ("torque_act_pct", re.compile(r"^torque[ _]?act\b", re.I), "%"),
    ("fuel_sys_status", re.compile(r"^fuel[ _]?sys\b", re.I), "code"),
    ("fuel_level_pct", re.compile(r"^(?:fli\b|fuel[ _]?level)", re.I), "%"),
    ("cat_temp_c", re.compile(r"^(?:catemp11\b|cat(?:alyst)?[ _]?temp)", re.I), "°C"),
    ("o2s12_v", re.compile(r"^o2s12\b", re.I), "V"),
    ("oil_temp_c", re.compile(r"^(?:eot\b|(?:engine[ _]?)?oil[ _]?temp)", re.I), "°C"),
]


LARGEST_UNPACKED = 200 * 1024 * 1024


@dataclass
class ParsedTrip:
    source_filename: str
    source_sha256: str
    source_type: str  # "forscan_csv" | "sensor_logger"
    df: pd.DataFrame
    detected_channels: list[str]
    quality_score: float
    duration_s: float
    distance_mi: float
    privacy_redacted: bool
    warnings: list[str] = field(default_factory=list)
    skipped_rows: int = 0
    long_gaps: int = 0


def _decode_bytes(raw: bytes) -> str:
    if raw.startswith(b"\xfe\xff"):
        return raw[2:].decode("utf-16be", errors="replace")
    if raw.startswith(b"\xff\xfe") or b"\x00" in raw[:200]:
        return raw.decode("utf-16le", errors="replace").lstrip("\ufeff")
    try:
        return raw.decode("utf-8-sig")
    except UnicodeDecodeError:
        # Windows apps may save ANSI text. Losing the degree sign here would
        # hide "(°F)" and import Fahrenheit readings as Celsius.
        return raw.decode("cp1252", errors="replace")


def _detect_delimiter(header_line: str) -> str:
    counts = {sep: len(list(csv.reader([header_line], delimiter=sep))[0]) for sep in (",", ";", "\t")}
    return max(counts, key=counts.get)


def _strip_module_prefix(col: str) -> str:
    return re.sub(r"^(?:PCM|TCM|OBDII|ABS|BCM|PSCM|IPC|FCIM|PHONE|IMU|GPS)[.:_]", "", col.strip(), flags=re.I)


def _parse_numeric(val: Any) -> float:
    if val is None:
        return math.nan
    s = str(val).strip()
    if not s or s.lower() in ("nan", "null", "none", "n/a", "-"):
        return math.nan
    # Handle European decimal comma only when no period exists
    if "," in s and "." not in s:
        s = s.replace(",", ".")
    try:
        value = float(s)
        return value if math.isfinite(value) else math.nan
    except ValueError:
        return math.nan


def _parse_time_seconds(val: Any, time_scale: float) -> float:
    """Parse numeric elapsed seconds OR clock strings (HH:MM:SS.fff / YYYY-MM-DD HH:MM:SS.fff)."""
    num = _parse_numeric(val)
    if math.isfinite(num):
        return num * time_scale
    s = str(val or "").strip()
    if not s:
        return math.nan
    m = re.search(r"(\d{1,2}):(\d{2}):(\d{2}(?:\.\d+)?)", s.replace(",", "."))
    if m:
        hh, mm, ss = int(m.group(1)), int(m.group(2)), float(m.group(3))
        if hh >= 24 or mm >= 60 or ss >= 60:
            return math.nan
        return hh * 3600.0 + mm * 60.0 + ss
    return math.nan


def parse_forscan_or_logger_bytes(
    raw_bytes: bytes,
    filename: str,
    privacy_mode: bool = True,
) -> ParsedTrip:
    """Parse FORScan CSV, Sensor Logger Location.csv, or Sensor Logger ZIP archive."""
    sha = hashlib.sha256(raw_bytes).hexdigest()
    warnings: list[str] = []
    source_type = "forscan_csv"
    actual_bytes = raw_bytes

    if filename.lower().endswith(".gz"):
        try:
            unpack = zlib.decompressobj(16 + zlib.MAX_WBITS)
            actual_bytes = unpack.decompress(raw_bytes, LARGEST_UNPACKED)
        except zlib.error as exc:
            raise ValueError(f"Corrupted .gz file: {exc}") from exc
        if unpack.unconsumed_tail:
            raise ValueError("The file is larger than 200 MB when unpacked.")
        if not unpack.eof:
            raise ValueError("The .gz file ends too early.")
    if filename.lower().endswith(".zip"):
        try:
            with zipfile.ZipFile(io.BytesIO(raw_bytes)) as zf:
                loc_names = [n for n in zf.namelist() if n.lower().endswith("location.csv")]
                if not loc_names:
                    raise ValueError("ZIP archive does not contain Location.csv.")
                actual_bytes = zf.read(loc_names[0])
                source_type = "sensor_logger"
        except zipfile.BadZipFile as exc:
            raise ValueError(f"Corrupted ZIP archive: {exc}") from exc

    if actual_bytes.startswith(b"FORScan Live Streaming Log File"):
        raise ValueError("This is FORScan's own .fsl format. Open it in FORScan and save it as CSV, then import the CSV.")

    text = _decode_bytes(actual_bytes).strip()
    lines = [ln for ln in text.splitlines() if ln.strip()]
    if len(lines) < 2:
        raise ValueError("CSV file must contain a header row and at least one data row.")

    # Some exports prepend a vehicle description or Excel separator hint.
    for offset, line in enumerate(lines[:20]):
        fields = next(csv.reader([line], delimiter=_detect_delimiter(line)))
        if len(fields) >= 2 and any(re.match(r"^(?:time|timestamp|elapsed|seconds_elapsed|t_s|device[ _]?time)\b", h.strip(), re.I) for h in fields):
            lines = lines[offset:]
            break
    sep = _detect_delimiter(lines[0])
    reader = csv.reader(lines, delimiter=sep)
    header = [h.strip() for h in next(reader)]
    if len(header) < 2:
        raise ValueError("Header must contain at least 2 columns.")

    # Detect Sensor Logger
    header_low = [h.lower() for h in header]
    if "seconds_elapsed" in header_low or "latitude" in header_low:
        source_type = "sensor_logger"

    # Find time column (supports numeric Time, seconds_elapsed, Timestamp, Device Time)
    time_idx = -1
    time_scale = 1.0
    for i, col in enumerate(header):
        clean = _strip_module_prefix(col)
        if re.match(r"^(?:seconds_elapsed|time|elapsed|t_s|timestamp|device[ _]?time)\b", clean, re.I):
            time_idx = i
            if re.search(r"\bms\b|milli", col, re.I):
                time_scale = 0.001
            elif re.search(r"\bns\b|nano", col, re.I):
                time_scale = 1e-9
            break
    if time_idx < 0:
        raise ValueError("Could not identify a time/elapsed column in CSV header.")

    if "seconds_elapsed" in header_low:
        time_idx, time_scale = header_low.index("seconds_elapsed"), 1.0

    # Map canonical channels
    col_map: dict[str, tuple[int, str]] = {}
    for i, col in enumerate(header):
        if i == time_idx:
            continue
        clean = _strip_module_prefix(col)
        # Drop exact GPS coordinates in privacy mode
        if privacy_mode and re.match(r"^(?:lat(?:itude)?|lon(?:gitude)?|lng)\b", clean, re.I):
            continue
        # Never ingest Bank 2 as Bank 1
        if re.search(r"bank[ _-]?2|ft2\b|\bb2(?:s\d)?\b|eq[ _]?rat2", clean, re.I):
            warnings.append(f"Ignored Bank 2 column '{col}' (2.0L EcoBoost is inline-4 Bank 1 only).")
            continue
        clean = re.sub(r"_(?:[cf]|mph|kpa|psi|kph)$", "", clean, flags=re.I)
        # Match command names before broader actual-pressure aliases.
        if re.match(r"^(?:boost|tcbp)[ _]?(?:des|dsd|cmd)", clean, re.I):
            clean = "requested boost"
        elif re.match(r"^(?:frp|fuel[ _]?rail[ _]?pressure)[ _]?(?:des|dsd|cmd|command)", clean, re.I):
            clean = "desired fuel rail"
        for canon, pat, _unit in CHANNEL_PATTERNS:
            if canon not in col_map and pat.search(clean):
                col_map[canon] = (i, col)
                break

    # Elevation delta (safe in privacy mode)
    elev_idx = next((i for i, h in enumerate(header_low) if h in ("altitude", "elevation", "elev_m")), -1)
    if elev_idx >= 0:
        col_map["elevation_m"] = (elev_idx, header[elev_idx])

    if not col_map:
        raise ValueError("No recognized vehicle or speed columns found in CSV header.")

    # The app repeats a value until it is read again. FRESHMASK has one bit for each reading: read anew in this row or not.
    fresh_idx = next((i for i, h in enumerate(header) if h.upper().startswith("FRESHMASK")), -1)
    others = [i for i in range(len(header)) if i not in (time_idx, fresh_idx)]
    # Only where an old value would mislead: counters, and readings the app asks for rarely.
    rare = [c for c in col_map if c.startswith("misfire_cyl") or c in ("load_abs_pct", "charge_c")]
    marked = {c: others.index(col_map[c][0]) for c in rare} if fresh_idx >= 0 else {}

    records: list[dict[str, float]] = []
    skipped = 0
    long_gaps = 0
    t0: float | None = None
    prev_t: float | None = None

    day_offset = 0.0
    for row in reader:
        if len(row) == len(header) + 1 and not row[-1].strip():
            row.pop()  # Trailing delimiter on data rows only.
        if len(row) != len(header):
            skipped += 1
            continue
        t_val = _parse_time_seconds(row[time_idx], time_scale)
        if not math.isfinite(t_val) or t_val < 0:
            skipped += 1
            continue
        if t0 is None:
            t0 = t_val
        t_rel = round(t_val + day_offset - t0, 3)
        if prev_t is not None and ":" in row[time_idx] and (prev_t + t0) % 86400 >= 23 * 3600 and t_val < 3600:
            day_offset += 86400
            t_rel = round(t_rel + 86400, 3)
        if prev_t is not None and t_rel <= prev_t:
            skipped += 1
            continue
        if prev_t is not None and (t_rel - prev_t) > 5.0:
            long_gaps += 1
        prev_t = t_rel

        rec: dict[str, float] = {"t_s": round(t_rel, 3)}
        for canon, (idx, raw_name) in col_map.items():
            val = _parse_numeric(row[idx])
            if not math.isfinite(val):
                rec[canon] = math.nan
                continue
            # Unit normalization
            if canon in ("speed_mph", "wss_fl_mph", "wss_fr_mph", "wss_rl_mph", "wss_rr_mph"):
                if re.search(r"km/?h|kph", raw_name, re.I):
                    val *= units.KPH_TO_MPH
                elif re.search(r"m/s", raw_name, re.I) or (source_type == "sensor_logger" and canon == "speed_mph" and "mph" not in raw_name.lower()):
                    val *= units.MS_TO_MPH
                if val < 0 or val > 155:
                    val = math.nan
            elif canon in ("ect_c", "cht_c", "iat_c", "aat_c", "tft_c", "oil_temp_c", "cat_temp_c", "charge_c"):
                if re.search(r"\[°?f\]|\(°?f\)|_f\b|°f", raw_name, re.I):
                    val = units.f_to_c(val)
            elif canon in ("map_kpa", "baro_kpa", "boost_act_kpa", "boost_des_kpa", "frp_act_kpa", "frp_cmd_kpa"):
                if re.search(r"psi", raw_name, re.I):
                    val = units.psi_to_kpa(val)
                elif re.search(r"in\.? ?hg", raw_name, re.I):
                    val *= units.INHG_TO_KPA
                elif re.search(r"\bMPa\b", raw_name, re.I):
                    val *= 1000
                elif re.search(r"\bbar\b", raw_name, re.I):
                    val *= units.BAR_TO_KPA
            elif canon.startswith("tpms_"):
                if re.search("kpa", raw_name, re.I):
                    val = units.kpa_to_psi(val)
                elif re.search(r"\bbar\b", raw_name, re.I):
                    val = units.kpa_to_psi(val * units.BAR_TO_KPA)
            rec[canon] = val
        if marked:
            bits = int(row[fresh_idx]) if row[fresh_idx].strip().isdigit() else 0  # More bits than a float can hold.
            for canon, bit in marked.items():
                if not bits >> bit & 1:
                    rec[canon] = math.nan
        records.append(rec)

    if len(records) < 3:
        raise ValueError("Fewer than 3 valid numeric rows after parsing.")

    df = pd.DataFrame(records)
    if "misfire_cnt" in col_map and re.match(r"misses\b", _strip_module_prefix(col_map["misfire_cnt"][1]), re.I):
        # The app writes the car's running count. Here each row holds what came on top since the reading before.
        seen = df["misfire_cnt"].dropna()
        more = seen.diff().fillna(0.0)
        df["misfire_cnt"] = more.where((more > 0) & (more < 100), 0.0).reindex(df.index)
    duration_s = float(df["t_s"].iloc[-1] - df["t_s"].iloc[0])

    # Distance & road grade integration
    distance_mi = 0.0
    if "speed_mph" in df.columns:
        dt_arr = df["t_s"].diff().fillna(0.0).clip(lower=0.0, upper=5.0)
        v_mid = 0.5 * (df["speed_mph"].fillna(0.0) + df["speed_mph"].shift(1).fillna(0.0))
        distance_mi = float((v_mid * dt_arr / 3600.0).sum())

    if "elevation_m" in df.columns and "speed_mph" in df.columns:
        dt_arr = df["t_s"].diff().fillna(0.0).clip(lower=0.001, upper=5.0)
        ds_m = df["speed_mph"].fillna(0.0) * 0.44704 * dt_arr
        de_m = df["elevation_m"].diff().fillna(0.0)
        grade = np.where(ds_m > 1.0, np.clip(100.0 * de_m / ds_m, -20.0, 20.0), 0.0)
        df["road_grade_pct"] = np.round(grade, 2)

    # Data quality score (0..100)
    total_rows = max(1, len(records) + skipped)
    valid_ratio = len(records) / total_rows
    non_null_ratio = float(df.drop(columns=["t_s"]).notna().mean().mean())
    gap_penalty = min(25.0, long_gaps * 4.0)
    quality = max(0.0, min(100.0, 100.0 * (0.5 * valid_ratio + 0.5 * non_null_ratio) - gap_penalty))

    df = df.dropna(axis=1, how="all")
    if len(df.columns) == 1:
        raise ValueError("No finite sensor readings in CSV.")
    privacy_redacted = bool(privacy_mode and any(h in ("latitude", "longitude", "lat", "lon", "lng") for h in header_low))
    if privacy_redacted:
        warnings.append("Privacy Mode active: exact GPS latitude/longitude coordinates stripped before storage.")

    return ParsedTrip(
        source_filename=filename,
        source_sha256=sha,
        source_type=source_type,
        df=df,
        detected_channels=sorted([c for c in df.columns if c != "t_s"]),
        quality_score=round(quality, 1),
        duration_s=round(duration_s, 1),
        distance_mi=round(distance_mi, 3),
        privacy_redacted=privacy_redacted,
        warnings=warnings,
        skipped_rows=skipped,
        long_gaps=long_gaps,
    )
