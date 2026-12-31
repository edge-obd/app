// The drawn engine inside the engine page. The page around it hands over one moment of a drive with STAGE.set() and gets
// back what follows from it. The calculation also works without the drawing (no internet, no 3D).
(function () {
  const $ = i => document.getElementById(i), S = window.SIM, E = window.ENGINE, stage = $('stage');
  const st = { view: 'engine', k: 1, rear: false, explode: 0, run: true, names: {}, miss: [], readings: {}, angle: 20, time: 0 };
  let good = null, bad = null, c = null, off = false, tags = [], ren, cam, scene, ctl, namesKey = '';

  /** r: readings {rpm, map, spark, lambda, coolant, head, load, charge, iat, rail (bar)}. */
  function work(r) {
    const m = S.moment(r); off = !!m.off; c = m.c || null; good = bad = null;
    if (!c) return { off, missing: m.missing };
    good = S.cycle(c); bad = S.cycle(c, { fire: 0 }); bad.dead = true;
    const metal = S.metal(c, good.flux); if (E) E.heat({ metal, coolant: c.coolant });
    return { off, missing: [], assumed: m.assumed, peak: good.peak, hot: good.hot, kw: good.work * 4 * c.rpm / 120 / 1000, air: good.air, walls: metal.mean, bridge: metal.bridge, wet: S.film(c),
      pressure: Array.from({ length: 241 }, (_, i) => good.p[Math.min(719, i * 3)]) };
  }

  if (!E) $('wait').textContent = 'The 3D engine needs the internet once to fetch its drawing library. The readings and the calculated values work without it.';
  else {
    try { ren = new THREE.WebGLRenderer({ antialias: true, alpha: true }); } catch (e) { $('wait').textContent = 'This browser cannot draw 3D. The readings and the calculated values still work.'; }
  }
  if (ren) {
    $('wait').remove(); ren.setPixelRatio(Math.min(2, devicePixelRatio)); stage.prepend(ren.domElement);
    scene = new THREE.Scene(); cam = new THREE.PerspectiveCamera(30, 1, 1, 900);
    const a = new THREE.DirectionalLight(0xffffff, 0.5), b = new THREE.DirectionalLight(0xffffff, 0.25); a.position.set(-40, 90, 70); b.position.set(60, 20, -50);
    scene.add(E.root, new THREE.HemisphereLight(0xffffff, 0xaab2b9, 0.62), a, b);
    ctl = new THREE.OrbitControls(cam, ren.domElement); ctl.enableDamping = true; ctl.dampingFactor = 0.12; ctl.minDistance = 20; ctl.maxDistance = 330; ctl.enableZoom = false;
  }
  const PLACE = { engine: [[-92, 70, 138], [6, 9, 8], 62, 44], cylinders: [[-14, 44, 100], [0, 18.5, 0], 30, 27], parts: [[-20, 34, 74], [0, 22, 0], 11, 26] };
  function place() {
    const [p, t, half, high] = PLACE[st.view], w = stage.clientWidth, h = stage.clientHeight, small = w < 700, e = st.view === 'parts' ? st.explode : 0;
    const target = new THREE.Vector3(t[0] + (st.view === 'parts' ? E.X[st.k] : 0), t[1] + e * 1.5, t[2]), dir = new THREE.Vector3(p[0] - t[0], p[1] - t[1], (p[2] - t[2]) * (st.rear ? -1 : 1)).normalize();
    const f = Math.tan(cam.fov * Math.PI / 360); cam.position.copy(target).addScaledVector(dir, Math.max((high + e * 3) / f * (small ? 1.55 : 1), (half + e * 13) / f / (Math.max(120, small ? w - 12 : w - 340) / h))); ctl.target.copy(target); ctl.update();
  }
  function size() { const w = stage.clientWidth, h = stage.clientHeight; if (!w || !h) return; ren.setSize(w, h); cam.aspect = w / h; cam.updateProjectionMatrix(); place(); }

  // ---------- names with their readings ----------
  function makeNames() {
    const box = $('names'), g = document.querySelector('#lines g'), small = stage.clientWidth < 700; box.innerHTML = ''; g.innerHTML = '';
    // With a drive behind it only parts that have something to say are named, so the drawing stays readable.
    tags = E.parts.filter(p => p.views === st.view && (st.view === 'parts' ? !small || p.main : st.names[p.name])).map(p => {
      const d = document.createElement('div'), b = document.createElement('b'), l = document.createElementNS('http://www.w3.org/2000/svg', 'line');
      d.textContent = (st.names[p.name] && st.names[p.name].title) || p.name; d.append(b); l.setAttribute('marker-end', 'url(#tip)'); box.append(d); g.append(l); return { p, d, b, l };
    });
    writeNames();
  }
  function writeNames() { tags.forEach(t => { const n = st.names[t.p.name]; t.b.textContent = n ? n.text : ''; t.d.className = n && n.calculated ? 'out' : ''; }); tags.forEach(t => t.h = t.d.offsetHeight); }
  const proj = E && new THREE.Vector3();
  function putNames() {
    const W = stage.clientWidth, H = stage.clientHeight - 4; tags.forEach(t => { proj.copy(t.p.at()).project(cam); t.x = (proj.x + 1) / 2 * W; t.y = (1 - proj.y) / 2 * H; });
    const line = (t, x, y) => { t.l.setAttribute('x1', x); t.l.setAttribute('y1', y); t.l.setAttribute('x2', t.x); t.l.setAttribute('y2', t.y); };
    if (W < 700) {
      const s = [...tags].sort((a, b) => a.y - b.y), half = Math.ceil(s.length / 2), room = 56;
      [s.slice(0, half), s.slice(half)].forEach((set, low) => { const rows = [set.slice(0, 3), set.slice(3, 6), set.slice(6)].filter(r => r.length);
        rows.forEach((r, i) => { r.sort((a, b) => a.x - b.x); const top = low ? H - room * (rows.length - i) - 2 : 6 + i * room, wide = (W - 8) / r.length;
          r.forEach((t, j) => { const x = 4 + j * wide + (wide - 104) / 2; t.d.style.transform = `translate(${x}px,${top}px)`; line(t, x + 52, low ? top - 2 : top + t.h + 2); }); }); });
      return;
    }
    const w = 150, pad = Math.max(12, (W - 1240) / 2), all = [...tags].sort((a, b) => a.x - b.x), cut = Math.ceil(all.length / 2);
    [all.slice(0, cut), all.slice(cut)].forEach((side, right) => {
      side.sort((a, b) => a.y - b.y); const bottom = H - (right ? 84 : 8), need = side.reduce((s, t) => s + t.h, 0), gap = Math.max(2, Math.min(16, (bottom - 8 - need) / Math.max(1, side.length)));
      let y = 8; side.forEach(t => { t.t = Math.max(y, t.y - t.h / 2 - 8); y = t.t + t.h + gap; }); let floor = bottom; for (let i = side.length - 1; i >= 0; i--) { side[i].t = Math.min(side[i].t, floor - side[i].h); floor = side[i].t - gap; }
      side.forEach(t => { const x = right ? W - pad - w : pad; t.d.style.transform = `translate(${x}px,${t.t}px)`; t.d.style.textAlign = right ? 'left' : 'right'; line(t, right ? x - 5 : x + w + 5, t.t + 9); });
    });
    const d = proj.set(cam.position.x - ctl.target.x, 0, cam.position.z - ctl.target.z).normalize(); $('arrow').setAttribute('transform', `rotate(${(Math.atan2(d.x, d.z) * 180 / Math.PI).toFixed(1)} 29 24)`);
  }

  // ---------- running ----------
  const still = { p: new Float64Array(720).fill(1), T: new Float64Array(720).fill(20), burnt: new Float64Array(720), dead: true };
  // A misfire counted near this moment is shown in every third cycle of that cylinder.
  function kind(k) { if (!good) return still; const n = Math.floor((st.angle - S.OFFSET[k] + 360) / 720); return st.miss.includes(k + 1) && ((n % 3) + 3) % 3 === 1 ? bad : good; }
  function sprays() {
    if (!good) return []; const long = Math.max(12, Math.min(170, c.load * c.rpm / Math.sqrt(st.readings.rail || 60) * 0.0032));
    return c.coolant < 50 ? [[-280, -280 + long], [-60, -38]] : [[-290, -290 + long]];
  }
  function draw(dt) {
    const apart = st.view === 'parts' && st.explode > 0.02, run = st.run && !!good && !apart; if (run) { st.angle += 230 * dt * (0.75 + c.rpm / 8000); st.time += dt; }
    E.pose({ angle: apart ? 300 + S.OFFSET[st.k] : st.angle, data: [0, 1, 2, 3].map(kind), spray: sprays(), spark: c ? -c.spark : 0, explode: st.view === 'parts' ? st.explode : 0, turbo: run ? 0.15 + Math.max(0, c.map - 101) * 0.004 : 0, gas: st.view !== 'engine' && !!good, time: st.time });
    E.cyl.forEach((y, k) => { y.portIn.forEach((f, i) => { f.port = y.valves[i].l * 4; f.dots.material.opacity = y.valves[i].l > 0.02 ? 1 : 0.25; }); y.portOut.forEach((f, i) => { f.port = y.valves[2 + i].l * 6; f.dots.material.opacity = y.valves[2 + i].l > 0.02 ? 1 : 0.12; });
      if (st.view === 'parts' && k === st.k) y.portIn.concat(y.portOut).forEach(f => f.g.visible = !apart); });
    if (run) E.moving(dt); ctl.update(); ren.render(scene, cam); putNames();
  }
  function show(move) { E.view(st.view, st.k); E.flows.forEach(f => f.g.visible = !!f.inView); E.G.jacketBody.visible = st.view !== 'parts'; if (move) place(); }

  window.STAGE = {
    drawn: !!ren,
    set(next) {
      const move = ['view', 'k', 'rear', 'explode'].some(n => next[n] !== undefined && next[n] !== st[n]); Object.assign(st, next);
      const out = next.readings ? work(next.readings) : null;
      if (ren) {
        const key = st.view + Object.keys(st.names).join() + (stage.clientWidth < 700); if (key !== namesKey) { namesKey = key; makeNames(); } else if (next.names) writeNames();
        if (move) show(true);
      }
      return out;
    }
  };
  if (ren) {
    let last = 0; show(true); size(); new ResizeObserver(() => { size(); makeNames(); }).observe(stage);
    requestAnimationFrame(function frame(t) { requestAnimationFrame(frame); draw(Math.min(0.05, (t - last) / 1000 || 0)); last = t; });
  }
})();
