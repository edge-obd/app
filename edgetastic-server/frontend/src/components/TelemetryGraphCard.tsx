import React, { useRef } from 'react';
import { convertUnitValue, nearestFrame, replayText } from '../replayDisplay';

export interface ReplayEvent {
  id: string;
  idx: number;
  t_s: number;
  kind: 'info' | 'watch' | 'alert';
  label: string;
  short_label: string;
  detail: string;
  sensor_id: string;
  provenance: string;
}

export interface ReplaySeries {
  id: string;
  label: string;
  color: string;
  dashed?: boolean;
  values: (number | null)[];
  axis?: 'left' | 'right';
  kind?: 'temp_c' | 'temp_delta_c' | 'psi' | 'mph' | 'raw';
  unit_us?: string;
  unit_metric?: string;
  provenance?: 'SENSED' | 'DERIVED' | 'INFERRED';
}

export interface ActuatorSpan {
  start_idx: number;
  end_idx: number;
  start_s: number;
  end_s: number;
  label: string;
  tone: 'blue' | 'amber' | 'green' | 'red';
}

export interface ReplayGraph {
  id: string;
  title: string;
  subtitle: string;
  kind: 'temp_c' | 'temp_delta_c' | 'psi' | 'mph' | 'raw';
  unit_us: string;
  unit_metric: string;
  right_unit_us?: string;
  right_unit_metric?: string;
  series: ReplaySeries[];
  reference_val?: number;
  reference_label?: string;
  secondary_note?: string;
  actuator_spans: ActuatorSpan[];
  event_ids: string[];
}

interface TelemetryGraphCardProps {
  graph: ReplayGraph;
  times: number[];
  gapIndices?: number[];
  events: ReplayEvent[];
  activeIdx: number;
  units: 'us' | 'metric';
  highlighted?: boolean;
  onScrub: (idx: number) => void;
}

const fmtNum = (v: number | null, kind: ReplayGraph['kind'], units: 'us' | 'metric') => {
  if (v === null || !Number.isFinite(v)) return '--';
  if (kind === 'temp_delta_c') return `${v >= 0 ? '+' : ''}${Math.round(v)}`;
  if (kind === 'temp_c' || kind === 'mph') return `${Math.round(v)}`;
  if (kind === 'psi') return v.toFixed(units === 'us' ? 1 : 0);
  return Math.abs(v) >= 100 ? `${Math.round(v)}` : v.toFixed(1);
};

const computeBounds = (values: (number | null)[], extras: number[] = []): [number, number] => {
  const nums = [...values, ...extras].filter((v): v is number => v !== null && Number.isFinite(v));
  let lo = nums.length ? nums.reduce((a, b) => Math.min(a, b)) : 0;
  let hi = nums.length ? nums.reduce((a, b) => Math.max(a, b)) : 10;
  if (hi - lo < 1e-3) {
    lo -= 1;
    hi += 1;
  }
  const pad = (hi - lo) * 0.14;
  return [lo - pad, hi + pad];
};

const TelemetryGraphCard: React.FC<TelemetryGraphCardProps> = ({
  graph,
  times,
  gapIndices = [],
  events,
  activeIdx,
  units,
  highlighted,
  onScrub,
}) => {
  const dragging = useRef(false);
  const n = times.length;
  if (!n) return null;

  const converted = graph.series.map((s) => {
    const sKind = s.kind ?? graph.kind;
    const sUnit = units === 'us' ? (s.unit_us ?? graph.unit_us) : (s.unit_metric ?? graph.unit_metric);
    const axis: 'left' | 'right' = s.axis === 'right' ? 'right' : 'left';
    return {
      ...s,
      axis,
      sKind,
      sUnit,
      vals: s.values.map((v) => convertUnitValue(v, sKind, units)),
    };
  });

  const leftSeries = converted.filter((s) => s.axis === 'left');
  const rightSeries = converted.filter((s) => s.axis === 'right');
  const hasRight = rightSeries.length > 0;

  const refConverted =
    graph.reference_val !== undefined ? convertUnitValue(graph.reference_val, graph.kind, units) : null;

  const [minL, maxL] = computeBounds(
    leftSeries.flatMap((s) => s.vals),
    refConverted !== null ? [refConverted] : []
  );
  const [minR, maxR] = hasRight
    ? computeBounds(rightSeries.flatMap((s) => s.vals))
    : [0, 1];

  const w = 680;
  const h = 222;
  const pL = 48;
  const pR = hasRight ? 52 : 16;
  const pT = 34;
  const pB = 24;
  const pw = w - pL - pR;
  const ph = h - pT - pB;

  const tMin = times[0] ?? 0;
  const tMax = Math.max(tMin + 0.001, times[n - 1] ?? 1);
  const sx = (i: number) => pL + (((times[i] ?? tMin) - tMin) / (tMax - tMin)) * pw;
  const syL = (v: number) => pT + ph - ((v - minL) / (maxL - minL)) * ph;
  const syR = (v: number) => pT + ph - ((v - minR) / (maxR - minR)) * ph;

  const gaps = new Set(gapIndices);
  const linePath = (arr: (number | null)[], yFn: (v: number) => number) => {
    let d = '';
    let drawing = false;
    for (let i = 0; i < arr.length; i++) {
      const v = arr[i];
      if (v === null || !Number.isFinite(v)) { drawing = false; continue; }
      d += `${drawing && !gaps.has(i) ? ' L ' : ' M '}${sx(i).toFixed(1)} ${yFn(v).toFixed(1)}`;
      drawing = true;
    }
    return d;
  };

  const curIdx = Math.max(0, Math.min(n - 1, activeIdx));
  const myEvents = events.filter((e) => graph.event_ids.includes(e.id));

  const scrub = (clientX: number, el: SVGSVGElement) => {
    const rect = el.getBoundingClientRect();
    const relX = ((clientX - rect.left) / rect.width) * w;
    const frac = Math.max(0, Math.min(1, (relX - pL) / pw));
    if (n) onScrub(nearestFrame(times, tMin + frac * (tMax - tMin)));
  };

  // Keep event flag pills readable & non-overlapping on the chart (all events remain clickable in chips above)
  const prioritized = myEvents.filter((e) => e.id !== 'cold_start' && e.id !== 'ags_closed_warmup');
  const displayEvents = prioritized.length ? prioritized : myEvents;
  const rowEnds = [-999, -999];
  const flags = displayEvents.slice(0, 6).map((e) => {
    const ex = sx(Math.max(0, Math.min(n - 1, e.idx)));
    const pillW = Math.min(82, e.short_label.length * 5.6 + 12);
    const fx = Math.max(pL, Math.min(w - pR - pillW, ex - pillW / 2));
    let row = 0;
    if (fx < rowEnds[0] + 4) {
      row = 1;
    }
    rowEnds[row] = Math.max(rowEnds[row], fx + pillW);
    return { ...e, ex, fx, pillW, rowOffset: row };
  });

  const rightUnitLabel =
    units === 'us'
      ? (graph.right_unit_us ?? rightSeries[0]?.sUnit ?? '')
      : (graph.right_unit_metric ?? rightSeries[0]?.sUnit ?? '');
  const leftUnitLabel = units === 'us' ? graph.unit_us : graph.unit_metric;

  return (
    <div className={`card replay-graph-card ${highlighted ? 'graph-highlighted' : ''}`} style={{ marginTop: 0 }}>
      <div className="replay-graph-head">
        <div>
          <h3 style={{ margin: 0, fontSize: 15 }}>{graph.title}</h3>
          <div className="small muted">
            {replayText(graph.subtitle, units)}
            {graph.secondary_note ? ` · ${replayText(graph.secondary_note, units)}` : ''}
          </div>
        </div>
        <div className="replay-legend">
          {converted.map((s) => (
            <span key={s.id} className="replay-leg-item">
              <i style={{ background: s.dashed ? 'transparent' : s.color, borderTop: s.dashed ? `2.5px dashed ${s.color}` : 'none' }} />
              {s.label}{hasRight && s.axis === 'right' ? ' (R)' : ''}
              {s.provenance === 'DERIVED' && <span className="derived-pill">DERIVED</span>}:{' '}
              <strong>{fmtNum(s.vals[curIdx] ?? null, s.sKind, units)} {s.sUnit}</strong>
            </span>
          ))}
        </div>
      </div>

      <svg
        viewBox={`0 0 ${w} ${h}`}
        className="dual-chart-svg"
        role="img"
        aria-label={`${graph.title} timeline graph`}
        onPointerDown={(e) => {
          dragging.current = true;
          e.currentTarget.setPointerCapture(e.pointerId);
          scrub(e.clientX, e.currentTarget);
        }}
        onPointerMove={(e) => dragging.current && scrub(e.clientX, e.currentTarget)}
        onPointerUp={() => { dragging.current = false; }}
        onPointerCancel={() => { dragging.current = false; }}
      >
        {/* Actuator & critical condition background spans (e.g. AGS Closed, Fan On, red compound alerts) */}
        {graph.actuator_spans.map((sp, i) => {
          const x1 = sx(Math.max(0, Math.min(n - 1, sp.start_idx)));
          const x2 = sx(Math.max(0, Math.min(n - 1, sp.end_idx)));
          const isRed = sp.tone === 'red';
          const fill = isRed
            ? 'rgba(220, 38, 38, 0.14)'
            : sp.tone === 'blue'
            ? 'rgba(37, 99, 235, 0.09)'
            : sp.tone === 'green'
            ? 'rgba(22, 163, 74, 0.09)'
            : 'rgba(217, 119, 6, 0.09)';
          const textFill = isRed ? '#dc2626' : sp.tone === 'blue' ? '#2563eb' : sp.tone === 'green' ? '#16a34a' : '#d97706';
          const labelY = isRed ? pT + 14 : pT + ph - 5;
          return (
            <g key={i}>
              <rect x={x1} y={pT} width={Math.max(2, x2 - x1)} height={ph} fill={fill} />
              {x2 - x1 > 58 && (
                <text x={(x1 + x2) / 2} y={labelY} textAnchor="middle" fontSize="8.5" fontWeight="700" fill={textFill} opacity={isRed ? 0.92 : 0.8}>
                  {sp.label}
                </text>
              )}
            </g>
          );
        })}

        {/* Axis Unit Captions when Dual-Axis */}
        {hasRight && (
          <>
            <text x={pL - 6} y={pT - 6} textAnchor="end" fontSize="8.2" fontWeight="700" fill="var(--text-soft)">{leftUnitLabel}</text>
            <text x={w - pR + 6} y={pT - 6} textAnchor="start" fontSize="8.2" fontWeight="700" fill={rightSeries[0].color}>{rightUnitLabel}</text>
          </>
        )}

        {/* Horizontal gridlines + Left Y-axis ticks (+ optional Right Y-axis ticks) */}
        {[0, 0.5, 1].map((f) => {
          const y = pT + ph * (1 - f);
          const lblL = minL + (maxL - minL) * f;
          const lblR = minR + (maxR - minR) * f;
          return (
            <g key={f}>
              <line x1={pL} y1={y} x2={w - pR} y2={y} stroke="var(--border)" strokeDasharray="3 3" />
              <text x={pL - 6} y={y + 3.5} textAnchor="end" fontSize="9.5" fill="var(--text-soft)">
                {Math.abs(lblL) >= 100 ? Math.round(lblL) : lblL.toFixed(1)}
              </text>
              {hasRight && (
                <text x={w - pR + 6} y={y + 3.5} textAnchor="start" fontSize="9.5" fill={rightSeries[0].color} opacity="0.9">
                  {Math.abs(lblR) >= 100 ? Math.round(lblR) : lblR.toFixed(1)}
                </text>
              )}
            </g>
          );
        })}

        {/* Reference horizontal target line (Left axis) */}
        {refConverted !== null && (
          <g>
            <line x1={pL} y1={syL(refConverted)} x2={w - pR} y2={syL(refConverted)} stroke="var(--text-soft)" strokeDasharray="4 4" strokeWidth="1" opacity="0.7" />
            {graph.reference_label && (
              <text x={w - pR - 4} y={syL(refConverted) - 4} textAnchor="end" fontSize="8.5" fill="var(--text-soft)">
                {replayText(graph.reference_label, units)}
              </text>
            )}
          </g>
        )}

        {/* Event Vertical Markers + Flag Pills */}
        {flags.map((ev) => {
          const color = ev.kind === 'alert' ? '#dc2626' : ev.kind === 'watch' ? '#d97706' : '#0d9488';
          const fy = ev.rowOffset ? 16 : 2;
          return (
            <g key={ev.id}>
              <line x1={ev.ex} y1={pT} x2={ev.ex} y2={pT + ph} stroke={color} strokeWidth="1.2" strokeDasharray="3 2" opacity="0.75" />
              <rect x={ev.fx} y={fy} width={ev.pillW} height="13" rx="4" fill={color} />
              <text x={ev.fx + ev.pillW / 2} y={fy + 9.5} textAnchor="middle" fontSize="8" fontWeight="700" fill="#fff">
                {ev.short_label}
              </text>
            </g>
          );
        })}

        {/* Data lines (Left & Right Y-axes) */}
        {converted.map((s) => (
          <path
            key={s.id}
            d={linePath(s.vals, s.axis === 'right' ? syR : syL)}
            fill="none"
            stroke={s.color}
            strokeWidth={s.dashed ? 2 : 2.5}
            strokeDasharray={s.dashed ? '6 4' : undefined}
            strokeLinejoin="round"
          />
        ))}

        {/* Master Playhead */}
        <line x1={sx(curIdx)} y1={pT} x2={sx(curIdx)} y2={pT + ph} stroke="var(--text)" strokeWidth="1.5" opacity="0.75" />
        {converted.map((s) => {
          const v = s.vals[curIdx];
          if (v === null || v === undefined || !Number.isFinite(v)) return null;
          const cy = s.axis === 'right' ? syR(v) : syL(v);
          return <circle key={s.id} cx={sx(curIdx)} cy={cy} r="4.6" fill={s.color} stroke="#fff" strokeWidth="1.6" />;
        })}

        <text x={pL} y={h - 6} fontSize="9.5" fill="var(--text-soft)">0:00</text>
        <text x={(pL + w - pR) / 2} y={h - 6} textAnchor="middle" fontSize="9.5" fill="var(--text-soft)">Tap or drag graph to scrub time</text>
        <text x={w - pR} y={h - 6} textAnchor="end" fontSize="9.5" fill="var(--text-soft)">{((tMax - tMin) / 60).toFixed(1)} min</text>
      </svg>
    </div>
  );
};

export default TelemetryGraphCard;
