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
  const LOBBY_TTL = 180e3, BEAT = 30e3; // 방 목록: 마지막 신호 후 3분까지 유지, 30초마다 신호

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
    let me = {}, peers = new Map(), listeners = [], connL = [], conn = false, closed = false, pubT = 0, fireT = 0;
    let snap = null;
    const c = window.mqtt.connect(url, {
      clientId: 'dt_' + myId + '_' + rid().slice(0, 4), clean: true, keepalive: 20,
      reconnectPeriod: 2000, connectTimeout: 8000,
      // 방 목록(persist)은 앱 전환으로 잠깐 끊겨도 지우지 않음 — 대신 신호가 3분 끊기면 만료
      will: persist ? undefined : { topic: mine, payload: '', qos: 1, retain: true },
    });
    const alive = (ts) => Date.now() - ts < (persist ? LOBBY_TTL : MAX_AGE);
    if (persist) {
      setInterval(() => { if (!closed && Object.keys(me).length) pub(); }, BEAT);
      setInterval(() => { let ch = false; for (const [id, v] of peers) if (!alive(v.ts)) { peers.delete(id); ch = true; } if (ch) fire(); }, 15e3);
      addEventListener('pagehide', () => { if (conn && Object.keys(me).length) try { c.publish(mine, '', { qos: 0, retain: true }); } catch (e) {} });
    }
    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'visible' && !conn && !closed) { try { c.reconnect(); } catch (e) {} }
      if (document.visibilityState === 'visible' && conn && persist && Object.keys(me).length) pub();
    });
    function list() {
      if (snap) return snap;
      const a = [{ peer: myId, by: null, isMe: true, sameTab: true, kind: 'viewer', guest: false, presence: me, updatedAt: Date.now() }];
      for (const [id, v] of peers) a.push({ peer: id, by: null, isMe: false, sameTab: false, kind: 'viewer', guest: false, presence: v.p, updatedAt: v.at });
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
      if (Object.keys(me).length) pub();
      connL.forEach((f) => f(true));
      fire();
    });
    c.on('close', () => { if (conn) { conn = false; connL.forEach((f) => f(false)); } });
    c.on('error', () => {});
    c.on('message', (t, buf) => {
      if (!t.startsWith(topicP)) return;
      const id = t.slice(topicP.length);
      if (!id || id === myId) return;
      const s = buf.toString();
      if (!s) { peers.delete(id); fire(); return; }
      try {
        const o = JSON.parse(s);
        if (o && typeof o === 'object' && o.p && typeof o.p === 'object' && typeof o.ts === 'number' && alive(o.ts)) {
          peers.set(id, { p: Object.freeze(o.p), at: Date.now(), ts: o.ts });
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
