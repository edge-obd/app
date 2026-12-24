import type { ReplayResponse, Trip } from '../types/replay';
import { nearestFrame, replayText } from '../replayDisplay';
import { useEffect, useMemo, useRef, useState } from 'react';
import { AlertTriangle, Pause, Play, UploadCloud } from 'lucide-react';
import { getJSON } from '../api';
import EdgeSilhouetteSVG, { SilhouetteSensor } from '../components/EdgeSilhouetteSVG';
import TelemetryGraphCard, { ReplayEvent, ReplayGraph } from '../components/TelemetryGraphCard';
import CorrelationMatrixCard from '../components/CorrelationMatrixCard';
import BalancedGrid from '../components/BalancedGrid';
import { convertUnitValue } from '../components/DualTrendChart';

interface ReplayViewProps {
  /** Goes up by one when a drive was added. */
  added: { count: number; tripId: string };
  onAdd: () => void;
}

const SCENARIO_LABELS: Record<string, string> = {
  normal_operation: 'Normal drive',
  gradual_coolant_loss: 'Slow coolant loss',
  thermostat_stuck_open: 'Thermostat stuck open',
  reduced_radiator_efficiency: 'Clogged radiator',
  boost_leak: 'Boost leak',
  transmission_slip: 'Transmission slip',
  intermittent_misfire: 'Misfires now and then',
  weak_battery: 'Weak battery',
  charging_deterioration: 'Weak charging',
  fuel_trim_drift: 'Engine runs lean',
  wheel_speed_dropout: 'Wheel sensor drops out',
  tire_pressure_loss: 'Tire losing air',
  worn_suspension: 'Worn suspension',
  increasing_vibration: 'Growing vibration',
};

const GRAPH_FILTERS: { id: string; label: string; graphIds?: string[] }[] = [
  { id: 'all', label: 'All 6 Graphs' },
  { id: 'cooling_thermal', label: 'Cooling & Outside', graphIds: ['cooling_thermal'] },
  { id: 'drive_load_boost', label: 'Speed, Load & Boost', graphIds: ['drive_load_boost'] },
  { id: 'fuel_hpfp_evap', label: 'HPFP, Fuel & EVAP', graphIds: ['fuel_hpfp_evap'] },
  { id: 'ignition_knock_rpm', label: 'RPM, Spark & Knock', graphIds: ['ignition_knock_rpm'] },
  { id: 'transmission_6f35', label: '6F35 & TCC Slip', graphIds: ['transmission_6f35'] },
  { id: 'electrical_chassis', label: 'Battery & Chassis', graphIds: ['electrical_chassis'] },
];

function formatLiveReading(id: string, val: number | null, units: 'us' | 'metric'): string {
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
  if (id === 'rpm') return `${Math.round(val)} RPM`;
  if (id === 'boost') {
    const v = units === 'us' ? val : val * 6.89476;
    return `${v >= 0 ? '+' : ''}${v.toFixed(units === 'us' ? 1 : 0)} ${units === 'us' ? 'PSI' : 'kPa'}`;
  }
  if (id === 'hpfp') {
    const v = units === 'us' ? val : val * 6.89476;
    return `${Math.round(v)} ${units === 'us' ? 'PSI' : 'kPa'}`;
  }
  if (id === 'o2_b1') return `${val >= 0 ? '+' : ''}${val.toFixed(1)}%`;
  if (id === 'knock') return `${val.toFixed(1)}° KR`;
  if (id === 'gear') return `Gear ${Math.round(val)}`;
  if (id === 'vpwr') return `${val.toFixed(2)} V`;
  if (id === 'cat') return `${Math.round(val)} mis`;
  if (id === 'tpms') return replayText(`${val.toFixed(1)} PSI`, units);
  if (id === 'wss') return replayText(`±${val.toFixed(1)} mph`, units);
  return String(val);
}

const fmtTime = (s: number) => {
  const m = Math.floor(s / 60);
  const sec = Math.floor(s % 60);
  return `${m}:${String(sec).padStart(2, '0')}`;
};

export default function ReplayView({ added, onAdd }: ReplayViewProps) {
  const [mode, setMode] = useState<'actual' | 'sample'>('sample');
  const [units, setUnits] = useState<'us' | 'metric'>('us');
  const [selectedTripId, setSelectedTripId] = useState<string>('');
  const [data, setData] = useState<ReplayResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [idx, setIdx] = useState(0);
  const [playing, setPlaying] = useState(false);
  const [speedMult, setSpeedMult] = useState<1 | 3 | 5>(1);
  const [graphFilter, setGraphFilter] = useState('all');
  const [selectedSensor, setSelectedSensor] = useState<SilhouetteSensor | null>(null);
  const graphsTopRef = useRef<HTMLDivElement | null>(null);

  const request = useRef(0);
  const loadReplay = (part: 'actual' | 'sample', tripId?: string) => {
    const id = ++request.current;
    setLoading(true);
    setPlaying(false);
    const apiPart = part === 'actual' ? 'actual' : 'synthetic';
    const q = tripId ? `&trip_id=${encodeURIComponent(tripId)}` : '';
    getJSON<ReplayResponse>(`/api/telemetry/replay?partition=${apiPart}${q}`)
      .then((res) => {
        if (id !== request.current) return;
        setData(res);
        setSelectedTripId(res?.trip?.trip_id || '');
        if (res?.has_data) {
          const statEv = (res.events || []).find((e: ReplayEvent) => e.id === 'thermostat_open');
          setIdx(statEv ? statEv.idx : 0);
          const firstSensor = (res.sensors || []).find((s: SilhouetteSensor) => s.id === 'ect') || res.sensors?.[0] || null;
          setSelectedSensor(firstSensor);
        } else {
          setIdx(0);
        }
      })
      .catch(() => { if (id === request.current) setData(null); })
      .finally(() => { if (id === request.current) setLoading(false); });
  };

  useEffect(() => {
    // Real drives first, if there are any
    getJSON<{ trips: Trip[] }>('/api/trips?partition=actual')
      .then((d) => {
        if (request.current) return;
        const initialMode = (d.trips || []).length > 0 ? 'actual' : 'sample';
        setMode(initialMode);
        loadReplay(initialMode);
      })
      .catch(() => { if (!request.current) loadReplay('sample'); });
  }, []);

  useEffect(() => {
    if (!added.count) return;
    setMode('actual');
    loadReplay('actual', added.tripId);
  }, [added]);

  const totalFrames = data?.times?.length || 0;

  useEffect(() => {
    if (!playing || totalFrames <= 1) return;
    const ms = speedMult === 5 ? 65 : speedMult === 3 ? 115 : 260;
    const timer = window.setInterval(() => {
      setIdx((prev) => {
        if (prev + 1 >= totalFrames) {
          setPlaying(false);
          return prev;
        }
        return prev + 1;
      });
    }, ms);
    return () => window.clearInterval(timer);
  }, [playing, totalFrames, speedMult]);

  const sensorValues = useMemo(() => {
    const out: Record<string, number | null> = {};
    if (!data?.sensor_series) return out;
    for (const key of Object.keys(data.sensor_series)) {
      const arr = data.sensor_series[key];
      out[key] = arr && arr[idx] !== undefined ? arr[idx] : null;
    }
    return out;
  }, [data, idx]);

  const nearbyEvent: ReplayEvent | null = useMemo(() => {
    if (!data?.events || !data?.times?.length) return null;
    const curT = data.times[idx] ?? 0;
    const hits = (data.events as ReplayEvent[]).filter((e) => Math.abs(e.t_s - curT) <= 18);
    if (!hits.length) return null;
    return hits.sort((a, b) => Math.abs(a.t_s - curT) - Math.abs(b.t_s - curT))[0];
  }, [data, idx]);

  const activeConditions = useMemo(() => {
    if (!data?.compound_conditions) return [];
    return (data.compound_conditions).filter(
      (c) => c.triggered && Array.isArray(c.active_indices) && c.active_indices.includes(idx)
    );
  }, [data, idx]);

  const sortedCompoundConditions = useMemo(() => {
    if (!data?.compound_conditions) return [];
    return [...(data.compound_conditions)].sort(
      (a, b) => Number(Boolean(b.triggered)) - Number(Boolean(a.triggered))
    );
  }, [data]);

  const events: ReplayEvent[] = data?.events || [];
  const activeFilterObj = GRAPH_FILTERS.find((f) => f.id === graphFilter);
  const graphs: ReplayGraph[] = (data?.graphs || []).filter((g: ReplayGraph) =>
    graphFilter === 'all' || !activeFilterObj?.graphIds || activeFilterObj.graphIds.includes(g.id)
  );
  const eff = data?.effectiveness;
  const corrs = data?.cross_correlations || [];
  const curTimeS = data?.times?.[idx] ?? 0;
  const maxTimeS = data?.times?.[Math.max(0, totalFrames - 1)] ?? 1;
  const curPhase = data?.phases?.[idx] || '--';
  const curSpeed = data?.speed_mph?.[idx];
  const curRpm = data?.rpm?.[idx];
  const curLoad = data?.load_pct?.[idx];
  const statOpen = data?.thermostat_open_s !== null && data?.thermostat_open_s !== undefined && curTimeS >= data.thermostat_open_s;

  const handleSelectSensor = (s: SilhouetteSensor) => {
    setSelectedSensor(s);
    setGraphFilter('all');
  };

  return (
    <div className="stack">
      {/* Top Header & Controls */}
      <div className="page-header">
        <div>
          <h1>One drive</h1>
          <p>One drive on one timeline: graphs, events, conditions and what moves together.</p>
        </div>
        <div className="gauge-controls-top">
          <div className="seg-control">
            <button className={units === 'us' ? 'active' : ''} onClick={() => setUnits('us')}>°F / PSI</button>
            <button className={units === 'metric' ? 'active' : ''} onClick={() => setUnits('metric')}>°C / kPa</button>
          </div>
          <button className="btn btn-sm btn-primary" onClick={onAdd}>
            <UploadCloud size={14} /> Add a drive
          </button>
        </div>
      </div>

      {/* Mode Switch & Trip Picker */}
      <div className="card" style={{ padding: 12 }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: 10 }}>
          <div className="seg-control">
            <button className={mode === 'actual' ? 'active' : ''} onClick={() => { setMode('actual'); loadReplay('actual'); }}>
              My drives ({data?.actual_trips?.length || 0})
            </button>
            <button className={mode === 'sample' ? 'active' : ''} onClick={() => { setMode('sample'); loadReplay('sample'); }}>
              Simulated drives
            </button>
          </div>

          {mode === 'sample' && (
            <select
              className="select"
              style={{ maxWidth: 320 }}
              value={selectedTripId}
              onChange={(e) => loadReplay('sample', e.target.value)}
            >
              {(data?.sample_trips || []).map((t) => (
                <option key={t.trip_id} value={t.trip_id}>
                  {SCENARIO_LABELS[t.scenario_label ?? ''] || t.scenario_label}
                </option>
              ))}
            </select>
          )}

          {mode === 'actual' && (data?.actual_trips || []).length > 0 && (
            <select
              className="select"
              style={{ maxWidth: 320 }}
              value={selectedTripId}
              onChange={(e) => loadReplay('actual', e.target.value)}
            >
              {(data?.actual_trips || []).map((t) => (
                <option key={t.trip_id} value={t.trip_id}>{t.source_filename || t.trip_id}</option>
              ))}
            </select>
          )}

          {mode === 'sample' && (
            <span className="badge badge-amber">Simulated</span>
          )}
        </div>
      </div>

      {loading && <div className="card muted">Loading telemetry replay...</div>}

      {!loading && !data?.has_data && (
        <div className="card stack" style={{ alignItems: 'flex-start', gap: 10 }}>
          <h3 style={{ margin: 0 }}>No drives of your own yet</h3>
          <p className="small muted" style={{ margin: 0 }}>
            Add a trip file from the Edgetastic app or a CSV saved by FORScan. Or look at a simulated drive first.
          </p>
          <div className="chip-row">
            <button className="btn btn-primary btn-sm" onClick={() => { setMode('sample'); loadReplay('sample'); }}>
              Open a simulated drive
            </button>
            <button className="btn btn-sm" onClick={onAdd}>
              <UploadCloud size={14} /> Add a drive
            </button>
          </div>
        </div>
      )}

      {!loading && data?.has_data && (
        <>
          {/* Sticky Master Time Slider & Event Jump Bar */}
          <div className="card replay-timeline-bar">
            <div className="replay-controls-row">
              <button className="btn btn-primary btn-sm" onClick={() => { if (idx >= totalFrames - 1) setIdx(0); setPlaying((p) => !p); }}>
                {playing ? <Pause size={14} /> : <Play size={14} />}
                {playing ? 'Pause' : 'Play'}
              </button>
              <button className="btn btn-sm" onClick={() => setSpeedMult((s) => (s === 1 ? 3 : s === 3 ? 5 : 1))}>
                {speedMult}x
              </button>
              <span className="badge badge-gray">{curPhase}</span>
              <span className="small mono">
                <strong>{fmtTime(curTimeS)}</strong> / {fmtTime(maxTimeS)}
              </span>
              <span className="small muted replay-live-meta">
                {curSpeed !== null && curSpeed !== undefined ? `${units === 'us' ? Math.round(curSpeed) + ' mph' : Math.round(curSpeed * 1.60934) + ' km/h'}` : '--'}
                {' · '}
                {curRpm !== null && curRpm !== undefined ? `${Math.round(curRpm)} RPM` : '--'}
                {' · '}
                {curLoad !== null && curLoad !== undefined ? `Load ${Math.round(curLoad)}%` : '--'}
              </span>
            </div>

            <div className="scrubber-wrap">
              <input
                type="range"
                min={0}
                max={maxTimeS} step="any"
                value={curTimeS}
                onChange={(e) => { setPlaying(false); setIdx(nearestFrame(data.times ?? [], Number(e.target.value))); }}
                className="replay-slider"
                aria-label="Master drive replay timeline slider"
              />
              {/* Event tick dots along slider */}
              <div className="scrubber-ticks" aria-hidden="true">
                {events.map((ev) => {
                  const pct = maxTimeS > 0 ? (ev.t_s / maxTimeS) * 100 : 0;
                  return (
                    <span
                      key={ev.id}
                      className={`scrubber-dot scrubber-${ev.kind}`}
                      style={{ left: `${pct}%` }}
                      title={`${ev.short_label} @ ${fmtTime(ev.t_s)}`}
                    />
                  );
                })}
              </div>
            </div>

            {events.length > 0 && (
              <div className="chip-row" style={{ gap: 6 }}>
                {events.map((ev) => (
                  <button
                    key={ev.id}
                    className={`event-chip event-${ev.kind} ${Math.abs(ev.idx - idx) <= 3 ? 'active' : ''}`}
                    onClick={() => { setPlaying(false); setIdx(ev.idx); }}
                  >
                    {ev.kind === 'alert' && <AlertTriangle size={11} />}
                    {ev.short_label} · {fmtTime(ev.t_s)}
                  </button>
                ))}
              </div>
            )}

            {nearbyEvent && (
              <div className={`banner ${nearbyEvent.kind === 'alert' ? 'banner-red' : nearbyEvent.kind === 'watch' ? 'banner-amber' : 'banner-green'}`} style={{ padding: '8px 12px' }}>
                <span className="small">
                  <strong>At {fmtTime(nearbyEvent.t_s)}: {nearbyEvent.label}{nearbyEvent.provenance === 'INFERRED' ? ' (estimated)' : ''}:</strong> {replayText(nearbyEvent.detail, units)}
                </span>
              </div>
            )}

            {activeConditions.length > 0 && (
              <div className="banner banner-red" style={{ padding: '8px 12px', flexDirection: 'column', alignItems: 'flex-start', gap: 4 }}>
                {activeConditions.map((c) => (
                  <span key={c.id} className="small">
                    <strong>Now, {c.area}:</strong> {c.title} ({replayText(c.peak_evidence, units)}). {c.conclusion}
                  </span>
                ))}
              </div>
            )}
          </div>

          {/* Main Hero Split: 2017 Edge Sensor Silhouette + Stacked Synchronized Graphs */}
          <div className="replay-split">
            <div className="stack" style={{ gap: 12 }}>
              <EdgeSilhouetteSVG
                sensors={data.sensors || []}
                sensorValues={sensorValues}
                units={units}
                selectedSensorId={selectedSensor?.id || null}
                onSelectSensor={handleSelectSensor}
                agsPct={sensorValues.ags ?? null}
                agsMeasured={Boolean(data.ags_measured)}
                fanPct={sensorValues.fan ?? null}
                statOpen={statOpen}
                playing={playing}
              />

              {selectedSensor && (
                <div className="card" style={{ marginTop: 0 }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', gap: 10, flexWrap: 'wrap' }}>
                    <div>
                      <small className="muted mono">{selectedSensor.pid}</small>
                      <h3 style={{ margin: '2px 0 4px', fontSize: 16 }}>{selectedSensor.label}</h3>
                      <p className="small" style={{ margin: '0 0 4px' }}><strong>Location:</strong> {selectedSensor.location_desc}</p>
                      <p className="small muted" style={{ margin: 0 }}>{replayText(selectedSensor.what_it_measures, units)}</p>
                    </div>
                  </div>
                </div>
              )}

              {/* Driving Style & Cooling Effectiveness Cards */}
              {eff && (
                <div className="card" style={{ marginTop: 0 }}>
                  <div className="card-title">
                    <span>Cooling Effectiveness &amp; Driving Style</span>
                    <span className="badge badge-gray">{eff.driving_style.style_label}</span>
                  </div>

                  {/* Driving Mix Bar */}
                  <div className="mix-bar" aria-label="Driving style breakdown">
                    <span style={{ width: `${eff.driving_style.warm_up_pct}%`, background: '#d97706' }} title={`Warm-up ${eff.driving_style.warm_up_pct}%`} />
                    <span style={{ width: `${eff.driving_style.city_pct}%`, background: '#2563eb' }} title={`City ${eff.driving_style.city_pct}%`} />
                    <span style={{ width: `${eff.driving_style.highway_pct}%`, background: '#0d9488' }} title={`Highway ${eff.driving_style.highway_pct}%`} />
                    <span style={{ width: `${eff.driving_style.idle_pct}%`, background: '#64748b' }} title={`Idle ${eff.driving_style.idle_pct}%`} />
                  </div>
                  <div className="small muted" style={{ display: 'flex', justifyContent: 'space-between', flexWrap: 'wrap', gap: 6, margin: '6px 0 12px' }}>
                    <span>Warm-Up {eff.driving_style.warm_up_pct}%</span>
                    <span>City {eff.driving_style.city_pct}%</span>
                    <span>Highway {eff.driving_style.highway_pct}%</span>
                    <span>Idle {eff.driving_style.idle_pct}%</span>
                    <span>Ambient {eff.driving_style.ambient_c === null ? '--' : units === 'us' ? `${Math.round((eff.driving_style.ambient_c * 9) / 5 + 32)}°F` : `${Math.round(eff.driving_style.ambient_c)}°C`}</span>
                  </div>

                  <div className="grid-2" style={{ gap: 10 }}>
                    <div className="eff-tile">
                      <small className="muted">Thermostat Crack Point</small>
                      <strong>
                        {eff.cooling.thermostat_detected && eff.cooling.thermostat_crack_temp_c !== null && eff.cooling.thermostat_open_s !== null
                          ? `${units === 'us' ? Math.round((eff.cooling.thermostat_crack_temp_c * 9) / 5 + 32) + '°F' : eff.cooling.thermostat_crack_temp_c + '°C'} @ ${fmtTime(eff.cooling.thermostat_open_s)}`
                          : 'Not Detected'}
                      </strong>
                      <span className="small muted">Target ~{units === 'us' ? Math.round((eff.cooling.expected_crack_temp_c * 9) / 5 + 32) + '°F' : eff.cooling.expected_crack_temp_c + '°C'}</span>
                    </div>
                    <div className="eff-tile">
                      <small className="muted">Thermal Rejection Score</small>
                      <strong>{eff.cooling.thermal_rejection_score_pct !== null ? `${eff.cooling.thermal_rejection_score_pct}%` : '--'}</strong>
                      <span className={`badge badge-${eff.cooling.rejection_tone}`}>{eff.cooling.rejection_status}</span>
                    </div>
                    <div className="eff-tile">
                      <small className="muted">Load-Normalized Warm-Up</small>
                      <strong>{eff.cooling.normalized_warmup_rate !== null ? `${convertUnitValue(eff.cooling.normalized_warmup_rate, 'temp_delta_c', units)?.toFixed(2)} ${units === 'us' ? 'Δ°F' : 'Δ°C'}/u` : '--'}</strong>
                      <span className={`badge badge-${eff.cooling.warmup_tone}`}>{eff.cooling.warmup_status}</span>
                    </div>
                    <div className="eff-tile">
                      <small className="muted">Max CHT – ECT Spread</small>
                      <strong>
                        {eff.cooling.cht_ect_max_spread_c !== null
                          ? `${units === 'us' ? (eff.cooling.cht_ect_max_spread_c * 9 / 5).toFixed(1) + 'Δ°F' : eff.cooling.cht_ect_max_spread_c + 'Δ°C'}`
                          : '--'}
                      </strong>
                      <span className={`badge badge-${eff.cooling.cht_tone}`}>{eff.cooling.cht_status}</span>
                    </div>
                  </div>
                  <p className="small muted" style={{ margin: '10px 0 0' }}>
                    <strong>Honesty note:</strong> {eff.cooling.honesty_note}
                  </p>
                </div>
              )}
            </div>

            {/* Right Column: Primary Stacked Synchronized Graphs */}
            <div ref={graphsTopRef} className="stack" style={{ gap: 12 }}>
              <div className="chip-row">
                {GRAPH_FILTERS.map((f) => (
                  <button key={f.id} className={`chip ${graphFilter === f.id ? 'active' : ''}`} onClick={() => setGraphFilter(f.id)}>
                    {f.label}
                  </button>
                ))}
              </div>

              {graphs.map((g) => (
                <TelemetryGraphCard
                  key={g.id}
                  graph={g}
                  times={data.times || []}
                  gapIndices={data.gap_indices}
                  events={events}
                  activeIdx={idx}
                  units={units}
                  highlighted={selectedSensor?.graph_id === g.id}
                  onScrub={(nextIdx) => { setPlaying(false); setIdx(nextIdx); }}
                />
              ))}
            </div>
          </div>

          {/* Compound Multi-Sensor Condition Diagnosis (8 Rules, 4×2 Balanced Grid) */}
          {sortedCompoundConditions.length > 0 && (
            <div className="card">
              <div className="card-title">
                <span>Compound Multi-Sensor Condition Diagnosis (8 Rules)</span>
                <span className={`badge ${sortedCompoundConditions.some((c) => c.triggered) ? 'badge-red' : 'badge-gray'}`}>
                  {sortedCompoundConditions.filter((c) => c.triggered).length} triggered · {sortedCompoundConditions.filter(c => c.status === 'insufficient_data').length} unmonitored
                </span>
              </div>
              <BalancedGrid preferredCols={2} gap={10}>
                {sortedCompoundConditions.map((c) => {
                  const isTrig = Boolean(c.triggered);
                  return (
                    <div
                      key={c.id}
                      className="eff-tile"
                      style={{
                        borderColor: isTrig ? '#dc2626' : undefined,
                        background: isTrig ? 'rgba(220, 38, 38, 0.05)' : undefined,
                      }}
                    >
                      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 6, flexWrap: 'wrap' }}>
                        <span className="small muted" style={{ fontWeight: 700 }}>{c.area}</span>
                        <span className={`badge ${isTrig ? 'badge-red' : c.status === 'clear' ? 'badge-green' : 'badge-gray'}`}>
                          {isTrig ? `Triggered · ${Number(c.duration_s.toFixed(1))}s` : c.status === 'clear' ? 'Clear' : 'Not Monitored'}
                        </span>
                      </div>
                      <strong style={{ fontSize: 13.5, marginTop: 2 }}>{c.title}</strong>
                      <span className="small mono muted" style={{ fontSize: 10.5 }}>{replayText(c.trigger_text, units)}</span>
                      <span className="small" style={{ color: isTrig ? '#dc2626' : 'var(--text-soft)', fontWeight: isTrig ? 600 : 400 }}>
                        {replayText(c.peak_evidence, units)}
                      </span>
                      {isTrig && <span className="small muted" style={{ lineHeight: 1.3 }}>{c.conclusion}</span>}
                      {isTrig && c.first_idx !== null && (
                        <div style={{ marginTop: 4 }}>
                          <button
                            type="button"
                            className="btn btn-sm"
                            style={{ borderColor: '#dc2626', color: '#dc2626' }}
                            onClick={() => {
                              setPlaying(false);
                              setIdx(c.first_idx ?? 0);
                              setGraphFilter(c.graph_id);
                              graphsTopRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
                            }}
                          >
                            Jump to {fmtTime(c.first_t_s ?? 0)} →
                          </button>
                        </div>
                      )}
                    </div>
                  );
                })}
              </BalancedGrid>
            </div>
          )}

          {/* Derived Critical Engineering Signals (Calculated From Multiple Sensors) */}
          {(data.derived_signals || []).length > 0 && (
            <div className="card">
              <div className="card-title">
                <span>Derived Critical Signals (Calculated From Multiple Sensors)</span>
                <span className="derived-pill">DERIVED</span>
              </div>
              <BalancedGrid preferredCols={3} gap={10}>
                {(data.derived_signals || []).map((ds) => {
                  const rawNow = ds.values && ds.values[idx] !== undefined ? ds.values[idx] : null;
                  const valNow = convertUnitValue(rawNow, ds.kind, units);
                  const unitLbl = units === 'us' ? ds.unit_us : ds.unit_metric;
                  const fmtVal =
                    valNow === null || !Number.isFinite(valNow)
                      ? '--'
                      : ds.kind === 'temp_delta_c'
                      ? `${valNow >= 0 ? '+' : ''}${Math.round(valNow)} ${unitLbl}`
                      : ds.kind === 'psi'
                      ? `${valNow.toFixed(units === 'us' ? 1 : 0)} ${unitLbl}`
                      : `${valNow.toFixed(1)} ${unitLbl}`;
                  return (
                    <button
                      key={ds.id}
                      type="button"
                      className="eff-tile"
                      style={{ textAlign: 'left', cursor: 'pointer' }}
                      onClick={() => {
                        setGraphFilter(ds.graph_id);
                        graphsTopRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' });
                      }}
                    >
                      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 6 }}>
                        <span className="small mono muted" style={{ fontSize: 10 }}>{ds.formula}</span>
                        <span className={`badge badge-${ds.tone}`}>{ds.status}</span>
                      </div>
                      <strong style={{ fontSize: 17, fontVariantNumeric: 'tabular-nums', marginTop: 2 }}>{fmtVal}</strong>
                      <div style={{ fontSize: 12.5, fontWeight: 700, color: 'var(--text)' }}>{ds.title}</div>
                      <span className="small muted" style={{ fontSize: 11 }}>{replayText(ds.threshold_label, units)}</span>
                      <span className="small muted" style={{ marginTop: 2, lineHeight: 1.3 }}>{ds.why}</span>
                    </button>
                  );
                })}
              </BalancedGrid>
            </div>
          )}

          {/* Live 20-Sensor Readout Matrix */}
          <div className="card">
            <div className="card-title">
              <span>Live 20-Sensor Matrix (Tap Any Sensor to Focus)</span>
              <span className="small muted">2017 Edge 2.0L · Bank 1 only</span>
            </div>
            <BalancedGrid preferredCols={3} gap={10}>
              {(data.sensors || []).map((s: SilhouetteSensor) => {
                const isSel = selectedSensor?.id === s.id;
                const valTxt = formatLiveReading(s.id, sensorValues[s.id] ?? null, units);
                return (
                  <button
                    key={s.id}
                    type="button"
                    className={`eff-tile ${isSel ? 'tile-active' : ''}`}
                    style={{
                      textAlign: 'left',
                      cursor: 'pointer',
                      borderColor: isSel ? 'var(--accent)' : undefined,
                      boxShadow: isSel ? '0 0 0 2px rgba(13,148,136,0.18)' : undefined,
                    }}
                    onClick={() => handleSelectSensor(s)}
                  >
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 6 }}>
                      <small className="muted" style={{ fontWeight: 700 }}>{s.short}</small>
                      <span className="small mono muted" style={{ fontSize: 10 }}>{s.pid.split(' / ')[0]}</span>
                    </div>
                    <strong style={{ fontSize: 16, fontVariantNumeric: 'tabular-nums' }}>{valTxt}</strong>
                    <span className="small muted" style={{ lineHeight: 1.25 }}>{s.label}</span>
                  </button>
                );
              })}
            </BalancedGrid>
          </div>

          {/* Honest Non-Sensorized Physical Checks */}
          {(data.non_sensorized_checks || []).length > 0 && (
            <div className="card">
              <div className="card-title">
                <span>No Factory OBD Sensor on 2017 2.0L EcoBoost: Physical Checks</span>
                <span className="badge badge-gray">Honest Coverage</span>
              </div>
              <BalancedGrid preferredCols={3} gap={10}>
                {(data.non_sensorized_checks || []).map((chk) => (
                  <div key={chk.id} className="eff-tile">
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 6 }}>
                      <strong style={{ fontSize: 13 }}>{chk.title}</strong>
                      <span className="badge badge-amber">{chk.status}</span>
                    </div>
                    <span className="small muted" style={{ marginTop: 3 }}>{chk.why}</span>
                  </div>
                ))}
              </BalancedGrid>
            </div>
          )}

          {/* Cross-Correlation Matrix */}
          <div className="card">
            <div className="card-title">
              <span>Cross-Correlation Checks (2.0L EcoBoost)</span>
            </div>
            <BalancedGrid preferredCols={3} gap={12}>
              {corrs.map((c) => (
                <div key={c.id} className="eff-tile">
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 6 }}>
                    <span className="small muted" style={{ fontWeight: 700 }}>{c.linked_fault}</span>
                    <span className={`badge badge-${c.tone}`}>{c.status}</span>
                  </div>
                  <strong style={{ fontSize: 13.5, marginTop: 2 }}>{c.pair}</strong>
                  <div className="small mono" style={{ color: 'var(--accent-text)' }}>
                    Pearson r = {c.r_value !== null && c.r_value !== undefined ? c.r_value.toFixed(2) : 'n/a'}
                  </div>
                  <span className="small muted">{replayText(c.explanation, units)}</span>
                </div>
              ))}
            </BalancedGrid>
          </div>

          <CorrelationMatrixCard
            tripId={selectedTripId || undefined}
            partition={mode === 'actual' ? 'actual' : 'synthetic'}
            units={units}
          />
        </>
      )}
    </div>
  );
}
