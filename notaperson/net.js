// 온라인 대전. 페이지를 열어 둔 사람끼리 짝을 짓고, 모든 상태를 presence에 절댓값으로 싣는다
// (메시지는 유실될 수 있지만 presence는 최신 값이 반드시 도착한다).
import { MqRoom } from './mq.js';

export class Net {
  constructor() { this.room = null; this.state = 'init'; this.foe = null; this.off = 0; this.rtt = Infinity; this.want = null; this.onMatch = () => {}; this.onLost = () => {}; this.onStatus = () => {}; }
  async init() {
    try { this.room = window.claude ? await window.claude.use('room') : new MqRoom(); } catch { this.room = null; }
    if (!this.room) { this.state = 'none'; this.onStatus(); return; }
    this.state = 'idle';
    this.room.onPeers(c => { this.sync(c); this.onStatus(); }, () => { this.state = 'none'; this.onStatus(); });
    setInterval(() => this.tick(), 200);
    setInterval(() => this.set({ hb: Math.floor(Date.now() / 1000) }), 4000); // 끊긴 사람을 15초 안에 걸러내기 위한 신호
  }
  set(p) { this.room?.presence(p).catch(() => {}); }
  others() { return this.room ? this.room.peers().filter(p => p.kind === 'viewer' && !p.sameTab && !(Date.now() - p.updatedAt > 15000)) : []; }
  // 방은 하나: 두 명이 게임 중이면 나머지는 순서를 기다린다
  busy() { return this.others().filter(p => p.presence.st === 'play').length >= 2; }
  waiting() { return this.others().filter(p => p.presence.st === 'wait').length; }
  me() { return this.room?.peers().find(p => p.sameTab)?.peer; }
  data() { return this.room?.peers().find(p => p.peer === this.foe)?.presence || null; }
  wait() { this.state = 'wait'; this.foe = this.want = null; this.rtt = Infinity; this.last = null; this.since = Date.now(); this.set({ st: 'wait', w: this.since, want: null, g: null, rd: null, c: null }); this.tick(); }
  stop() { if (!this.room || this.state === 'none' || this.state === 'init') return; this.state = 'idle'; this.foe = this.want = null; this.set({ st: 'idle', want: null, g: null, rd: null, c: null }); }
  tick() {
    const me = this.me(); if (!me) return;
    if (this.state === 'wait') {
      const os = this.others(), w = os.find(p => p.peer === this.want);
      if (w && w.presence.want === me) {
        this.foe = this.want; this.host = me < this.foe; this.state = 'play'; this.seenAt = Date.now(); this.set({ st: 'play' }); this.onMatch(); return;
      }
      const l = [[+this.since, me], ...os.filter(p => p.presence.st === 'wait').map(p => [+p.presence.w || 0, p.peer])].sort((a, b) => a[0] - b[0] || (a[1] < b[1] ? -1 : 1)).map(v => v[1]);
      const i = l.indexOf(me), want = this.busy() || i > 1 ? null : l[1 - i] ?? null;
      if (want !== this.want) { this.want = want; this.set({ want }); }
    } else if (this.state === 'play') {
      const d = this.data(), ok = d && d.want === me && this.last && Date.now() - this.last[1] < 8000;
      if (ok) this.seenAt = Date.now();
      else if (Date.now() - this.seenAt > 10000) { this.stop(); this.onLost(); return; }
      this.set({ c: [Date.now(), this.last ? this.last[0] : 0, this.last ? Date.now() - this.last[1] : 0] });
    }
  }
  // 왕복 시간이 가장 짧은 표본으로 두 기기의 시계 차이를 잰다
  sync(c) {
    const p = c.updated.concat(c.joined).find(p => p.peer === this.foe), k = p?.presence.c;
    if (!Array.isArray(k) || !k.every(Number.isFinite) || this.last?.[0] === k[0]) return;
    const now = Date.now(); this.last = [k[0], now];
    if (k[1]) { const rtt = now - k[1] - k[2]; if (rtt >= 0 && rtt < this.rtt) { this.rtt = rtt; this.off = k[0] + rtt / 2 - now; } }
  }
}
