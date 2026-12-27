// claude.ai 밖(깃허브 페이지)에서 쓰는 연결. 오목 등과 같은 공용 파일 ../common/mqroom.js를 그대로 쓴다.
// 월드(접속자·채팅·대기)는 고정된 방 하나, 게임 중 움직임은 두 사람만의 통로로 나눠 보낸다.
// net.js가 claude.ai의 room과 똑같이 다룰 수 있게 peers/onPeers/presence를 제공한다.
const LIVE = ['g', 'rd', 'c'];                 // 상대에게만 보내는 항목
let lib;
const load = () => lib ||= new Promise((ok, no) => { const s = document.createElement('script'); s.src = '../common/mqroom.js'; s.onload = ok; s.onerror = () => { lib = null; s.remove(); no(); }; document.head.append(s); });

export class MqRoom {
  constructor() { this.status = 'wait'; this.hs = []; this.mine = {}; this.live = {}; this.foe = null; this.key = ''; this.start(); }
  async start() {
    try { await load(); const l = await Promise.race([window.mqRoom('notaperson'), new Promise((_, no) => setTimeout(no, 25000))]); // 응답 없이 멈추는 경우 대비
      this.lobby = l; this.world = await l.join('world'); }
    catch { this.status = 'fail'; this.tell(); setTimeout(() => this.start(), 6000); return; }
    this.id = this.world.peers().find(p => p.sameTab).peer;
    this.world.onPeers(() => this.tell());
    this.world.onConnection(c => { this.status = c ? 'on' : 'fail'; this.tell(); });
    this.world.presence(this.mine); this.pair();
    addEventListener('pagehide', () => { this.world.leave(); this.game?.leave(); });
    addEventListener('pageshow', e => { if (e.persisted) location.reload(); });
  }
  // 상대를 고르면 둘만의 통로를 연다
  async pair() {
    if (!this.lobby) return; const w = this.mine.want, key = w ? 'm-' + [this.id, w].sort().join('-') : '';
    if (key === this.key) return; this.key = key; this.game?.leave(); this.game = null; this.foe = null; if (!key) return;
    const g = await this.lobby.join(key); if (this.key !== key) { g.leave(); return; }
    this.game = g; g.presence({ ...this.live, u: this.id });
    g.onPeers(() => {
      if (this.key !== key) return; const p = g.peers().find(p => !p.sameTab && p.presence.u === w); if (!p) return;
      this.foe = { id: w, p: p.presence }; const q = this.peers().find(p => p.peer === w); if (q) this.tell([q]);
    });
  }
  peers() {
    if (!this.world) return [];
    return this.world.peers().map(p => p.sameTab ? { ...p, presence: { ...this.mine, ...this.live } } : p.peer === this.foe?.id ? { ...p, presence: { ...p.presence, ...this.foe.p } } : p);
  }
  onPeers(h) { this.hs.push(h); }
  tell(updated = []) { for (const h of this.hs) h({ peers: this.peers(), joined: [], updated, left: [] }); }
  async presence(patch) {
    const a = {}, b = {}; let na, nb;
    for (const k in patch) if (LIVE.includes(k)) { b[k] = patch[k]; nb = 1; } else { a[k] = patch[k]; na = 1; }
    const put = (o, p) => { for (const k in p) if (p[k] === null) delete o[k]; else o[k] = p[k]; };
    put(this.mine, a); put(this.live, b);
    if (na) { this.world?.presence(a); if ('want' in a) this.pair(); }
    if (nb) this.game?.presence(b);
  }
}
