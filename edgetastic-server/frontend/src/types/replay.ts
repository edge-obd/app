import type { SilhouetteSensor } from '../components/EdgeSilhouetteSVG';
import type { ReplayEvent, ReplayGraph } from '../components/TelemetryGraphCard';

export interface Trip {
  trip_id: string;
  source_filename: string;
  scenario_label: string | null;
}

type Values = (number | null)[];
type Tone = 'red' | 'amber' | 'green' | 'gray';

interface CompoundCondition {
  id: string;
  title: string;
  area: string;
  graph_id: string;
  status: 'insufficient_data' | 'clear' | 'triggered';
  triggered: boolean;
  first_idx: number | null;
  first_t_s: number | null;
  active_indices: number[];
  duration_s: number;
  trigger_text: string;
  peak_evidence: string;
  conclusion: string;
  short_span_label: string;
}

interface DerivedSignal {
  id: string;
  title: string;
  graph_id: string;
  formula: string;
  kind: ReplayGraph['kind'];
  unit_us: string;
  unit_metric: string;
  values: Values;
  peak_val: number | null;
  threshold_label: string;
  status: 'Alert' | 'Watch' | 'Normal' | 'Not Monitored';
  tone: Tone;
  why: string;
}

interface Effectiveness {
  driving_style: {
    style_label: string;
    warm_up_pct: number;
    highway_pct: number;
    city_pct: number;
    idle_pct: number;
    ambient_c: number | null;
    avg_speed_mph: number | null;
    avg_load_pct: number | null;
  };
  cooling: {
    thermostat_detected: boolean;
    thermostat_open_s: number | null;
    thermostat_crack_temp_c: number | null;
    expected_crack_temp_c: number;
    normalized_warmup_rate: number | null;
    warmup_status: string;
    warmup_tone: Tone;
    cht_ect_max_spread_c: number | null;
    cht_status: string;
    cht_tone: Tone;
    thermal_rejection_score_pct: number | null;
    rejection_status: string;
    rejection_tone: Tone;
    honesty_note: string;
  };
}

export interface ReplayResponse {
  has_data: boolean;
  partition: 'actual' | 'synthetic';
  trip: Trip | null;
  actual_trips: Trip[];
  sample_trips: Trip[];
  sensors: SilhouetteSensor[];
  times?: number[];
  gap_indices?: number[];
  phases?: string[];
  speed_mph?: Values;
  load_pct?: Values;
  rpm?: Values;
  ags_measured?: boolean;
  thermostat_open_s?: number | null;
  sensor_series?: Record<string, Values>;
  non_sensorized_checks?: {id: string; title: string; status: string; why: string}[];
  events: ReplayEvent[];
  graphs: ReplayGraph[];
  effectiveness: Effectiveness | null;
  compound_conditions: CompoundCondition[];
  derived_signals: DerivedSignal[];
  cross_correlations: {
    id: string;
    pair: string;
    r_value: number | null;
    status: string;
    tone: Tone;
    linked_fault: string;
    explanation: string;
  }[];
}

export interface BaselineRow {
  id: string;
  label: string;
  kind: 'temp_c' | 'temp_delta_c' | 'psi' | 'pct' | 'rpm' | 'volt';
  current_val: number | null;
  baseline_val: number | null;
  delta_val: number | null;
  delta_text: string;
  status: string;
  plain_meaning: string;
}

export interface BaselineComparison {
  has_baseline: boolean;
  baseline_label: string | null;
  message: string;
  rows: BaselineRow[];
}

export interface CorrelationChannel {
  id: string;
  label: string;
}

export interface CorrelationInsight {
  pair: string;
  r_value: number;
  direction: string;
  meaning: string;
}

export interface CorrelationMatrix {
  channels: CorrelationChannel[];
  matrix: (number | null)[][];
  top_insights: CorrelationInsight[];
}

export interface LongitudinalResponse {
  has_data: boolean;
  baseline_comparison: BaselineComparison;
  correlation_matrix: CorrelationMatrix;
}
