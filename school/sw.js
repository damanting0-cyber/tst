/* 등굣길 신호등 — 오프라인용 서비스 워커 */
const VER = 'school-v10';
const CORE = [
  './',
  './index.html',
  './manifest.json',
  './icon-192.png',
  './icon-512.png',
];
self.addEventListener('install', e => {
  e.waitUntil(caches.open(VER).then(c => Promise.all(CORE.map(u => c.add(u).catch(() => {})))).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k.startsWith('school-') && k !== VER).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});

// 페이지: 인터넷이 되면 최신, 느리거나(2.5초) 안 되면 저장본
async function page(req){
  const cache = await caches.open(VER);
  const net = fetch(req).then(res => { if (res.ok) cache.put('./index.html', res.clone()); return res; });
  const saved = await cache.match('./index.html');
  if (!saved) return net;
  const slow = new Promise(ok => setTimeout(() => ok(saved), 2500));
  return Promise.race([net.then(res => res.ok ? res : saved).catch(() => saved), slow]);
}

self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET') return;
  if (req.mode === 'navigate'){ e.respondWith(page(req)); return; }
  // 아이콘 등: 저장본 먼저
  e.respondWith(caches.match(req).then(hit => hit || fetch(req)));
});
