import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Pause, Play, UploadCloud } from 'lucide-react';
import { getJSON } from '../api';
import { convertUnitValue, nearestFrame } from '../replayDisplay';
import type { ReplayResponse } from '../types/replay';

type Units = 'us' | 'metric';
type View = 'engine' | 'cylinders' | 'parts';
type Now = Record<string, number | null>;

interface Misfire { t_s: number; cylinder: number; count: number; state: string }
interface EngineReplay extends ReplayResponse { engine: Record<string, (number | null)[]>; misfires: Misfire[] | null }
interface Worked {
  off: boolean; missing: string[]; assumed?: string[]; peak: number; hot: number; kw: number; walls: number[]; bridge: number; wet: number; pressure: number[];
}
interface Stage { drawn: boolean; set: (next: object) => Worked | null }
interface ByCylinder { states: string[]; drives: { trip_id: string; name: string; counts: Record<string, number[]>; turns: Record<string, number> }[] }

const STATES: Record<string, string> = {
  start: 'First minute after a start', boost: 'Under boost', pedal: 'Pedal moving, no boost', idle: 'Standing, idle', steady: 'Steady or coasting',
};
const CYLINDERS = [1, 2, 3, 4];
const NEAR = 4; // seconds around a misfire in which the drawing shows it
const clock = (s: number) => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}`;

/** Every number on this page is written here, so the drawing and the lists can never disagree. */
function writer(units: Units) {
  const us = units === 'us';
  const num = (v: number, digits = 0) => v.toFixed(digits).replace(/^-(?=[0.]+$)/, '');
  const say = (f: (v: number) => string) => (v: number | null | undefined) => (v === null || v === undefined || !Number.isFinite(v) ? '--' : f(v));
  return {
    temp: say((v) => `${num(convertUnitValue(v, 'temp_c', units)!)} °${us ? 'F' : 'C'}`),
    warmer: say((v) => `${v > 0 ? '+' : ''}${num(convertUnitValue(v, 'temp_delta_c', units)!)} °${us ? 'F' : 'C'}`),
    boost: say((v) => (us ? `${num(v, 1)} PSI` : `${num(v * 6.89476)} kPa`)),
    air: say((v) => (us ? `${num(v / 6.89476, 1)} PSI` : `${num(v)} kPa`)),
    rail: say((v) => (us ? `${num(v / 6.89476)} PSI` : `${num(v / 100)} bar`)),
    bar: say((v) => (us ? `${num(v * 14.5038)} PSI` : `${num(v)} bar`)),
    power: say((v) => (us ? `${num(v * 1.341)} hp` : `${num(v)} kW`)),
    speed: say((v) => (us ? `${num(v)} mph` : `${num(v * 1.60934)} km/h`)),
    rpm: say((v) => `${num(v)} rpm`),
    pct: say((v) => `${num(v)} %`),
    volts: say((v) => `${num(v, 1)} V`),
    lambda: say((v) => `λ ${num(v, 2)}`),
    gear: say((v) => num(v)),
    spark: say((v) => (Math.abs(v) < 0.5 ? 'at the top' : `${num(Math.abs(v))}° ${v > 0 ? 'before' : 'after'} top`)),
  };
}

/** Pressure in one cylinder through two turns of the crank. */
function Pressure({ worked, units }: { worked: Worked; units: Units }) {
  const [over, setOver] = useState<number | null>(null);
  const write = writer(units);
  const [w, h, foot] = [640, 190, 24];
  const p = worked.pressure;
  const top = Math.max(20, Math.ceil(worked.peak / 10) * 10);
  const x = (i: number) => (i / (p.length - 1)) * w;
  const y = (v: number) => 12 + (1 - v / top) * (h - foot - 12);
  const at = over ?? p.indexOf(Math.max(...p));
  return (
    <svg
      viewBox={`0 0 ${w} ${h}`} role="img" className="engine-pressure"
      aria-label={`Calculated pressure in one cylinder, at most ${write.bar(worked.peak)}`}
      onPointerMove={(e) => {
        const box = e.currentTarget.getBoundingClientRect();
        setOver(Math.max(0, Math.min(p.length - 1, Math.round(((e.clientX - box.left) / box.width) * (p.length - 1)))));
      }}
      onPointerLeave={() => setOver(null)}
    >
      {['Air in', 'Squeeze', 'Burn', 'Exhaust out'].map((name, i) => (
        <g key={name}>
          <line x1={(i * w) / 4} x2={(i * w) / 4} y1={4} y2={h - foot} stroke="var(--border)" />
          <text x={(i * w) / 4 + w / 8} y={h - 6} textAnchor="middle" fontSize={13} fill="var(--text-soft)">{name}</text>
        </g>
      ))}
      <line x1={0} x2={w} y1={y(0)} y2={y(0)} stroke="var(--border)" />
      <polyline points={p.map((v, i) => `${x(i).toFixed(1)},${y(v).toFixed(1)}`).join(' ')} fill="none" stroke="var(--accent)" strokeWidth={2.5} strokeLinejoin="round" />
      <circle cx={x(at)} cy={y(p[at])} r={5} fill="var(--accent)" stroke="var(--surface)" strokeWidth={2} />
      <text x={x(at) + (x(at) > w * 0.75 ? -10 : 10)} y={Math.max(16, y(p[at]) + 4)} textAnchor={x(at) > w * 0.75 ? 'end' : 'start'} fontSize={14} fontWeight={600} fill="var(--text)">
        ≈ {write.bar(p[at])}
      </text>
    </svg>
  );
}

export default function EngineView({ added, onAdd }: { added: { count: number; tripId: string }; onAdd: () => void }) {
  const [part, setPart] = useState<'actual' | 'synthetic' | null>(null);
  const [units, setUnits] = useState<Units>('us');
  const [data, setData] = useState<EngineReplay | null>(null);
  const [failed, setFailed] = useState('');
  const [idx, setIdx] = useState(0);
  const [playing, setPlaying] = useState(false);
  const [view, setView] = useState<View>('engine');
  const [one, setOne] = useState(1);
  const [rear, setRear] = useState(false);
  const [explode, setExplode] = useState(0);
  const [stage, setStage] = useState<Stage | null>(null);
  const [worked, setWorked] = useState<Worked | null>(null);
  const [all, setAll] = useState<ByCylinder | null>(null);
  const request = useRef(0);

  const load = useCallback((which: 'actual' | 'synthetic', tripId = '') => {
    const id = ++request.current;
    setPart(which); setPlaying(false); setFailed(''); setData(null);
    getJSON<EngineReplay>(`/api/telemetry/replay?partition=${which}${tripId ? `&trip_id=${encodeURIComponent(tripId)}` : ''}`)
      .then((d) => {
        if (id !== request.current) return;
        setData(d);
        // Start where the engine works hardest: that is where there is most to see.
        const map = d.has_data ? d.engine.map : [];
        const best = map.reduce<number>((b, v, i) => (v !== null && (map[b] === null || map[b] === undefined || v > map[b]!) ? i : b), 0);
        setIdx(best);
      })
      .catch((why) => { if (id === request.current) setFailed(why.message); });
  }, []);

  useEffect(() => {
    if (added.count) { load('actual', added.tripId); return; }
    getJSON<{ drives: number }>('/api/health').then((d) => load(d.drives ? 'actual' : 'synthetic')).catch((why) => setFailed(why.message));
  }, [added, load]);

  useEffect(() => {
    if (!part) return;
    let gone = false;
    setAll(null);
    getJSON<ByCylinder>(`/api/cylinders?partition=${part}`).then((d) => { if (!gone) setAll(d); }).catch(() => { /* the rest of the page still works */ });
    return () => { gone = true; };
  }, [part, added]);

  const times = data?.times || [];
  const last = times.length - 1;
  useEffect(() => {
    if (!playing || last < 1) return;
    const timer = window.setInterval(() => setIdx((i) => { if (i >= last) { setPlaying(false); return i; } return i + 1; }), 450);
    return () => window.clearInterval(timer);
  }, [playing, last]);

  const now: Now = useMemo(() => Object.fromEntries(Object.entries(data?.engine || {}).map(([k, v]) => [k, v[idx] ?? null])), [data, idx]);
  const at = times[idx] ?? 0;
  const misfires = data?.misfires ?? null;
  const missing = useMemo(() => [...new Set((misfires || []).filter((m) => Math.abs(m.t_s - at) <= NEAR).map((m) => m.cylinder))].sort(), [misfires, at]);
  const write = useMemo(() => writer(units), [units]);

  const readings = useMemo(() => ({
    rpm: now.rpm, map: now.map, spark: now.spark, coolant: now.coolant, head: now.head, load: now.load, charge: now.charge, iat: now.iat,
    rail: now.rail == null ? null : now.rail / 100,
  }), [now]);

  useEffect(() => { if (stage) setWorked(stage.set({ readings, miss: missing })); }, [stage, readings, missing]);

  const ready = worked && !worked.off && !worked.missing.length ? worked : null;
  const names = useMemo(() => {
    const read = (text: string, title?: string) => ({ text, title });
    const calc = (text: string, title?: string) => ({ text, title, calculated: true });
    const out: Record<string, { text: string; title?: string; calculated?: boolean }> = {
      'Turbocharger, behind the engine at the firewall': read(write.boost(now.boost), 'Turbo: boost'),
      'Charge air cooler': read(write.temp(now.charge), 'Air after the charge air cooler'),
      'Intake manifold': read(write.air(now.map), 'Intake manifold: air pressure'),
      'Throttle body': read(write.pct(now.throttle), 'Throttle, open'),
      'Air filter box': read(write.temp(now.iat), 'Air at the filter'),
      'Fuel rail': read(write.rail(now.rail), 'Fuel rail pressure'),
      'Water pump': read(write.temp(now.coolant), 'Coolant'),
      'Radiator': read(write.pct(now.shutters), 'Grille shutters, open'),
      'Catalytic converter': read(write.temp(now.cat)),
      'Exhaust channels cast into the head': read(write.lambda(now.lambda), 'Exhaust: air and fuel mixture'),
      'Automatic gearbox (6F35)': read(write.temp(now.gearbox), 'Gearbox oil'),
      'Torque converter': read(write.rpm(now.slip), 'Torque converter slip'),
      'Generator': read(write.volts(now.volts), 'Generator: system voltage'),
      'Ignition coil, one per cylinder': read(write.spark(now.spark), 'Ignition: spark'),
      'Spark plug': read(write.spark(now.spark)),
      'Injector, sprays from the intake side': read(write.rail(now.rail)),
      'Injector with seven holes': read(write.rail(now.rail)),
      'Coolant around the cylinders': read(write.temp(now.coolant)),
      'Crankshaft': read(write.rpm(now.rpm)),
      'Exhaust camshaft': read(write.temp(now.head), 'Cylinder head metal'),
      'Coolant slot between 2 and 3': calc(ready ? write.temp(ready.bridge) : '--', 'Metal between 2 and 3'),
      'Head gasket': calc(ready ? write.bar(ready.peak) : '--', 'Head gasket holds'),
      'Piston': calc(ready ? write.bar(ready.peak) : '--', 'Piston, most pressure'),
    };
    // A reading this drive does not have gets no name on the drawing.
    return Object.fromEntries(Object.entries(out).filter(([, n]) => n.text !== '--'));
  }, [now, ready, write]);

  useEffect(() => { stage?.set({ names, view, k: one - 1, rear, explode: explode / 100 }); }, [stage, names, view, one, rear, explode]);

  const read: [string, string, string?][] = [
    ['Engine speed', write.rpm(now.rpm)], ['Speed', write.speed(now.speed)], ['Gear', write.gear(now.gear)],
    ['Boost', write.boost(now.boost), now.boost_cmd == null ? '' : `asked for ${write.boost(now.boost_cmd)}`],
    ['Air pressure in the manifold', write.air(now.map)], ['Air each cylinder gets', write.pct(now.load)],
    ['Air after the cooler', write.temp(now.charge)], ['Air outside', write.temp(now.outside)],
    ['Fuel rail pressure', write.rail(now.rail), now.rail_cmd == null ? '' : `asked for ${write.rail(now.rail_cmd)}`],
    ['Mixture', write.lambda(now.lambda), now.lambda_cmd == null ? '' : `asked for ${write.lambda(now.lambda_cmd)}`],
    ['Spark', write.spark(now.spark)], ['Coolant', write.temp(now.coolant)], ['Cylinder head metal', write.temp(now.head)],
    ['Catalytic converter', write.temp(now.cat)], ['Gearbox oil', write.temp(now.gearbox)], ['Converter slip', write.rpm(now.slip)], ['System voltage', write.volts(now.volts)],
  ];
  const less = (a: number | null, b: number | null) => (a === null || a === undefined || b === null || b === undefined ? null : a - b);
  const out: [string, string, string][] = [
    ['Most pressure in a cylinder', ready ? write.bar(ready.peak) : '--', 'from air, spark and engine speed'],
    ['Hottest gas', ready ? write.temp(ready.hot) : '--', 'for a few thousandths of a second'],
    ['Power at the pistons', ready ? write.power(ready.kw) : '--', 'before friction'],
    ['Metal around 1 and 4', ready ? write.temp(ready.walls[0]) : '--', 'if held like this for a while'],
    ['Metal around 2 and 3', ready ? write.temp(ready.walls[1]) : '--', 'they sit between two hot neighbors'],
    ['Metal between two cylinders', ready ? write.temp(ready.bridge) : '--', 'the hottest spot of the block'],
    ['Fuel still wet at the spark', ready ? write.pct(ready.wet * 100) : '--', 'more on cold metal'],
    ['Head metal above coolant', write.warmer(less(now.head, now.coolant)), 'two readings compared'],
    ['Boost below what was asked', write.boost(less(now.boost_cmd, now.boost)), 'two readings compared'],
    ['Air after the cooler above outside air', write.warmer(less(now.charge, now.outside)), 'two readings compared'],
  ];

  const table = useMemo(() => {
    const rows = all?.drives || [];
    return Object.keys(STATES).map((s) => {
      const counts = CYLINDERS.map((_, i) => rows.reduce((sum, d) => sum + d.counts[s][i], 0));
      const turns = rows.reduce((sum, d) => sum + d.turns[s], 0);
      const total = counts.reduce((a, b) => a + b, 0);
      return { state: s, counts, total, rate: turns > 10000 ? (total / turns) * 100000 : null };
    });
  }, [all]);
  const sums = CYLINDERS.map((_, i) => table.reduce((sum, r) => sum + r.counts[i], 0));
  const most = Math.max(1, ...table.flatMap((r) => r.counts));
  const trips = part === 'actual' ? data?.actual_trips : data?.sample_trips;

  return (
    <div className="stack">
      <div className="page-header">
        <div>
          <h1>Engine</h1>
          <p>The engine of a Ford® Edge 2.0L EcoBoost, running on the readings of one drive.</p>
        </div>
        <div className="gauge-controls-top">
          <div className="seg-control">
            <button className={units === 'us' ? 'active' : ''} aria-pressed={units === 'us'} onClick={() => setUnits('us')}>°F / PSI</button>
            <button className={units === 'metric' ? 'active' : ''} aria-pressed={units === 'metric'} onClick={() => setUnits('metric')}>°C / bar</button>
          </div>
          <button className="btn btn-sm btn-primary" onClick={onAdd}><UploadCloud size={14} /> Add a drive</button>
        </div>
      </div>

      <div className="card engine-bar">
        <div className="seg-control">
          <button className={part === 'actual' ? 'active' : ''} aria-pressed={part === 'actual'} onClick={() => load('actual')}>My drives</button>
          <button className={part === 'synthetic' ? 'active' : ''} aria-pressed={part === 'synthetic'} onClick={() => load('synthetic')}>Simulated drives</button>
        </div>
        {!!trips?.length && (
          <select className="select" aria-label="Drive" value={data?.trip?.trip_id || ''} onChange={(e) => load(part!, e.target.value)}>
            {trips.map((t) => <option key={t.trip_id} value={t.trip_id}>{part === 'actual' ? t.source_filename : (t.scenario_label || '').replace(/_/g, ' ')}</option>)}
          </select>
        )}
        {part === 'synthetic' && <span className="badge badge-amber">Simulated</span>}
      </div>

      {failed && <div className="banner banner-red" role="alert">{failed}</div>}
      {!data && !failed && <div className="card muted">Loading the drive</div>}
      {data && !data.has_data && <div className="card">No drives of your own yet. Add a trip file of the Edgetastic app, or look at a simulated drive.</div>}

      {data?.has_data && (
        <>
          <div className="card engine-time">
            <button className="btn btn-primary btn-sm" onClick={() => { if (idx >= last) setIdx(0); setPlaying((p) => !p); }}>
              {playing ? <Pause size={14} /> : <Play size={14} />} {playing ? 'Pause' : 'Play'}
            </button>
            <span className="mono small"><strong>{clock(at)}</strong> / {clock(times[last] ?? 0)}</span>
            <div className="scrubber-wrap engine-slide">
              <input
                type="range" className="replay-slider" aria-label="Moment of the drive" min={0} max={times[last] || 1} step="any" value={at}
                onChange={(e) => { setPlaying(false); setIdx(nearestFrame(times, Number(e.target.value))); }}
              />
              <div className="scrubber-ticks" aria-hidden="true">
                {(misfires || []).map((m, i) => <span key={i} className="scrubber-dot scrubber-alert" style={{ left: `${(m.t_s / (times[last] || 1)) * 100}%` }} />)}
              </div>
            </div>
            {!!misfires?.length && (
              <div className="chip-row engine-chips">
                <span className="small muted">Misfires, cylinder:</span>
                {misfires.map((m, i) => (
                  <button key={i} className={`chip ${Math.abs(m.t_s - at) <= NEAR ? 'active' : ''}`} onClick={() => { setPlaying(false); setIdx(nearestFrame(times, m.t_s)); setView('cylinders'); }}>
                    {m.cylinder}{m.count > 1 ? ` (${m.count})` : ''} at {clock(m.t_s)}
                  </button>
                ))}
              </div>
            )}
            {misfires && !misfires.length && <span className="small muted engine-chips">No misfires counted on this drive.</span>}
            {!misfires && <span className="small muted engine-chips">This drive has no misfire count by cylinder.</span>}
          </div>

          <div className="card engine-card">
            <div className="engine-bar">
              <div className="seg-control">
                <button className={view === 'engine' ? 'active' : ''} aria-pressed={view === 'engine'} onClick={() => setView('engine')}>Whole engine</button>
                <button className={view === 'cylinders' ? 'active' : ''} aria-pressed={view === 'cylinders'} onClick={() => setView('cylinders')}>All cylinders</button>
                <button className={view === 'parts' ? 'active' : ''} aria-pressed={view === 'parts'} onClick={() => setView('parts')}>One cylinder</button>
              </div>
              {view === 'parts' && (
                <>
                  <div className="seg-control">{CYLINDERS.map((c) => <button key={c} className={one === c ? 'active' : ''} aria-pressed={one === c} aria-label={`Cylinder ${c}`} onClick={() => setOne(c)}>{c}</button>)}</div>
                  <label className="small engine-apart">Pull apart <input type="range" min={0} max={100} value={explode} onChange={(e) => setExplode(Number(e.target.value))} /></label>
                </>
              )}
              <button className="btn btn-sm" onClick={() => setRear((r) => !r)}>{rear ? 'See it from the front' : 'See it from behind'}</button>
              <span className="small muted engine-key">Black: {part === 'actual' ? 'read from the car' : 'simulated reading'}. <span className="engine-calc">≈ Blue</span>: worked out.</span>
            </div>
            <iframe
              className="engine-stage" title="The engine in 3D, with the readings on its parts" src="/engine/index.html"
              onLoad={(e) => setStage((e.currentTarget.contentWindow as unknown as { STAGE?: Stage })?.STAGE ?? null)}
            />
            <div className="small engine-says" role="status">
              {worked?.off && 'The engine is off at this moment.'}
              {!!worked?.missing.length && `Nothing can be worked out here. Not read at this moment: ${worked.missing.join(', ')}.`}
              {ready && (missing.length
                ? `A misfire was counted in cylinder ${missing.join(' and ')} about here. The drawing shows it in every third turn.`
                : 'Drag to turn the engine. It runs in slow motion.')}
            </div>
          </div>

          <div className="grid-2 engine-lists">
            <div className="card">
              <div className="card-title">{part === 'actual' ? 'Read from the car' : 'Readings of the simulated drive'}</div>
              <dl className="engine-list">
                {read.filter(([, v]) => v !== '--').map(([name, value, more]) => <div key={name}><dt>{name}</dt><dd><strong>{value}</strong>{more && <span className="small muted">{more}</span>}</dd></div>)}
              </dl>
            </div>
            <div className="card">
              <div className="card-title">Worked out from the readings</div>
              <dl className="engine-list">
                {out.filter(([, v]) => v !== '--').map(([name, value, more]) => <div key={name}><dt>{name}</dt><dd><strong className="engine-calc">≈ {value}</strong><span className="small muted">{more}</span></dd></div>)}
              </dl>
              {!!ready?.assumed?.length && <p className="small muted">Not read at this moment, so assumed: {ready.assumed.join(', ')}.</p>}
            </div>
          </div>

          {ready && (
            <div className="card">
              <div className="card-title">Pressure in one cylinder, two turns of the crank</div>
              <Pressure worked={ready} units={units} />
              <p className="small muted">Calculated for a healthy cylinder from the readings above and the published size of the engine. There is no pressure sensor in there.</p>
            </div>
          )}

          <div className="card">
            <div className="card-title">Which cylinder misfires, and when</div>
            {!all && <p className="small muted">Adding up the drives</p>}
            {all && !all.drives.length && <p className="small muted">None of these drives has the misfire count by cylinder. The Edgetastic app records it on a Ford® Edge.</p>}
            {!!all?.drives.length && (
              <>
                <div className="table-wrap">
                  <table className="engine-table">
                    <thead><tr><th>The car was</th>{CYLINDERS.map((c) => <th key={c}>Cyl. {c}</th>)}<th>Per 100,000 turns</th></tr></thead>
                    <tbody>
                      {table.map((r) => (
                        <tr key={r.state}>
                          <td>{STATES[r.state]}</td>
                          {r.counts.map((n, i) => <td key={i} style={{ background: n ? `color-mix(in srgb, var(--amber-text) ${Math.round(8 + (n / most) * 34)}%, transparent)` : undefined }}>{n}</td>)}
                          <td>{r.rate === null ? 'too little time' : r.rate.toFixed(0)}</td>
                        </tr>
                      ))}
                      <tr className="engine-sum"><td>Together</td>{sums.map((n, i) => <td key={i}>{n}</td>)}<td /></tr>
                    </tbody>
                  </table>
                </div>
                <p className="small muted">
                  Counted by the car on {all.drives.length} {all.drives.length === 1 ? 'drive' : 'drives'}. A few misfires say little: a cylinder that leads by chance looks the same as one with a worn plug until there are many.
                </p>
              </>
            )}
          </div>
        </>
      )}
    </div>
  );
}
