import { replayText } from '../replayDisplay';
import React from 'react';

export interface SilhouetteSensor {
  id: string;
  short: string;
  label: string;
  pid: string;
  x_pct: number;
  y_pct: number;
  component_id: string;
  graph_id: string;
  location_desc: string;
  what_it_measures: string;
}

interface EdgeSilhouetteSVGProps {
  sensors: SilhouetteSensor[];
  sensorValues: Record<string, number | null>;
  units: 'us' | 'metric';
  selectedSensorId: string | null;
  onSelectSensor: (sensor: SilhouetteSensor) => void;
  agsPct: number | null;
  agsMeasured: boolean;
  fanPct: number | null;
  statOpen: boolean;
  playing: boolean;
}

function formatPinValue(id: string, val: number | null, units: 'us' | 'metric'): string {
  if (val === null || val === undefined || !Number.isFinite(val)) return '--';
  if (id === 'ect' || id === 'cht' || id === 'tft' || id === 'iat' || id === 'aat') {
    const v = units === 'us' ? (val * 9) / 5 + 32 : val;
    return `${Math.round(v)}°${units === 'us' ? 'F' : 'C'}`;
  }
  if (id === 'ags' || id === 'fan' || id === 'evap' || id === 'load') return `${Math.round(val)}%`;
  if (id === 'vss') {
    const v = units === 'us' ? val : val * 1.60934;
    return `${Math.round(v)} ${units === 'us' ? 'mph' : 'km/h'}`;
  }
  if (id === 'rpm') return `${Math.round(val)}`;
  if (id === 'boost') {
    const v = units === 'us' ? val : val * 6.89476;
    return `${v >= 0 ? '+' : ''}${v.toFixed(units === 'us' ? 1 : 0)} ${units === 'us' ? 'psi' : 'kPa'}`;
  }
  if (id === 'hpfp') {
    const v = units === 'us' ? val : val * 6.89476;
    return `${Math.round(v)} ${units === 'us' ? 'psi' : 'kPa'}`;
  }
  if (id === 'o2_b1') return `${val >= 0 ? '+' : ''}${val.toFixed(1)}%`;
  if (id === 'knock') return `${val.toFixed(1)}°KR`;
  if (id === 'gear') return `G${Math.round(val)}`;
  if (id === 'vpwr') return `${val.toFixed(1)}V`;
  if (id === 'cat') return `${Math.round(val)} mis`;
  if (id === 'tpms') return replayText(`${val.toFixed(1)} PSI`, units);
  if (id === 'wss') return replayText(`±${val.toFixed(1)} mph`, units);
  return String(val);
}

function sensorStatusColor(id: string, val: number | null, ectVal: number | null): { fill: string; ring: string } {
  if (val === null || !Number.isFinite(val)) return { fill: '#64748b', ring: 'rgba(100,116,139,0.28)' };
  if (id === 'ect') {
    if (val >= 99) return { fill: '#dc2626', ring: 'rgba(220,38,38,0.32)' };
    if (val < 70) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
    return { fill: '#0d9488', ring: 'rgba(13,148,136,0.28)' };
  }
  if (id === 'cht') {
    const spread = ectVal !== null ? val - ectVal : 5;
    if (spread >= 12) return { fill: '#dc2626', ring: 'rgba(220,38,38,0.36)' };
    if (spread >= 9) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
    return { fill: '#0d9488', ring: 'rgba(13,148,136,0.26)' };
  }
  if (id === 'ags') {
    if (val <= 28) return { fill: '#2563eb', ring: 'rgba(37,99,235,0.28)' };
    return { fill: '#0d9488', ring: 'rgba(13,148,136,0.26)' };
  }
  if (id === 'fan') {
    return val >= 35 ? { fill: '#d97706', ring: 'rgba(217,119,6,0.30)' } : { fill: '#64748b', ring: 'rgba(100,116,139,0.22)' };
  }
  if (id === 'vpwr') {
    if (val < 12.2) return { fill: '#dc2626', ring: 'rgba(220,38,38,0.34)' };
    if (val < 12.7) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
    return { fill: '#16a34a', ring: 'rgba(22,163,74,0.26)' };
  }
  if (id === 'tft' && val >= 100) return { fill: '#dc2626', ring: 'rgba(220,38,38,0.34)' };
  if (id === 'cat' && val >= 2) return { fill: '#dc2626', ring: 'rgba(220,38,38,0.34)' };
  if (id === 'tpms' && val < 30) return { fill: '#dc2626', ring: 'rgba(220,38,38,0.34)' };
  if (id === 'wss' && val > 3.5) return { fill: '#dc2626', ring: 'rgba(220,38,38,0.34)' };
  if (id === 'o2_b1' && Math.abs(val) > 12) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
  if (id === 'knock') {
    if (val >= 3.0) return { fill: '#dc2626', ring: 'rgba(220,38,38,0.34)' };
    if (val >= 1.5) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
    return { fill: '#16a34a', ring: 'rgba(22,163,74,0.24)' };
  }
  if (id === 'iat' && val >= 52) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
  if (id === 'hpfp' && val < 350) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
  if (id === 'evap' && val > 75) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
  if (id === 'load' && val >= 85) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
  if (id === 'aat') return { fill: '#2563eb', ring: 'rgba(37,99,235,0.24)' };
  if (id === 'vss') return { fill: '#0f2942', ring: 'rgba(15,41,66,0.24)' };
  if (id === 'rpm' && val >= 5200) return { fill: '#d97706', ring: 'rgba(217,119,6,0.28)' };
  return { fill: '#0d9488', ring: 'rgba(13,148,136,0.24)' };
}

// Carefully staggered callout placements around the 2017 Edge side silhouette (viewBox 720x330)
// All 20 pins sit cleanly outside the body contour with generous spacing
const PIN_LAYOUT: Record<string, { px: number; py: number; lx: number; ly: number; anchor: 'start' | 'middle' | 'end' }> = {
  // Left column (4)
  vpwr:  { px: 146, py: 140, lx: 12,  ly: 46,  anchor: 'start' },
  fan:   { px: 108, py: 158, lx: 12,  ly: 100, anchor: 'start' },
  ags:   { px: 76,  py: 162, lx: 12,  ly: 154, anchor: 'start' },
  aat:   { px: 64,  py: 188, lx: 12,  ly: 208, anchor: 'start' },
  // Top row 1 (4)
  ect:   { px: 170, py: 148, lx: 168, ly: 22,  anchor: 'middle' },
  cht:   { px: 204, py: 138, lx: 294, ly: 22,  anchor: 'middle' },
  hpfp:  { px: 224, py: 150, lx: 422, ly: 22,  anchor: 'middle' },
  evap:  { px: 248, py: 146, lx: 556, ly: 22,  anchor: 'middle' },
  // Top row 2 (4)
  load:  { px: 184, py: 146, lx: 218, ly: 54,  anchor: 'middle' },
  knock: { px: 196, py: 156, lx: 358, ly: 54,  anchor: 'middle' },
  o2_b1: { px: 274, py: 186, lx: 512, ly: 54,  anchor: 'middle' },
  rpm:   { px: 214, py: 164, lx: 642, ly: 54,  anchor: 'middle' },
  // Bottom row 1 (4)
  boost: { px: 158, py: 174, lx: 78,  ly: 274, anchor: 'middle' },
  tpms:  { px: 176, py: 214, lx: 222, ly: 274, anchor: 'middle' },
  tft:   { px: 234, py: 192, lx: 378, ly: 274, anchor: 'middle' },
  wss:   { px: 545, py: 214, lx: 548, ly: 274, anchor: 'middle' },
  // Bottom row 2 (4)
  iat:   { px: 118, py: 182, lx: 150, ly: 308, anchor: 'middle' },
  gear:  { px: 256, py: 196, lx: 304, ly: 308, anchor: 'middle' },
  cat:   { px: 346, py: 206, lx: 462, ly: 308, anchor: 'middle' },
  vss:   { px: 266, py: 212, lx: 618, ly: 308, anchor: 'middle' },
};

const EdgeSilhouetteSVG: React.FC<EdgeSilhouetteSVGProps> = ({
  sensors,
  sensorValues,
  units,
  selectedSensorId,
  onSelectSensor,
  agsPct,
  agsMeasured,
  fanPct,
  statOpen,
  playing,
}) => {
  const shuttersClosed = (agsPct ?? 50) <= 28;
  const fanActive = (fanPct ?? 0) >= 25;
  const ectVal = sensorValues.ect ?? null;

  return (
    <div className="sil-card">
      <div className="sil-head">
        <div>
          <strong>Ford® Edge · Where the sensors sit</strong>
          <div className="small muted">Tap any sensor pin to highlight its graph</div>
        </div>
        <div className="sil-state-badges">
          <span className={`badge ${agsPct == null ? 'badge-gray' : shuttersClosed ? 'badge-blue' : 'badge-green'}`}>
            AGS: {!agsMeasured || agsPct == null ? '--' : shuttersClosed ? 'CLOSED' : 'OPEN'}
          </span>
          <span className={`badge ${statOpen ? 'badge-green' : 'badge-amber'}`}>
            Stat: {statOpen ? 'OPEN (Est)' : '--'}
          </span>
          <span className={`badge ${fanActive ? 'badge-amber' : 'badge-gray'}`}>
            Fan: {fanPct == null ? '--' : Math.round(fanPct) + '%'}
          </span>
        </div>
      </div>

      <svg
        viewBox="0 0 720 330"
        className="sil-svg"
        role="img"
        aria-label="2017 Ford Edge side silhouette with 16 live sensor locations and animated grille shutters"
      >
        <defs>
          <pattern id="sil-grid" width="24" height="24" patternUnits="userSpaceOnUse">
            <path d="M 24 0 L 0 0 0 24" fill="none" stroke="var(--bp-grid)" strokeWidth="0.6" />
          </pattern>
          <linearGradient id="bodyGrad" x1="0" y1="0" x2="0" y2="1">
            <stop offset="0%" stopColor="var(--sil-body-top)" />
            <stop offset="100%" stopColor="var(--sil-body-bot)" />
          </linearGradient>
        </defs>

        <rect x="0" y="0" width="720" height="330" rx="12" fill="url(#sil-grid)" />

        {/* Subtle road line */}
        <line x1="28" y1="242" x2="692" y2="242" stroke="var(--border-strong)" strokeWidth="1.5" strokeDasharray="6 6" opacity="0.6" />

        {/* 2017 Ford Edge Side-Profile Body Silhouette (facing left) */}
        <path
          d="M 66 202
             L 62 174 Q 63 152 78 142
             L 100 132 Q 165 122 224 120
             L 310 82 Q 350 74 446 76
             L 562 80 Q 596 84 624 118
             L 648 146 Q 662 162 660 198
             L 646 212 L 586 212
             A 41 41 0 0 0 504 212
             L 217 212
             A 41 41 0 0 0 135 212
             L 78 212 Z"
          fill="url(#bodyGrad)"
          stroke="var(--sil-stroke)"
          strokeWidth="2.2"
          strokeLinejoin="round"
        />

        {/* Side Windows */}
        <path
          d="M 244 122 L 315 90 Q 348 84 410 85 L 410 124 Z"
          fill="var(--surface)"
          opacity="0.55"
          stroke="var(--sil-stroke)"
          strokeWidth="1.3"
        />
        <path
          d="M 422 85 L 542 89 Q 574 92 594 120 L 422 124 Z"
          fill="var(--surface)"
          opacity="0.5"
          stroke="var(--sil-stroke)"
          strokeWidth="1.3"
        />

        {/* Translucent Under-Hood Thermal Cutaway */}
        <rect x="82" y="133" width="172" height="62" rx="10" fill="var(--surface)" opacity="0.45" stroke="var(--accent)" strokeWidth="1" strokeDasharray="3 3" />

        {/* Thermostat Bypass vs Radiator Loop Pipe */}
        <path
          d="M 108 156 L 166 148 L 204 138"
          fill="none"
          stroke={statOpen ? '#0d9488' : '#d97706'}
          strokeWidth="3.5"
          strokeLinecap="round"
          strokeDasharray="6 4"
          className={playing ? 'flow-animate' : undefined}
        />

        {/* Front Active Grille Shutters (AGS) Slats */}
        <g>
          <rect x="66" y="144" width="14" height="40" rx="3" fill={shuttersClosed ? '#1e40af' : 'transparent'} opacity={shuttersClosed ? 0.85 : 1} stroke={shuttersClosed ? '#3b82f6' : '#0d9488'} strokeWidth="1.5" />
          {[150, 158, 166, 174].map((yy) => (
            <line
              key={yy}
              x1={shuttersClosed ? 68 : 69}
              y1={yy}
              x2={shuttersClosed ? 78 : 79}
              y2={shuttersClosed ? yy + 2 : yy}
              stroke={shuttersClosed ? '#bfdbfe' : '#0d9488'}
              strokeWidth={shuttersClosed ? 2.6 : 1.5}
              strokeLinecap="round"
            />
          ))}
          {/* Airflow arrows when AGS is open */}
          {!shuttersClosed && (
            <g stroke="#0d9488" strokeWidth="2" strokeLinecap="round" opacity="0.9">
              <path d="M 38 154 L 60 154 M 55 150 L 60 154 L 55 158" />
              <path d="M 32 168 L 58 168 M 53 164 L 58 168 L 53 172" />
            </g>
          )}
        </g>

        {/* Radiator Cooling Fan */}
        <g transform="translate(108 158)">
          <circle r="13" fill="var(--surface)" stroke={fanActive ? '#d97706' : 'var(--border-strong)'} strokeWidth="1.8" opacity="0.9" />
          <g className={fanActive && playing ? 'fan-spin' : undefined}>
            <line x1="-8" y1="0" x2="8" y2="0" stroke={fanActive ? '#d97706' : '#64748b'} strokeWidth="2.4" strokeLinecap="round" />
            <line x1="0" y1="-8" x2="0" y2="8" stroke={fanActive ? '#d97706' : '#64748b'} strokeWidth="2.4" strokeLinecap="round" />
          </g>
        </g>

        {/* Front & Rear Wheels (245/60R18) */}
        {[176, 545].map((cx) => (
          <g key={cx}>
            <circle cx={cx} cy="212" r="31" fill="#1e293b" stroke="#0f172a" strokeWidth="3" />
            <circle cx={cx} cy="212" r="18" fill="#cbd5e1" stroke="#475569" strokeWidth="2" />
            <circle cx={cx} cy="212" r="5" fill="#475569" />
          </g>
        ))}

        {/* Exhaust Line Hint */}
        <path d="M 255 198 L 350 206 L 626 206" fill="none" stroke="var(--text-soft)" strokeWidth="2.2" strokeDasharray="5 4" opacity="0.55" />

        {/* Interactive Leader Lines & Sensor Pins */}
        {sensors.map((s) => {
          const lay = PIN_LAYOUT[s.id];
          if (!lay) return null;
          const val = sensorValues[s.id] ?? null;
          const st = sensorStatusColor(s.id, val, ectVal);
          const isSel = selectedSensorId === s.id;
          const valTxt = formatPinValue(s.id, val, units);
          const pillW = Math.max(74, Math.min(110, (s.short.length + valTxt.length) * 6.4 + 20));
          const pillX = lay.anchor === 'start' ? lay.lx : lay.anchor === 'end' ? lay.lx - pillW : lay.lx - pillW / 2;
          const pillY = lay.ly - 13;

          return (
            <g
              key={s.id}
              className="sil-pin"
              role="button"
              tabIndex={0}
              onClick={() => onSelectSensor(s)}
              onKeyDown={(e) => e.key === 'Enter' && onSelectSensor(s)}
              aria-label={`${s.label}: ${valTxt}`}
            >
              <line
                x1={lay.px}
                y1={lay.py}
                x2={lay.anchor === 'start' ? pillX + 20 : lay.anchor === 'end' ? pillX + pillW - 20 : lay.lx}
                y2={lay.ly < lay.py ? pillY + 24 : pillY}
                stroke={isSel ? st.fill : 'var(--text-soft)'}
                strokeWidth={isSel ? 1.8 : 1}
                opacity={isSel ? 0.95 : 0.45}
              />
              <circle cx={lay.px} cy={lay.py} r={isSel ? 11 : 8} fill={st.ring} />
              <circle cx={lay.px} cy={lay.py} r={isSel ? 6 : 4.6} fill={st.fill} stroke="#fff" strokeWidth="1.5" />
              <rect
                x={pillX}
                y={pillY}
                width={pillW}
                height="24"
                rx="6"
                fill="var(--surface)"
                stroke={isSel ? st.fill : 'var(--border-strong)'}
                strokeWidth={isSel ? 2 : 1.1}
              />
              <text
                x={pillX + pillW / 2}
                y={pillY + 15.5}
                textAnchor="middle"
                fontSize="10"
                fontWeight="700"
                fill="var(--text)"
              >
                {s.short}: {valTxt}
              </text>
            </g>
          );
        })}
      </svg>
    </div>
  );
};

export default EdgeSilhouetteSVG;
