import type { BaselineRow, LongitudinalResponse } from '../types/replay';
import { convertUnitValue } from '../replayDisplay';
import { useEffect, useMemo, useState } from 'react';
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  GitCompare,
  Info,
  RefreshCw,
} from 'lucide-react';
import { getJSON } from '../api';

export interface CorrelationMatrixCardProps {
  tripId?: string;
  partition: 'actual' | 'synthetic';
  units: 'us' | 'metric';
}

interface ActiveCell {
  row: number;
  col: number;
}

function formatNumber(val: number, decimals = 1): string {
  return Number.isInteger(val) && decimals === 0
    ? String(val)
    : val.toFixed(decimals);
}

function formatValue(
  val: number | null | undefined,
  kind: BaselineRow['kind'],
  units: 'us' | 'metric'
): string {
  if (val === null || val === undefined || Number.isNaN(val)) return '--';
  if (kind === 'temp_delta_c') {
    return `${formatNumber(convertUnitValue(val, kind, units)!, 1)} ${units === 'us' ? 'Δ°F' : 'Δ°C'}`;
  }
  if (kind === 'temp_c') {
    const converted = units === 'us' ? (val * 9) / 5 + 32 : val;
    return `${formatNumber(converted, 1)} ${units === 'us' ? '°F' : '°C'}`;
  }
  if (kind === 'psi') {
    const converted = units === 'metric' ? val * 6.89476 : val;
    return `${formatNumber(converted, 1)} ${units === 'metric' ? 'kPa' : 'PSI'}`;
  }
  const decimals = Math.abs(val) >= 100 || Number.isInteger(val) ? 0 : 1;
  return formatNumber(val, decimals);
}

function formatDelta(row: BaselineRow, units: 'us' | 'metric'): string {
  if (row.delta_val !== null && row.delta_val !== undefined && !Number.isNaN(row.delta_val)) {
    if (row.kind === 'temp_c' || row.kind === 'temp_delta_c') {
      const converted = units === 'us' ? (row.delta_val * 9) / 5 : row.delta_val;
      const sign = converted > 0 ? '+' : '';
      return `${sign}${formatNumber(converted, 1)} ${units === 'us' ? 'Δ°F' : 'Δ°C'}`;
    }
    if (row.kind === 'psi') {
      const converted = units === 'metric' ? row.delta_val * 6.89476 : row.delta_val;
      const sign = converted > 0 ? '+' : '';
      return `${sign}${formatNumber(converted, 1)} ${units === 'metric' ? 'kPa' : 'PSI'}`;
    }
  }
  if (row.delta_text && row.delta_text.trim()) return row.delta_text;
  if (row.delta_val !== null && row.delta_val !== undefined && !Number.isNaN(row.delta_val)) {
    const sign = row.delta_val > 0 ? '+' : '';
    const decimals = Math.abs(row.delta_val) >= 100 || Number.isInteger(row.delta_val) ? 0 : 1;
    return `${sign}${formatNumber(row.delta_val, decimals)}`;
  }
  return '--';
}

function getStatusBadge(status: string): { className: string; label: string } {
  const s = (status || '').trim().toLowerCase();
  if (s === 'normal' || s === 'ok' || s === 'good' || s === 'healthy') {
    return { className: 'badge badge-green', label: 'Normal' };
  }
  if (s === 'watch' || s === 'monitor' || s === 'caution' || s === 'warning') {
    return { className: 'badge badge-amber', label: 'Watch' };
  }
  if (s === 'alert' || s === 'urgent' || s === 'high' || s === 'investigate' || s === 'stop') {
    return { className: 'badge badge-red', label: 'Alert' };
  }
  if (s === 'no baseline' || s === 'no_baseline' || s === 'none' || s === '') {
    return { className: 'badge badge-gray', label: 'No Baseline' };
  }
  return { className: 'badge badge-gray', label: status };
}

function getCorrelationStrength(r: number): 'Strong' | 'Moderate' | 'Weak' {
  const absR = Math.abs(r);
  if (absR >= 0.7) return 'Strong';
  if (absR >= 0.4) return 'Moderate';
  return 'Weak';
}

function getCellStyle(r: number | null, isDiagonal: boolean): {
  background: string;
  color: string;
} {
  if (isDiagonal) {
    return {
      background: 'var(--surface-alt)',
      color: 'var(--text-soft)',
    };
  }
  if (r === null || Number.isNaN(r)) {
    return {
      background: 'var(--surface-alt)',
      color: 'var(--text-soft)',
    };
  }
  const absR = Math.min(1, Math.abs(r));
  if (absR < 0.01) {
    return {
      background: 'var(--surface)',
      color: 'var(--text-soft)',
    };
  }
  const alpha = Math.min(0.88, Math.max(0.08, absR * 0.85));
  if (r > 0) {
    return {
      background: `rgba(13, 148, 136, ${alpha.toFixed(3)})`,
      color: absR >= 0.52 ? '#ffffff' : 'var(--text)',
    };
  }
  return {
    background: `rgba(217, 119, 6, ${alpha.toFixed(3)})`,
    color: absR >= 0.52 ? '#ffffff' : 'var(--text)',
  };
}

function formatR(r: number | null | undefined): string {
  if (r === null || r === undefined || Number.isNaN(r)) return '--';
  const sign = r > 0 ? '+' : '';
  return `${sign}${r.toFixed(2)}`;
}

export default function CorrelationMatrixCard({
  tripId,
  partition,
  units,
}: CorrelationMatrixCardProps) {
  const [data, setData] = useState<LongitudinalResponse | null>(null);
  const [loading, setLoading] = useState<boolean>(true);
  const [error, setError] = useState<string | null>(null);
  const [reloadNonce, setReloadNonce] = useState<number>(0);
  const [selectedCell, setSelectedCell] = useState<ActiveCell | null>(null);
  const [hoveredCell, setHoveredCell] = useState<ActiveCell | null>(null);

  useEffect(() => {
    let ignore = false;
    setLoading(true);
    setError(null);
    const url = `/api/telemetry/longitudinal?partition=${partition}${
      tripId ? `&trip_id=${encodeURIComponent(tripId)}` : ''
    }`;

    getJSON<LongitudinalResponse>(url)
      .then((res) => {
        if (ignore) return;
        setData(res);
        setSelectedCell(null);
        setHoveredCell(null);
      })
      .catch((err: unknown) => {
        if (ignore) return;
        setError(err instanceof Error ? err.message : 'Unable to load longitudinal analysis.');
      })
      .finally(() => {
        if (!ignore) setLoading(false);
      });

    return () => {
      ignore = true;
    };
  }, [partition, tripId, reloadNonce]);

  const defaultStrongestCell = useMemo<ActiveCell | null>(() => {
    const matrix = data?.correlation_matrix?.matrix;
    if (!matrix || matrix.length < 2) return null;
    let best: { row: number; col: number; absR: number } | null = null;
    for (let i = 0; i < matrix.length; i += 1) {
      const row = matrix[i];
      if (!row) continue;
      for (let j = i + 1; j < row.length; j += 1) {
        const val = row[j];
        if (val === null || val === undefined || Number.isNaN(val)) continue;
        const absR = Math.abs(val);
        if (!best || absR > best.absR) {
          best = { row: i, col: j, absR };
        }
      }
    }
    return best ? { row: best.row, col: best.col } : { row: 0, col: 1 };
  }, [data]);

  if (loading) {
    return (
      <section className="card" aria-busy="true" aria-label="Longitudinal Telemetry Analysis">
        <div className="card-title" style={{ marginBottom: 6 }}>
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            <GitCompare size={17} aria-hidden="true" />
            Trip vs. Baseline &amp; Cross-Correlations
          </span>
        </div>
        <p className="small muted" style={{ margin: 0 }}>
          Loading baseline comparison and channel correlations…
        </p>
      </section>
    );
  }

  if (error) {
    return (
      <section className="card" aria-label="Longitudinal Telemetry Analysis">
        <div className="card-title" style={{ marginBottom: 8 }}>
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            <AlertTriangle size={17} aria-hidden="true" />
            Trip vs. Baseline &amp; Cross-Correlations
          </span>
          <button
            type="button"
            className="btn btn-sm"
            onClick={() => setReloadNonce((n) => n + 1)}
          >
            <RefreshCw size={13} aria-hidden="true" />
            Retry
          </button>
        </div>
        <p className="small muted" style={{ margin: 0 }}>
          Could not load longitudinal telemetry: {error}
        </p>
      </section>
    );
  }

  if (!data?.has_data) {
    return (
      <section className="card" aria-label="Longitudinal Telemetry Analysis">
        <div className="card-title" style={{ marginBottom: 6 }}>
          <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
            <GitCompare size={17} aria-hidden="true" />
            Trip vs. Baseline &amp; Cross-Correlations
          </span>
        </div>
        <p className="small muted" style={{ margin: 0 }}>
          No longitudinal telemetry data is available for this {partition === 'synthetic' ? 'synthetic' : 'actual'} partition yet.
        </p>
      </section>
    );
  }

  const { baseline_comparison, correlation_matrix } = data;
  const channels = correlation_matrix?.channels ?? [];
  const matrix = correlation_matrix?.matrix ?? [];
  const insights = (correlation_matrix?.top_insights ?? []).slice(0, 3);

  const activeCell = hoveredCell ?? selectedCell ?? defaultStrongestCell;
  const activeRowCh = activeCell ? channels[activeCell.row] : undefined;
  const activeColCh = activeCell ? channels[activeCell.col] : undefined;
  const activeVal =
    activeCell && matrix[activeCell.row]
      ? matrix[activeCell.row][activeCell.col] ?? null
      : null;
  const activeIsDiagonal = activeCell ? activeCell.row === activeCell.col : false;

  const gridTemplate = `minmax(112px, auto) repeat(${Math.max(1, channels.length)}, minmax(50px, 1fr))`;

  return (
    <section className="card" aria-label="Trip vs. Baseline and Cross-Correlation Matrix">
      <div className="card-title" style={{ flexWrap: 'wrap', marginBottom: 14 }}>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 8 }}>
          <GitCompare size={17} aria-hidden="true" style={{ color: 'var(--accent-text)' }} />
          Trip vs. Baseline Comparison
        </span>
        {baseline_comparison?.has_baseline && baseline_comparison.baseline_label ? (
          <span className="badge badge-gray">{baseline_comparison.baseline_label}</span>
        ) : (
          <span className="badge badge-gray">No Baseline</span>
        )}
      </div>

      {/* Section A: Trip vs. Baseline */}
      {!baseline_comparison?.has_baseline ? (
        <div
          role="status"
          style={{
            display: 'flex',
            alignItems: 'flex-start',
            gap: 10,
            padding: '12px 14px',
            borderRadius: 10,
            border: '1px solid var(--border)',
            background: 'var(--surface-alt)',
            color: 'var(--text)',
            marginBottom: 16,
          }}
        >
          <Info size={16} aria-hidden="true" style={{ color: 'var(--text-soft)', flexShrink: 0, marginTop: 2 }} />
          <div className="small" style={{ lineHeight: 1.45 }}>
            {baseline_comparison?.message || 'A healthy baseline has not been established for this partition yet.'}
          </div>
        </div>
      ) : null}

      {baseline_comparison?.rows && baseline_comparison.rows.length > 0 ? (
        <div style={{ overflowX: 'auto', WebkitOverflowScrolling: 'touch', marginBottom: 22 }}>
          <table
            style={{
              width: '100%',
              minWidth: 620,
              borderCollapse: 'collapse',
              fontSize: 13,
            }}
          >
            <thead>
              <tr
                style={{
                  borderBottom: '1px solid var(--border)',
                  textAlign: 'left',
                  color: 'var(--text-soft)',
                  fontSize: 11.5,
                  textTransform: 'uppercase',
                  letterSpacing: '0.03em',
                }}
              >
                <th style={{ padding: '8px 10px 8px 0', fontWeight: 700 }}>Metric</th>
                <th style={{ padding: '8px 10px', fontWeight: 700, whiteSpace: 'nowrap' }}>Current</th>
                <th style={{ padding: '8px 10px', fontWeight: 700, whiteSpace: 'nowrap' }}>Baseline</th>
                <th style={{ padding: '8px 10px', fontWeight: 700, whiteSpace: 'nowrap' }}>Delta</th>
                <th style={{ padding: '8px 10px', fontWeight: 700, whiteSpace: 'nowrap' }}>Status</th>
                <th style={{ padding: '8px 0 8px 10px', fontWeight: 700 }}>Plain Meaning</th>
              </tr>
            </thead>
            <tbody>
              {baseline_comparison.rows.map((row) => {
                const badge = getStatusBadge(row.status);
                return (
                  <tr key={row.id} style={{ borderBottom: '1px solid var(--border)' }}>
                    <td style={{ padding: '10px 10px 10px 0', fontWeight: 600, color: 'var(--text)' }}>
                      {row.label}
                    </td>
                    <td className="mono" style={{ padding: '10px', whiteSpace: 'nowrap' }}>
                      {formatValue(row.current_val, row.kind, units)}
                    </td>
                    <td className="mono muted" style={{ padding: '10px', whiteSpace: 'nowrap' }}>
                      {formatValue(row.baseline_val, row.kind, units)}
                    </td>
                    <td className="mono" style={{ padding: '10px', whiteSpace: 'nowrap' }}>
                      {formatDelta(row, units)}
                    </td>
                    <td style={{ padding: '10px', whiteSpace: 'nowrap' }}>
                      <span className={badge.className}>
                        {badge.label === 'Normal' ? (
                          <CheckCircle2 size={12} aria-hidden="true" />
                        ) : badge.label === 'Watch' || badge.label === 'Alert' ? (
                          <AlertTriangle size={12} aria-hidden="true" />
                        ) : null}
                        {badge.label}
                      </span>
                    </td>
                    <td className="small muted" style={{ padding: '10px 0 10px 10px', lineHeight: 1.4 }}>
                      {row.plain_meaning}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      ) : null}

      {/* Section B: Interactive N×N Cross-Correlation Heatmap */}
      <div
        style={{
          borderTop: '1px solid var(--border)',
          paddingTop: 18,
        }}
      >
        <div
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            flexWrap: 'wrap',
            gap: 10,
            marginBottom: 12,
          }}
        >
          <span
            style={{
              display: 'inline-flex',
              alignItems: 'center',
              gap: 8,
              fontSize: 15,
              fontWeight: 700,
              color: 'var(--text)',
            }}
          >
            <Activity size={17} aria-hidden="true" style={{ color: 'var(--accent-text)' }} />
            Cross-Correlation Heatmap
          </span>
          <div
            className="small muted"
            style={{ display: 'inline-flex', alignItems: 'center', gap: 12, flexWrap: 'wrap' }}
            aria-label="Correlation color scale"
          >
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
              <span
                style={{
                  width: 12,
                  height: 12,
                  borderRadius: 3,
                  background: 'rgba(217, 119, 6, 0.78)',
                  display: 'inline-block',
                }}
              />
              −1.0 Opposite
            </span>
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
              <span
                style={{
                  width: 12,
                  height: 12,
                  borderRadius: 3,
                  background: 'var(--surface-alt)',
                  border: '1px solid var(--border)',
                  display: 'inline-block',
                }}
              />
              0.0 Neutral
            </span>
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
              <span
                style={{
                  width: 12,
                  height: 12,
                  borderRadius: 3,
                  background: 'rgba(13, 148, 136, 0.78)',
                  display: 'inline-block',
                }}
              />
              +1.0 Together
            </span>
          </div>
        </div>

        {channels.length === 0 ? (
          <p className="small muted" style={{ margin: 0 }}>
            Not enough concurrent channels to build a correlation matrix.
          </p>
        ) : (
          <>
            <div style={{ overflowX: 'auto', WebkitOverflowScrolling: 'touch', paddingBottom: 4 }}>
              <div
                role="grid"
                aria-label="Channel correlation matrix"
                style={{
                  display: 'grid',
                  gridTemplateColumns: gridTemplate,
                  gap: 4,
                  minWidth: Math.max(460, 116 + channels.length * 56),
                  alignItems: 'stretch',
                }}
                onMouseLeave={() => setHoveredCell(null)}
              >
                {/* Top-left corner cell */}
                <div
                  role="columnheader"
                  style={{
                    fontSize: 11,
                    fontWeight: 600,
                    color: 'var(--text-soft)',
                    display: 'flex',
                    alignItems: 'flex-end',
                    padding: '4px 6px',
                  }}
                >
                  Channel
                </div>

                {/* Column headers */}
                {channels.map((ch) => (
                  <div
                    key={`col-${ch.id}`}
                    role="columnheader"
                    title={ch.label}
                    style={{
                      fontSize: 11,
                      fontWeight: 600,
                      color: 'var(--text-soft)',
                      textAlign: 'center',
                      padding: '4px 3px',
                      lineHeight: 1.2,
                      display: 'flex',
                      alignItems: 'flex-end',
                      justifyContent: 'center',
                      wordBreak: 'break-word',
                    }}
                  >
                    {ch.label}
                  </div>
                ))}

                {/* Matrix rows */}
                {channels.map((rowCh, rowIdx) => (
                  <div key={`row-wrap-${rowCh.id}`} role="row" style={{ display: 'contents' }}>
                    <div
                      role="rowheader"
                      title={rowCh.label}
                      style={{
                        fontSize: 11.5,
                        fontWeight: 600,
                        color: 'var(--text)',
                        display: 'flex',
                        alignItems: 'center',
                        padding: '6px 8px 6px 2px',
                        lineHeight: 1.25,
                      }}
                    >
                      {rowCh.label}
                    </div>
                    {channels.map((colCh, colIdx) => {
                      const val = matrix[rowIdx]?.[colIdx] ?? null;
                      const isDiagonal = rowIdx === colIdx;
                      const isActive =
                        activeCell?.row === rowIdx && activeCell?.col === colIdx;
                      const isSelected =
                        selectedCell?.row === rowIdx && selectedCell?.col === colIdx;
                      const cellStyle = getCellStyle(val, isDiagonal);
                      const displayVal = isDiagonal ? '1.00' : formatR(val);
                      const ariaText = isDiagonal
                        ? `${rowCh.label} self-correlation: 1.00`
                        : val === null
                        ? `${rowCh.label} vs ${colCh.label}: insufficient data`
                        : `${rowCh.label} vs ${colCh.label}: r equals ${formatR(val)}, ${getCorrelationStrength(val)}`;

                      return (
                        <button
                          key={`cell-${rowCh.id}-${colCh.id}`}
                          type="button"
                          role="gridcell"
                          aria-label={ariaText}
                          aria-pressed={isSelected}
                          onMouseEnter={() => setHoveredCell({ row: rowIdx, col: colIdx })}
                          onFocus={() => setHoveredCell({ row: rowIdx, col: colIdx })}
                          onBlur={() => setHoveredCell(null)}
                          onClick={() => setSelectedCell({ row: rowIdx, col: colIdx })}
                          className="mono"
                          style={{
                            border: isActive
                              ? '2px solid var(--text)'
                              : '1px solid var(--border)',
                            borderRadius: 6,
                            background: cellStyle.background,
                            color: cellStyle.color,
                            fontSize: 11.5,
                            fontWeight: isActive || (val !== null && Math.abs(val) >= 0.4 && !isDiagonal) ? 700 : 500,
                            padding: '9px 4px',
                            minHeight: 36,
                            cursor: 'pointer',
                            textAlign: 'center',
                            transition: 'transform 0.1s ease, border-color 0.1s ease',
                            transform: isActive ? 'scale(1.02)' : 'none',
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                          }}
                        >
                          {displayVal}
                        </button>
                      );
                    })}
                  </div>
                ))}
              </div>
            </div>

            {/* Active Cell Plain-English Readout Banner */}
            <div
              role="status"
              aria-live="polite"
              style={{
                marginTop: 12,
                padding: '11px 14px',
                borderRadius: 10,
                border: '1px solid var(--border)',
                background: 'var(--surface-alt)',
                display: 'flex',
                alignItems: 'center',
                justifyContent: 'space-between',
                flexWrap: 'wrap',
                gap: 8,
              }}
            >
              {activeRowCh && activeColCh ? (
                <>
                  <div className="small" style={{ color: 'var(--text)' }}>
                    <strong>{activeRowCh.label}</strong>
                    <span className="muted"> vs. </span>
                    <strong>{activeColCh.label}</strong>
                    <span className="muted">: </span>
                    {activeIsDiagonal ? (
                      <span>Same channel (always moves 1:1 with itself).</span>
                    ) : activeVal === null ? (
                      <span>Not enough overlapping samples to compute correlation.</span>
                    ) : (
                      <span>
                        <strong>{getCorrelationStrength(activeVal)}</strong>{' '}
                        {activeVal > 0.15
                          ? 'positive link (they tend to rise and fall together).'
                          : activeVal < -0.15
                          ? 'negative link (as one rises, the other tends to drop).'
                          : 'little to no linear link.'}
                      </span>
                    )}
                  </div>
                  <span
                    className={
                      activeIsDiagonal || activeVal === null
                        ? 'badge badge-gray mono'
                        : activeVal >= 0.4
                        ? 'badge mono'
                        : activeVal <= -0.4
                        ? 'badge badge-amber mono'
                        : 'badge badge-gray mono'
                    }
                    style={
                      !activeIsDiagonal && activeVal !== null && activeVal >= 0.4
                        ? {
                            background: 'rgba(13, 148, 136, 0.16)',
                            color: 'var(--accent-text)',
                            borderColor: 'rgba(13, 148, 136, 0.35)',
                          }
                        : undefined
                    }
                  >
                    r = {activeIsDiagonal ? '1.00' : formatR(activeVal)}
                    {!activeIsDiagonal && activeVal !== null
                      ? ` · ${getCorrelationStrength(activeVal)}`
                      : ''}
                  </span>
                </>
              ) : (
                <span className="small muted">
                  Hover or tap any heatmap cell to inspect the channel pair correlation.
                </span>
              )}
            </div>

            {/* Top Insights Tiles */}
            {insights.length > 0 ? (
              <div
                style={{
                  marginTop: 14,
                  display: 'grid',
                  gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))',
                  gap: 10,
                }}
              >
                {insights.map((insight, idx) => {
                  const isPos = insight.r_value >= 0;
                  return (
                    <div
                      key={`${insight.pair}-${idx}`}
                      style={{
                        border: '1px solid var(--border)',
                        borderRadius: 10,
                        padding: '11px 13px',
                        background: isPos
                          ? 'rgba(13, 148, 136, 0.06)'
                          : 'rgba(217, 119, 6, 0.07)',
                        display: 'flex',
                        flexDirection: 'column',
                        gap: 5,
                      }}
                    >
                      <div
                        style={{
                          display: 'flex',
                          alignItems: 'center',
                          justifyContent: 'space-between',
                          gap: 8,
                        }}
                      >
                        <strong style={{ fontSize: 12.5, color: 'var(--text)' }}>
                          {insight.pair}
                        </strong>
                        <span
                          className="mono"
                          style={{
                            fontSize: 11.5,
                            fontWeight: 700,
                            padding: '2px 7px',
                            borderRadius: 999,
                            whiteSpace: 'nowrap',
                            background: isPos
                              ? 'rgba(13, 148, 136, 0.16)'
                              : 'rgba(217, 119, 6, 0.18)',
                            color: isPos ? 'var(--accent-text)' : 'var(--amber-text)',
                          }}
                        >
                          r = {formatR(insight.r_value)}
                        </span>
                      </div>
                      <span
                        className="small"
                        style={{
                          fontWeight: 600,
                          color: isPos ? 'var(--accent-text)' : 'var(--amber-text)',
                          fontSize: 11.5,
                        }}
                      >
                        {insight.direction} · {getCorrelationStrength(insight.r_value)}
                      </span>
                      <p className="small muted" style={{ margin: 0, lineHeight: 1.4 }}>
                        {insight.meaning}
                      </p>
                    </div>
                  );
                })}
              </div>
            ) : null}
          </>
        )}
      </div>
    </section>
  );
}
