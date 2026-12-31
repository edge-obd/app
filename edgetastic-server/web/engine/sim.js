// Inside one cylinder: pressure, gas temperature and heat through a whole four-stroke cycle. CALCULATED, not a sensor.
// The engine's sizes are published ones; what is assumed says so.
(function (out) {
  const BORE = 0.0875, STROKE = 0.0831, ROD = 0.156, CR = 9.3;          // m; rod length assumed, 9.3 from the owner's manual
  const R = 287, AREA = Math.PI * BORE * BORE / 4, VS = AREA * STROKE, VC = VS / (CR - 1), r = STROKE / 2;
  const OFFSET = [0, 540, 180, 360];                                     // firing order 1-3-4-2: degrees after cylinder 1
  // Amount of air (absolute load, %) at a manifold pressure (kPa): a straight line, a rough estimate for this engine.
  const airFrom = map => Math.max(5, 0.93 * map - 15);
  // One moment of a drive, from the readings: what the calculation needs. Says what was missing and what was put in its place.
  function moment(r) {
    const has = x => x !== null && x !== undefined && isFinite(x), need = { rpm: 'engine speed', map: 'air pressure', spark: 'spark timing', coolant: 'coolant temperature' };
    const missing = Object.keys(need).filter(k => !has(r[k])).map(k => need[k]);
    if (missing.length) return { missing };
    if (r.rpm < 300) return { missing: [], off: true };
    const assumed = [], take = (v, other, say) => has(v) ? v : (assumed.push(say), other);
    const c = { rpm: r.rpm, map: Math.max(15, r.map), spark: r.spark, coolant: r.coolant, air: take(has(r.charge) ? r.charge : r.iat, 30, 'air at 30 °C'),
      head: take(r.head, r.coolant + 12, 'head metal 12 °C above the coolant'), load: Math.max(5, take(r.load, airFrom(r.map), 'amount of air, estimated from its pressure')) };
    // How long the flame needs, in degrees of the crank: assumed, slower with little air and with a late spark.
    c.burn = 48 + Math.max(0, 60 - c.map) * 0.85 + Math.max(0, -c.spark) * 2.9 + (c.rpm > 4000 ? 4 : 0);
    return { c, assumed, missing: [] };
  }
  const rad = Math.PI / 180;
  const travel = a => r * (1 - Math.cos(a * rad)) + ROD - Math.sqrt(ROD * ROD - (r * Math.sin(a * rad)) ** 2);  // m below the top
  const volume = a => VC + AREA * travel(a);
  // change: {fire: 0 or 1, late: degrees, air: share of the normal air, slow: burn length factor}
  function cycle(c, change) {
    const k = Object.assign({ fire: 1, late: 0, air: 1, slow: 1 }, change), n = 720;
    const p = new Float64Array(n), T = new Float64Array(n), q = new Float64Array(n), burnt = new Float64Array(n);
    const wall = c.head + 273 + c.map * 0.25, leftover = Math.min(0.2, Math.max(0.04, 0.05 + (101 - c.map) * 0.0022));
    const tin = (c.air + 273) * (1 - leftover) + 900 * leftover, dt = 1 / (6 * c.rpm), speed = 2 * STROKE * c.rpm / 60;
    const shut = -140, open = 130, m = c.load / 100 * 1.184 * 0.49975e-3 * k.air / (1 - leftover), pin = m * R * tin / volume(shut);   // air as the car measured it (absolute load)
    const heat = m * (1 - leftover) / 14.1 * 41.9e6 * 0.96 * k.fire;      // air decides the heat, also when rich
    const start = -c.spark + 6 + k.late, length = c.burn * k.slow;
    const share = a => a < start ? 0 : 1 - Math.exp(-5 * Math.pow((a - start) / length, 3));
    let P = pin, t = tin, work = 0, lost = 0, blow = 0, tb = 0;
    const pout = 104000 + Math.max(0, c.map - 101) * 900;                // back pressure before the turbo: assumed
    for (let i = 0; i < n; i++) {
      const a = i - 360, v = volume(a), v2 = volume(a + 1);
      if (a < shut) { P = pin; t = tin; }
      else if (a < open) {
        const h = 130 * Math.pow(v, -0.06) * Math.pow(P / 1e5, 0.8) * Math.pow(t, -0.4) * Math.pow(speed + 1.4, 0.8);
        const surface = 2.3 * AREA + Math.PI * BORE * travel(a), g = Math.max(1.22, 1.4 - 7.5e-5 * t);
        q[i] = h * (t - wall); const dq = q[i] * surface * dt, db = heat * (share(a + 1) - share(a));
        lost += dq; burnt[i] = k.fire ? share(a) : 0;
        P = Math.max(2000, P + ((g - 1) * (db - dq) - g * P * (v2 - v)) / v); t = P * v2 / (m * R);
        if (a === open - 1) { blow = P; tb = t; }
      } else {
        const x = Math.exp(-(a - open) / 14); P = pout + (blow - pout) * x; t = tb * Math.pow(Math.max(P, 1e4) / blow, 0.23); burnt[i] = k.fire;
        q[i] = 130 * Math.pow(v, -0.06) * Math.pow(P / 1e5, 0.8) * Math.pow(t, -0.4) * Math.pow(speed + 1.4, 0.8) * (t - wall);
        lost += q[i] * (2.3 * AREA + Math.PI * BORE * travel(a)) * dt;
      }
      work += P * (v2 - v); p[i] = P / 1e5; T[i] = t - 273; burnt[i] = Math.min(1, burnt[i]);
    }
    let peak = 0, at = 0, hot = 0; for (let i = 200; i < 500; i++) { if (p[i] > peak) { peak = p[i]; at = i - 360; } hot = Math.max(hot, T[i]); }
    return { p, T, q, burnt, work, peak, at, hot, imep: work / VS / 1e5, flux: q.reduce((s, x) => s + x, 0) / n, power: lost * c.rpm / 120, air: m * (1 - leftover) * 1e6, out: tb - 273 };
  }
  // metal between and around the cylinders, held long enough to settle. ESTIMATE: flux of the cycle through a wall 5.5 mm thick, 8.5 mm bridges.
  function metal(c, flux) {
    const upper = flux, side = c.coolant + upper * 1.7e-4, bridge = c.coolant + upper * 3.1e-4;
    return { side, bridge, mean: [0, 1, 2, 3].map(i => (i === 0 || i === 3) ? (3 * side + bridge) / 4 : (2 * side + 2 * bridge) / 4) };
  }
  // share of the fuel still wet on cold metal when the spark comes: ESTIMATE
  const film = c => Math.max(0.01, Math.min(0.35, 0.3 * Math.exp(-(c.head - 20) / 35)));
  Object.assign(out, { moment, OFFSET, BORE, STROKE, ROD, CR, travel, volume, cycle, metal, film });
})(typeof module !== 'undefined' ? module.exports : (window.SIM = {}));
