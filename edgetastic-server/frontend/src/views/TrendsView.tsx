import { useEffect, useMemo, useState } from 'react';
import { ArrowRight, Check, CircleDashed, Eye, MapPin, TriangleAlert, UploadCloud, Wrench } from 'lucide-react';
import { getJSON } from '../api';
import { convertUnitValue } from '../replayDisplay';

type Units = 'us' | 'metric';
type State = 'usual' | 'watch' | 'changed' | 'learning';

interface Measure {
  id: string; title: string; when: string; kind: 'raw' | 'temp_delta_c' | 'psi'; unit_us: string; unit_metric: string; digits: number;
  values: (number | null)[]; low: number | null; high: number | null; state: State; side: number; note: string;
}
interface Trends {
  has_data: boolean; is_simulated: boolean; fewest: number;
  drives: { trip_id: string | null; at: string }[];
  measures: Measure[];
  findings: { says: string; place: string; look: string; measures: string[] }[];
  unexplained: string[];
}

const STATES = {
  changed: { label: 'Changed', badge: 'badge-red', icon: TriangleAlert, colour: 'var(--red-text)' },
  watch: { label: 'Watch', badge: 'badge-amber', icon: Eye, colour: 'var(--amber-text)' },
  usual: { label: 'As usual', badge: 'badge-green', icon: Check, colour: 'var(--accent)' },
  learning: { label: 'Learning', badge: 'badge-gray', icon: CircleDashed, colour: 'var(--text-soft)' },
};
const ORDER: State[] = ['changed', 'watch', 'usual', 'learning'];
const day = (at: string) => new Date(at + 'Z').toLocaleDateString(undefined, { month: 'short', day: 'numeric' });

/** One reading over all drives. The band is what the car's own first drives call usual. */
function Panel({ m, drives, units, onOpen }: { m: Measure; drives: Trends['drives']; units: Units; onOpen: (id: string) => void }) {
  const [over, setOver] = useState<number | null>(null);
  const shown = (v: number | null) => convertUnitValue(v, m.kind, units);
  const values = m.values.map(shown);
  const [low, high] = [shown(m.low), shown(m.high)];
  const known = [...values, low, high].filter((v): v is number => v !== null);
  const unit = units === 'us' ? m.unit_us : m.unit_metric;
  const text = (v: number | null) => (v === null ? '--' : v.toFixed(m.kind === 'psi' && units === 'metric' ? 0 : m.digits).replace(/^-(?=[0.]+$)/, ''));
  const s = STATES[m.state];
  const lastAt = values.reduce((last: number, v, i) => (v === null ? last : i), -1);
  const at = over !== null && values[over] !== null ? over : lastAt;
  const [w, h, side] = [320, 96, 8];
  const lo = Math.min(...known), hi = Math.max(...known), room = (hi - lo || 1) * 0.12;
  const x = (i: number) => side + (values.length < 2 ? (w - 2 * side) / 2 : (i * (w - 2 * side)) / (values.length - 1));
  const y = (v: number) => h - ((v - lo + room) / (hi - lo + 2 * room)) * h;
  const outside = (v: number) => low !== null && high !== null && (v < low || v > high);
  const line = values.map((v, i) => (v === null ? '' : `${x(i).toFixed(1)},${y(v).toFixed(1)}`)).filter(Boolean).join(' ');

  return (
    <div className="card trend" style={{ marginTop: 0, borderColor: m.state === 'changed' ? 'var(--red-border)' : undefined }}>
      <div className="trend-head">
        <div>
          <div className="trend-title">{m.title}</div>
          <div className="small muted">{m.when}</div>
        </div>
        <span className={`badge ${s.badge}`}><s.icon size={12} /> {s.label}</span>
      </div>
      <div className="trend-now">
        <strong>{at < 0 ? '--' : text(values[at])}</strong> <span className="muted">{unit}</span>
        <span className="small muted trend-day">{at < 0 ? '' : day(drives[at].at)}</span>
      </div>
      {known.length > 0 && (
        <svg
          viewBox={`0 0 ${w} ${h}`} role="img" aria-label={`${m.title}: ${s.label}, ${m.note}`}
          onPointerMove={(e) => {
            const box = e.currentTarget.getBoundingClientRect();
            const n = Math.round((((e.clientX - box.left) / box.width) * w - side) / ((w - 2 * side) / Math.max(1, values.length - 1)));
            setOver(Math.max(0, Math.min(values.length - 1, n)));
          }}
          onPointerLeave={() => setOver(null)}
          onClick={() => { const id = over === null ? null : drives[over].trip_id; if (id) onOpen(id); }}
          style={{ cursor: drives[0]?.trip_id ? 'pointer' : 'default' }}
        >
          {low !== null && high !== null && <rect x={0} width={w} y={y(high)} height={y(low) - y(high)} rx={4} fill="var(--accent-soft)" />}
          <polyline points={line} fill="none" stroke="var(--text-soft)" strokeWidth={2} strokeLinejoin="round" />
          {values.map((v, i) => v !== null && (
            <circle
              key={i} cx={x(i)} cy={y(v)} r={i === at ? 6 : 4} stroke="var(--surface)" strokeWidth={2}
              fill={outside(v) ? (m.state === 'changed' ? 'var(--red-text)' : 'var(--amber-text)') : 'var(--accent)'}
            />
          ))}
        </svg>
      )}
      <div className="small muted">
        {low !== null && high !== null ? `Usual ${text(low)} to ${text(high)} ${unit}. ` : ''}{m.note[0].toUpperCase() + m.note.slice(1)}.
      </div>
    </div>
  );
}

export default function TrendsView({ added, onAdd, onOpen }: { added: { count: number }; onAdd: () => void; onOpen: (tripId: string) => void }) {
  const [part, setPart] = useState<'actual' | 'synthetic' | null>(null);
  const [units, setUnits] = useState<Units>('us');
  const [data, setData] = useState<Trends | null>(null);
  const [failed, setFailed] = useState('');

  useEffect(() => {
    let gone = false;
    getJSON<{ drives: number }>('/api/health')
      .then((d) => { if (!gone) setPart((now) => (added.count ? 'actual' : now ?? (d.drives ? 'actual' : 'synthetic'))); })
      .catch((why) => { if (!gone) setFailed(why.message); });
    return () => { gone = true; };
  }, [added]);

  useEffect(() => {
    if (!part) return;
    let gone = false;
    setData(null);
    setFailed('');
    getJSON<Trends>(`/api/trends?partition=${part}`).then((d) => { if (!gone) setData(d); }).catch((why) => { if (!gone) setFailed(why.message); });
    return () => { gone = true; };
  }, [part, added]);

  const sorted = useMemo(() => [...(data?.measures || [])].sort((a, b) => ORDER.indexOf(a.state) - ORDER.indexOf(b.state)), [data]);
  const titles = Object.fromEntries((data?.measures || []).map((m) => [m.id, m]));
  const learning = data?.has_data && data.measures.every((m) => m.state === 'learning');

  return (
    <div className="stack">
      <div className="page-header">
        <div>
          <h1>Drive after drive</h1>
          <p>Each reading under the same conditions, compared with this car's own past.</p>
        </div>
        <div className="gauge-controls-top">
          <div className="seg-control">
            <button className={part === 'actual' ? 'active' : ''} onClick={() => setPart('actual')}>My car</button>
            <button className={part === 'synthetic' ? 'active' : ''} onClick={() => setPart('synthetic')}>Simulated car</button>
          </div>
          <div className="seg-control">
            <button className={units === 'us' ? 'active' : ''} onClick={() => setUnits('us')}>°F / PSI</button>
            <button className={units === 'metric' ? 'active' : ''} onClick={() => setUnits('metric')}>°C / kPa</button>
          </div>
          <button className="btn btn-sm btn-primary" onClick={onAdd}><UploadCloud size={14} /> Add drives</button>
        </div>
      </div>

      {failed && <div className="banner banner-red">{failed}</div>}
      {!data && !failed && <div className="card muted">Going through the drives...</div>}
      {data && !data.has_data && (
        <div className="card stack" style={{ gap: 10 }}>
          <h3 style={{ margin: 0 }}>No drives of your own yet</h3>
          <p className="small muted" style={{ margin: 0 }}>
            Add the trip files the Edgetastic app wrote, several at once if you like. The first {data.fewest} drives teach the server what is usual for your car.
          </p>
        </div>
      )}

      {data?.has_data && (
        <>
          {data.findings.map((f) => (
            <div key={f.says} className="card finding">
              <h2>{f.says}</h2>
              <div className="finding-facts">
                <div><MapPin size={18} /><span><small>Where</small>{f.place}</span></div>
                <div><Wrench size={18} /><span><small>Look first at</small>{f.look}</span></div>
              </div>
              <div className="chip-row">
                {f.measures.map((id) => {
                  const m = titles[id];
                  const last = [...m.values].reverse().find((v) => v !== null) ?? null;
                  const usual = m.low === null || m.high === null ? null : (m.low + m.high) / 2;
                  const show = (v: number | null) => convertUnitValue(v, m.kind, units)?.toFixed(m.digits) ?? '--';
                  return (
                    <span key={id} className="badge badge-red">
                      {m.title}: {show(usual)} <ArrowRight size={12} /> {show(last)} {units === 'us' ? m.unit_us : m.unit_metric}
                    </span>
                  );
                })}
              </div>
            </div>
          ))}
          {data.findings.length === 0 && (
            <div className="banner banner-green">
              {learning ? `Still learning what is usual for this car. It takes ${data.fewest} drives with the same conditions in them.` : 'No reading has left its usual range for good.'}
            </div>
          )}
          {data.unexplained.length > 0 && <div className="banner banner-amber">Changed, with no known pattern behind it: {data.unexplained.join(', ')}.</div>}
          <div className="trend-grid">
            {sorted.map((m) => <Panel key={m.id} m={m} drives={data.drives} units={units} onOpen={onOpen} />)}
          </div>
          <p className="small muted">
            Green band: the usual range, learned from the car's first drives. Changed: the last three drives all lie outside it.
            These are hints where to look first, not a diagnosis. The patterns behind them are early and not proven yet.
          </p>
        </>
      )}
    </div>
  );
}
