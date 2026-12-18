/* 등굣길 신호등 — 오프라인용 서비스 워커 */
const VER = 'school-v4';
const CORE = [
  './',
  './index.html',
  './manifest.json',
  './icon-192.png',
  './icon-512.png',
  'https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.css',
  'https://cdnjs.cloudflare.com/ajax/libs/leaflet/1.9.4/leaflet.min.js',
];
const TILES = 'school-tiles';
const TILE_MAX = 600;

self.addEventListener('install', e => {
  e.waitUntil(caches.open(VER).then(c => Promise.all(CORE.map(u => c.add(u).catch(() => {})))).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== VER && k !== TILES).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});

async function trimTiles(){
  const c = await caches.open(TILES), ks = await c.keys();
  for (let i = 0; i < ks.length - TILE_MAX; i++) await c.delete(ks[i]);
}

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);

  // 지도 타일: 본 적 있는 타일은 저장해 두고 오프라인에서 사용
  if (url.hostname.endsWith('tile.openstreetmap.org')){
    e.respondWith(caches.open(TILES).then(async c => {
      const hit = await c.match(req);
      if (hit) return hit;
      try{
        const res = await fetch(req);
        if (res.ok){ c.put(req, res.clone()); trimTiles(); }
        return res;
      }catch(err){ return hit || Response.error(); }
    }));
    return;
  }
  // 페이지: 인터넷 되면 최신, 안 되면 저장본
  if (req.mode === 'navigate' || (url.origin === location.origin && url.pathname.endsWith('.html'))){
    e.respondWith(fetch(req).then(res => {
      const cp = res.clone(); caches.open(VER).then(c => c.put('./index.html', cp)); return res;
    }).catch(() => caches.match('./index.html')));
    return;
  }
  // 나머지(Leaflet, 아이콘 등): 저장본 먼저
  e.respondWith(caches.match(req).then(hit => hit || fetch(req).then(res => {
    if (res.ok){ const cp = res.clone(); caches.open(VER).then(c => c.put(req, cp)); }
    return res;
  })));
});
