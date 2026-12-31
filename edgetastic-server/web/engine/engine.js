// The engine in 3D. 1 unit = 1 cm. x runs along the crank: minus is the passenger side (timing chain, cylinder 1), plus is the
// driver side (gearbox). +z is the front of the car, -z the firewall. y is up, 0 is the middle of the crank.
// Sizes that are published: bore, stroke. Everything else is drawn to look right, not taken from Ford's drawings.
(function () {
  const T3 = THREE, S = window.SIM, rad = Math.PI / 180, V = (x, y, z) => new T3.Vector3(x, y, z);
  const X = [-14.4, -4.8, 4.8, 14.4], CR = S.STROKE * 50, ROD = S.ROD * 100, COMP = 2.9, DECK = CR + ROD + COMP, RB = S.BORE * 50;
  const OFF = S.OFFSET;
  const INK = 0x8b9299, C = { air: 0x2f8fe0, boost: 0x1257c9, fuel: 0xe39a00, hot: 0xe2401f, cool: 0x12a594, oil: 0xb98400, green: 0x17a83a, blue: 0x1420c8 };
  const root = new T3.Group(), G = {}, parts = [], flows = [], cyl = [];
  const group = (n, parent) => (G[n] = new T3.Group(), (parent || root).add(G[n]), G[n]);
  ['shell', 'bay', 'gearbox', 'core', 'wire', 'jacket', 'pipes'].forEach(n => group(n));

  const solid = (color, o) => new T3.MeshPhongMaterial(Object.assign({ color, shininess: 60, specular: 0x444444 }, o));
  const glass = (color, opacity) => solid(color, { transparent: true, opacity, depthWrite: false, side: T3.DoubleSide });
  const M = {
    shell: glass(0xaab3bb, 0.15), line: new T3.LineBasicMaterial({ color: INK, transparent: true, opacity: 0.55 }),
    steel: solid(0x9aa2a9), dark: solid(0x4a5057), light: solid(0xc4cbd0), iron: solid(0x7e858c), bronze: solid(0xc08a4a), white: solid(0xf5f5f2), black: solid(0x23272b),
    green: solid(C.green), blue: solid(C.blue), cut: glass(0xc9ced3, 0.5), gasket: solid(0x3f5f86, { transparent: true, opacity: 0.92 }), bucket: solid(0x8f979e), carbon: solid(0x1b1815, { shininess: 5 })
  };
  function add(parent, geo, mat, x, y, z, edges) {
    const m = new T3.Mesh(geo, mat); m.position.set(x || 0, y || 0, z || 0); parent.add(m);
    if (edges) m.add(new T3.LineSegments(new T3.EdgesGeometry(geo, typeof edges === 'number' ? edges : 25), M.line));
    return m;
  }
  const box = (a, b, c) => new T3.BoxGeometry(a, b, c), rod = (r1, r2, h, n) => new T3.CylinderGeometry(r1, r2, h, n || 28);
  const alongX = m => (m.rotation.z = Math.PI / 2, m), alongZ = m => (m.rotation.x = Math.PI / 2, m);
  const curve = pts => new T3.CatmullRomCurve3(pts.map(p => V(...p)), false, 'catmullrom', 0.35);
  const tube = (parent, pts, r, mat, n) => { const c = curve(pts); add(parent, new T3.TubeGeometry(c, n || 60, r, 14), mat); return c; };
  // name, where it points, which views, important on a small screen
  const part = (name, at, views, main) => parts.push({ name, at: typeof at === 'function' ? at : () => at, views, main: !!main });

  // ---------- fluids: a see-through pipe and dots that run through it ----------
  function flow(kind, pts, r, from, to, o) {
    o = Object.assign({ n: 34, speed: 0.14, views: 'engine', pipe: 0.13, size: 1 }, o);
    const c = curve(pts), g = new T3.Group(); (o.parent || G.pipes).add(g);
    if (o.pipe) add(g, new T3.TubeGeometry(c, 70, r, 12), glass(from, o.pipe));
    const path = c.getSpacedPoints(160), pos = new Float32Array(o.n * 3), col = new Float32Array(o.n * 3), a = new T3.Color(from), b = new T3.Color(to), seed = [];
    for (let i = 0; i < o.n; i++) seed.push([i / o.n, Math.random() * 6.28, Math.sqrt(Math.random()) * r * 0.62]);
    const geo = new T3.BufferGeometry(); geo.setAttribute('position', new T3.BufferAttribute(pos, 3)); geo.setAttribute('color', new T3.BufferAttribute(col, 3));
    const dots = new T3.Points(geo, new T3.PointsMaterial({ size: Math.min(2.4, 1.05 + r * 0.5) * o.size, vertexColors: true, map: sprite(), transparent: true, alphaTest: 0.3, depthWrite: false }));
    dots.frustumCulled = false; g.add(dots);
    const f = { kind, g, dots, path, seed, pos, col, a, b, o, at: 0 }; flows.push(f); step(f, 0); return f;
  }
  let spr; function sprite() {
    if (spr) return spr; const k = document.createElement('canvas'); k.width = k.height = 64; const x = k.getContext('2d');
    const g = x.createRadialGradient(26, 24, 2, 32, 32, 30); g.addColorStop(0, '#fff'); g.addColorStop(0.35, '#e8e8e8'); g.addColorStop(1, '#a8a8a8'); x.fillStyle = g; x.beginPath(); x.arc(32, 32, 30, 0, 7); x.fill();
    return spr = new T3.CanvasTexture(k);
  }
  const tmp = new T3.Color();
  function step(f, d) {
    f.at += d;
    f.seed.forEach((s, i) => {
      const u = ((s[0] + f.at) % 1 + 1) % 1, k = u * 159, j = Math.floor(k), p = f.path[j], q = f.path[j + 1];
      f.pos[i * 3] = p.x + (q.x - p.x) * (k - j) + Math.cos(s[1]) * s[2]; f.pos[i * 3 + 1] = p.y + (q.y - p.y) * (k - j) + Math.sin(s[1]) * s[2]; f.pos[i * 3 + 2] = p.z + (q.z - p.z) * (k - j) + Math.sin(s[1] + 2) * s[2];
      tmp.copy(f.a).lerp(f.b, u); f.col[i * 3] = tmp.r; f.col[i * 3 + 1] = tmp.g; f.col[i * 3 + 2] = tmp.b;
    });
    f.dots.geometry.attributes.position.needsUpdate = f.dots.geometry.attributes.color.needsUpdate = true;
  }

  // ---------- one cylinder with its small parts ----------
  const heatRamp = [[0, 0x3b76d6], [60, 0x49a9c9], [95, 0x8fc49a], [125, 0xe8c451], [170, 0xee8130], [240, 0xd62f1c]];
  const gasRamp = [[0, 0x4aa3f0], [300, 0x8f9fe0], [700, 0xd07a9a], [1200, 0xe5502a], [1800, 0xff8a1e], [2400, 0xffd84a]];
  function ramp(r, t, into) {
    let i = 0; while (i < r.length - 2 && t > r[i + 1][0]) i++;
    return into.setHex(r[i][1]).lerp(tmp.setHex(r[i + 1][1]), Math.max(0, Math.min(1, (t - r[i][0]) / (r[i + 1][0] - r[i][0]))));
  }
  const pistonShape = (() => {                                             // half outline of the piston, with its three ring grooves
    const R = RB - 0.03, p = [[0, 2.5], [2.4, 2.45], [2.9, 2.75], [R - 0.1, 2.8], [R - 0.05, 2.75], [R - 0.05, 2.2], [R - 0.4, 2.2], [R - 0.4, 2.05], [R - 0.03, 2.05], [R - 0.03, 1.6], [R - 0.4, 1.6], [R - 0.4, 1.45], [R - 0.02, 1.45], [R - 0.02, 1.05], [R - 0.4, 1.05], [R - 0.4, 0.78], [R, 0.78], [R, -1.6], [R - 0.3, -1.6], [R - 0.35, 0.4], [0, 0.9]];
    return new T3.LatheGeometry(p.map(a => new T3.Vector2(a[0], a[1])), 56);
  })();
  const springCurve = new (class extends T3.Curve { getPoint(t) { const a = t * 6.5 * 6.283; return V(Math.cos(a) * 1.02, t * 3.6, Math.sin(a) * 1.02); } })();
  const springGeo = new T3.TubeGeometry(springCurve, 130, 0.14, 7);

  function makeValve(c, k, dx, side) {                                      // side 1 = intake (front), -1 = exhaust (firewall)
    const g = new T3.Group(), radius = side > 0 ? 1.68 : 1.48, tilt = side * 19 * rad;
    g.position.set(X[k] + dx, DECK + 1.15, side * 2.15); g.rotation.x = tilt; c.g.add(g);
    const move = new T3.Group(); g.add(move);
    const pts = [[0, -0.28], [radius, -0.28], [radius, -0.05], [radius - 0.35, 0.18], [0.75, 0.55], [0.36, 1.2], [0.28, 2.2], [0.28, 9.2], [0, 9.2]];
    const v = add(move, new T3.LatheGeometry(pts.map(a => new T3.Vector2(a[0], a[1])), 32), side > 0 ? M.light : solid(0x9a7f6c));
    const seat = add(g, new T3.TorusGeometry(radius + 0.02, 0.16, 10, 40), M.bronze, 0, 0.02, 0); seat.rotation.x = Math.PI / 2;
    const guide = add(g, rod(0.5, 0.5, 2.6), M.bronze, 0, 3.9, 0), spring = add(g, springGeo, M.dark, 0, 5.4, 0);
    const bucket = add(move, rod(1.45, 1.45, 1.3), M.bucket, 0, 9.35, 0);
    const cam = new T3.Group(); cam.position.y = 11.6; g.add(cam);
    alongX(add(cam, rod(1.6, 1.6, 1.3), M.iron)); alongX(add(cam, rod(0.8, 0.8, 1.3), M.iron, 0, -1.7, 0)); add(cam, box(1.3, 1.7, 2.1), M.iron, 0, -0.85, 0);
    const soot = new T3.Group(); move.add(soot); soot.visible = false;
    if (side > 0) for (let i = 0; i < 26; i++) { const a = i * 2.4, h = 0.35 + (i % 9) * 0.22, q = 0.34 + Math.max(0, 1.0 - h) * 0.8; add(soot, new T3.SphereGeometry(0.17 + (i % 4) * 0.05, 7, 6), M.carbon, Math.cos(a) * q, h, Math.sin(a) * q); }
    return { g, move, spring, cam, side, soot, seat, guide, bucket, center: side > 0 ? -255 : 245, half: side > 0 ? 116 : 118, y: g.position.y, z: g.position.z };
  }

  for (let k = 0; k < 4; k++) {
    const c = { k, g: new T3.Group(), n: k + 1 }; G.core.add(c.g); cyl.push(c);
    // the bore, cut open toward the front of the car
    const wallGeo = new T3.CylinderGeometry(RB + 0.05, RB + 0.05, 14.2, 60, 24, true, 1.16, 3.96); wallGeo.setAttribute('color', new T3.BufferAttribute(new Float32Array(wallGeo.attributes.position.count * 3), 3));
    c.wall = add(c.g, wallGeo, new T3.MeshPhongMaterial({ vertexColors: true, side: T3.DoubleSide, shininess: 20 }), X[k], DECK - 7.1, 0);
    add(c.g, new T3.CylinderGeometry(RB + 0.56, RB + 0.56, 14.2, 60, 1, true, 1.16, 3.96), M.cut, X[k], DECK - 7.1, 0);
    const lip = add(c.g, new T3.RingGeometry(RB + 0.05, RB + 0.56, 60, 1, 1.16 - Math.PI / 2, 3.96), solid(0xdfe3e6, { side: T3.DoubleSide }), X[k], DECK, 0); lip.rotation.x = -Math.PI / 2;
    // piston, rings, pin, rod
    c.piston = new T3.Group(); c.piston.position.x = X[k]; c.g.add(c.piston); add(c.piston, pistonShape, M.light);
    c.rings = [2.12, 1.52, 0.91].map((y, i) => { const m = add(c.piston, new T3.TorusGeometry(RB - 0.07, i === 2 ? 0.13 : 0.09, 8, 70, 6.17), i === 2 ? M.bronze : M.dark, 0, y, 0); m.rotation.x = Math.PI / 2; m.userData.y = y; return m; });
    c.pin = alongX(add(c.piston, rod(1.05, 1.05, 6.4), M.steel)); c.puddle = add(c.piston, new T3.CylinderGeometry(2.3, 2.1, 0.12, 30), glass(C.fuel, 0.75), 0, 2.55, 0.4); c.puddle.visible = false;
    c.rod = new T3.Group(); c.g.add(c.rod); c.rod.position.x = X[k];
    const shape = new T3.Shape(); shape.moveTo(-1.35, 2.4); shape.lineTo(-0.85, ROD - 1.4); shape.lineTo(0.85, ROD - 1.4); shape.lineTo(1.35, 2.4); shape.closePath();
    const blade = add(c.rod, new T3.ExtrudeGeometry(shape, { depth: 0.9, bevelEnabled: false }), M.steel, 0.45, 0, 0); blade.rotation.y = -Math.PI / 2; blade.position.x = 0.45;
    c.small = alongX(add(c.rod, new T3.TorusGeometry(1.4, 0.38, 12, 34), M.steel, 0, ROD, 0)); c.small.rotation.set(0, Math.PI / 2, 0);
    const half = (from, y) => { const m = add(c.rod, new T3.TorusGeometry(2.85, 0.5, 12, 30, Math.PI), M.steel, 0, 0, 0); m.rotation.set(0, Math.PI / 2, 0); m.rotation.z = 0; m.scale.set(1, y, 2); return m; };
    c.big = half(0, 1); c.cap = new T3.Group(); c.rod.add(c.cap); { const m = add(c.cap, new T3.TorusGeometry(2.85, 0.5, 12, 30, Math.PI), M.steel); m.rotation.y = Math.PI / 2; m.scale.set(1, -1, 2); }
    [-2.95, 2.95].forEach(z => add(c.cap, rod(0.32, 0.32, 2.6, 12), M.dark, 0, -0.1, z));
    c.shell = add(c.rod, new T3.CylinderGeometry(2.42, 2.42, 1.9, 40, 1, true), solid(0xc08a4a, { side: T3.DoubleSide })); alongX(c.shell);
    // valves
    c.valves = [[-1.85, 1], [1.85, 1], [-1.65, -1], [1.65, -1]].map(a => makeValve(c, k, a[0], a[1]));
    // spark plug and coil
    c.plug = new T3.Group(); c.plug.position.set(X[k], DECK + 1.9, 0); c.g.add(c.plug);
    add(c.plug, rod(0.6, 0.6, 2.2), M.steel, 0, 1.2, 0); add(c.plug, new T3.CylinderGeometry(0.98, 0.98, 1, 6), M.steel, 0, 2.8, 0); add(c.plug, rod(0.42, 0.62, 3), M.white, 0, 4.8, 0); add(c.plug, rod(0.2, 0.2, 0.9), M.dark, 0, 6.6, 0);
    add(c.plug, rod(0.13, 0.13, 0.7, 10), M.white, 0, -0.1, 0); add(c.plug, box(0.75, 0.12, 0.2), M.dark, 0.25, -0.55, 0); add(c.plug, box(0.12, 0.7, 0.2), M.dark, 0.56, -0.2, 0);
    c.spark = add(c.plug, new T3.SphereGeometry(0.34, 14, 12), new T3.MeshBasicMaterial({ color: 0x66d9ff }), 0, -0.45, 0);
    c.coil = new T3.Group(); c.coil.position.set(X[k], DECK + 9.4, 0); c.g.add(c.coil);
    add(c.coil, rod(0.95, 0.8, 7.2), M.black, 0, 2.6, 0); add(c.coil, box(3.2, 2.2, 4.4), M.black, 0, 7.2, 0.4, true); add(c.coil, box(1.7, 1.3, 1.7), M.green, 0, 7.3, 3.2, true);
    // injector, on the intake side, spraying across the cylinder
    c.inj = new T3.Group(); c.inj.position.set(X[k], DECK + 0.55, 4.05); c.inj.rotation.x = 66 * rad; c.g.add(c.inj);
    add(c.inj, rod(0.42, 0.34, 2.4), M.light, 0, 1.2, 0); add(c.inj, rod(0.95, 0.75, 2.6), M.steel, 0, 3.6, 0); add(c.inj, rod(0.7, 0.7, 2), M.dark, 0, 5.8, 0); add(c.inj, box(1.3, 1.5, 1.6), M.green, 0, 4.6, 1.3, true);
    c.spray = new T3.Group(); c.spray.position.copy(c.inj.position); c.g.add(c.spray); c.spray.rotation.x = 66 * rad;
    for (let i = 0; i < 7; i++) { const a = i / 7 * 6.283, h = new T3.Group(); h.rotation.set(Math.cos(a) * 0.3 + 0.1, 0, Math.sin(a) * 0.42); c.spray.add(h); add(h, new T3.CylinderGeometry(0.03, 0.42, 5.4, 10, 1, true), glass(C.fuel, 0.42), 0, -2.7, 0); }
    // the gas: a body that follows the piston, and the flame that grows from the plug
    c.gas = add(c.g, rod(RB - 0.06, RB - 0.06, 1, 48), glass(0x4aa3f0, 0.3), X[k], DECK, 0); c.gas.renderOrder = 3;
    c.flame = add(c.g, new T3.SphereGeometry(1, 30, 20), new T3.MeshBasicMaterial({ color: 0xffb52e, transparent: true, opacity: 0.6, depthWrite: false }), X[k], DECK + 0.8, 0); c.flame.renderOrder = 4;
    c.core = add(c.g, new T3.SphereGeometry(1, 24, 16), new T3.MeshBasicMaterial({ color: 0xfff3b0, transparent: true, opacity: 0.75, depthWrite: false }), X[k], DECK + 0.8, 0); c.core.renderOrder = 5;
    // oil jet under the piston, drops of a coolant leak
    c.jet = add(c.g, rod(0.09, 0.2, 1, 8), glass(C.oil, 0.75), X[k] - 2.1, 8, -1.4); add(c.g, rod(0.22, 0.22, 1.4, 10), M.bronze, X[k] - 2.1, 7.4, -1.4);
    c.drops = new T3.Group(); c.g.add(c.drops); c.drops.visible = false;
    for (let i = 0; i < 9; i++) add(c.drops, new T3.SphereGeometry(0.36, 12, 10), solid(C.cool, { emissive: 0x222222 }));
    // ports in the head
    const e = X[k], P = { views: 'cylinders parts', pipe: 0.16, n: 22, parent: c.g };
    c.portIn = [-1.85, 1.85].map(dx => flow('air', [[e + dx * 0.5, DECK + 6.3, 11], [e + dx * 0.8, DECK + 5.4, 7.4], [e + dx, DECK + 3, 3.6], [e + dx, DECK + 1.4, 2.4]], 1.25, C.boost, C.air, P));
    c.portOut = [-1.65, 1.65].map(dx => flow('exhaust', [[e + dx, DECK + 1.4, -2.4], [e + dx, DECK + 3, -3.6], [e + dx * 0.8, DECK + 4, -6.4], [e + dx * 0.4, DECK + 4.4, -9.4]], 1.15, 0xff7a2a, C.hot, P));
  }

  // ---------- crank ----------
  const crank = new T3.Group(); G.core.add(crank);
  [-19.2, -9.6, 0, 9.6, 19.2].forEach(x => alongX(add(crank, rod(2.6, 2.6, 2.4), M.steel, x, 0, 0)));
  X.forEach((x, k) => {
    const up = (k === 0 || k === 3) ? 1 : -1; alongX(add(crank, rod(2.35, 2.35, 2.4), M.steel, x, up * CR, 0));
    [-1.75, 1.75].forEach(d => { add(crank, box(1.3, CR + 3.4, 4.4), M.iron, x + d, up * CR / 2, 0); const w = alongX(add(crank, new T3.CylinderGeometry(6.1, 6.1, 1.3, 30, 1, false, up > 0 ? 0.45 : 3.59, 2.24), M.iron, x + d, 0, 0)); w.rotation.set(0, 0, Math.PI / 2); });
  });
  alongX(add(crank, rod(1.7, 1.7, 5), M.steel, -22.5, 0, 0)); G.fly = alongX(add(crank, rod(12.5, 12.5, 1.6, 60), M.shell, 23, 0, 0, 40));
  const jx = [-19.2, -9.6, 0, 9.6, 19.2]; jx.forEach(x => alongX(add(G.core, new T3.CylinderGeometry(2.72, 2.72, 1.9, 40, 1, true), solid(0xc08a4a, { side: T3.DoubleSide }), x, 0, 0)));
  // cam shafts and chain
  const camAt = side => { const t = 19 * rad; return [DECK + 1.15 + Math.cos(t) * 11.6, side * (2.15 + Math.sin(t) * 11.6)]; };
  const cams = [1, -1].map(s => { const [y, z] = camAt(s), m = alongX(add(G.core, rod(1.15, 1.15, 40), M.steel, -1, y, z)); const w = alongX(add(G.core, rod(4.2, 4.2, 1.6, 34), M.dark, -21, y, z)); return [m, w, y, z]; });
  alongX(add(crank, rod(2.1, 2.1, 1.6, 20), M.dark, -21, 0, 0));
  { const [y, z] = camAt(1), c = new T3.CatmullRomCurve3([V(-21, -2.1, 0), V(-21, 0, 2.1), V(-21, y, z + 4.2), V(-21, y + 4.2, z), V(-21, y + 4.2, -z), V(-21, y, -z - 4.2), V(-21, 0, -2.1)], true, 'catmullrom', 0.12); add(G.core, new T3.TubeGeometry(c, 160, 0.3, 6, true), M.black); }

  // ---------- block, gasket, coolant jacket: cut open toward the front ----------
  function combed(xEdge, back, hole, front) {
    const s = new T3.Shape(), a = Math.asin(front / hole); s.moveTo(-xEdge, back); s.lineTo(xEdge, back); s.lineTo(xEdge, -front);
    for (let k = 3; k >= 0; k--) { s.lineTo(X[k] + Math.cos(a) * hole, -front); s.absarc(X[k], 0, hole, -a, Math.PI + a, false); }
    s.lineTo(-xEdge, -front); s.closePath(); return s;
  }
  const lay = (parent, shape, h, y, mat, edges) => { const m = add(parent, new T3.ExtrudeGeometry(shape, { depth: h, bevelEnabled: false, curveSegments: 40 }), mat, 0, y, 0, edges); m.rotation.x = -Math.PI / 2; return m; };
  G.jacketBody = lay(G.jacket, combed(19.9, 6.3, 4.74, 1.0), 9.2, DECK - 9.3, glass(C.cool, 0.3));
  lay(G.jacket, combed(21, 7.9, 4.72, 1.4), 5.2, DECK - 14.6, M.cut, 30);
  const slots = [-9.6, 0, 9.6].map(x => add(G.jacket, box(0.16, 1.5, 5.2), solid(C.cool, { emissive: 0x0a5a50 }), x, DECK - 0.72, 0));
  { const s = new T3.Shape(); s.moveTo(-21, -7.6); s.lineTo(21, -7.6); s.lineTo(21, 7.6); s.lineTo(-21, 7.6); s.closePath(); X.forEach(x => { const h = new T3.Path(); h.absarc(x, 0, RB + 0.18, 0, 6.2832, true); s.holes.push(h); });
    G.gasket = lay(G.jacket, s, 0.12, DECK + 0.02, M.gasket); G.gasketRing = X.map(x => { const m = add(G.jacket, new T3.TorusGeometry(RB + 0.24, 0.1, 8, 60), M.steel, x, DECK + 0.14, 0); m.rotation.x = Math.PI / 2; return m; }); }

  // ---------- the outside: see-through shells ----------
  const sh = (geo, x, y, z, e) => add(G.shell, geo, M.shell, x, y, z, e || 25);
  sh(box(43, 19, 17), 0, 13, 0); sh(box(44, 9, 19), 0, 0, 0); sh(box(43, 11, 19), 0, DECK + 5.7, 0);
  { const s = new T3.Shape(); s.moveTo(-9.6, 0); s.lineTo(9.6, 0); s.lineTo(8.6, 4.2); s.lineTo(5, 5.6); s.lineTo(-5, 5.6); s.lineTo(-8.6, 4.2); s.closePath(); const m = sh(new T3.ExtrudeGeometry(s, { depth: 43, bevelEnabled: false }), -21.5, DECK + 11.3, 0); m.rotation.y = Math.PI / 2; }
  { const s = new T3.Shape(); s.moveTo(-10, 0); s.lineTo(10, 0); s.lineTo(8.5, -9); s.lineTo(-7, -9); s.closePath(); const m = sh(new T3.ExtrudeGeometry(s, { depth: 42, bevelEnabled: false }), -21, -4.6, 0); m.rotation.y = Math.PI / 2; }
  sh(box(3.4, DECK + 21, 19), -23.4, DECK / 2 + 5.5, 0);                                                        // timing cover
  alongX(add(crank, rod(7, 7, 2.6, 40), M.dark, -26.6, 0, 0)); alongX(add(crank, rod(2.4, 2.4, 3, 24), M.light, -26.6, 0, 0));
  alongX(add(G.bay, rod(4.6, 4.6, 2, 34), M.dark, -26.4, 13, 7)); alongX(sh(rod(5.2, 5.2, 4, 30), -23.5, 13, 7));    // water pump
  alongX(add(G.bay, rod(6, 6, 8, 34), glass(0x9fa6ad, 0.55), -20, 1.5, 17, 40)); alongX(add(G.bay, rod(2.8, 2.8, 2, 26), M.dark, -26.4, 1.5, 17));  // generator
  alongX(add(G.bay, rod(5, 5, 10, 34), glass(0x9fa6ad, 0.55), -19, -12, 13, 40)); alongX(add(G.bay, rod(5, 5, 2, 26), M.dark, -26.4, -12, 13));    // a/c
  { const c = new T3.CatmullRomCurve3([V(-26.5, 7, -1), V(-26.5, 0, -7), V(-26.5, -8, -3), V(-26.5, -17, 12), V(-26.5, -12, 18), V(-26.5, 0, 20.5), V(-26.5, 5, 18), V(-26.5, 13, 11.6), V(-26.5, 17.6, 6), V(-26.5, 13, 2.4)], true, 'catmullrom', 0.3); add(G.bay, new T3.TubeGeometry(c, 160, 0.45, 6, true), M.black); }
  // intake manifold (front), throttle, fuel rail, pump
  alongX(add(G.bay, rod(4.4, 4.4, 38, 34), glass(0x7f8c98, 0.32), 0, DECK - 1, 21, 40));
  X.forEach(x => { tube(G.bay, [[x, DECK + 2, 20], [x, DECK + 7.5, 17], [x, DECK + 7, 12], [x, DECK + 6.2, 9.4]], 2.1, glass(0x7f8c98, 0.3)); });
  const thr = alongX(add(G.bay, rod(3.6, 3.6, 5, 34), glass(0x9aa2a9, 0.6), 21.6, DECK - 1, 21, 40)); const plate = alongX(add(G.bay, rod(3.2, 3.2, 0.3, 34), M.bronze, 21.6, DECK - 1, 21)); plate.rotation.y = 0.5; add(G.bay, box(3, 3.4, 4), M.green, 21.6, DECK + 4.4, 21, true);
  const railY = DECK + 3.4, railZ = 10.4; alongX(add(G.core, rod(0.85, 0.85, 35, 20), M.light, 0, railY, railZ)); add(G.core, box(1.8, 1.6, 2), M.green, -18.2, railY, railZ, true);
  const pump = new T3.Group(); pump.position.set(18.6, DECK + 17.2, 6); G.bay.add(pump); add(pump, rod(2.6, 2.9, 4), M.steel); add(pump, rod(1.7, 1.7, 2.4), M.light, 0, 3, 0); add(pump, box(2, 1.6, 2), M.green, 0, 1, 3.4, true);
  // turbo: BEHIND the engine, at the firewall
  const TB = [1, DECK + 1, -19.5], tur = new T3.Group(); tur.position.set(...TB); G.bay.add(tur);
  const volute = (R, r0, r1, x, mat, turn) => { const a = []; for (let i = 0; i <= 40; i++) { const t = i / 40 * 6.1; a.push(V(x, Math.cos(t * turn) * (R + r0 + (r1 - r0) * i / 40), Math.sin(t * turn) * (R + r0 + (r1 - r0) * i / 40))); } const c = new T3.CatmullRomCurve3(a); for (let i = 0; i < 24; i++) { const u = new T3.CatmullRomCurve3([c.getPoint(i / 24), c.getPoint((i + 0.5) / 24), c.getPoint((i + 1.03) / 24)]), q = r0 + (r1 - r0) * i / 24; add(tur, new T3.TubeGeometry(u, 3, q, 14), mat); } };
  volute(2.6, 0.8, 2.5, 4.4, solid(0x8a5a48, { shininess: 25 }), 1); volute(2.8, 0.7, 2.3, -5.4, solid(0xb4bfc8), -1);
  alongX(add(tur, rod(2, 2, 5.4), M.iron, -0.5, 0, 0, 40)); const wheels = new T3.Group(); tur.add(wheels); alongX(add(wheels, rod(0.4, 0.4, 13), M.steel));
  [[4.4, solid(0x6d4a3c)], [-5.4, M.light]].forEach(([x, m], j) => { for (let i = 0; i < 10; i++) { const h = new T3.Group(); h.rotation.x = i / 10 * 6.283; wheels.add(h); const b = add(h, box(1.7, 2.1, 0.16), m, x, 1.35, 0); b.rotation.y = j ? 0.5 : -0.5; } });
  alongX(add(tur, rod(2.2, 2.6, 4), glass(0x9fb0bf, 0.5), -9.4, 0, 0, 40)); add(tur, rod(1.6, 1.6, 4.4), M.steel, -5.4, 6.6, 3); add(tur, rod(0.25, 0.25, 9, 8), M.steel, -0.6, 4.6, 3).rotation.z = 1.15;
  add(G.bay, rod(5.4, 5.4, 15, 36), glass(0xb0987e, 0.5), 9, 7, -23, 40); add(G.bay, rod(4.5, 4.5, 13, 36), solid(0xcbb489), 9, 7, -23);                                                  // catalyst
  add(G.bay, box(1.3, 1.3, 2.4), M.green, 14.6, 17, -23, true);
  // intercooler and radiator at the very front
  add(G.bay, box(54, 15, 5), glass(0x9fb0bf, 0.33), 0, -3, 49, 40); for (let i = -8; i <= 8; i++) add(G.bay, box(0.25, 14, 4.6), glass(0x7f8c98, 0.35), i * 3, -3, 49);
  add(G.bay, box(58, 34, 3), glass(0xaeb8bf, 0.2), 0, 11, 41.5, 40); add(G.bay, box(9, 9, 9), glass(0xb8bfc6, 0.3), 36, DECK + 9, 16, 40);
  // gearbox on the driver side
  { const g = G.gearbox, bell = alongX(add(g, rod(13, 17, 9, 40), M.shell, 26.6, 0, 0, 30)); bell.rotation.set(0, 0, -Math.PI / 2); alongX(add(g, rod(12.4, 13, 17, 40), M.shell, 39.6, -1, 0, 30)); alongX(add(g, rod(11, 12, 5, 34), M.shell, 50.6, -1, 0, 30)); add(g, box(24, 6, 22), M.shell, 39, -13.6, 1, 30);
    alongX(add(g, rod(9, 9, 13, 36), M.shell, 33, -8, -15, 30)); alongX(add(g, rod(2, 2, 34, 20), M.steel, 41, -8, -15)); const tc = add(g, new T3.TorusGeometry(7, 4.4, 16, 44), glass(0xa8834a, 0.42), 27.5, 0, 0); tc.rotation.y = Math.PI / 2;
    [35, 38, 41, 44].forEach((x, i) => alongX(add(g, rod(8.4 - i * 0.5, 8.4 - i * 0.5, 1.7, 40), glass(0x8e6f3d, 0.6), x, -1, 0, 40))); }
  // oil filter and cooler, dipstick, wiring
  const filt = alongZ(add(G.bay, rod(3.6, 3.6, 7.5, 34), solid(0x2d5f9e, { transparent: true, opacity: 0.75 }), 5, 3, 15.2, 40)); add(G.bay, box(8, 7, 3), glass(0x9aa2a9, 0.55), 5, 3, 10.6, 40);
  { const g = G.wire, y = DECK + 18.8; tube(g, [[-19, y - 1, 9], [-10, y, 9.6], [4, y, 9.6], [17, y - 0.5, 9], [27, y - 4, 10]], 0.85, M.blue, 90);
    X.forEach(x => { tube(g, [[x + 1, y, 9.6], [x + 0.5, y - 0.6, 7], [x, DECK + 16.8, 4.2]], 0.32, M.blue); tube(g, [[x + 2, y, 9.6], [x + 2.6, DECK + 11, 12.6], [x + 0.4, DECK + 3.6, 9.4]], 0.28, M.blue); });
    tube(g, [[17, y - 0.5, 9], [20, y - 5, 16], [21.6, DECK + 6, 21]], 0.35, M.blue); tube(g, [[-19, y - 1, 9], [-19.6, DECK + 9, 12], [-18.2, railY + 0.8, railZ + 1]], 0.3, M.blue);
    tube(g, [[17, y - 0.5, 9], [21.4, DECK + 10, 2], [21.6, DECK, -9], [17, 17, -20], [15, 17, -23]], 0.35, M.blue); add(g, box(5, 3.4, 4), M.green, 28, y - 4.4, 10, true); add(g, box(2, 2, 2), M.green, -21, DECK + 6.5, 10.6, true); }

  // ---------- fluids through the whole engine ----------
  const E = 'engine';
  flow('air', [[36, DECK + 9, 12], [34, DECK + 12, -6], [18, DECK + 10, -20], [-4, DECK + 8, -26], [-13, DECK + 3, -21], [-9, DECK + 1, -19.5]], 2, 0x7cc3f5, C.air, { n: 46 });
  flow('air', [[-4.4, DECK - 3, -19.5], [-14, DECK - 8, -21], [-30, 9, -17], [-33, 2, 5], [-33, -2, 30], [-28, -3, 48]], 1.9, 0xc85a7a, 0xc85a7a, { n: 48, speed: 0.17 });
  flow('air', [[-27, -3, 49], [-10, -3, 49], [10, -3, 49], [27, -3, 49]], 4, 0xc85a7a, C.boost, { n: 44, speed: 0.12, pipe: 0 });
  flow('air', [[28, -3, 48], [33, 2, 38], [32, 14, 28], [27, DECK - 1, 21], [20, DECK - 1, 21]], 1.9, C.boost, C.boost, { n: 34, speed: 0.17 });
  flow('air', [[19, DECK - 1, 21], [0, DECK - 1, 21], [-18, DECK - 1, 21]], 2.8, C.boost, C.boost, { n: 30, pipe: 0 });
  X.forEach(x => flow('air', [[x, DECK, 20.6], [x, DECK + 7.5, 17], [x, DECK + 7, 12], [x, DECK + 5, 6.5], [x, DECK + 1.6, 2.6]], 1.4, C.boost, C.air, { n: 15, pipe: 0 }));
  // exhaust: 1 and 4 share one half of the turbo's inlet, 2 and 3 the other. The channels are cast into the head.
  const yE = DECK + 4.4; [[0, -1], [3, -1], [1, 1], [2, 1]].forEach(([k, half]) => { const x = X[k], q = 1 + half * 1.3, low = half < 0 ? -1.6 : 1.4;
    flow('exhaust', [[x, DECK + 1.6, -2.4], [x, yE + low * 0.4, -6], [x * 0.62 + q * 0.4, yE + low, -9], [q + Math.sign(x) * 0.7, yE + low * 0.7, -11.6], [q + 1.4, DECK + 4.6, -14.6], [5.2, DECK + 4.6, -18]], 1.35, 0xffa03a, C.hot, { n: 26, speed: 0.3, pipe: 0.26 }); });
  flow('exhaust', [[5.6, DECK + 1, -19.5], [9, DECK, -21], [9.4, 16, -23], [9, 6, -23], [9, -5, -23], [9, -16, -26], [9, -19, -46]], 2.1, C.hot, 0x9a5a48, { n: 50, speed: 0.17 });
  // coolant: pump, round the cylinders from 1 to 4, up into the head, back to the radiator
  flow('coolant', [[-23.5, 13, 7], [-20.6, 16, 5.6], [-14, 17.5, 5.7], [0, 17.5, 5.7], [14, 17.5, 5.7], [19.6, 17.5, 4], [20, 18, -2]], 0.9, 0x22b8a6, 0x37b38a, { n: 40, views: 'engine' });
  const back = { views: 'engine cylinders', pipe: 0, n: 46, parent: root, size: 0.85 };
  flow('coolant', [[-20.4, 17.5, 0], [-18, 18, -5.5], [-9.6, 18, -5.2], [0, 18, -5.4], [9.6, 18, -5.2], [18, 18, -5.5], [20, 21, -2]], 0.8, 0x22b8a6, 0x7ab36a, back);
  X.slice(0, 3).forEach((x, i) => flow('coolant', [[x + 4.8, DECK - 0.9, 3.4], [x + 4.8, DECK - 0.7, 0], [x + 4.8, DECK - 0.9, -4.6]], 0.1, 0x22b8a6, 0xb0b04a, Object.assign({}, back, { n: 7, speed: 0.2, size: 0.6 })));
  flow('coolant', [[20, DECK, -2], [16, DECK + 3.6, 0], [0, DECK + 3.8, 0], [-14, DECK + 3.8, 0], [-19, DECK + 4, 4]], 0.9, 0x7ab36a, 0xd9a53a, { n: 34 });
  flow('coolant', [[-19, DECK + 4, 4], [-24, DECK + 5, 14], [-26, DECK + 4, 30], [-24, 25, 41]], 1.3, 0xd9a53a, 0xd9a53a, { n: 30 });
  flow('coolant', [[-24, 25, 41.5], [0, 14, 41.5], [24, 0, 41.5]], 5, 0xd9a53a, 0x22b8a6, { n: 46, pipe: 0, speed: 0.1 });
  flow('coolant', [[24, -2, 41], [12, -8, 32], [-14, -6, 26], [-28, 4, 18], [-25, 12, 8]], 1.3, 0x22b8a6, 0x22b8a6, { n: 44 });
  flow('coolant', [[-16, 18, -7], [-12, 21, -14], [-2, DECK - 2, -18], [2, DECK + 4, -17], [10, DECK + 4, -9]], 0.45, 0x22b8a6, 0xd9a53a, { n: 24 });
  // oil: pan, pump, filter, main gallery, head and turbo, and back down
  flow('oil', [[-4, -12, 0], [-16, -10, 2], [-20, -5, 4], [-14, -1, 9], [0, 2, 10], [5, 3, 14]], 0.5, C.oil, C.oil, { n: 30 });
  flow('oil', [[5, 3, 12], [0, 5.5, 8.4], [-10, 6, 8], [-20, 6, 8]], 0.55, C.oil, C.oil, { n: 22 }); flow('oil', [[0, 6, 8], [10, 6, 8], [20, 6, 8], [20.4, 18, 7], [20, DECK + 12, 6], [0, DECK + 12.4, 6]], 0.5, C.oil, C.oil, { n: 34 });
  flow('oil', [[-10, 6, -8], [-6, 14, -13], [0, DECK + 5, -19.5]], 0.35, C.oil, C.oil, { n: 14 }); flow('oil', [[0, DECK - 1, -19.5], [1, 12, -14], [2, -5, -8], [0, -12, 0]], 0.6, C.oil, 0x8a5a00, { n: 18 });
  // fuel: from the tank to the pump on the head, to the rail, to four injectors
  flow('fuel', [[46, -14, -34], [34, 6, -26], [26, DECK + 10, -10], [18.6, DECK + 18, 4]], 0.35, 0xf2b838, C.fuel, { n: 30 });
  flow('fuel', [[18.6, DECK + 17, 6], [21, DECK + 12, 12], [18, railY, railZ], [0, railY, railZ], [-17, railY, railZ]], 0.35, C.fuel, C.fuel, { n: 34, views: 'engine cylinders', parent: root });

  // ---------- callouts ----------
  const at = (o, d) => { const v = V(0, 0, 0); return () => (o.getWorldPosition(v), d ? v.add(V(...d)) : v); };
  [['Turbocharger, behind the engine at the firewall', V(1, DECK + 5, -19.5), 1], ['Compressor side', V(-6, DECK + 4.6, -19.5)], ['Catalytic converter', V(9, 7, -28), 1], ['Exhaust channels cast into the head', V(-6, yE, -10), 1], ['Intake manifold', V(-8, DECK - 1, 25.4), 1],
    ['Throttle body', V(21.6, DECK - 1, 24.6)], ['High-pressure fuel pump', V(18.6, DECK + 19, 7.8), 1], ['Fuel rail', V(10, railY, railZ + 0.8)], ['Ignition coil, one per cylinder', V(-14.4, DECK + 18, 2)], ['Water pump', V(-27, 14, 9), 1], ['Generator', V(-20, 2, 23)], ['A/C compressor', V(-19, -12, 18)],
    ['Charge air cooler', V(-14, -6, 51.5), 1], ['Radiator', V(26, 24, 43)], ['Oil filter and oil cooler', V(5, 3, 19), 1], ['Oil pan', V(0, -13, 9.6)], ['Timing chain', V(-23.6, DECK + 2, 6)], ['Automatic gearbox (6F35)', V(42, 9, 7), 1], ['Torque converter', V(27.5, 9, 7)], ['Air filter box', V(38, DECK + 12, 20)]].forEach(a => part(a[0], a[1], E, a[2]));
  const Q = 'cylinders';
  const numbers = X.map((x, k) => { const c = document.createElement('canvas'); c.width = c.height = 96; const g = c.getContext('2d'); g.fillStyle = '#15181b'; g.beginPath(); g.arc(48, 48, 44, 0, 7); g.fill(); g.fillStyle = '#fff'; g.font = '700 62px Archivo,Arial'; g.textAlign = 'center'; g.textBaseline = 'middle'; g.fillText(k + 1, 48, 52);
    const s = new T3.Sprite(new T3.SpriteMaterial({ map: new T3.CanvasTexture(c), depthTest: false })); s.position.set(x, 9.6, 7.5); s.scale.setScalar(3.4); s.renderOrder = 20; G.core.add(s); return s; });
  part('Injector, sprays from the intake side', at(cyl[0].inj, [0, 2, 4]), Q, 1); part('Spark plug', at(cyl[1].plug, [0, 3, 1]), Q, 1); part('Ignition coil', at(cyl[3].coil, [0, 7, 2.4]), Q); part('Coolant slot between 2 and 3', V(0, DECK - 1, 2.6), Q, 1); part('Head gasket', V(20.6, DECK + 0.1, 6), Q, 1);
  part('Coolant around the cylinders', V(-19.6, DECK - 5, -1), Q, 1); part('Intake camshaft', V(19, camAt(1)[0], camAt(1)[1]), Q); part('Exhaust camshaft', V(18.6, camAt(-1)[0], camAt(-1)[1]), Q); part('Timing chain', V(-21, 12, 6), Q); part('Crankshaft', V(19.2, 0, 2.6), Q, 1); part('Main bearing', V(9.6, 0, 2.7), Q); part('Oil jet under the piston', V(X[3] - 2.1, 8, -1.4), Q); part('Fuel rail', V(12, railY, railZ), Q);
  let shown = 1; const now = f => { const v = V(0, 0, 0); return () => { const c = cyl[shown], [o, d] = f(c); o.getWorldPosition(v); return d ? v.add(V(...d)) : v; }; }, Y = 'parts';
  [['Ignition coil', c => [c.coil, [1.2, 7, 2.4]], 1], ['Spark plug', c => [c.plug, [0.4, 4.6, 0.4]], 1], ['Plug tip, where the spark jumps', c => [c.plug, [0.3, -0.5, 0.2]]], ['Injector with seven holes', c => [c.inj, [0, 2, 4.4]], 1], ['Camshaft lobe', c => [c.valves[1].cam, [0.6, 0, 1.4]]], ['Valve bucket', c => [c.valves[1].bucket, [1.2, 0, 0.6]]], ['Valve spring', c => [c.valves[0].spring, [-1, 1.6, 0.6]], 1], ['Valve guide', c => [c.valves[3].guide, [0.4, 0, 0]]], ['Intake valve', c => [c.valves[0].move, [-1.2, 0, 0.6]], 1], ['Exhaust valve', c => [c.valves[3].move, [1.2, 0, 0]], 1], ['Valve seat', c => [c.valves[1].seat, [1.6, 0, 0.4]]],
    ['Head gasket', c => [G.gasketRing[c.k], [RB, 0, 1]], 1], ['Compression rings', c => [c.rings[0], [-RB, 0, 0.8]], 1], ['Oil control ring', c => [c.rings[2], [-RB, 0, 0.8]]], ['Piston', c => [c.piston, [RB, 0, 0.8]], 1], ['Piston pin', c => [c.pin, [3.1, 0, 0]]], ['Connecting rod', c => [c.rod, [0.4, 8, 0.8]], 1], ['Rod bearing', c => [c.shell, [0.9, 1.4, 1.6]]], ['Rod cap and bolts', c => [c.cap, [0.4, -2.9, 0.8]]], ['Cylinder wall', c => [c.wall, [-RB, -5.4, -0.6]], 1], ['Oil jet', c => [c.jet, [0, 0, 0]]]].forEach(a => part(a[0], now(a[1]), Y, a[2]));

  // ---------- moving everything to one crank angle ----------
  const wrap = a => ((a + 360) % 720 + 720) % 720 - 360, col = new T3.Color();
  const lift = (a, v) => { const d = wrap(a - v.center); return Math.abs(d) < v.half ? Math.cos(d / v.half * 90 * rad) ** 2 * 0.92 : 0; };
  function heat(c) {                                                                      // paint the walls: hot at the top and at the bridges
    const { side, bridge } = c.metal;
    cyl.forEach((y, k) => { const p = y.wall.geometry.attributes.position, q = y.wall.geometry.attributes.color;
      for (let i = 0; i < p.count; i++) { const h = Math.max(0, Math.min(1, (p.getY(i) + 7.1) / 14.2)) ** 1.8, s = p.getX(i) / RB, near = Math.max(0, Math.abs(s) - 0.55) / 0.45, inner = !((k === 0 && s < 0) || (k === 3 && s > 0));
        const top = side + (inner ? near * (bridge - side) : 0); ramp(heatRamp, c.coolant + (top - c.coolant) * h, col); q.setXYZ(i, col.r, col.g, col.b); } q.needsUpdate = true; });
  }
  // o: angle, data[k] = {p,T,burnt} of the cycle that cylinder is in, spray [start,end], spark angle, explode 0..1, sick {drip, seep, soot}
  function pose(o) {
    const e = o.explode || 0;
    crank.rotation.x = o.angle * rad; cams.forEach(m => { m[0].rotation.x = m[1].rotation.x = o.angle / 2 * rad; });
    wheels.rotation.x += o.turbo || 0;
    cyl.forEach((c, k) => {
      const a = wrap(o.angle - OFF[k]), th = a * rad, d = o.data[k], i = Math.floor(a + 360) % 720, y = CR * Math.cos(th) + Math.sqrt(ROD * ROD - (CR * Math.sin(th)) ** 2), top = y + 2.8;
      c.angle = a; const mix = (from, to) => from + (to - from) * e; c.piston.position.set(X[k] + e * 15, mix(y, DECK + 6), 0); c.rings.forEach((r, j) => r.position.y = r.userData.y + e * (8.2 - j * 2)); c.pin.position.x = e * 8;
      c.rod.position.set(X[k] + e * 15, mix(CR * Math.cos(th), 6), mix(CR * Math.sin(th), 0)); c.rod.rotation.x = Math.asin(-CR * Math.sin(th) / ROD) * (1 - e); c.cap.position.y = -e * 4.5; c.shell.position.y = -e * 2.2;
      c.valves.forEach(v => { const l = lift(a, v); v.g.position.set(v.g.position.x, v.y + e * 6, v.z + v.side * e * 4); v.move.position.y = -l - e * 3; v.spring.position.y = 5.4 + e * 2.4; v.spring.scale.y = 1 - l / 3.6; v.bucket.position.y = 9.35 + e * 6.6; v.cam.position.y = 11.6 + e * 5.4; v.cam.rotation.x = (a - v.center) / 2 * rad; v.l = l; });
      c.plug.position.set(X[k] - e * 14, mix(DECK + 1.9, DECK + 1), 0); c.coil.position.set(X[k] - e * 14, DECK + 9.4 + e * 4, 0); c.inj.position.set(X[k] - e * 14, mix(DECK + 0.55, DECK - 13), 4.05);
      const burning = d.burnt[i], hot = d.T[i], firing = burning > 0.01 && a < 130 && e < 0.02;
      c.spark.visible = o.spark != null && Math.abs(a - o.spark) < 9 && !d.dead; c.spark.scale.setScalar(1 + Math.random() * 0.6);
      const h = Math.max(0.5, DECK + 0.9 - top); c.gas.visible = e < 0.02 && !!o.gas; c.gas.scale.y = h; c.gas.position.y = top + h / 2; ramp(gasRamp, hot, c.gas.material.color); c.gas.material.opacity = Math.min(0.62, 0.2 + 0.11 * Math.log(1 + Math.max(0, d.p[i])));
      const s = Math.cbrt(burning), w = Math.min(RB - 0.1, RB * s * 1.05), t = Math.min((h + 1.2) / 1.7, Math.max(0.3, RB * s)); c.flame.visible = firing; c.core.visible = firing && a < 70;
      const fade = Math.max(0.12, 1 - Math.max(0, a - 25) / 110); c.flame.material.opacity = 0.62 * fade; c.core.material.opacity = 0.8 * fade; c.flame.scale.set(w, t, w); c.core.scale.set(w * 0.6, t * 0.6, w * 0.6); c.flame.position.y = c.core.position.y = DECK + 1.2 - t * 0.55;
      c.spray.visible = e < 0.02 && o.spray.some(p => a > p[0] && a < p[1]); c.jet.visible = e < 0.02; const jl = Math.max(0.2, y - 1.4 - 8); c.jet.scale.y = jl; c.jet.position.y = 8 + jl / 2;
      const sick = o.sick || {}; c.puddle.visible = !!(sick.drip && sick.cyl.includes(k)); c.valves.forEach(v => v.soot.visible = !!(sick.soot && v.side > 0 && sick.cyl.includes(k)));
      c.drops.visible = !!((sick.seep || sick.drip) && sick.cyl.includes(k) && e < 0.02);
      if (c.drops.visible) c.drops.children.forEach((m, j) => { const u = (o.time * 0.35 + j / 9) % 1, dir = k === 1 ? 1 : -1; m.material.color.setHex(sick.seep ? 0x25f0cc : 0xffb300); if (sick.seep) m.position.set(X[k] + dir * (RB - 0.25 - u * 0.5), DECK - 0.4 - u * Math.max(0.6, DECK - top - 0.3), 1.9 - (j % 3) * 1.7); else m.position.set(X[k] + (j % 3 - 1) * 0.35, DECK + 0.5 - u * Math.max(0.5, DECK - top + 0.2), 3.7 - u * 2.6); });
    });
  }
  const moving = (dt, on) => flows.forEach(f => { if (f.g.visible && f.g.parent.visible) step(f, dt * f.o.speed * (f.port || 1)); });

  // ---------- what each view shows ----------
  function view(name, k) {
    shown = k; const whole = name === 'engine', one = name === 'parts';
    ['shell', 'bay', 'gearbox', 'wire', 'pipes'].forEach(n => G[n].visible = whole); crank.visible = !one; G.fly.visible = whole; cams.forEach(c => c[0].visible = c[1].visible = !one);
    G.core.children.forEach(m => { if (!cyl.some(c => c.g === m) && m !== crank && !cams.some(c => c[0] === m || c[1] === m)) m.visible = !one; });
    cyl.forEach(c => c.g.visible = !one || c.k === k); G.jacketBody.parent.children.forEach(m => m.visible = !one); slots.forEach(m => m.visible = !one);
    G.gasketRing.forEach((m, j) => m.visible = one ? j === k : !whole); G.gasket.visible = !one; M.gasket.opacity = whole ? 0.5 : 0.35;
    G.jacketBody.material.opacity = whole ? 0.16 : 0.3; flows.forEach(f => { f.inView = f.o.views.includes(name); if (f.o.parent && f.o.parent !== root) f.inView = !whole; if (one && f.kind !== 'air' && f.kind !== 'exhaust') f.inView = false; });
  }
  window.ENGINE = { root, parts, flows, cyl, G, pose, heat, view, moving, X, DECK, C, slots, V };
})();
