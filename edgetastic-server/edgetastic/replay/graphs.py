from __future__ import annotations

from typing import Any

from .channels import Channels
from .derived import Derived
from .metrics import Metrics
from .samples import _build_spans, _to_list


def build_graphs(ch: Channels, derived: Derived, metrics: Metrics, events: list[dict[str, Any]],
                 compound_spans_by_graph: dict, expected_crack_c: float) -> list[dict[str, Any]]:
    ags_closed_spans = _build_spans(ch.t, ch.ags <= 28.0, "AGS Closed", "blue")
    fan_active_spans = _build_spans(ch.t, ch.fan >= 35.0, "Fan On", "amber")

    graphs: list[dict[str, Any]] = [
        {
            "id": "cooling_thermal",
            "title": "Cooling, Head Metal, Outside Air & Thermal Spreads",
            "subtitle": f"Temps on Left · Derived CHT−ECT & IAT−AAT spreads on Right (AGS {'Measured' if ch.ags_measured else 'Unavailable'} · Fan {'Measured' if ch.fan_measured else 'Unavailable'})",
            "kind": "temp_c",
            "unit_us": "°F",
            "unit_metric": "°C",
            "right_unit_us": "Δ°F",
            "right_unit_metric": "Δ°C",
            "series": [
                {"id": "ect", "label": "Coolant (ECT)", "color": "#0d9488", "provenance": "SENSED", "values": _to_list(ch.ect, 2)},
                *([{"id": "cht", "label": "Head Metal (CHT)", "color": "#dc2626", "dashed": True, "provenance": "SENSED", "values": _to_list(ch.cht, 2)}] if ch.cht is not None else []),
                *([{"id": "aat", "label": "Outside Air (AAT)", "color": "#2563eb", "dashed": True, "provenance": "SENSED", "values": _to_list(ch.aat, 1)}] if ch.aat is not None else []),
                *([{"id": "cht_ect_delta", "label": "CHT−ECT Spread", "color": "#e11d48", "axis": "right", "kind": "temp_delta_c", "unit_us": "Δ°F", "unit_metric": "Δ°C", "provenance": "DERIVED", "values": _to_list(derived.cht_ect_arr, 1)}] if derived.cht_ect_arr is not None else []),
                *([{"id": "iat_aat_delta", "label": "IAT−AAT Heat Soak", "color": "#d97706", "dashed": True, "axis": "right", "kind": "temp_delta_c", "unit_us": "Δ°F", "unit_metric": "Δ°C", "provenance": "DERIVED", "values": _to_list(derived.iat_aat_arr, 1)}] if derived.iat_aat_arr is not None else []),
            ],
            "reference_val": expected_crack_c,
            "reference_label": f"Thermostat (~{expected_crack_c:.1f}°C)",
            "secondary_note": f"Max CHT−ECT: {derived.pk_cht_ect:.1f}Δ°C · Max IAT−AAT: {derived.pk_iat_aat:.0f}Δ°C" if (derived.pk_cht_ect is not None and derived.pk_iat_aat is not None) else "",
            "actuator_spans": ags_closed_spans + fan_active_spans + compound_spans_by_graph.get("cooling_thermal", []),
            "event_ids": [e["id"] for e in events if e["sensor_id"] in ("ect", "cht", "ags", "fan", "iat", "aat")],
        },
        {
            "id": "drive_load_boost",
            "title": "Vehicle Speed, Engine Load & Turbo Boost (+ Error)",
            "subtitle": "Speed & Load on Left · Actual, Requested & Derived Boost Error on Right",
            "kind": "mph",
            "unit_us": "mph / %",
            "unit_metric": "km/h / %",
            "right_unit_us": "PSI",
            "right_unit_metric": "kPa",
            "series": [
                {"id": "vss", "label": "Vehicle Speed", "color": "var(--chart-obs)", "axis": "left", "kind": "mph", "unit_us": "mph", "unit_metric": "km/h", "provenance": "SENSED", "values": _to_list(ch.spd, 1)},
                {"id": "load", "label": "Engine Load", "color": "#7c3aed", "axis": "left", "kind": "raw", "unit_us": "%", "unit_metric": "%", "provenance": "SENSED", "values": _to_list(ch.load, 1)},
                *([{"id": "boost_act", "label": "Actual Boost", "color": "#0d9488", "axis": "right", "kind": "psi", "unit_us": "PSI", "unit_metric": "kPa", "provenance": "SENSED", "values": _to_list(ch.boost_act_psi, 2)}] if ch.boost_act_psi is not None else []),
                *([{"id": "boost_des", "label": "Requested Boost", "color": "#0284c7", "dashed": True, "axis": "right", "kind": "psi", "unit_us": "PSI", "unit_metric": "kPa", "provenance": "SENSED", "values": _to_list(ch.boost_des_psi, 2)}] if ch.boost_des_psi is not None else []),
                *([{"id": "boost_err", "label": "Boost Error / Lag", "color": "#dc2626", "dashed": True, "axis": "right", "kind": "psi", "unit_us": "PSI", "unit_metric": "kPa", "provenance": "DERIVED", "values": _to_list(derived.boost_err_arr, 2)}] if derived.boost_err_arr is not None else []),
            ],
            "secondary_note": f"Peak boost error: {derived.pk_boost_err:.1f} PSI" if derived.pk_boost_err is not None else "",
            "actuator_spans": ags_closed_spans + compound_spans_by_graph.get("drive_load_boost", []),
            "event_ids": [e["id"] for e in events if e["sensor_id"] in ("boost", "load", "vss")],
        },
        {
            "id": "fuel_hpfp_evap",
            "title": "GDI Fuel Rail (HPFP), Fuel Trims & HPFP Deficit",
            "subtitle": "HPFP rail on Left · Combined Trim, EVAP Purge & Derived HPFP Deficit (%) on Right",
            "kind": "psi",
            "unit_us": "PSI",
            "unit_metric": "kPa",
            "right_unit_us": "%",
            "right_unit_metric": "%",
            "series": [
                *([{"id": "frp_act", "label": "HPFP Actual", "color": "#0d9488", "axis": "left", "kind": "psi", "unit_us": "PSI", "unit_metric": "kPa", "provenance": "SENSED", "values": _to_list(ch.frp_act_psi, 0)}] if ch.frp_act_psi is not None else []),
                *([{"id": "frp_cmd", "label": "HPFP Commanded", "color": "#d97706", "dashed": True, "axis": "left", "kind": "psi", "unit_us": "PSI", "unit_metric": "kPa", "provenance": "SENSED", "values": _to_list(ch.frp_cmd_psi, 0)}] if ch.frp_cmd_psi is not None else []),
                *([{"id": "ft_sum", "label": "STFT1+LTFT1", "color": "#7c3aed", "axis": "right", "kind": "raw", "unit_us": "%", "unit_metric": "%", "provenance": "DERIVED", "values": _to_list(ch.fuel_trim_sum, 1)}] if ch.fuel_trim_sum is not None else []),
                *([{"id": "evap", "label": "EVAP Purge", "color": "#2563eb", "dashed": True, "axis": "right", "kind": "raw", "unit_us": "%", "unit_metric": "%", "provenance": "SENSED", "values": _to_list(ch.evap_purge, 0)}] if ch.evap_purge is not None else []),
                *([{"id": "hpfp_def", "label": "HPFP Deficit", "color": "#dc2626", "dashed": True, "axis": "right", "kind": "raw", "unit_us": "%", "unit_metric": "%", "provenance": "DERIVED", "values": _to_list(derived.hpfp_def_arr, 1)}] if derived.hpfp_def_arr is not None else []),
            ],
            "secondary_note": (
                f"Peak HPFP deficit: {derived.pk_hpfp_def:.1f}%" if derived.pk_hpfp_def is not None else ""
            ) + (f" · Avg Bank 1 λ: {metrics.avg_lambda:.2f}" if metrics.avg_lambda is not None else ""),
            "actuator_spans": compound_spans_by_graph.get("fuel_hpfp_evap", []),
            "event_ids": [e["id"] for e in events if e["sensor_id"] in ("hpfp", "o2_b1", "evap", "cat")],
        },
        {
            "id": "ignition_knock_rpm",
            "title": "Engine RPM, Spark Advance & Knock Retard (+ LSPI Zone)",
            "subtitle": "Timing & knock pull (°) on Left · Engine RPM on Right (amber bands = LSPI lugging risk)",
            "kind": "raw",
            "unit_us": "°",
            "unit_metric": "°",
            "right_unit_us": "RPM",
            "right_unit_metric": "RPM",
            "series": [
                *([{"id": "spark_adv", "label": "Spark Advance", "color": "#0284c7", "axis": "left", "kind": "raw", "unit_us": "°", "unit_metric": "°", "provenance": "SENSED", "values": _to_list(ch.spark_adv, 1)}] if ch.spark_adv is not None else []),
                *([{"id": "knock_ret", "label": "Knock Retard", "color": "#dc2626", "dashed": True, "axis": "left", "kind": "raw", "unit_us": "°", "unit_metric": "°", "provenance": "SENSED", "values": _to_list(ch.knock_ret, 2)}] if ch.knock_ret is not None else []),
                {"id": "rpm", "label": "Engine RPM", "color": "#0d9488", "dashed": True, "axis": "right", "kind": "raw", "unit_us": "RPM", "unit_metric": "RPM", "provenance": "SENSED", "values": _to_list(ch.rpm, 0)},
            ],
            "secondary_note": (f"Peak knock retard: {metrics.max_kr:.1f}°" if ch.knock_ret is not None else "Knock unavailable") + (f" · Total misfires: {metrics.total_misfires}" if ch.misfire is not None else ""),
            "actuator_spans": derived.lspi_spans + compound_spans_by_graph.get("ignition_knock_rpm", []),
            "event_ids": [e["id"] for e in events if e["sensor_id"] in ("knock", "rpm", "cat")],
        },
        {
            "id": "transmission_6f35",
            "title": "6F35 Trans Fluid Temp, TCC Slip & Thermal Headroom",
            "subtitle": "TFT on Left (w/ 96°C MERCON LV watch line) · TCC Slip (RPM) on Right",
            "kind": "temp_c",
            "unit_us": "°F",
            "unit_metric": "°C",
            "right_unit_us": "RPM",
            "right_unit_metric": "RPM",
            "series": [
                {"id": "tft", "label": "Trans Fluid Temp", "color": "#d97706", "axis": "left", "kind": "temp_c", "unit_us": "°F", "unit_metric": "°C", "provenance": "SENSED", "values": _to_list(ch.tft, 2)},
                *([{"id": "tcc_slip", "label": "TCC Slip", "color": "#e11d48", "axis": "right", "kind": "raw", "unit_us": "RPM", "unit_metric": "RPM", "provenance": "SENSED", "values": _to_list(ch.tcc_slip, 0)}] if ch.tcc_slip is not None else []),
            ],
            "reference_val": 96.0,
            "reference_label": "MERCON LV Watch (96°C)",
            "secondary_note": (
                (f"Peak 6th-gear slip: {metrics.max_tcc_hwy:.0f} RPM" if metrics.enough["speed_vs_6f35"] else "6th-gear slip unavailable")
                + (f" · Derived Ratio Slip: {derived.pk_ratio_slip:.1f}%" if derived.pk_ratio_slip is not None else "")
                + (f" · TFT Margin: {derived.tft_margin_min:+.0f}Δ°C" if derived.tft_margin_min is not None else "")
            ),
            "actuator_spans": fan_active_spans + compound_spans_by_graph.get("transmission_6f35", []),
            "event_ids": [e["id"] for e in events if e["sensor_id"] in ("tft", "gear")],
        },
        {
            "id": "electrical_chassis",
            "title": "Battery Voltage, Alternator Duty & BMS Stress",
            "subtitle": "System Voltage (V) on Left · Alternator Duty & Derived BMS Stress (%) on Right",
            "kind": "raw",
            "unit_us": "V",
            "unit_metric": "V",
            "right_unit_us": "%",
            "right_unit_metric": "%",
            "series": [
                {"id": "vpwr", "label": "System Voltage", "color": "#16a34a", "axis": "left", "kind": "raw", "unit_us": "V", "unit_metric": "V", "provenance": "SENSED", "values": _to_list(ch.vpwr, 2)},
                *([{"id": "alt_duty", "label": "Alternator Duty", "color": "#ea580c", "dashed": True, "axis": "right", "kind": "raw", "unit_us": "%", "unit_metric": "%", "provenance": "SENSED", "values": _to_list(ch.alt_duty, 1)}] if ch.alt_duty is not None else []),
                *([{"id": "bms_stress", "label": "BMS Stress", "color": "#dc2626", "axis": "right", "kind": "raw", "unit_us": "%", "unit_metric": "%", "provenance": "DERIVED", "values": _to_list(derived.charge_stress_arr, 1)}] if derived.charge_stress_arr is not None else []),
            ],
            "reference_val": 13.8,
            "reference_label": "Nominal 13.8 V",
            "secondary_note": (
                (f"Peak BMS Stress: {derived.pk_charge_stress:.0f}% · " if derived.pk_charge_stress is not None else "")
                + (f"Min TPMS: {metrics.min_tpms_val:.0f} PSI · " if metrics.min_tpms_val is not None else "")
                + (f"Max ABS Spread: ±{metrics.max_wss_val:.1f} mph" if metrics.max_wss_val is not None else "ABS spread unavailable")
            ),
            "actuator_spans": compound_spans_by_graph.get("electrical_chassis", []),
            "event_ids": [e["id"] for e in events if e["sensor_id"] in ("vpwr", "tpms", "wss")],
        },
    ]

    # Only drives recorded with these extra readings get this graph.
    if any(x is not None for x in (ch.lambda_cmd, ch.o2s12, ch.pedal)):
        def line(id_, label, color, axis, unit, values, digits, dashed=False):
            return [{"id": id_, "label": label, "color": color, "dashed": dashed, "axis": axis, "kind": "raw",
                     "unit_us": unit, "unit_metric": unit, "provenance": "SENSED",
                     "values": _to_list(values, digits)}] if values is not None else []

        graphs.append({
            "id": "mixture_detail",
            "title": "Fuel Mixture, Trims & Pedal",
            "subtitle": "Air/fuel ratio (λ, 1.0 = balanced) and rear O2 voltage on Left · Trims, pedal and throttle (%) on Right",
            "kind": "raw",
            "unit_us": "λ / V",
            "unit_metric": "λ / V",
            "right_unit_us": "%",
            "right_unit_metric": "%",
            "series": [
                *line("lambda_act", "Air/Fuel Ratio", "#0d9488", "left", "λ", ch.o2_lambda, 3),
                *line("lambda_cmd", "Air/Fuel Target", "#d97706", "left", "λ", ch.lambda_cmd, 3, True),
                *line("o2s12", "Rear O2", "#16a34a", "left", "V", ch.o2s12, 2, True),
                *line("stft1", "Short-Term Trim", "#7c3aed", "right", "%", ch.stft1, 1),
                *line("ltft1", "Long-Term Trim", "#e11d48", "right", "%", ch.ltft1, 1),
                *line("pedal", "Accelerator Pedal", "#2563eb", "right", "%", ch.pedal, 0, True),
                *line("throttle", "Throttle", "#0284c7", "right", "%", ch.throttle, 0),
            ],
            "secondary_note": "",
            "actuator_spans": [],
            "event_ids": [e["id"] for e in events if e["sensor_id"] in ("o2_b1", "evap")],
        })

    return graphs
