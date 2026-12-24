import { useRef } from 'react';

export interface DualChannel {
  id: string;
  label: string;
  kind: 'temp_c' | 'temp_delta_c' | 'psi' | 'mph' | 'raw';
  unit_us: string;
  unit_metric: string;
  observed: (number | null)[];
  expected: (number | null)[];
  band_low: (number | null)[];
  band_high: (number | null)[];
}

import { convertUnitValue } from '../replayDisplay';
export { convertUnitValue };

export function formatDelta(obs: number | null, exp: number | null, kind: DualChannel['kind'], units: 'us' | 'metric'): string {
  if (obs === null || exp === null) return '--';
  const d = obs - exp;
  const sign = d > 0.05 ? '+' : '';
  const unit = units === 'us' ? '' : '';
  void unit;
  if (kind === 'temp_c' || kind === 'temp_delta_c' || kind === 'mph') return `${sign}${d.toFixed(0)}`;
  if (kind === 'psi') return `${sign}${d.toFixed(units === 'us' ? 1 : 0)}`;
  return `${sign}${d.toFixed(Math.abs(d) >= 10 ? 0 : 1)}`;
}

interface DualTrendChartProps {
  channel: DualChannel;
  times: number[];
  activeIdx: number;
  units: 'us' | 'metric';
  onScrub: (idx: number) => void;
}

export default function DualTrendChart({
  channel,
  times,
  activeIdx,
  units,
  onScrub,
}: DualTrendChartProps) {
  const dragging = useRef(false);
  const n = times.length;
  if (!n) return null;

  const obs = channel.observed.map((v) => convertUnitValue(v, channel.kind, units));
  const exp = channel.expected.map((v) => convertUnitValue(v, channel.kind, units));
  const bLo = channel.band_low.map((v) => convertUnitValue(v, channel.kind, units));
  const bHi = channel.band_high.map((v) => convertUnitValue(v, channel.kind, units));
  const unit = units === 'us' ? channel.unit_us : channel.unit_metric;

  const allVals = [...obs, ...exp, ...bLo, ...bHi].filter((v): v is number => v !== null && Number.isFinite(v));
  let minV = allVals.length ? Math.min(...allVals) : 0;
  let maxV = allVals.length ? Math.max(...allVals) : 10;
  if (maxV - minV < 1e-4) {
    minV -= 1;
    maxV += 1;
  }
  const padY = (maxV - minV) * 0.1;
  minV -= padY;
  maxV += padY;

  const w = 640;
  const h = 205;
  const pL = 46;
  const pR = 14;
  const pT = 14;
  const pB = 26;
  const pw = w - pL - pR;
  const ph = h - pT - pB;

  const tMin = times[0] ?? 0;
  const tMax = Math.max(tMin + 1, times[n - 1] ?? 1);
  const sx = (i: number) => pL + (((times[i] ?? tMin) - tMin) / (tMax - tMin)) * pw;
  const sy = (v: number) => pT + ph - ((v - minV) / (maxV - minV)) * ph;

  // Build shaded green normal band polygon
  const topPts: string[] = [];
  const botPts: string[] = [];
  for (let i = 0; i < n; i++) {
    if (bHi[i] !== null && bLo[i] !== null) {
      topPts.push(`${sx(i).toFixed(1)},${sy(bHi[i]!).toFixed(1)}`);
      botPts.unshift(`${sx(i).toFixed(1)},${sy(bLo[i]!).toFixed(1)}`);
    }
  }
  const bandPoly = topPts.length > 1 ? [...topPts, ...botPts].join(' ') : '';

  const linePath = (arr: (number | null)[]) => {
    let d = '';
    for (let i = 0; i < n; i++) {
      const v = arr[i];
      if (v === null) continue;
      d += `${d ? ' L ' : 'M '}${sx(i).toFixed(1)} ${sy(v).toFixed(1)}`;
    }
    return d;
  };

  const curIdx = Math.max(0, Math.min(n - 1, activeIdx));
  const curObs = obs[curIdx];
  const curExp = exp[curIdx];
  const curLo = bLo[curIdx];
  const curHi = bHi[curIdx];
  const outOfBand = curObs !== null && curLo !== null && curHi !== null && (curObs < curLo || curObs > curHi);
  const obsColor = outOfBand ? '#dc2626' : '#0f2942';
  const obsStroke = outOfBand ? '#ef4444' : 'var(--chart-obs)';

  const scrubFromPointer = (clientX: number, el: SVGSVGElement) => {
    const rect = el.getBoundingClientRect();
    const relX = ((clientX - rect.left) / rect.width) * w;
    const frac = Math.max(0, Math.min(1, (relX - pL) / pw));
    onScrub(Math.round(frac * (n - 1)));
  };

  const fmtVal = (v: number | null) => {
    if (v === null) return '--';
    if (channel.kind === 'temp_c' || channel.kind === 'mph') return `${Math.round(v)}`;
    if (channel.kind === 'psi') return v.toFixed(units === 'us' ? 1 : 0);
    return Math.abs(v) >= 100 ? `${Math.round(v)}` : v.toFixed(1);
  };

  return (
    <div className="dual-chart-card">
      <div className="dual-chart-head">
        <div>
          <strong>{channel.label}</strong>
          <div className="dual-legend">
            <span><i style={{ background: obsStroke }} /> Observed: <b>{fmtVal(curObs)} {unit}</b></span>
            <span><i className="dash-swatch" /> Expected: <b>{fmtVal(curExp)} {unit}</b></span>
            <span className={outOfBand ? 'delta-bad' : 'delta-ok'}>
              Δ {formatDelta(curObs, curExp, channel.kind, units)} {unit}
            </span>
          </div>
        </div>
        <span className={`badge badge-${outOfBand ? 'red' : 'green'}`}>
          {outOfBand ? 'Out of Range' : 'In Range'}
        </span>
      </div>

      <svg
        viewBox={`0 0 ${w} ${h}`}
        className="dual-chart-svg"
        role="img"
        aria-label={`${channel.label} expected versus observed chart`}
        onPointerDown={(e) => {
          dragging.current = true;
          e.currentTarget.setPointerCapture(e.pointerId);
          scrubFromPointer(e.clientX, e.currentTarget);
        }}
        onPointerMove={(e) => {
          if (dragging.current) scrubFromPointer(e.clientX, e.currentTarget);
        }}
        onPointerUp={() => { dragging.current = false; }}
        onPointerCancel={() => { dragging.current = false; }}
      >
        {[0, 0.5, 1].map((f) => {
          const y = pT + ph * (1 - f);
          const lbl = minV + (maxV - minV) * f;
          return (
            <g key={f}>
              <line x1={pL} y1={y} x2={w - pR} y2={y} stroke="var(--border)" strokeDasharray="3 3" />
              <text x={pL - 6} y={y + 3.5} textAnchor="end" fontSize="9.5" fill="var(--text-soft)">{Math.abs(lbl) >= 100 ? Math.round(lbl) : lbl.toFixed(1)}</text>
            </g>
          );
        })}

        {bandPoly && <polygon points={bandPoly} fill="rgba(22, 163, 74, 0.14)" />}

        {/* Expected curve (dashed) */}
        <path d={linePath(exp)} fill="none" stroke="var(--accent)" strokeWidth="2" strokeDasharray="6 4" opacity="0.92" />

        {/* Observed curve (solid) */}
        <path d={linePath(obs)} fill="none" stroke={obsStroke} strokeWidth="2.5" strokeLinejoin="round" />

        {/* Synchronized Playhead */}
        <line x1={sx(curIdx)} y1={pT} x2={sx(curIdx)} y2={pT + ph} stroke="var(--text-soft)" strokeWidth="1.2" strokeDasharray="2 2" />
        {curExp !== null && (
          <circle cx={sx(curIdx)} cy={sy(curExp)} r="4" fill="var(--accent)" stroke="#fff" strokeWidth="1.4" />
        )}
        {curObs !== null && (
          <circle cx={sx(curIdx)} cy={sy(curObs)} r="5.5" fill={obsColor === '#dc2626' ? '#dc2626' : obsStroke} stroke="#fff" strokeWidth="1.8" />
        )}

        <text x={pL} y={h - 6} fontSize="9.5" fill="var(--text-soft)">0:00</text>
        <text x={(pL + w - pR) / 2} y={h - 6} textAnchor="middle" fontSize="9.5" fill="var(--text-soft)">Tap or drag chart to scrub</text>
        <text x={w - pR} y={h - 6} textAnchor="end" fontSize="9.5" fill="var(--text-soft)">{((tMax - tMin) / 60).toFixed(1)} min</text>
      </svg>
    </div>
  );
}
