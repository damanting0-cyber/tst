// 비 오는 광장과 우비들 (three.js)
import * as T from 'three';
import { N, PLACES, LAMP_POS, TREES, HALF, BUS_STOP, ZONE } from './sim.js';
import { view, onView } from './view.js';

const M = HALF + 2.5;                          // 바닥 반폭. 건물과 도로는 여기에 맞춰 선다
const lam = (c, o) => new T.MeshLambertMaterial({ color: c, ...o });
const V = new T.Vector3(), Q = new T.Quaternion(), S = new T.Vector3(), E3 = new T.Euler();

export class World {
  constructor(canvas) {
    const r = this.r = new T.WebGLRenderer({ canvas, antialias: true });
    r.setPixelRatio(Math.min(devicePixelRatio, 2)); r.shadowMap.enabled = true; r.shadowMap.type = T.PCFSoftShadowMap;
    const s = this.s = new T.Scene(); s.background = new T.Color('#a5c8c5'); s.fog = new T.Fog('#a5c8c5', 18, 62);
    this.cam = new T.PerspectiveCamera(62, 1, 0.08, 130);
    this.hemi = new T.HemisphereLight('#eefaf8', '#5c7f80', 2.1); s.add(this.hemi);
    const d = this.sun = new T.DirectionalLight('#fff3dc', 1.7); d.position.set(-16, 30, 14); d.castShadow = true;
    d.shadow.mapSize.set(2048, 2048); Object.assign(d.shadow.camera, { left: -21, right: 21, top: 21, bottom: -21, near: 1, far: 80 }); d.shadow.bias = -0.0006; d.shadow.normalBias = 0.03; s.add(d);
    this.ground(); this.town(); this.props(); this.coats(); this.rain(); this.fx();
    this.resize(); onView(() => this.resize());
  }
  resize() { this.r.setSize(view.w, view.h, false); this.cam.aspect = view.w / view.h; this.cam.updateProjectionMatrix(); }
  add(geo, mat, x, y, z, sh = true) { const m = new T.Mesh(geo, mat); m.position.set(x, y, z); m.castShadow = sh; m.receiveShadow = true; this.s.add(m); return m; }
  box(w, h, d, c, x, y, z, sh) { return this.add(new T.BoxGeometry(w, h, d), typeof c === 'string' ? lam(c) : c, x, y, z, sh); }
  tex(w, h, f) { const c = document.createElement('canvas'); c.width = w; c.height = h; f(c.getContext('2d')); const t = new T.CanvasTexture(c); t.colorSpace = T.SRGBColorSpace; t.anisotropy = 8; return t; }

  ground() {
    const K = 2048 / (M * 2), t = this.tex(2048, 2048, g => {
      let q = 7; const R = () => (q = q * 16807 % 2147483647) / 2147483647;
      g.fillStyle = '#7fa6a4'; g.fillRect(0, 0, 2048, 2048);
      const n = Math.round(M * 2), w = 2048 / n;
      for (let i = 0; i < n; i++) for (let j = 0; j < n; j++) {
        const x = (i - n / 2 + .5), z = (j - n / 2 + .5), ring = Math.floor(Math.hypot(x, z) / 3) % 2;
        g.fillStyle = `hsl(${176 + R() * 8} ${18 + R() * 6}% ${(ring ? 56 : 61) + R() * 4}%)`; g.fillRect(i * w + 1, j * w + 1, w - 2, w - 2);
      }
      for (let i = 0; i < 18; i++) { // 웅덩이
        const x = R() * 2048, y = R() * 2048, a = 25 + R() * 60; g.fillStyle = 'rgba(214,238,236,.5)'; g.beginPath(); g.ellipse(x, y, a, a * .55, R() * 3, 0, 7); g.ellipse(x + a * .7, y + a * .2, a * .5, a * .3, 0, 0, 7); g.fill();
      }
    });
    const m = new T.Mesh(new T.PlaneGeometry(M * 2, M * 2), lam('#fff', { map: t })); m.rotation.x = -Math.PI / 2; m.receiveShadow = true; this.s.add(m);
    const o = new T.Mesh(new T.PlaneGeometry(220, 220), lam('#5f8688')); o.rotation.x = -Math.PI / 2; o.position.y = -.12; this.s.add(o);
    const road = new T.Mesh(new T.PlaneGeometry(220, 7), lam('#4d6a70')); road.rotation.x = -Math.PI / 2; road.position.set(0, -.08, M + 3.5); road.receiveShadow = true; this.s.add(road);
    for (let x = -80; x < 80; x += 5) { const l = new T.Mesh(new T.PlaneGeometry(2.4, .18), lam('#e8f2ee')); l.rotation.x = -Math.PI / 2; l.position.set(x, -.06, M + 3.5); this.s.add(l); }
  }
  town() {
    const col = ['#e98f74', '#f1ddb8', '#6fae9f', '#d9657a', '#f0b86a', '#88a9cf', '#efe9da', '#c2795b'], sh = ['책방', '사진관', '국수', '이발소', '빵집', '약국', '철물점', '다방', '문구', '세탁소', '떡집', '시계방'];
    let q = 11, n = 0; const R = () => (q = q * 16807 % 2147483647) / 2147483647;
    const side = (ax, az, dx, dz, rot, len) => {
      let p = -len; while (p < len) {
        const w = 6 + R() * 4, h = 6 + R() * 8, c = col[n % col.length], name = sh[n % sh.length], k = n++;
        const t = this.tex(256, 384, g => {
          g.fillStyle = c; g.fillRect(0, 0, 256, 384);
          const rows = Math.round(h / 3), rh = 270 / rows;
          for (let i = 0; i < rows; i++) for (let j = 0; j < 3; j++) { g.fillStyle = (i * 3 + j + k) % 4 ? '#48707a' : '#ffe9a8'; g.fillRect(24 + j * 76, 14 + i * rh, 54, rh * .62); g.fillStyle = 'rgba(255,255,255,.65)'; g.fillRect(20 + j * 76, 14 + i * rh + rh * .62, 62, 5); }
          g.fillStyle = '#fbf6e6'; g.fillRect(0, 282, 256, 38); g.fillStyle = '#12363d'; g.font = '30px Jua,sans-serif'; g.textAlign = 'center'; g.fillText(name, 128, 312);
          g.fillStyle = '#ffeebb'; g.fillRect(16, 326, 150, 58); g.fillStyle = '#35575f'; g.fillRect(182, 326, 54, 58);
        });
        const wall = lam(c), b = new T.Mesh(new T.BoxGeometry(w - .15, h, 6), [wall, wall, wall, wall, lam('#fff', { map: t }), wall]);
        b.position.set(ax + dx * (p + w / 2), h / 2, az + dz * (p + w / 2)); b.rotation.y = rot; this.s.add(b); p += w;
      }
    };
    const e = M + 4; side(0, -e, 1, 0, 0, 26); side(-e, 0, 0, 1, Math.PI / 2, 20); side(e, 0, 0, 1, -Math.PI / 2, 20); side(0, M + 11, 1, 0, Math.PI, 34);
  }
  sign(p) {
    const t = this.tex(256, 96, g => { g.fillStyle = p.c; g.beginPath(); g.roundRect(4, 4, 248, 74, 34); g.fill(); g.beginPath(); g.moveTo(112, 76); g.lineTo(144, 76); g.lineTo(128, 95); g.fill(); g.fillStyle = '#fff'; g.font = '46px Jua,"Apple SD Gothic Neo",sans-serif'; g.textAlign = 'center'; g.fillText(p.name, 128, 57); });
    const s = new T.Sprite(new T.SpriteMaterial({ map: t, depthTest: false, fog: false, transparent: true })); s.position.set(p.x, 4.6, p.z); s.renderOrder = 5; this.s.add(s); return s;
  }
  props() {
    const P = PLACES, cy = (a, b, h, n = 24) => new T.CylinderGeometry(a, b, h, n), stone = lam('#e3ebe4'), water = lam('#5fb3df', { emissive: '#1c5a80', emissiveIntensity: .4 }), ink = '#24474f';
    this.signs = P.map(p => this.sign(p));
    let p = P[0]; this.add(cy(2.2, 2.3, .6, 32), stone, p.x, .3, p.z); this.add(cy(1.9, 1.9, .1, 32), water, p.x, .58, p.z); this.add(cy(.4, .55, 1.6), stone, p.x, 1.1, p.z); this.add(cy(1, .4, .35), stone, p.x, 1.95, p.z); this.add(cy(.88, .88, .06), water, p.x, 2.13, p.z); this.add(new T.SphereGeometry(.35, 16, 12), water, p.x, 2.35, p.z);
    p = P[1]; { // 어묵 트럭
      const g = new T.Group(); g.position.set(p.x, 0, p.z); g.rotation.y = .5; this.s.add(g); const b = (w, h, d, c, x, y, z) => { const m = new T.Mesh(new T.BoxGeometry(w, h, d), lam(c)); m.position.set(x, y, z); m.castShadow = m.receiveShadow = true; g.add(m); return m; };
      b(3, 1.9, 1.9, '#e2553d', -.3, 1.5, 0); b(1.1, 1.3, 1.8, '#f3faf7', 1.7, 1.2, 0); b(.1, .6, 1.4, ink, 2.27, 1.45, 0); b(2.3, .9, .1, '#ffe9a8', -.3, 1.7, .95); b(2.5, .1, .6, '#f1ddb8', -.3, 1.2, 1.2);
      for (let i = 0; i < 6; i++) b(.44, .06, 1, i % 2 ? '#fff' : '#e2553d', -1.4 + i * .44, 2.4, 1.35).rotation.x = .3;
      for (const [x, z] of [[-1.2, .9], [1.5, .9], [-1.2, -.9], [1.5, -.9]]) { const w = new T.Mesh(cy(.4, .4, .3, 18), lam(ink)); w.rotation.x = Math.PI / 2; w.position.set(x, .4, z); g.add(w); }
    }
    p = P[2];[['#3f6fc4', -.62], ['#e8efe9', .62]].forEach(([c, o]) => { this.box(1, 2.1, 1.1, c, p.x, 1.05, p.z + o); this.box(.06, 1.1, .85, lam('#fff7c8', { emissive: '#ffe58a', emissiveIntensity: .5 }), p.x - .52, 1.35, p.z + o, false); for (let i = 0; i < 9; i++) this.box(.08, .2, .13, ['#d63a28', '#2f9b6b', '#f0a02e'][i % 3], p.x - .56, 1 + Math.floor(i / 3) * .35, p.z + o - .25 + i % 3 * .25, false); });
    p = P[3]; this.box(2.4, 1.9, 1.8, '#f6e6e6', p.x, .95, p.z); for (let i = 0; i < 6; i++) this.box(.45, .08, 2.9, i % 2 ? '#fff' : '#d6609a', p.x - 1.12 + i * .45, 2.1, p.z); for (let i = 0; i < 16; i++) { const a = i / 16 * 6.283, x = p.x + Math.sin(a) * 1.6, z = p.z + Math.cos(a) * 1.5; this.add(cy(.16, .12, .3, 10), lam('#a65b3a'), x, .15, z); this.add(new T.IcosahedronGeometry(.24, 0), lam(['#ef6a8b', '#ffd34d', '#b387e0', '#fff'][i % 4]), x, .45, z); }
    p = P[BUS_STOP]; this.box(3.6, .12, 1.4, '#1f8a78', p.x, 2.5, p.z); this.box(3.4, 1.8, .06, lam('#cfeef0', { transparent: true, opacity: .45 }), p.x, 1.4, p.z - .6, false); for (const o of [-1.7, 1.7]) this.box(.1, 2.5, .1, ink, p.x + o, 1.25, p.z - .6); this.box(2.4, .1, .45, '#c98d55', p.x, .55, p.z - .2);
    p = P[5]; for (const o of [-.65, .65]) { this.box(2, .1, .5, '#b5763f', p.x, .5, p.z + o); this.box(1.8, .45, .1, ink, p.x, .23, p.z + o); } this.box(2, .7, .1, '#b5763f', p.x, .95, p.z);
    for (const [x, z] of LAMP_POS) { this.add(cy(.07, .1, 3.8, 10), lam(ink), x, 1.9, z); this.add(new T.SphereGeometry(.28, 14, 10), lam('#fff3c4', { emissive: '#ffe28a', emissiveIntensity: .8 }), x, 3.9, z, false); }
    for (const [x, z] of TREES) { this.add(cy(.17, .24, 1.7, 8), lam('#7d5436'), x, .85, z); this.add(new T.IcosahedronGeometry(1.25, 1), lam('#4f9d7b', { flatShading: true }), x, 2.5, z); this.add(new T.IcosahedronGeometry(.8, 1), lam('#68b48c', { flatShading: true }), x + .5, 3.2, z + .2); }
    const bus = this.bus = new T.Group(), bb = (w, h, d, c, x, y, z) => { const m = new T.Mesh(new T.BoxGeometry(w, h, d), lam(c)); m.position.set(x, y, z); m.castShadow = true; bus.add(m); };
    bb(9, 2.3, 2.5, '#1f8a78', 0, 1.6, 0); bb(9.04, .8, 2.54, '#e9fbf4', 0, 2, 0); bb(9.1, .2, 2.6, '#f3faf7', 0, 2.85, 0); bb(1, 1.9, .1, ink, -2.8, 1.45, -1.27); for (let i = 0; i < 6; i++) bb(.12, .82, 2.6, '#1f8a78', -4 + i * 1.6, 2, 0);
    for (const x of [-3, 3]) for (const z of [-1.1, 1.1]) { const w = new T.Mesh(cy(.5, .5, .35, 18), lam('#1d3238')); w.rotation.x = Math.PI / 2; w.position.set(x, .5, z); bus.add(w); }
    this.busZ = M + 1.9; bus.position.set(-90, 0, this.busZ); this.s.add(bus);
  }
  coats() {
    const yel = lam('#ffd21f', { emissive: '#8a6200', emissiveIntensity: .75 }), dk = lam('#f0b414', { emissive: '#7a5200', emissiveIntensity: .6 }), red = lam('#d63a28'), face = lam('#33251f'), eye = new T.MeshBasicMaterial({ color: '#fff' });
    const pts = [[0, .34], [.47, .34], [.5, .4], [.44, .62], [.34, .95], [.24, 1.16], [0, 1.2]].map(a => new T.Vector2(...a));
    const mk = (g, m, n = N, sh = true) => { const i = new T.InstancedMesh(g, m, n); i.castShadow = sh; i.receiveShadow = false; i.frustumCulled = false; this.s.add(i); return i; };
    const hood = new T.SphereGeometry(.33, 20, 16); hood.scale(1, 1.05, 1); const pos = hood.attributes.position; for (let i = 0; i < pos.count; i++) { const y = pos.getY(i), z = pos.getZ(i); if (y > .1 && z < .1) pos.setZ(i, z - (y - .1) * .55); } hood.computeVertexNormals();
    const fg = new T.SphereGeometry(.24, 16, 12); fg.scale(1, 1.05, .5); const arm = new T.CapsuleGeometry(.09, .4, 4, 10); arm.translate(0, -.24, 0);
    const boot = new T.CapsuleGeometry(.11, .24, 4, 10); boot.translate(0, -.26, 0); const eg = new T.SphereGeometry(.035, 8, 8);
    const hem = new T.TorusGeometry(.485, .025, 6, 24); hem.rotateX(Math.PI / 2);
    this.I = { body: mk(new T.LatheGeometry(pts, 20), yel), hood: mk(hood, yel), hem: mk(hem, dk, N, false), face: mk(fg, face, N, false), eL: mk(eg, eye, N, false), eR: mk(eg, eye, N, false), aL: mk(arm, dk), aR: mk(arm, dk), bL: mk(boot, red), bR: mk(boot, red) };
    this.A = Array.from({ length: N }, () => ({ x: 0, z: 0, yaw: 0, ph: Math.random() * 6, w: 0, fall: 0, s: 1, seen: false }));
    this.M = new T.Matrix4(); this.L = new T.Matrix4();
    // 찌를 때만 보이는 우산
    this.umb = [0, 1].map(() => { const g = new T.Group(), c = new T.Mesh(new T.ConeGeometry(.13, 1, 10), red); c.rotation.x = Math.PI / 2; c.position.z = .75; const h = new T.Mesh(new T.CylinderGeometry(.025, .025, .5, 8), lam('#7a4a28')); h.rotation.x = Math.PI / 2; h.castShadow = c.castShadow = true; g.add(c, h); g.visible = false; this.s.add(g); return g; });
    this.air = this.umb.map(u => { const g = u.clone(); g.visible = false; this.s.add(g); return g; }); // 던진 우산
  }
  put(inst, i, base, x, y, z, rx = 0, ry = 0, rz = 0) { this.L.compose(V.set(x, y, z), Q.setFromEuler(E3.set(rx, ry, rz)), S.set(1, 1, 1)).premultiply(base); inst.setMatrixAt(i, this.L); }
  // st: Round.actor 결과. 사람도 AI도 같은 보간을 거쳐 움직임에 차이가 없다
  // from: 내 눈 위치. 지나가는 우비가 화면을 뚫지 않게 그릴 때만 살짝 밀어낸다
  coat(i, st, dt, snap, jab, hide, from) {
    const a = this.A[i];
    if (snap || !a.seen) { a.x = st.x; a.z = st.z; a.yaw = st.yaw; a.fall = st.dead ? 1 : 0; a.s = st.gone ? 0 : 1; a.w = 0; a.seen = true; }
    const px = a.x, pz = a.z, f = 1 - Math.exp(-dt * 14);
    a.x += (st.x - a.x) * f; a.z += (st.z - a.z) * f;
    let dy = Math.atan2(Math.sin(st.yaw - a.yaw), Math.cos(st.yaw - a.yaw)); a.yaw += dy * (1 - Math.exp(-dt * 9));
    a.ph += Math.hypot(a.x - px, a.z - pz) * 3.6; const e = 1 - Math.exp(-dt * 12);
    a.w += ((st.mv ? 1 : 0) - a.w) * e;
    a.fall += ((st.dead ? 1 : 0) - a.fall) * (1 - Math.exp(-dt * 7)); a.s += ((st.gone ? 0 : 1) - a.s) * (1 - Math.exp(-dt * 6));
    const sw = Math.sin(a.ph) * a.w * .55, bob = Math.abs(Math.cos(a.ph)) * .05 * a.w, I = this.I;
    const k = hide ? .0001 : Math.max(.0001, a.s);
    let gx = a.x, gz = a.z; if (from) { const ex = gx - from.x, ez = gz - from.z, d = Math.hypot(ex, ez) || .01; if (d < .95) { gx = from.x + ex / d * .95; gz = from.z + ez / d * .95; } }
    this.M.compose(V.set(gx, a.fall * .3 * k, gz), Q.setFromEuler(E3.set(-a.fall * 1.5, a.yaw, 0, 'YXZ')), S.set(k, k, k));
    E3.order = 'XYZ'; const B = this.M, y = bob;
    this.put(I.body, i, B, 0, y, 0, 0, 0, sw * .06); this.put(I.hem, i, B, 0, .38 + y, 0);
    this.put(I.hood, i, B, 0, 1.33 + y, 0);
    this.put(I.face, i, B, 0, 1.31 + y, .27); this.put(I.eL, i, B, -.085, 1.34 + y, .385); this.put(I.eR, i, B, .085, 1.34 + y, .385);
    this.put(I.aL, i, B, .3, 1.02 + y, 0, sw, 0, .35); this.put(I.aR, i, B, -.3, 1.02 + y, 0, jab === 2 ? -2.7 : jab ? -1.5 : -sw, 0, -.35);
    this.put(I.bL, i, B, .15, .38, 0, -sw); this.put(I.bR, i, B, -.15, .38, 0, sw);
    return a;
  }
  coatsDone() { for (const k in this.I) this.I[k].instanceMatrix.needsUpdate = true; }
  jab(k, a, p) { // 남이 보는 찌르기. p: 경과 0~0.8초
    const g = this.umb[k]; g.visible = p >= 0 && p < .8; if (!g.visible) return;
    const o = p < .28 ? -p * .9 : p < .4 ? .75 : .75 - (p - .4) * 1.4, y = a.yaw;
    g.scale.setScalar(1); g.position.set(a.x + Math.sin(y) * (.35 + o) - Math.cos(y) * .32, 1.02, a.z + Math.cos(y) * (.35 + o) + Math.sin(y) * .32); g.rotation.set(0, y, 0);
  }
  // 던진 우산. p: 던지기 시작한 뒤 초. 겨눌 때는 머리 위로 쳐들어 누구나 볼 수 있다
  toss(k, q, p, d, mine) {
    const g = this.air[k]; g.visible = !!q && p >= 0 && p < 7 && !(mine && p < q.wind); if (!g.visible) return;
    g.scale.setScalar(1.15); const sx = Math.sin(q.yaw), sz = Math.cos(q.yaw);
    if (p < q.wind) { g.scale.setScalar(1.25); g.position.set(q.x - sz * .42, 1.6, q.z + sx * .42); g.rotation.set(-1.1, q.yaw, 0, 'YXZ'); return; }
    const down = q.end >= 0 && d >= q.end, u = down ? q.end : d; // 떨어지면 바닥에 남아 있는다
    g.position.set(q.x + sx * (u + .3), down ? .12 : 1.35, q.z + sz * (u + .3)); g.rotation.set(0, q.yaw + (down ? .7 : 0), 0, 'YXZ');
  }
  hand(k, p, show, walk) { // 내 손의 우산 (1인칭)
    const g = this.umb[k]; g.visible = show; if (!show) return;
    const j = p >= 0 && p < .8, o = !j ? 0 : p < .28 ? -p * .7 : p < .4 ? .55 : Math.max(0, .55 - (p - .4) * 1.4);
    this.cam.updateMatrixWorld(); g.scale.setScalar(.6); V.set(j ? .16 : .4, (j ? -.2 : -.36) + walk, -.62 - o); this.cam.localToWorld(V); g.position.copy(V); g.quaternion.copy(this.cam.quaternion).multiply(Q.setFromEuler(E3.set(j ? -.06 : -.5, Math.PI + (j ? .15 : .25), 0, 'YXZ'))); E3.order = 'XYZ';
  }
  rain() {
    const n = this.rn = 650, p = this.rp = new Float32Array(n * 6), g = new T.BufferGeometry(); this.rq = Array.from({ length: n }, () => [Math.random() * 40 - 20, Math.random() * 16, Math.random() * 40 - 20, 15 + Math.random() * 7]);
    g.setAttribute('position', new T.BufferAttribute(p, 3)); this.rg = g; const m = new T.LineSegments(g, new T.LineBasicMaterial({ color: '#f4ffff', transparent: true, opacity: .42, fog: false })); m.frustumCulled = false; this.s.add(m);
  }
  fx() {
    const g = new T.SphereGeometry(.07, 6, 5); this.dn = 160; this.drops = new T.InstancedMesh(g, new T.MeshBasicMaterial({ color: '#fff' }), this.dn); this.drops.frustumCulled = false; this.s.add(this.drops);
    this.dq = Array.from({ length: this.dn }, () => ({ l: 0, x: 0, y: 0, z: 0, a: 0, b: 0, c: 0 })); this.di = 0;
    const ring = (r, c) => { const m = new T.Mesh(new T.RingGeometry(r, r + .13, 40), new T.MeshBasicMaterial({ color: c, transparent: true, opacity: .95, side: T.DoubleSide })); m.rotation.x = -Math.PI / 2; m.position.y = .05; m.visible = false; this.s.add(m); return m; };
    { const c = document.createElement('canvas'); c.width = c.height = 512; const g = c.getContext('2d'); g.fillStyle = g.strokeStyle = '#fff'; g.beginPath(); g.arc(256, 256, 250, 0, 7); g.globalAlpha = .4; g.fill(); g.globalAlpha = 1; g.lineWidth = 12; g.stroke();
      this.zone = new T.Mesh(new T.CircleGeometry(ZONE.r, 48), new T.MeshBasicMaterial({ map: new T.CanvasTexture(c), transparent: true, depthWrite: false })); this.zone.rotation.x = -Math.PI / 2; this.zone.position.set(ZONE.x, .03, ZONE.z); this.s.add(this.zone); }
    this.mark = ring(.62, '#d63a28'); this.reveal = [ring(.8, '#d63a28'), ring(.8, '#12363d')];
  }
  splash(x, z, n = 8, v = 1) { for (let i = 0; i < n; i++) { const d = this.dq[this.di = (this.di + 1) % this.dn], a = Math.random() * 6.28, s = (1 + Math.random() * 1.6) * v; Object.assign(d, { l: .6, x, y: .1, z, a: Math.sin(a) * s, b: 2.5 + Math.random() * 2, c: Math.cos(a) * s }); } }
  render(dt, look, still) {
    const p = this.rp;
    if (!still) this.rq.forEach((q, i) => { q[1] -= q[3] * dt; if (q[1] < 0) q[1] += 16; const x = look.x + q[0], z = look.z + q[2], j = i * 6; p[j] = x; p[j + 1] = q[1]; p[j + 2] = z; p[j + 3] = x + .05; p[j + 4] = q[1] + .55; p[j + 5] = z; });
    this.rg.attributes.position.needsUpdate = true;
    this.dq.forEach((d, i) => { d.l -= dt; const k = d.l > 0 ? Math.min(1, d.l * 3) : 0; d.b -= 11 * dt; d.x += d.a * dt; d.y = Math.max(.02, d.y + d.b * dt); d.z += d.c * dt; this.L.compose(V.set(d.x, d.y, d.z), Q.identity(), S.setScalar(k || .0001)); this.drops.setMatrixAt(i, this.L); }); this.drops.instanceMatrix.needsUpdate = true;
    // 간판은 거리와 무관하게 읽을 수 있는 크기
    for (const s of this.signs) { const d = Math.max(9, this.cam.position.distanceTo(s.position)), k = d * (view.w < 640 ? .062 : view.h < 480 ? .11 : .072) * Math.min(1.25, 1 / Math.max(.6, Math.min(1, this.cam.aspect))); s.scale.set(k * 1.6, k * .6, 1); }
    this.r.render(this.s, this.cam);
  }
}
