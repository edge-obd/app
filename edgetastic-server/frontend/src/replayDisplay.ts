import type { DualChannel } from './components/DualTrendChart';

export function convertUnitValue(val: number | null | undefined, kind: DualChannel['kind'], units: 'us' | 'metric'): number | null {
  if (val === null || val === undefined || !Number.isFinite(val)) return null;
  if (kind === 'temp_c') return units === 'us' ? (val * 9) / 5 + 32 : val;
  if (kind === 'temp_delta_c') return units === 'us' ? (val * 9) / 5 : val;
  if (kind === 'psi') return units === 'us' ? val : val * 6.89476;
  if (kind === 'mph') return units === 'us' ? val : val * 1.60934;
  return val;
}

/** Format canonical measurement tokens in API prose without changing the stored evidence. */
export function replayText(text: string, units: 'us' | 'metric'): string {
  return text.replace(/([+-]?\d+(?:\.\d+)?)\s*(Δ°C|°C|PSI|mph)\b/g, (original, raw: string, token: string) => {
    const kind = token === 'Δ°C' ? 'temp_delta_c' : token === '°C' ? 'temp_c' : token === 'PSI' ? 'psi' : 'mph';
    const value = convertUnitValue(Number(raw), kind, units);
    if (value === null || (token === 'PSI' || token === 'mph') && units === 'us') return original;
    if (token.endsWith('°C') && units === 'metric') return original;
    const labels: Record<string, string> = { 'Δ°C': 'Δ°F', '°C': '°F', PSI: ' kPa', mph: ' km/h' };
    return (raw.startsWith('+') ? '+' : '') + Number(value.toFixed(1)) + labels[token];
  });
}

export function nearestFrame(times: number[], seconds: number): number {
  let lo = 0, hi = times.length - 1;
  while (lo < hi) {
    const mid = Math.floor((lo + hi) / 2);
    if (times[mid] < seconds) lo = mid + 1;
    else hi = mid;
  }
  return lo > 0 && seconds - times[lo - 1] < times[lo] - seconds ? lo - 1 : lo;
}
