import * as Sim from './sim.js';
import { view, xy } from './view.js';
import { World } from './world.js';
import { Net } from './net.js';
import { Track } from './track.js';
import { wake, mute, sfx } from './sound.js';
const { Round, PLACES, N, HALF, LAST_BUS, END } = Sim;

const $ = i => document.getElementById(i), esc = document.createElement.bind(document);
const store = { get(k, d) { try { return JSON.parse(localStorage.getItem('nap.' + k)) ?? d; } catch { return d; } }, set(k, v) { try { localStorage.setItem('nap.' + k, JSON.stringify(v)); } catch { } } };
const coarse = matchMedia('(pointer:coarse)').matches, calmMotion = matchMedia('(prefers-reduced-motion:reduce)').matches;
document.body.classList.toggle('coarse', coarse);


await Promise.race([document.fonts.load('40px Jua', '분수어묵트럭'), new Promise(r => setTimeout(r, 2500))]).catch(() => { });
let W;
try { W = new World($('c')); } catch (e) { $('load').textContent = '이 브라우저에서 3D 화면(WebGL)을 켤 수 없어 게임을 시작하지 못합니다.'; throw e; }
$('load').hidden = true;

const net = new Net();
let active = false, G = null, score = [0, 0], muted = store.get('mute', false), first = !store.get('seen', false); // active: 대기부터 결과까지
let cy = 0, pitch = 0;                         // 내가 바라보는 방향
const demo = new Round(20240); demo.H.forEach(h => { h.x = 60; h.z = 60; });
const keys = new Set(), stick = { id: null, x0: 0, y0: 0, dx: 0, dy: 0, el: null };

// ───────── 판 시작 / 끝
function begin(seed, t0) {
  G = { r: new Round(seed), seed, t0, off: 0, me: net.host ? 0 : 1, over: null, snap: true, last: -3, warned: -1, struck: -1, trail: [[], []], kills: 0, bus: false, splash: {}, tick: 9 };
  const h = G.r.H[G.me]; cy = Math.atan2(-h.x, -h.z); h.yaw = cy; pitch = 0;
  W.bus.position.x = -90; W.air.forEach(u => u.visible = false); W.reveal.forEach(m => m.visible = false); W.mark.visible = false;
  for (const id of ['menu', 'res', 'wait', 'pause', 'rules']) $(id).hidden = true;
  $('hud').hidden = false; $('toast').textContent = ''; panels(); touchUI(); chatPlace('game');
  $('hint').textContent = 'WASD 걷기, 마우스 둘러보기, 클릭 찌르기, 오른쪽 클릭이나 E 던지기, Enter 채팅';
  $('hint').hidden = coarse; const g = G; setTimeout(() => { if (G === g) $('hint').hidden = true; }, 14000);
  say(score[0] + score[1] ? '가운데 구역을 오래 차지하거나, 상대를 찾아 맞히세요' : '둘러보기는 티 나지 않습니다. 걸음걸이로 들키지 마세요', '', 5500);
  if (document.activeElement !== $('sayT')) $('c').focus();
}
function start() {
  wake(); landscape();
  if (first) { first = false; store.set('seen', true); $('rulesX').textContent = '시작'; $('rules').hidden = false; $('rulesX').onclick = () => { $('rulesX').textContent = '알겠어요'; $('rulesX').onclick = shut; go(); }; } else go();
}
function shut() { $('rules').hidden = true; }
function go() { active = true; score = [0, 0]; $('rules').hidden = $('menu').hidden = true; lock(); $('wait').hidden = false; net.wait(); waitText(); chatPlace('wait'); }
const time = () => (Date.now() + (net.host ? 0 : G.off || 0) - G.t0) / 1000;

function finish(o) {
  if (G.over) return; G.over = { ...o, at: performance.now() };
  if (o.w >= 0) score[o.w]++;
  if (document.pointerLockElement) document.exitPointerLock();
  $('pause').hidden = true; W.mark.visible = false; o.w < 0 ? sfx.tick() : o.w === G.me ? sfx.win() : sfx.lose();
  const cur = G; setTimeout(() => { if (G === cur) result(); }, 2400);
}
const jong = n => { const c = n.charCodeAt(n.length - 1); return c >= 0xAC00 && c <= 0xD7A3 ? (c - 0xAC00) % 28 > 0 : /[013678LMNRlmnr]$/.test(n); };
const ga = n => n + (jong(n) ? '이' : '가'), nn = n => n + (jong(n) ? '은' : '는');
const nm = k => k === G.me ? '나' : foeName;
const decided = () => Math.max(...score) >= 2 && score[0] !== score[1];
function result() {
  const o = G.over, r = G.r, won = o.w === G.me, end = G.end = decided();
  if (end) net.set({ st: 'end' });             // 자리를 비워 다음 사람이 들어오게
  $('resT').textContent = o.w < 0 ? '무승부' : won ? (end ? '최종 승리!' : '이겼습니다') : (end ? '최종 패배' : '졌습니다');
  $('score').textContent = `${score[G.me]} 대 ${score[1 - G.me]}`;
  $('resP').textContent = o.why === 'kill' ? (won ? '우산으로 상대를 맞혔습니다.' : `${foeName}의 우산에 맞았습니다.`) : '둘 다 구역을 차지하지 못했습니다.';
  if (o.why === 'zone') { const s = r.total(Sim.END), l = r.zone(Sim.END).owner; $('resP').textContent = `구역 점수 ${s[G.me]} 대 ${s[1 - G.me]}. 마지막 주인인 ${nm(l)}에게 ${Sim.BONUS}점이 더해졌습니다.`; }
  const ul = $('resL'); ul.textContent = '';
  for (const k of [G.me, 1 - G.me]) { const li = esc('li'), i = esc('span'); i.textContent = nm(k); i.style.color = COL[k === G.me ? 0 : 1]; const w = r.kills.filter(v => v.by === k && !r.who.includes(v.target)).length; li.append(i, ` : AI를 ${w}명 맞혔어요`); ul.append(li); }
  if (!end) { const li = esc('li'); li.textContent = '곧 다음 판이 시작됩니다.'; ul.append(li); }
  map(); W.reveal.forEach(m => m.visible = false); $('next').hidden = !end;
  chatPlace('res'); $('res').hidden = false; (end ? $('next') : $('resX')).focus({ preventScroll: true }); $('res').firstElementChild.scrollTop = 0;
}
const COL = ['#d63a28', '#12363d'];
function map() { // 두 사람의 동선 공개
  const c = $('map'), g = c.getContext('2d'), M = HALF + 1.5, K = 460 / (M * 2), P = v => (v + M) * K; g.clearRect(0, 0, 460, 460);
  g.font = '32px Jua,sans-serif'; g.textAlign = 'center';
  for (const p of PLACES) { g.fillStyle = p.c; g.globalAlpha = .4; g.beginPath(); g.arc(P(p.x), P(p.z), p.r * K, 0, 7); g.fill(); g.globalAlpha = 1; g.fillStyle = '#fff'; g.fillText(p.name, P(p.x), P(p.z) + 10); }
  for (const k of [1 - G.me, G.me]) { const t = G.trail[k]; if (!t.length) continue; g.strokeStyle = g.fillStyle = COL[k === G.me ? 0 : 1]; g.lineWidth = 7; g.lineJoin = 'round'; g.beginPath(); t.forEach(([x, z], i) => i ? g.lineTo(P(x), P(z)) : g.moveTo(P(x), P(z))); g.stroke(); const e = t[t.length - 1]; g.beginPath(); g.arc(P(e[0]), P(e[1]), 14, 0, 7); g.fill(); }
}
function home() {
  G = null; active = false; net.stop(); if (document.pointerLockElement) document.exitPointerLock();
  for (const id of ['hud', 'res', 'wait', 'pause']) $(id).hidden = true; $('menu').hidden = false; chatPlace('menu'); if (document.fullscreenElement) document.exitFullscreen().catch(() => { });
  W.mark.visible = false; W.zone.visible = false; [...W.umb, ...W.air].forEach(u => u.visible = false); W.reveal.forEach(m => m.visible = false); W.bus.position.x = -90; W.A.forEach(a => a.seen = false); netText();
}

// ───────── 화면 글
function say(t, cls = '', ms = 3200) { const d = esc('div'); d.textContent = t; d.className = cls; const b = $('toast'); b.append(d); while (b.children.length > 2) b.firstChild.remove(); setTimeout(() => d.remove(), ms); }
function panels() {
  for (const slot of [0, 1]) {
    const k = slot ? 1 - G.me : G.me, p = $('p' + slot);
    p.innerHTML = `<header><span></span><span class="wins">${[0, 1].map(i => `<i class="${score[k] > i ? 'on' : ''}"></i>`).join('')}</span></header><div class="meter"><b></b><span></span></div>`;
    p.querySelector('header span').textContent = nm(k); p._k = k; p._s = '';
  }
}
function hud(t) {
  const z = G.r.zone(t), h = G.r.H[G.me], put = (e, v) => { if (e.textContent !== v) e.textContent = v; };
  for (const slot of [0, 1]) { const k = slot ? 1 - G.me : G.me, p = $('p' + slot), m = p.querySelector('.meter'); put(m.firstChild, `구역 ${Math.floor(z.hold[k])}점`); put(m.lastChild, slot ? (z.owner === k ? '주인' : '') : `우산 ${h.umb}개`); p.classList.toggle('own', z.owner === k); }
  $('cap').hidden = !h.prog; $('cap').querySelector('i').style.width = h.prog / Sim.TAKE * 100 + '%';
  const left = Math.max(0, Math.ceil(END - Math.max(0, t))), c = $('clock');
  c.firstChild.textContent = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`; c.lastChild.textContent = t < LAST_BUS ? `막차까지 ${Math.ceil(LAST_BUS - Math.max(0, t))}초` : `남은 AI ${G.r.crowd(t)}명`;
  $('big').textContent = t < 0 ? Math.min(3, Math.ceil(-t)) : '';
}

// ───────── 입력
const down = (...c) => c.some(k => keys.has(k));
function input() { // 바라보는 방향 기준 → 월드
  let x = down('KeyD', 'ArrowRight') - down('KeyA', 'ArrowLeft'), y = down('KeyW', 'ArrowUp') - down('KeyS', 'ArrowDown');
  if (stick.id !== null && Math.hypot(stick.dx, stick.dy) > 12) { x = stick.dx; y = -stick.dy; }
  return [Math.sin(cy) * y - Math.cos(cy) * x, Math.cos(cy) * y + Math.sin(cy) * x];
}
const playing = () => G && !G.over && $('pause').hidden;
const empty = t => { if (t > 0 && G.r.H[G.me].umb < 1) say('우산이 없어요. 막판에 하나 생깁니다', '', 1800); };
function jab() { if (!playing()) return; const t = time(); if (G.r.attack(G.me, t, cy)) sfx.jab(); else empty(t); }
function toss() { if (!playing()) return; const t = time(); if (G.r.toss(G.me, t, cy)) sfx.toss(); else empty(t); }
addEventListener('keydown', e => {
  if (/^(sayT|nick)$/.test(e.target.id)) return;
  if (e.code === 'Escape' && G && !G.over) { pause(); return; }
  if (!playing()) return;
  if (e.code === 'Enter' && e.target.tagName !== 'BUTTON') { e.preventDefault(); openChat(); return; }
  if (/^(Arrow|Space|Key[WASDEF]$)/.test(e.code) && !e.ctrlKey && !e.metaKey) e.preventDefault();
  if (e.repeat) return; keys.add(e.code); if (e.code === 'KeyF' || e.code === 'Space') jab(); if (e.code === 'KeyE') toss();
});
addEventListener('keyup', e => keys.delete(e.code)); addEventListener('blur', () => keys.clear());
function lock() { if (coarse) return; try { $('c').requestPointerLock()?.catch?.(() => { }); } catch { } }
let hadLock = false;
document.addEventListener('pointerlockchange', () => { const l = !!document.pointerLockElement; if (hadLock && !l && playing() && $('say').hidden) pause(); hadLock = l; });
const look = (dx, dy, s) => { cy -= dx * s; pitch = Math.max(-.9, Math.min(.9, pitch + dy * s * .8)); };
const cv = $('c'); let drag = null;
cv.addEventListener('contextmenu', e => e.preventDefault());
cv.addEventListener('pointerdown', e => {
  if (!playing()) return;
  if (e.pointerType === 'mouse') { if (document.pointerLockElement) { if (e.button === 0) jab(); else if (e.button === 2) toss(); return; } lock(); drag = { id: e.pointerId, m: 0 }; cv.setPointerCapture(e.pointerId); return; }
  const [ex, ey] = xy(e);
  if (ex < view.w / 2) { const s = stick; if (s.id !== null) return; Object.assign(s, { id: e.pointerId, x0: ex, y0: ey, dx: 0, dy: 0 }); s.el = esc('div'); s.el.className = 'st'; s.el.innerHTML = '<i></i>'; s.el.style.left = ex + 'px'; s.el.style.top = ey + 'px'; $('touch').append(s.el); }
  else drag = { id: e.pointerId, m: 0, x: ex, y: ey };
  cv.setPointerCapture(e.pointerId);
});
addEventListener('pointermove', e => {
  if (document.pointerLockElement) { if (playing()) look(e.movementX, e.movementY, .0026); return; }
  const [ex, ey] = xy(e);
  if (drag && drag.id === e.pointerId) { const t = drag.x !== undefined, dx = t ? ex - drag.x : e.movementX, dy = t ? ey - drag.y : e.movementY; if (t) { drag.x = ex; drag.y = ey; } drag.m += Math.abs(dx) + Math.abs(dy); look(dx, dy, .0055); }
  if (stick.id === e.pointerId) { const s = stick; s.dx = ex - s.x0; s.dy = ey - s.y0; const l = Math.max(1, Math.hypot(s.dx, s.dy) / 50); s.el.firstChild.style.transform = `translate(${s.dx / l}px,${s.dy / l}px)`; }
});
const drop = () => { stick.el?.remove(); stick.id = null; stick.dx = stick.dy = 0; };
const up = e => { if (drag?.id === e.pointerId) drag = null; if (stick.id === e.pointerId) drop(); };
addEventListener('pointerup', up); addEventListener('pointercancel', up);
function touchUI() {
  const b = $('touch'); drop(); drag = null; b.textContent = ''; if (!coarse) return;
  for (const [id, label, act] of [['jab', '찌르기', jab], ['toss', '던지기', toss]]) {
    const e = esc('button'); e.className = 'bt'; e.id = id; e.textContent = label; b.append(e);
    // 버튼 위에서 끌어도 둘러볼 수 있다
    e.onpointerdown = v => { v.preventDefault(); e.setPointerCapture(v.pointerId); act(); if (!drag) { const [x, y] = xy(v); drag = { id: v.pointerId, m: 0, x, y }; } };
  }
}
function pause() { if (!G || G.over || !$('pause').hidden) return; keys.clear(); $('pause').hidden = false; if (document.pointerLockElement) document.exitPointerLock(); $('resume').focus(); }
$('resume').onclick = () => { $('pause').hidden = true; lock(); $('c').focus(); };
$('leave').onclick = $('resX').onclick = $('waitX').onclick = home; $('quit').onclick = pause;
$('next').onclick = () => { G = null; $('hud').hidden = $('res').hidden = true; go(); };
$('mNet').onclick = () => { if (net.room && net.state !== 'none') start(); else $('netS').textContent = net.state === 'init' ? '연결하는 중이에요' : '지금은 연결할 수 없어요'; };
$('mRules').onclick = () => { $('rules').hidden = false; $('rulesX').focus({ preventScroll: true }); }; $('rulesX').onclick = shut;
$('keys').textContent = coarse ? '왼쪽 화면을 끌어 걷고, 오른쪽 화면을 끌어 둘러봅니다.' : 'WASD로 걷고 마우스로 둘러봅니다. 클릭이나 F는 찌르기, 오른쪽 클릭이나 E는 던지기, Enter는 채팅입니다.';
const snd = () => { mute(muted); $('mSnd').textContent = muted ? '소리 켜기' : '소리 끄기'; }; $('mSnd').onclick = () => { muted = !muted; store.set('mute', muted); snd(); }; snd();

function landscape() { if (coarse) document.documentElement.requestFullscreen?.().catch(() => { }); } // 되는 기기에서는 전체 화면. 가로로 돌리는 일은 view.js가 한다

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
  place = w; const on = net.state !== 'none', typing = document.activeElement === $('sayT');
  $('menuC').hidden = !on; $('chatB').hidden = w !== 'game' || !on; $('chat').hidden = $('say').hidden = !on; if (!on) return;
  const box = { menu: 'menuC', wait: 'waitC', res: 'resC' }[w];
  if (box) $(box).append($('chat'), $('say')); else { $('hud').after($('chat'), $('say')); $('say').hidden = !typing; [...$('log').children].slice(0, -3).forEach(e => e.classList.add('old')); setTimeout(() => [...$('log').children].forEach(e => { if (Date.now() - e._t > 7000) e.classList.add('old'); }), 7500); }
  $('log').scrollTop = 1e6; if (typing) $('sayT').focus();
}
function openChat() { keys.clear(); $('say').hidden = false; $('sayT').focus(); }
addEventListener('focusout', () => setTimeout(() => scrollTo(0, 0), 50)); // iOS가 키보드 때문에 밀어 올린 화면을 되돌린다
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
  $('netS').textContent = Date.now() - lostAt < 8000 ? '상대가 나갔습니다' : net.state === 'init' || link() === 'wait' ? (performance.now() > 9000 ? '다른 서버로 연결하는 중' : '연결하는 중') : net.state === 'none' ? '지금은 연결할 수 없어요' : link() === 'fail' ? '서버에 못 닿음, 다시 시도 중' : net.busy() ? '두 명이 게임 중' : w ? '1명이 기다리는 중!' : `${n + 1}명 접속 중`;
}
function waitText() {
  const n = net.others().length;
  $('waitP').textContent = link() === 'fail' ? '서버에 닿지 않아 다시 연결하고 있습니다.' : net.busy() ? '방은 하나뿐이고 지금 두 명이 게임 중입니다. 끝나면 이어서 들어갑니다.' : n ? `나 말고 ${n}명이 접속해 있습니다. 누가 "대전 시작"를 누르면 바로 시작합니다. 채팅으로 불러 보세요.` : '아직 나뿐입니다. 친구에게 링크를 보내고, 친구도 "대전 시작"를 누르면 바로 시작합니다.';
}
$('linkB').hidden = !!window.claude;
$('linkB').onclick = async () => { const url = location.origin + location.pathname; try { if (coarse && navigator.share) await navigator.share({ title: '사람 아님', url }); else { await navigator.clipboard.writeText(url); $('linkB').textContent = '복사했어요'; setTimeout(() => $('linkB').textContent = '초대 링크 복사', 2500); } } catch { } };
net.onStatus = () => { netText(); chatPull(); if (net.state === 'none') chatPlace(place); if (!$('wait').hidden) waitText(); };
let rd = null, seenRd = 0, mid = 0;
let foeName = '상대';
net.onMatch = () => { foeName = nickOf(net.data()); score = [0, 0]; seenRd = 0; rd = null; mid = Math.floor(Math.random() * 1e9); if (net.host) hostRound(1); };
net.onLost = () => { if (!active) return; if (!G || G.over && G.end) { if (!G) { net.wait(); } return; } home(); lostAt = Date.now(); netText(); };
function hostRound(n) { rd = { mid, n, seed: Math.floor(Math.random() * 2 ** 31), t0: Date.now() + 5000, res: null }; net.set({ rd, g: null }); begin(rd.seed, rd.t0); }
let sentAt = 0;
const track = () => G.trk ||= new Track(G.r.strikes, Sim.HALF, G.r.lag[G.r.who[1 - G.me]]);
function netStep(t, dt) {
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
  if (now - sentAt > 75) { const h = G.r.H[G.me], f = v => Math.round(v * 100) / 100; sentAt = now; G.hist = [...(G.hist || []), [f(t), f(h.x), f(h.z), h.mv]].slice(-14); net.set({ g: { key, s: G.hist, t: f(t), p: [f(h.x), f(h.z), f(h.yaw), h.mv], a: h.atk ? [h.atk.t, h.atk.target] : null, w: h.thr ? [h.thr.t, h.thr.x, h.thr.z, h.thr.yaw, h.thr.end] : null, c: G.r.caps.filter(v => v.by === G.me).map(v => v.t), n: h.noise ? [h.noise.t, h.noise.x, h.noise.z] : null, k: G.r.kills.filter(v => v.by === G.me).map(v => [v.t, v.target, v.x, v.z]) } }); }
  if (d?.g?.key === key) pull(d);
  if (net.host && !G.over) { const o = G.r.outcome(t); if (o && t > o.t + .8) { rd = { ...rd, res: o }; net.set({ rd }); finish(o); } }
  if (net.host && G.over && !(Math.max(...score) >= 2 && score[0] !== score[1]) && now - G.over.at > 9000) hostRound(rd.n + 1);
  if (!G.over) track().step(G.r.H[1 - G.me], t, dt);
}
function pull(d) {
  const g = d.g, r = G.r, k = 1 - G.me, h = r.H[k]; if (!g || !Array.isArray(g.p) || !g.p.every(num) || !num(g.t)) return;
  track().push(Array.isArray(g.s) ? g.s : [[g.t, g.p[0], g.p[1], g.p[3]]], time());
  if (Array.isArray(g.a) && g.a.every(num) && h.atk?.t !== g.a[0]) { h.atk = { t: g.a[0], target: g.a[1], hit: true, seen: time() }; sfx.jab(); }
  // 던지기와 재채기는 신호가 늦게 와도 처음부터 보이고 들리게 받은 때부터 재생한다
  if (Array.isArray(g.w) && g.w.length === 5 && g.w.every(num)) { const [a, x, z, yaw, end] = g.w; if (h.thr?.t !== a) { h.thr = { t: a, x, z, yaw, end, d: 0, seen: time() }; sfx.toss(); } else h.thr.end = end; }
  if (Array.isArray(g.n) && g.n.length === 3 && g.n.every(num) && h.noise?.t !== g.n[0]) { h.noise = { t: g.n[0], x: g.n[1], z: g.n[2] }; if (!G.over) heard(h.noise); }
  if (Array.isArray(g.c)) for (const v of g.c.slice(0, 40)) if (num(v) && v >= Sim.TAKE - .5 && v < Math.min(Sim.END, time() + 2)) r.take(k, v);
  if (Array.isArray(g.k)) for (const v of g.k) if (Array.isArray(v) && v.every(num) && v[1] >= 0 && v[1] < N && !r.kills.some(q => q.by === k && q.target === v[1])) r.addKill({ t: v[0], by: k, target: v[1], x: v[2], z: v[3] });
}

// 상대의 재채기: 방향과 거리에 맞게 들리고, 무음으로 하는 사람을 위해 글로도 알린다
function heard(n) {
  const h = G.r.H[G.me], x = n.x - h.x, z = n.z - h.z, d = Math.hypot(x, z) || .01, f = (Math.sin(cy) * x + Math.cos(cy) * z) / d, s = (-Math.cos(cy) * x + Math.sin(cy) * z) / d;
  sfx.sneeze(s, Math.max(.35, 1 - d / 34)); const w = Math.abs(s) < .38 ? (f > 0 ? '앞쪽' : '뒤쪽') : Math.abs(f) < .38 ? (s > 0 ? '오른쪽' : '왼쪽') : (s > 0 ? '오른쪽 ' : '왼쪽 ') + (f > 0 ? '앞' : '뒤');
  say(`에취! ${w} ${d < 7 ? '가까이' : '멀리'}서 재채기`, 'hot', 3200);
}

// ───────── 매 프레임
let prev = performance.now(); const cam = { x: 0, z: 0 };
function events(t, dt) {
  const r = G.r;
  const h = r.H[G.me];
  if (r.caps.length > (G.caps || 0)) { // 주인이 바뀌었다. 지금 구역 안에 사람이 있다는 뜻이기도 하다
    G.caps = r.caps.length; const me = r.zone(t + 1).owner === G.me; me ? sfx.done() : sfx.bell();
    say(me ? '구역을 차지했습니다. 상대도 방금 알았어요' : '상대가 구역을 차지했습니다. 지금 저 안에 있어요!', me ? '' : 'hot', 3800);
  }
  if (t > Sim.END - 20 && !G.late) { G.late = true; say(`20초 남았습니다. 마지막 주인은 ${Sim.BONUS}점을 더 받아요`, 'hot', 3800); }
  if (h.noise && h.noise.t !== G.nz) { G.nz = h.noise.t; sfx.sneeze(0, 1); say('에취! 상대도 나도 재채기를 했습니다', '', 2800); }
  r.strikes.forEach((s, i) => {
    if (t > s - 2.4 && t < s && G.warned < i) { G.warned = i; sfx.rumble(); say('우르릉… 곧 번개가 칩니다', '', 2300); }
    if (t >= s && t < s + 1 && G.struck < i) { G.struck = i; sfx.crack(); if (!calmMotion) $('flash').animate([{ opacity: .85 }, { opacity: .1, offset: .25 }, { opacity: .5, offset: .35 }, { opacity: 0 }], { duration: 650 }); say('얼음! 움직이지 마세요', 'hot', 1600); }
  });
  if (r.kills.length > G.kills) { const fresh = r.kills.slice().sort((a, b) => b.t - a.t).slice(0, r.kills.length - G.kills); G.kills = r.kills.length; for (const k of fresh) { sfx.scream(); W.splash(k.x, k.z, 26, 1.6); if (!r.who.includes(k.target)) say(k.by === G.me ? 'AI였습니다. 우산이 부러졌어요' : `비명! 상대가 ${near(k)} 엉뚱한 우비를 맞혔습니다`, 'hot'); } }
  if (t > LAST_BUS - 5 && !G.bus) { G.bus = true; sfx.bus(); say('막차가 왔습니다. AI가 하나씩 떠납니다', 'hot', 4500); }
  if (G.bus) W.bus.position.x += (1.5 - W.bus.position.x) * (1 - Math.exp(-dt * 1.2));
  const c = Math.ceil(-t); if (t < 0 && c <= 3 && c < G.tick) { G.tick = c; sfx.tick(); }
}
const near = k => { const p = PLACES.map(p => [Math.hypot(p.x - k.x, p.z - k.z), p.name]).sort((a, b) => a[0] - b[0])[0]; return p[1] + ' 근처에서'; };
function frame(now) {
  requestAnimationFrame(frame);
  const dt = Math.min(.12, (now - prev) / 1000); prev = now;
  if (active) { if (!G) { if (net.state === 'play') netStep(0); } else netStep(time(), dt); }
  if (!G) { // 메뉴 배경: 군중이 돌아다니는 광장
    const t = now / 1000 % 55 + 1; for (let i = 0; i < N; i++) W.coat(i, demo.actor(i, t), dt); W.coatsDone();
    const a = calmMotion ? .5 : .5 + Math.sin(now / 14000) * .35;
    W.cam.position.set(Math.sin(a) * 12.5, 4.2, Math.cos(a) * 12.5); W.cam.fov = 50; W.cam.updateProjectionMatrix(); W.cam.lookAt(0, 1.6, 0); W.signs.forEach(s => s.material.opacity = 0);
    W.render(dt, { x: 0, z: 0 }); return;
  }
  const t = time(), r = G.r, h = r.H[G.me], run = !G.over;
  if (run) {
    const [dx, dz] = $('pause').hidden && $('say').hidden ? input() : [0, 0]; r.move(G.me, dx, dz, dt, t); r.resolve(G.me, t);
    if (r.fly(G.me, t) === 'miss') say('빗나갔습니다', '', 1800);
    if (t > 0 && t - G.last > .4) { G.last = t; [0, 1].forEach(k => G.trail[k].push([r.H[k].x, r.H[k].z])); }
    events(t, dt);
  }
  // 우비. 판 중에는 내 몸을 그리지 않는다
  const tt = G.over ? Math.min(t, G.over.t + 1.5) : t, hot = r.exposed(tt), eye = run ? h : null;
  for (let i = 0; i < N; i++) {
    const k = r.who.indexOf(i), st = r.actor(i, Math.max(0, tt)), mine = i === h.id; if (tt < 0) st.mv = 0;
    const q = k >= 0 ? r.H[k] : null, p = q?.atk ? tt - (q.atk.seen ?? q.atk.t) : -1, w = q?.thr, wp = w ? tt - (w.seen ?? w.t) : -1, a = W.coat(i, st, dt, G.snap, wp >= 0 && wp < Sim.WIND ? 2 : p >= 0 && p < .8 || wp >= Sim.WIND && wp < Sim.WIND + .25, mine && run, mine ? null : eye);
    if (w && wp < Sim.WIND + .1 && !(mine && run)) { a.yaw = w.yaw; }
    if (q) { if (w) w.wind = Sim.WIND; W.toss(k, w, wp, Math.max(0, wp - Sim.WIND) * Sim.FLY, mine && run); }
    if (q && !(mine && run)) W.jab(k, a, p);
    const wet = k === 1 - G.me ? G.trk?.caught : hot && st.mv;
    if (run && wet && now > (G.splash[i] || 0)) { G.splash[i] = now + 140; W.splash(a.x, a.z, 9); sfx.splash(); }
  }
  W.coatsDone(); G.snap = false;
  const me = W.A[h.id];
  if (run) { // 1인칭
    cam.x = me.x; cam.z = me.z; const bob = calmMotion ? 0 : Math.abs(Math.cos(me.ph)) * .035 * me.w; W.cam.fov = 66;
    W.cam.position.set(cam.x, 1.42 + bob, cam.z); W.cam.lookAt(cam.x + Math.sin(cy) * Math.cos(pitch), 1.42 + bob - Math.sin(pitch), cam.z + Math.cos(cy) * Math.cos(pitch));
    const wp = h.thr ? t - h.thr.t : -1, winding = wp >= 0 && wp < Sim.WIND;
    const own = r.zone(t).owner; W.zone.visible = true; W.zone.material.color.set(own < 0 ? '#ffffff' : own === G.me ? '#ff5a3c' : '#3f7bff');
    W.hand(G.me, h.atk ? t - h.atk.t : -1, h.umb > 0 && !(wp >= Sim.WIND && wp < 1.3) || winding, Math.sin(me.ph) * .012 * me.w + (winding ? Math.min(1, wp / .3) * .3 : 0));
    const q = t > 0 && r.ready(G.me, t) ? r.aim(G.me, t, cy) : -1; W.mark.visible = q >= 0; if (q >= 0) { W.mark.position.x = W.A[q].x; W.mark.position.z = W.A[q].z; }
    $('hud').classList.toggle('aim', q >= 0); hud(t);
  } else { // 판이 끝나면 밖에서 이긴 사람을 비춘다
    const b = W.A[r.who[Math.max(0, G.over.w)]], a = cy + (now - G.over.at) / 2600, f = 1 - Math.exp(-dt * 5); cam.x += (b.x - cam.x) * f; cam.z += (b.z - cam.z) * f; W.cam.fov = 55;
    W.cam.position.set(cam.x - Math.sin(a) * 5, 3.3, cam.z - Math.cos(a) * 5); W.cam.lookAt(cam.x, 1, cam.z);
    r.who.forEach((id, i) => { const m = W.reveal[i], q = W.A[id]; m.visible = $('res').hidden; m.position.x = q.x; m.position.z = q.z; m.scale.setScalar(1 + Math.sin(now / 160) * .08); });
    $('big').textContent = ''; $('cap').hidden = true; $('hud').classList.remove('aim');
  }
  W.cam.updateProjectionMatrix(); W.render(dt, cam);
}
window.ready = true; if (/[?&]u=/.test(location.search)) history.replaceState(null, '', location.pathname);
W.zone.visible = false; netText(); chatPlace('menu'); net.init().then(() => net.set({ st: 'idle', nk: nick, ch: sent.length ? sent : null })); setInterval(netText, 2000); requestAnimationFrame(frame);
