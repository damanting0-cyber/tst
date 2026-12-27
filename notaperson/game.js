import * as Sim from './sim.js';
import { World } from './world.js';
import { Net } from './net.js';
import { wake, mute, sfx } from './sound.js';
const { Round, Bot, PLACES, N, NEED, STAND, BELL_DELAY, LAST_BUS, END, FREEZE } = Sim;

const $ = i => document.getElementById(i), esc = document.createElement.bind(document);
const store = { get(k, d) { try { return JSON.parse(localStorage.getItem('nap.' + k)) ?? d; } catch { return d; } }, set(k, v) { try { localStorage.setItem('nap.' + k, JSON.stringify(v)); } catch { } } };
const coarse = matchMedia('(pointer:coarse)').matches, calmMotion = matchMedia('(prefers-reduced-motion:reduce)').matches;
document.body.classList.toggle('coarse', coarse);
const CHIP = ['분', '어', '전', '자', '꽃', '정', '벤', '게'];

await Promise.race([document.fonts.load('40px Jua', '분수어묵트럭'), new Promise(r => setTimeout(r, 2500))]).catch(() => { });
let W;
try { W = new World($('c')); } catch (e) { $('load').textContent = '이 브라우저에서 3D 화면(WebGL)을 켤 수 없어 게임을 시작하지 못합니다.'; throw e; }
$('load').hidden = true;

const net = new Net();
let mode = null, level = store.get('level', 'normal'), G = null, score = [0, 0], muted = store.get('mute', false), first = !store.get('seen', false);
let cy = 0, pitch = .34;                       // 따라가는 카메라 각도
const demo = new Round(20240); demo.H.forEach(h => { h.x = 60; h.z = 60; });
const keys = new Set(), sticks = [mkStick(), mkStick()], held = [{}, {}];
function mkStick() { return { id: null, x0: 0, y0: 0, dx: 0, dy: 0, el: null }; }
const me = () => G ? G.me : 0;

// ───────── 판 시작 / 끝
function begin(seed, t0) {
  G = { r: new Round(seed), seed, t0, me: mode === 'net' && !net.host ? 1 : 0, over: null, snap: true, last: -3, bells: [0, 0], warned: -1, struck: -1, trail: [[], []], kills: 0, buf: [], bus: false, splash: {}, tick: 9, paused: 0 };
  if (mode === 'solo') G.bot = new Bot(G.r, 1, level);
  const h = G.r.H[G.me]; cy = Math.atan2(-h.x, -h.z); h.yaw = cy; pitch = .34;
  W.bus.position.x = -90; W.reveal.forEach(m => m.visible = false); W.mark.visible = false;
  for (const id of ['menu', 'res', 'wait', 'pause', 'rules']) $(id).hidden = true;
  $('hud').hidden = false; $('toast').textContent = ''; $('quit').textContent = mode === 'net' ? '나가기' : '멈춤'; panels(); touchUI(); chatPlace('game'); turnCheck();
  $('hint').textContent = coarse ? '' : mode === 'local' ? '1P  WASD 걷기, F 찌르기, G 몸짓, 왼쪽 Shift 달리기   |   2P  방향키 걷기, / 찌르기, . 몸짓, 오른쪽 Shift 달리기' : 'WASD 걷기, 마우스 둘러보기, 클릭이나 F 찌르기, E 몸짓, Shift 달리기' + (mode === 'net' ? ', Enter 채팅' : '');
  $('hint').hidden = coarse; { const g = G; setTimeout(() => { if (G === g) $('hint').hidden = true; }, score[0] + score[1] ? 6000 : 16000); }
  say(mode === 'local' ? '움직여서 내가 누군지 찾으세요. 티 나지 않게!' : ['나는 화면 가운데 우비입니다', `볼일 ${NEED}곳을 보거나, 상대를 먼저 찌르세요`][+(score[0] + score[1] > 0)], '', 5500);
  $('c').focus();
}
function start(m) {
  wake(); landscape(); mode = m; score = [0, 0];
  if (first) { first = false; store.set('seen', true); $('rulesX').textContent = '시작'; $('rules').hidden = false; $('rulesX').onclick = () => { $('rulesX').textContent = '알겠어요'; $('rulesX').onclick = shut; go(); }; } else go();
}
function shut() { $('rules').hidden = true; }
function go() {
  $('rules').hidden = true; lock();
  if (mode === 'net') { $('menu').hidden = true; $('wait').hidden = false; net.wait(); waitText(); chatPlace('wait'); }
  else begin(Math.floor(Math.random() * 2 ** 31), Date.now() + 3200);
}
const clock = () => mode === 'net' && !net.host ? Date.now() + G.off : Date.now();
const time = () => (G.paused || clock()) / 1000 - G.t0 / 1000;

function finish(o) {
  if (G.over) return; G.over = { ...o, at: performance.now() };
  if (o.w >= 0) score[o.w]++;
  if (document.pointerLockElement) document.exitPointerLock();
  W.mark.visible = false;
  const mine = mode === 'local' || o.w === G.me; o.w < 0 ? sfx.tick() : mine ? sfx.win() : sfx.lose();
  const cur = G; setTimeout(() => { if (G === cur) result(); }, 2400);
}
const jong = n => { const c = n.charCodeAt(n.length - 1); return c >= 0xAC00 && c <= 0xD7A3 ? (c - 0xAC00) % 28 > 0 : /[013678LMNRlmnr]$/.test(n); };
const ga = n => n + (jong(n) ? '이' : '가'), nn = n => n + (jong(n) ? '은' : '는');
const nm = k => mode === 'local' ? `${k + 1}P` : k === G.me ? '나' : mode === 'solo' ? '봇' : foeName;
function result() {
  const o = G.over, r = G.r, won = o.w === G.me, end = Math.max(...score) >= 2 && score[0] !== score[1];
  const local = mode === 'local', who = o.w < 0 ? null : nm(o.w);
  if (mode === 'net' && end) net.set({ st: 'end' });               // 자리를 비워 다음 사람이 들어오게
  $('resT').textContent = o.w < 0 ? '무승부' : local ? `${who} ${end ? '최종 승리' : '승리'}` : won ? (end ? '최종 승리! 완벽한 AI 연기였어요' : '이겼습니다') : (end ? '최종 패배. 사람인 게 티 났어요' : '졌습니다');
  $('score').textContent = `${score[G.me]} 대 ${score[1 - G.me]}`;
  $('resP').textContent = o.why === 'kill' ? (local ? `${ga(who)} 상대를 찔렀습니다.` : won ? '상대를 찾아 찔렀습니다.' : '상대에게 찔렸습니다.') : o.why === 'errand' ? `${local || !won ? ga(who) : '내가'} 볼일 ${NEED}곳을 먼저 마쳤습니다.` : o.w < 0 ? '시간이 끝날 때까지 볼일 수가 같았습니다.' : `시간이 끝났고, ${who === '나' ? '내가' : ga(who)} 볼일을 더 많이 봤습니다.`;
  const ul = $('resL'); ul.textContent = '';
  for (const k of [G.me, 1 - G.me]) { const li = esc('li'), i = esc('span'); i.textContent = nm(k); i.style.color = COL[k === G.me ? 0 : 1]; const w = r.kills.filter(v => v.by === k && !r.who.includes(v.target)).length; li.append(i, ` : 볼일 ${r.H[k].done.length}곳, 엉뚱한 우비 ${w}명`); ul.append(li); }
  map(); W.reveal.forEach(m => m.visible = false);
  $('next').textContent = end ? '한 번 더' : '다음 판'; $('next').hidden = false;
  if (mode === 'net') { $('next').hidden = !end; if (!end) { const li = esc('li'); li.textContent = '잠시 뒤 다음 판이 시작됩니다.'; ul.append(li); } }
  chatPlace('res'); $('res').hidden = false; ($('next').hidden ? $('resX') : $('next')).focus({ preventScroll: true }); $('res').firstElementChild.scrollTop = 0;
  G.end = end;
}
const COL = ['#d63a28', '#12363d'];
function map() { // 두 사람의 동선 공개
  const c = $('map'), g = c.getContext('2d'), K = 460 / 50, P = v => (v + 25) * K; g.clearRect(0, 0, 460, 460);
  g.font = '20px Jua,sans-serif'; g.textAlign = 'center';
  for (const p of PLACES) { g.fillStyle = p.c; g.globalAlpha = .4; g.beginPath(); g.arc(P(p.x), P(p.z), p.r * K, 0, 7); g.fill(); g.globalAlpha = 1; g.fillStyle = '#fff'; g.fillText(p.name, P(p.x), P(p.z) + 7); }
  for (const k of [1 - G.me, G.me]) { const t = G.trail[k]; if (!t.length) continue; g.strokeStyle = g.fillStyle = COL[k === G.me ? 0 : 1]; g.lineWidth = 5; g.lineJoin = 'round'; g.beginPath(); t.forEach(([x, z], i) => i ? g.lineTo(P(x), P(z)) : g.moveTo(P(x), P(z))); g.stroke(); const e = t[t.length - 1]; g.beginPath(); g.arc(P(e[0]), P(e[1]), 11, 0, 7); g.fill(); }
}
function home() {
  G = null; mode = null; net.stop(); if (document.pointerLockElement) document.exitPointerLock();
  for (const id of ['hud', 'res', 'wait', 'pause']) $(id).hidden = true; $('menu').hidden = false; $('turn').hidden = true; chatPlace('menu'); if (document.fullscreenElement) document.exitFullscreen().catch(() => { }); W.mark.visible = false; W.umb.forEach(u => u.visible = false); W.reveal.forEach(m => m.visible = false); W.bus.position.x = -90; W.A.forEach(a => a.seen = false); netText();
}

// ───────── 화면 글
function say(t, cls = '', ms = 3200) { const d = esc('div'); d.textContent = t; d.className = cls; const b = $('toast'); b.append(d); while (b.children.length > 3) b.firstChild.remove(); setTimeout(() => d.remove(), ms); }
function panels() {
  for (const slot of [0, 1]) {
    const k = slot ? 1 - me() : me(), p = $('p' + slot), full = mode === 'local' || slot === 0;
    p.innerHTML = `<header><span></span><span class="wins">${[0, 1].map(i => `<i class="${score[k] > i ? 'on' : ''}"></i>`).join('')}</span></header><div class="chips">${CHIP.map(c => `<b>${c}</b>`).join('')}</div><div class="meter"><span class="n"></span><span class="u"></span></div>${mode === 'local' ? '<div class="bar"><i></i></div>' : ''}`;
    p.querySelector('header span').textContent = nm(k); p._k = k; p._full = full; p._s = '';
  }
}
const known = (k, t) => { const h = G.r.H[k]; return mode !== 'local' && k === G.me ? h.done : h.done.filter(d => t >= d.t + BELL_DELAY); };
function hud(t) {
  for (const slot of [0, 1]) {
    const p = $('p' + slot), h = G.r.H[p._k], d = known(p._k, t), s = d.map(v => v.p).join() + '|' + h.umb;
    if (s !== p._s) {
      p._s = s; p.querySelectorAll('.chips b').forEach((b, i) => { const on = d.some(v => v.p === i); b.className = on ? 'on' : ''; b.style.background = on ? PLACES[i].c : ''; });
      p.querySelector('.n').textContent = `볼일 ${d.length}/${NEED}`; p.querySelector('.u').textContent = p._full ? `우산 ${h.umb}개` : '';
    }
    if (mode === 'local') p.querySelector('.bar i').style.width = h.prog / STAND * 100 + '%';
  }
  const h = G.r.H[G.me];
  if (mode !== 'local') { $('ring').hidden = !h.prog; if (h.prog) $('ring').querySelector('span').textContent = `${PLACES[h.zone].name}에서 볼일 보는 중`; $('ring').querySelector('i').style.width = h.prog / STAND * 100 + '%'; W.signs.forEach((s, i) => s.material.opacity = h.done.some(d => d.p === i) ? .3 : 1); }
  else { $('ring').hidden = true; W.signs.forEach(s => s.material.opacity = 1); }
  const left = Math.max(0, Math.ceil(END - Math.max(0, t))), c = $('clock');
  c.firstChild.textContent = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`; c.lastChild.textContent = t < LAST_BUS ? `막차까지 ${Math.ceil(LAST_BUS - Math.max(0, t))}초` : `남은 AI ${G.r.crowd(t)}명`;
  $('big').textContent = t < 0 ? Math.min(3, Math.ceil(-t)) : '';
}

// ───────── 입력
const down = c => keys.has(c);
function input(k) { // {dx,dz,run}: 카메라 기준 → 월드
  let x = 0, y = 0, run = false;
  const s = sticks[k];
  if (mode === 'local') {
    const K = k ? ['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'ShiftRight'] : ['KeyA', 'KeyD', 'KeyW', 'KeyS', 'ShiftLeft'];
    x = down(K[1]) - down(K[0]); y = down(K[2]) - down(K[3]); run = down(K[4]);
  } else {
    x = (down('KeyD') || down('ArrowRight')) - (down('KeyA') || down('ArrowLeft')); y = (down('KeyW') || down('ArrowUp')) - (down('KeyS') || down('ArrowDown')); run = down('ShiftLeft') || down('ShiftRight');
  }
  if (s.id !== null && Math.hypot(s.dx, s.dy) > 12) { x = s.dx; y = -s.dy; }
  run ||= !!held[k].run;
  const a = mode === 'local' ? Math.PI : cy;
  return { dx: Math.sin(a) * y - Math.cos(a) * x, dz: Math.cos(a) * y + Math.sin(a) * x, run };
}
const playing = () => G && !G.over && !G.paused && $('pause').hidden;
function jab(k) {
  if (!playing()) return; const t = time(), h = G.r.H[k];
  if (G.r.attack(k, t)) sfx.jab();
  else if (mode !== 'local' && t > 0 && h.umb < 1) say('우산이 없어요. 볼일을 보면 하나 생깁니다', '', 1800);
}
const mine = () => mode === 'local' ? 0 : G.me;
addEventListener('keydown', e => {
  if (/^(sayT|nick)$/.test(e.target.id)) return;
  if (mode === 'net' && e.code === 'Enter' && G && !G.over && $('pause').hidden) { e.preventDefault(); openChat(); return; }
  if (e.code === 'Escape' && G && !G.over) { pause(); return; }
  if (!playing()) return;
  if (/^(Arrow|Space|Slash|Period|Key[WASDFGEQ]$)/.test(e.code) && !e.ctrlKey && !e.metaKey) e.preventDefault();
  if (e.repeat) return; keys.add(e.code); const t = time();
  if (mode === 'local') { if (e.code === 'KeyF') jab(0); if (e.code === 'KeyG') G.r.gesture(0, t); if (e.code === 'Slash' || e.code === 'Enter') jab(1); if (e.code === 'Period') G.r.gesture(1, t); }
  else { if (e.code === 'KeyF' || e.code === 'Space') jab(G.me); if (e.code === 'KeyE' || e.code === 'KeyQ') G.r.gesture(G.me, t); }
});
addEventListener('keyup', e => { keys.delete(e.code); if (e.key === 'Shift') { keys.delete('ShiftLeft'); keys.delete('ShiftRight'); } });
addEventListener('blur', () => { keys.clear(); if (G && !G.over && mode !== 'net' && time() > 0) pause(); });
function lock() { if (coarse || mode === 'local') return; try { $('c').requestPointerLock()?.catch?.(() => { }); } catch { } }
let hadLock = false;
document.addEventListener('pointerlockchange', () => { const l = !!document.pointerLockElement; if (hadLock && !l && playing() && $('say').hidden) pause(); hadLock = l; });
const look = (dx, dy, s) => { cy -= dx * s; pitch = Math.max(.08, Math.min(1.1, pitch + dy * s * .8)); };
const cv = $('c'); let drag = null;
cv.addEventListener('contextmenu', e => e.preventDefault());
cv.addEventListener('pointerdown', e => {
  if (!playing()) return;
  if (e.pointerType === 'mouse') { if (mode === 'local') return; if (document.pointerLockElement) { if (e.button === 0) jab(G.me); return; } drag = { id: e.pointerId, m: 0 }; cv.setPointerCapture(e.pointerId); return; }
  const left = e.clientX < innerWidth / 2, k = mode === 'local' ? (left ? 0 : 1) : 0;
  if (mode === 'local' || left) { const s = sticks[k]; if (s.id !== null) return; Object.assign(s, { id: e.pointerId, x0: e.clientX, y0: e.clientY, dx: 0, dy: 0 }); s.el = esc('div'); s.el.className = 'st'; s.el.innerHTML = '<i></i>'; s.el.style.left = e.clientX + 'px'; s.el.style.top = e.clientY + 'px'; $('touch').append(s.el); }
  else drag = { id: e.pointerId, m: 0, x: e.clientX, y: e.clientY };
  cv.setPointerCapture(e.pointerId);
});
addEventListener('pointermove', e => {
  if (document.pointerLockElement && mode !== 'local') { look(e.movementX, e.movementY, .0026); return; }
  if (drag && drag.id === e.pointerId) { const t = drag.x !== undefined, dx = t ? e.clientX - drag.x : e.movementX, dy = t ? e.clientY - drag.y : e.movementY; if (t) { drag.x = e.clientX; drag.y = e.clientY; } drag.m += Math.abs(dx) + Math.abs(dy); look(dx, dy, .0052); }
  for (const s of sticks) if (s.id === e.pointerId) { s.dx = e.clientX - s.x0; s.dy = e.clientY - s.y0; const l = Math.max(1, Math.hypot(s.dx, s.dy) / 50); s.el.firstChild.style.transform = `translate(${s.dx / l}px,${s.dy / l}px)`; }
});
const up = e => { if (drag?.id === e.pointerId) { if (e.type === 'pointerup' && drag.x === undefined && drag.m < 5 && playing()) jab(G.me); drag = null; } for (const s of sticks) if (s.id === e.pointerId) { s.el?.remove(); s.id = null; s.dx = s.dy = 0; } };
addEventListener('pointerup', up); addEventListener('pointercancel', up);
function touchUI() {
  const b = $('touch'); b.textContent = ''; sticks.forEach(s => { s.id = null; s.dx = s.dy = 0; }); held[0] = {}; held[1] = {}; if (!coarse) return;
  const mk = (k, txt, css, cls, dn, uP) => { const e = esc('button'); e.className = 'bt ' + cls; e.textContent = txt; e.style.cssText = css; e.onpointerdown = v => { v.preventDefault(); e.setPointerCapture(v.pointerId); dn(); }; if (uP) e.onpointerup = e.onpointercancel = uP; b.append(e); };
  const set = (k, side, bot) => { const p = o => `${side}:calc(${o}px + var(--${side[0]}));`;
    mk(k, '찌르기', p(18) + `bottom:calc(${bot}px + var(--b))`, 'a', () => jab(mode === 'local' ? k : G.me));
    mk(k, '달리기', p(122) + `bottom:calc(${bot}px + var(--b))`, '', () => held[k].run = true, () => held[k].run = false);
    mk(k, '몸짓', p(28) + `bottom:calc(${bot + 104}px + var(--b))`, '', () => playing() && G.r.gesture(mode === 'local' ? k : G.me, time())); };
  if (mode === 'local') { set(0, 'left', innerHeight < 480 ? 16 : 24); set(1, 'right', innerHeight < 480 ? 16 : 24); } else set(0, 'right', 24);
}
function pause() {
  if (!G || G.over || !$('pause').hidden) return; keys.clear();
  if (mode !== 'net') G.paused ||= clock();
  $('pauseT').textContent = mode === 'net' ? '게임은 계속되고 있어요' : '잠깐 멈췄어요'; $('pauseP').textContent = mode === 'net' ? '온라인 판은 멈출 수 없습니다. 나가면 상대가 이깁니다.' : '이번 판은 그대로 남아 있습니다.';
  $('pause').hidden = false; if (document.pointerLockElement) document.exitPointerLock(); $('resume').focus();
}
const unpause = () => { if (G?.paused) { G.t0 += Date.now() - G.paused; G.paused = 0; } };
$('resume').onclick = () => { $('pause').hidden = true; unpause(); lock(); $('c').focus(); };
$('leave').onclick = $('resX').onclick = home; $('waitX').onclick = home; $('quit').onclick = pause;
$('next').onclick = () => { if (G.end) score = [0, 0]; if (mode === 'net') { G = null; $('hud').hidden = true; $('res').hidden = true; go(); } else go(); };
$('mSolo').onclick = () => start('solo'); $('mLocal').onclick = () => start('local'); $('mNet').onclick = () => { if (net.room && net.state !== 'none') start('net'); else { $('netS').textContent = '이 화면에서는 연결할 수 없어요'; } };
$('mRules').onclick = () => { $('rules').hidden = false; $('rulesX').focus(); }; $('rulesX').onclick = shut;
$('keys').textContent = coarse ? '가로로 들고 합니다. 왼쪽 화면을 끌어 걷고, 오른쪽 화면을 끌어 둘러봅니다. 한 화면에서 둘이 할 때는 왼쪽 절반이 1P, 오른쪽 절반이 2P입니다.' : 'WASD로 걷고 마우스로 둘러봅니다. 클릭이나 F는 찌르기, E는 AI 같은 몸짓, Shift는 달리기, 온라인에서 Enter는 채팅입니다. 한 화면에서 둘이 할 때 2P는 방향키, /(찌르기), .(몸짓), 오른쪽 Shift를 씁니다.';
const snd = () => { mute(muted); $('mSnd').textContent = muted ? '소리 켜기' : '소리 끄기'; }; $('mSnd').onclick = () => { muted = !muted; store.set('mute', muted); snd(); }; snd();
const lv = () => $('lv').querySelectorAll('button').forEach(b => b.setAttribute('aria-pressed', b.dataset.l === level)); $('lv').onclick = e => { const l = e.target.dataset.l; if (l) { level = l; store.set('level', l); lv(); } }; lv();

// ───────── 가로 화면 (휴대폰)
let upright = false;                           // 세로로 계속하기를 골랐는지
const portrait = matchMedia('(orientation:portrait)');
function landscape() { // 되는 기기에서는 전체 화면으로 바꾸고 가로로 고정한다
  if (!coarse || !document.documentElement.requestFullscreen) return;
  document.documentElement.requestFullscreen().then(() => screen.orientation?.lock?.('landscape')).catch(() => { });
}
function turnCheck() {
  if (!coarse || !G || G.over) return;
  const need = portrait.matches && !upright; if (need === !$('turn').hidden) return;
  $('turn').hidden = !need;
  if (mode !== 'net') { if (need) G.paused ||= clock(); else if ($('pause').hidden) unpause(); }
}
portrait.addEventListener('change', turnCheck);
$('turnG').hidden = !document.documentElement.requestFullscreen; $('turnG').onclick = () => landscape();
$('turnX').onclick = () => { upright = true; turnCheck(); };

// ───────── 월드채팅: 각자 최근 말 6개를 presence에 실어 두고, 모두의 것을 모아 보여 준다.
// 그래서 유실이 없고, 늦게 들어온 사람도 최근 대화를 본다.
const QUICK = ['같이 할 사람?', '너지?', '봤다', '나 AI인데', 'ㅋㅋㅋ', '한 판 더!'];
const clean = (v, n) => String(v).replace(/[\p{Cc}\p{Cf}]/gu, '').trim().slice(0, n);
let nick = clean(store.get('nick', ''), 10) || '우비' + Math.floor(100 + Math.random() * 900), sent = [], lastSay = 0; const got = {};
store.set('nick', nick); $('nick').value = nick;
$('nick').onchange = () => { nick = clean($('nick').value, 10) || nick; $('nick').value = nick; store.set('nick', nick); net.set({ nk: nick }); };
const nickOf = p => typeof p?.nk === 'string' && clean(p.nk, 10) || '상대';
let place = 'menu';
function chatPlace(w) { // 메뉴·대기·결과에서는 카드 안, 판 중에는 화면 위에 띄운다
  place = w; const on = net.state !== 'none' && (w !== 'game' && w !== 'res' || mode === 'net'), typing = document.activeElement === $('sayT');
  $('menuC').hidden = !on; $('chatB').hidden = !(on && w === 'game'); $('chat').hidden = $('say').hidden = !on; if (!on) return;
  const box = { menu: 'menuC', wait: 'waitC', res: 'resC' }[w];
  if (box) $(box).append($('chat'), $('say')); else { $('hud').after($('chat'), $('say')); $('say').hidden = !typing; [...$('log').children].slice(0, -3).forEach(e => e.classList.add('old')); setTimeout(() => [...$('log').children].forEach(e => { if (Date.now() - e._t > 7000) e.classList.add('old'); }), 7500); }
  $('log').scrollTop = 1e6; if (typing) $('sayT').focus();
}
function openChat() { keys.clear(); $('say').hidden = false; $('sayT').focus(); }
function closeChat() { if (place !== 'game') return; $('say').hidden = true; $('sayT').blur(); $('c').focus(); }
function chatAdd(name, text, mine) {
  const d = esc('div'), b = esc('b'); b.textContent = name; d.append(b, text); d.className = mine ? 'me' : ''; d._t = Date.now(); const l = $('log'); l.append(d);
  while (l.children.length > 50) l.firstChild.remove();
  if (place === 'game') [...l.children].slice(0, -4).forEach(e => e.classList.add('old')); setTimeout(() => d.classList.add('old'), 10000); l.scrollTop = 1e6;
}
function chatSend(text) {
  text = clean(text, 60); const now = Date.now(); if (!text) return true;
  if (now - lastSay < 600) return false;
  lastSay = now; sent = [...sent, [now, text]].slice(-6); net.set({ ch: sent, nk: nick }); chatAdd(nick, text, true); return true;
}
function chatPull() {
  const fresh = [];
  for (const p of net.others()) {
    if (!Array.isArray(p.presence.ch)) continue; const seen = got[p.peer] || 0;
    for (const m of p.presence.ch.slice(-6)) if (Array.isArray(m) && num(m[0]) && m[0] > seen && typeof m[1] === 'string' && clean(m[1], 60)) { got[p.peer] = Math.max(got[p.peer] || 0, m[0]); fresh.push([m[0], nickOf(p.presence), clean(m[1], 60)]); }
  }
  fresh.sort((a, b) => a[0] - b[0]).forEach(m => chatAdd(m[1], m[2], false)); if (fresh.length) sfx.chat();
}
$('say').onsubmit = e => { e.preventDefault(); if (!chatSend($('sayT').value)) return; $('sayT').value = ''; closeChat(); };
// 한글 조합 중의 Enter는 글자를 확정할 뿐이므로 보내지 않는다
$('sayT').onkeydown = e => { if (e.key === 'Enter' && (e.isComposing || e.keyCode === 229)) e.preventDefault(); if (e.key === 'Escape') { e.preventDefault(); closeChat(); } };
$('chatB').onclick = openChat; $('sayX').onclick = closeChat;
for (const q of QUICK) { const b = esc('button'); b.type = 'button'; b.textContent = q; b.onclick = () => { chatSend(q); closeChat(); }; $('sayQ').append(b); }

// ───────── 온라인
let lostAt = 0;
const link = () => net.room?.status || 'on', num = v => typeof v === 'number' && Number.isFinite(v);
function netText() {
  const n = net.others().length, w = net.waiting();
  $('netS').textContent = Date.now() - lostAt < 8000 ? '상대가 나갔습니다' : net.state === 'init' || link() === 'wait' ? '연결하는 중' : net.state === 'none' ? '지금은 연결할 수 없어요' : link() === 'fail' ? '다시 연결하는 중' : net.busy() ? '두 명이 게임 중' : w ? '1명이 기다리는 중!' : `${n + 1}명 접속 중`;
}
function waitText() {
  const n = net.others().length;
  $('waitP').textContent = link() === 'fail' ? '서버에 닿지 않아 다시 연결하고 있습니다.' : net.busy() ? '방은 하나뿐이고 지금 두 명이 게임 중입니다. 끝나면 이어서 들어갑니다.' : n ? `나 말고 ${n}명이 접속해 있습니다. 누가 "온라인으로 둘이"를 누르면 바로 시작합니다. 채팅으로 불러 보세요.` : '아직 나뿐입니다. 친구에게 링크를 보내고, 친구도 "온라인으로 둘이"를 누르면 바로 시작합니다.';
}
$('linkB').hidden = !!window.claude;
$('linkB').onclick = async () => { const url = location.origin + location.pathname; try { if (coarse && navigator.share) await navigator.share({ title: '사람 아님', url }); else { await navigator.clipboard.writeText(url); $('linkB').textContent = '복사했어요'; setTimeout(() => $('linkB').textContent = '초대 링크 복사', 2500); } } catch { } };
net.onStatus = () => { netText(); chatPull(); if (net.state === 'none') chatPlace(place); if (!$('wait').hidden) waitText(); };
let rd = null, seenRd = 0, mid = 0;
let foeName = '상대';
net.onMatch = () => { foeName = nickOf(net.data()); score = [0, 0]; seenRd = 0; rd = null; mid = Math.floor(Math.random() * 1e9); if (net.host) hostRound(1); };
net.onLost = () => { if (mode !== 'net') return; if (!G || G.over && G.end) { if (!G) { net.wait(); } return; } home(); lostAt = Date.now(); netText(); };
function hostRound(n) { rd = { mid, n, seed: Math.floor(Math.random() * 2 ** 31), t0: Date.now() + 5000, res: null }; net.set({ rd, g: null }); begin(rd.seed, rd.t0); }
let sentAt = 0;
function netStep(t) {
  const d = net.data(), now = performance.now(); 
  if (!net.host) { // 손님: 방장의 판 정보를 따른다
    const q = d?.rd;
    if (q && num(q.seed) && num(q.t0) && num(q.n) && net.rtt < Infinity) {
      if (q.mid + '/' + q.n !== seenRd) { seenRd = q.mid + '/' + q.n; begin(q.seed, q.t0); G.off = net.off; G.key = seenRd; net.set({ g: null }); return; }
      if (G && !G.over && G.key === seenRd && q.res && [-1, 0, 1].includes(q.res.w)) { pull(d); finish({ w: q.res.w, why: String(q.res.why), t: +q.res.t || t }); }
    }
  }
  if (!G) return;
  const key = net.host ? rd.mid + '/' + rd.n : G.key;
  if (now - sentAt > 75) { const h = G.r.H[G.me], f = v => Math.round(v * 100) / 100; sentAt = now; net.set({ g: { key, t: f(t), p: [f(h.x), f(h.z), f(h.yaw), h.mv], a: h.atk ? [h.atk.t, h.atk.target] : null, m: [h.act, f(h.actT)], e: h.done.map(v => [v.p, f(v.t)]), k: G.r.kills.filter(v => v.by === G.me).map(v => [v.t, v.target, v.x, v.z]) } }); }
  if (d?.g?.key === key) pull(d);
  if (net.host && !G.over) { const o = G.r.outcome(t); if (o && t > o.t + .8) { rd = { ...rd, res: o }; net.set({ rd }); finish(o); } }
  if (net.host && G.over && !(Math.max(...score) >= 2 && score[0] !== score[1]) && now - G.over.at > 9000) hostRound(rd.n + 1);
  // 상대 위치는 살짝 과거를 보간한다
  const h = G.r.H[1 - G.me], b = G.buf, at = t - Math.min(1, (G.dl || .1) + .09); while (b.length > 2 && b[1].t < at) b.shift();
  if (b.length) { const u = b[0], v = b[1] || u, f = v.t > u.t ? Math.max(0, Math.min(1, (at - u.t) / (v.t - u.t))) : 1; h.x = u.x + (v.x - u.x) * f; h.z = u.z + (v.z - u.z) * f; h.yaw = v.yaw; h.mv = v.mv; }
}
function pull(d) {
  const g = d.g, r = G.r, k = 1 - G.me, h = r.H[k]; if (!g || !Array.isArray(g.p) || !g.p.every(num) || !num(g.t)) return;
  const l = G.buf[G.buf.length - 1]; if (!l || g.t > l.t) { const v = Math.max(0, time() - g.t); G.dl = G.dl === undefined ? v : G.dl + (v - G.dl) * (v > G.dl ? .3 : .02); // 통신 지연에 맞춰 보간 시점을 늦춘다
    const c = v => Math.max(-Sim.HALF, Math.min(Sim.HALF, v)); G.buf.push({ t: g.t, x: c(g.p[0]), z: c(g.p[1]), yaw: g.p[2], mv: g.p[3] }); }
  if (Array.isArray(g.a) && g.a.every(num) && h.atk?.t !== g.a[0]) { h.atk = { t: g.a[0], target: g.a[1], hit: true }; sfx.jab(); }
  if (Array.isArray(g.m) && g.m.every(num)) { h.act = g.m[0]; h.actT = g.m[1]; }
  if (Array.isArray(g.e)) for (const v of g.e) if (Array.isArray(v) && PLACES[v[0]] && num(v[1]) && !h.done.some(q => q.p === v[0])) h.done.push({ p: v[0], t: v[1] });
  if (Array.isArray(g.k)) for (const v of g.k) if (Array.isArray(v) && v.every(num) && v[1] >= 0 && v[1] < N && !r.kills.some(q => q.by === k && q.target === v[1])) r.addKill({ t: v[0], by: k, target: v[1], x: v[2], z: v[3] });
}

// ───────── 매 프레임
let prev = performance.now(), cam = { x: 0, z: 0 };
function events(t, dt) {
  const r = G.r;
  for (const k of [0, 1]) {
    const d = r.H[k].done;
    if (mode !== 'local' && k === G.me && d.length > (G.my || 0)) { G.my = d.length; sfx.done(); say(`${PLACES[d[d.length - 1].p].name} 볼일 끝. 곧 종이 울립니다`, '', 2600); }
    const b = d.filter(v => t >= v.t + BELL_DELAY).length;
    if (b > G.bells[k]) { G.bells[k] = b; sfx.bell(); const n = PLACES[d[b - 1].p].name; if (k !== G.me || mode === 'local') say(mode === 'local' ? `딩동! ${nm(k)}가 ${n}에 다녀갔습니다` : `딩동! ${ga(nm(k))} 방금 ${n}에 있었습니다`, 'hot', 4200); if (b === NEED - 1) say(`${mode !== 'local' && k === G.me ? '나는' : nn(nm(k))} 한 곳만 더 보면 이깁니다`, 'hot', 4200); }
  }
  r.strikes.forEach((s, i) => {
    if (t > s - 2.4 && t < s && G.warned < i) { G.warned = i; sfx.rumble(); say('우르릉… 곧 번개가 칩니다', '', 2300); }
    if (t >= s && t < s + 1 && G.struck < i) { G.struck = i; sfx.crack(); if (calmMotion) say('번쩍! 얼음!', 'hot', 1500); else { $('flash').animate([{ opacity: .85 }, { opacity: .1, offset: .25 }, { opacity: .5, offset: .35 }, { opacity: 0 }], { duration: 650 }); say('얼음!', 'hot', 1200); } }
  });
  if (r.kills.length > G.kills) { const fresh = r.kills.slice().sort((a, b) => b.t - a.t).slice(0, r.kills.length - G.kills); G.kills = r.kills.length; for (const k of fresh) { sfx.scream(); W.splash(k.x, k.z, 26, 1.6); if (!r.who.includes(k.target)) say(mode === 'local' ? `${nm(k.by)}가 엉뚱한 우비를 찔렀습니다` : k.by === G.me ? 'AI였습니다. 우산이 부러졌어요' : '비명! ' + ga(nm(k.by)) + ' 엉뚱한 우비를 찔렀습니다', 'hot'); } }
  if (t > LAST_BUS - 5 && !G.bus) { G.bus = true; sfx.bus(); say('막차가 왔습니다. AI가 하나씩 떠납니다', 'hot', 4500); }
  if (G.bus) W.bus.position.x += (2.5 - W.bus.position.x) * (1 - Math.exp(-dt * 1.2));
  const c = Math.ceil(-t); if (t < 0 && c <= 3 && c < G.tick) { G.tick = c; sfx.tick(); }
}
function frame(now) {
  requestAnimationFrame(frame);
  const dt = Math.min(.12, (now - prev) / 1000); prev = now;
  if (mode === 'net') { if (!G) { if (net.state === 'play') netStep(0); } else netStep(time()); }
  if (!G) { // 메뉴 배경: 군중이 돌아다니는 광장
    const t = now / 1000 % 95 + 1; for (let i = 0; i < N; i++) W.coat(i, demo.actor(i, t), dt, false, false); W.coatsDone();
    const a = calmMotion ? .5 : .5 + Math.sin(now / 14000) * .35, wide = innerWidth > 760, L = { x: 0, z: 0 };
    W.cam.position.set(Math.sin(a) * 17, wide ? 5.4 : 8, Math.cos(a) * 17); W.cam.fov = 48; W.cam.updateProjectionMatrix(); W.cam.lookAt(wide ? -5 * Math.cos(a) : 0, wide ? 2.2 : 3.4, wide ? 5 * Math.sin(a) : 0); W.signs.forEach(s => s.material.opacity = 0);
    W.render(dt, L); return;
  }
  const t = time(), r = G.r, local = mode === 'local', run = !G.over && !G.paused;
  if (run) {
    for (const k of [0, 1]) {
      if (mode === 'net' && k !== G.me) continue;
      let i; if (G.bot && k === 1) { i = G.bot.update(dt, t); if (i.gesture) r.gesture(1, t); if (i.attack && r.attack(1, t)) sfx.jab(); } else i = $('pause').hidden ? input(local ? k : 0) : { dx: 0, dz: 0 };
      r.move(k, i.dx, i.dz, i.run, dt, t); r.resolve(k, t);
    }
    if (t > 0 && t - G.last > .4) { G.last = t; [0, 1].forEach(k => G.trail[k].push([r.H[k].x, r.H[k].z])); }
    events(t, dt); if (mode !== 'net') { const o = r.outcome(t); if (o) finish(o); }
  }
  // 우비
  const sc = local ? 1.5 : 1, tt = G.over ? Math.min(t, G.over.t + 1.5) : t, hot = r.exposed(tt);
  for (let i = 0; i < N; i++) {
    const k = r.who.indexOf(i), st = r.actor(i, Math.max(0, tt)); if (tt < 0) st.mv = 0;
    const h = k >= 0 ? r.H[k] : null, p = h?.atk ? tt - h.atk.t : -1, a = W.coat(i, st, dt, G.snap, p >= 0 && p < .8, sc);
    if (h) W.jab(k, a, p, sc);
    if (run && hot && st.mv && now > (G.splash[i] || 0)) { G.splash[i] = now + 140; W.splash(a.x, a.z, 9); sfx.splash(); }
  }
  W.coatsDone(); G.snap = false;
  // 카메라
  const a = W.A[r.H[G.me].id];
  if (local && !G.over) { const as = innerWidth / innerHeight, d = Math.max(47, 47 * 1.12 / as); W.cam.fov = 48; W.cam.position.set(0, d * .88, d * .5 + 4); W.cam.lookAt(0, 0, 4); cam = { x: 0, z: 0 }; W.s.fog.far = 150; W.s.fog.near = 60; }
  else {
    W.s.fog.far = 78; W.s.fog.near = 26; W.cam.fov = innerWidth < innerHeight ? 68 : 55;
    let fx = a.x, fz = a.z, d = 5.6, ang = cy, pt = pitch;
    if (G.over) { const u = W.A[r.who[0]], v = W.A[r.who[1]], b = W.A[r.who[Math.max(0, G.over.w)]]; fx = b.x; fz = b.z; ang = cy + (now - G.over.at) / 2600; d = 6.5; pt = .5; [u, v].forEach((q, i) => { const m = W.reveal[i]; m.visible = $('res').hidden; m.position.x = q.x; m.position.z = q.z; m.scale.setScalar(sc * (1 + Math.sin(now / 160) * .08)); }); }
    const f = G.over ? 1 - Math.exp(-dt * 5) : 1; cam.x += (fx - cam.x) * f; cam.z += (fz - cam.z) * f;
    W.cam.position.set(cam.x - Math.sin(ang) * Math.cos(pt) * d, 1.35 + Math.sin(pt) * d, cam.z - Math.cos(ang) * Math.cos(pt) * d); W.cam.lookAt(cam.x + Math.sin(ang) * .8, 1.35, cam.z + Math.cos(ang) * .8);
  }
  W.cam.updateProjectionMatrix();
  // 찌를 수 있는 대상 표시 (나에게만)
  if (!local && run && t > 0) { const h = r.H[G.me], q = h.umb > 0 && !(h.atk && t < h.atk.t + Sim.COOL) ? r.aim(G.me, t) : -1; W.mark.visible = q >= 0; if (q >= 0) { W.mark.position.x = W.A[q].x; W.mark.position.z = W.A[q].z; } }
  if (!G.over) hud(t); else { $('big').textContent = ''; $('ring').hidden = true; }
  W.render(dt, cam, !!G.paused);
}
netText(); chatPlace('menu'); net.init().then(() => net.set({ st: 'idle', nk: nick, ch: sent.length ? sent : null })); setInterval(netText, 2000); requestAnimationFrame(frame);
