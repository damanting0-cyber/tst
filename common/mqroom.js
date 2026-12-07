/* 공용 MQTT 중계로 만든 "방" — Claude 페이지의 room 기능과 같은 모양(presence/peers/onPeers/join/leave)
   각 참가자의 상태를 retained 메시지로 올리고, 연결이 끊기면 will 메시지로 자동 삭제됨.
   사용: mqRoom('omok').then(room => room.join('omok-abcd')) */
(function () {
  const LIBS = [
    'https://cdn.jsdelivr.net/npm/mqtt@5.10.1/dist/mqtt.min.js',
    'https://unpkg.com/mqtt@5.10.1/dist/mqtt.min.js',
  ];
  const BROKERS = [
    'wss://broker.emqx.io:8084/mqtt',
    'wss://broker.hivemq.com:8884/mqtt',
  ];
  const PREFIX = 'dtg9k2/';
  const MAX_AGE = 6 * 3600e3;
  const LOBBY_TTL = 150e3, BEAT = 20e3; // 방 목록: 20초마다 신호, 마지막 신호 후 2분 30초 지나면 목록에서 뺌(폰 시계 차이와 무관)

  function loadLib() {
    if (window.mqtt) return Promise.resolve();
    return LIBS.reduce((p, url) => p.catch(() => new Promise((ok, bad) => {
      const s = document.createElement('script');
      s.src = url; s.onload = () => (window.mqtt ? ok() : bad()); s.onerror = bad;
      document.head.append(s);
    })), Promise.reject());
  }
  const rid = () => Math.random().toString(36).slice(2, 10) + Math.random().toString(36).slice(2, 6);

  function brokerList() {
    try {
      const b = new URLSearchParams(location.search).get('broker');
      if (b && /^wss?:\/\//.test(b)) return [b];
    } catch (e) {}
    return BROKERS;
  }

  // 같은 브로커를 모두가 쓰도록: 첫 번째 브로커에 먼저 붙어 보고, 실패하면 다음 것
  let chosen = null;
  function pickBroker() {
    if (chosen) return Promise.resolve(chosen);
    const list = brokerList();
    return list.reduce((p, url) => p.catch(() => new Promise((ok, bad) => {
      const c = window.mqtt.connect(url, { clientId: 'dtp_' + rid(), connectTimeout: 6000, reconnectPeriod: 0, keepalive: 30 });
      const t = setTimeout(() => { try { c.end(true); } catch (e) {} bad(); }, 7000);
      c.on('connect', () => { clearTimeout(t); c.end(true); ok(url); });
      c.on('error', () => { clearTimeout(t); try { c.end(true); } catch (e) {} bad(); });
    })), Promise.reject()).then((u) => (chosen = u));
  }

  function makeRoom(game, name, url, myId, persist) {
    const topicP = PREFIX + game + '/' + name + '/p/';
    const mine = topicP + myId;
    const ping = PREFIX + game + '/' + name + '/ping';
    let me = {}, peers = new Map(), listeners = [], connL = [], conn = false, closed = false, pubT = 0, fireT = 0;
    let snap = null;
    const c = window.mqtt.connect(url, {
      clientId: 'dt_' + myId + '_' + rid().slice(0, 4), clean: true, keepalive: 20,
      reconnectPeriod: 2000, connectTimeout: 8000,
      // 방 목록(persist)은 앱 전환으로 잠깐 끊겨도 지우지 않음 — 대신 신호가 3분 끊기면 만료
      will: persist ? undefined : { topic: mine, payload: '', qos: 1, retain: true },
    });
    const fresh = (ts) => persist ? Math.abs(Date.now() - ts) < 30 * 60e3 : Date.now() - ts < MAX_AGE;
    const alive = (v) => Date.now() - v.at < LOBBY_TTL;
    if (persist) {
      setInterval(() => { if (!closed && Object.keys(me).length) pub(); }, BEAT);
      setInterval(() => {
        let ch = false;
        for (const [id, v] of peers) {
          // 확인 안 된 옛 기록은 30초, 살아 있던 방은 신호가 끊긴 지 2분 30초 지나면 정리(남의 유령 방도 지움)
          if (Date.now() - v.at > (v.ok ? LOBBY_TTL : 30e3)) {
            peers.delete(id); ch = true;
            if (conn) try { c.publish(topicP + id, '', { qos: 0, retain: true }); } catch (e) {}
          }
        }
        if (ch) fire();
      }, 10e3);
      addEventListener('pagehide', () => { if (conn && Object.keys(me).length) try { c.publish(mine, '', { qos: 0, retain: true }); } catch (e) {} });
    }
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible' && !conn && !closed) { try { c.reconnect(); } catch (e) {} }
      if (document.visibilityState === 'visible' && conn && persist && Object.keys(me).length) pub();
    });
    function list() {
      if (snap) return snap;
      const a = [{ peer: myId, by: null, isMe: true, sameTab: true, kind: 'viewer', guest: false, presence: me, updatedAt: Date.now() }];
      for (const [id, v] of peers) if (!persist || v.ok) a.push({ peer: id, by: null, isMe: false, sameTab: false, kind: 'viewer', guest: false, presence: v.p, updatedAt: v.at });
      return (snap = a);
    }
    function fire() {
      snap = null;
      if (fireT) return;
      fireT = setTimeout(() => { fireT = 0; const l = list(); listeners.slice().forEach((f) => { try { f({ peers: l, joined: [], left: [], updated: [] }); } catch (e) { console.error(e); } }); }, 16);
    }
    function pub() {
      if (pubT) return;
      pubT = setTimeout(() => {
        pubT = 0;
        if (!conn || closed) return;
        const has = Object.keys(me).length > 0;
        c.publish(mine, has ? JSON.stringify({ p: me, ts: Date.now() }) : '', { qos: 1, retain: true });
      }, 30);
    }
    c.on('connect', () => {
      conn = true;
      c.subscribe(topicP + '+', { qos: 1 });
      if (persist) { c.subscribe(ping, { qos: 0 }); c.publish(ping, '1', { qos: 0 }); } // 방들에게 지금 살아 있는지 물어봄
      if (Object.keys(me).length) pub();
      connL.forEach((f) => f(true));
      fire();
    });
    c.on('close', () => { if (conn) { conn = false; connL.forEach((f) => f(false)); } });
    c.on('error', () => {});
    c.on('message', (t, buf, packet) => {
      if (persist && t === ping) { if (Object.keys(me).length) pub(); return; }
      if (!t.startsWith(topicP)) return;
      const id = t.slice(topicP.length);
      if (!id || id === myId) return;
      const s = buf.toString();
      if (!s) { peers.delete(id); fire(); return; }
      try {
        const o = JSON.parse(s);
        if (o && typeof o === 'object' && o.p && typeof o.p === 'object' && typeof o.ts === 'number' && fresh(o.ts)) {
          const old = peers.get(id), live = !(packet && packet.retain);
          // 방 목록: 지금 막 온 신호이거나 2분 30초 안의 기록만 바로 보여 주고, 오래된 기록은 다음 신호가 올 때까지 숨김
          const ok = !persist || live || Math.abs(Date.now() - o.ts) < LOBBY_TTL || !!(old && old.ok);
          peers.set(id, { p: Object.freeze(o.p), at: live || !old ? Date.now() : old.at, ts: o.ts, ok });
        } else peers.delete(id);
      } catch (e) { peers.delete(id); }
      fire();
    });
    const api = {
      name,
      presence(patch) {
        if (closed) return Promise.resolve();
        const n = Object.assign({}, me);
        for (const k in patch) { if (patch[k] === null) delete n[k]; else n[k] = patch[k]; }
        me = n; pub(); fire();
        return Promise.resolve();
      },
      peers: list,
      onPeers(fn) { listeners.push(fn); setTimeout(() => fn({ peers: list(), joined: [], left: [], updated: [] }), 0); return () => { listeners = listeners.filter((x) => x !== fn); }; },
      connected: () => conn,
      onConnection(fn) { connL.push(fn); setTimeout(() => fn(conn), 0); return () => { connL = connL.filter((x) => x !== fn); }; },
      leave() {
        if (closed) return Promise.resolve();
        closed = true; listeners = []; connL = [];
        return new Promise((ok) => {
          const end = () => { try { c.end(true); } catch (e) {} ok(); };
          if (conn) c.publish(mine, '', { qos: 1, retain: true }, end); else end();
          setTimeout(end, 1500);
        });
      },
      emit() { return Promise.resolve(); },
      on() { return () => {}; },
    };
    return api;
  }

  window.mqRoom = function (game) {
    return loadLib().then(pickBroker).then((url) => {
      const myId = rid();
      const lobby = makeRoom(game, 'lobby', url, myId, true);
      lobby.join = (name) => Promise.resolve(makeRoom(game, name, url, rid()));
      lobby.broker = url;
      return lobby;
    });
  };
})();
