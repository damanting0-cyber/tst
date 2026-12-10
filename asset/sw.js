// 내 재산 변화 — 오프라인용 서비스 워커
// 페이지(index.html)는 인터넷이 되면 항상 최신을 받아 저장해 두고, 안 되면 저장해 둔 것을 씀.
// 글꼴 같은 외부 파일은 한 번 받으면 저장해 둔 것을 씀.
const CACHE = 'asset-tracker-v1';
const PAGE = './index.html';

self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.add(PAGE)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', e => {
  e.waitUntil(
    caches.keys()
      .then(keys => Promise.all(keys.filter(k => k !== CACHE).map(k => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

// 인터넷이 느릴 때 너무 오래 기다리지 않도록 4초가 지나면 저장본을 씀
function withTimeout(p, ms){
  return new Promise((ok, no) => {
    const t = setTimeout(() => no(new Error('timeout')), ms);
    p.then(r => { clearTimeout(t); ok(r); }, err => { clearTimeout(t); no(err); });
  });
}

self.addEventListener('fetch', e => {
  const req = e.request;
  if(req.method !== 'GET') return;
  const url = new URL(req.url);
  const sameOrigin = url.origin === self.location.origin;
  const isPage = req.mode === 'navigate' || (sameOrigin && /\/asset\/(index\.html)?$/.test(url.pathname));

  if(isPage){
    // 최신 먼저, 실패하면 저장본
    e.respondWith((async () => {
      const cache = await caches.open(CACHE);
      try{
        const res = await withTimeout(fetch(req), 4000);
        if(res && res.ok) cache.put(PAGE, res.clone());
        return res;
      }catch(err){
        return (await cache.match(PAGE)) || Response.error();
      }
    })());
    return;
  }

  if(!sameOrigin){
    // 글꼴 등 외부 파일: 저장본 먼저, 없으면 받아서 저장
    e.respondWith((async () => {
      const cache = await caches.open(CACHE);
      const hit = await cache.match(req);
      if(hit) return hit;
      try{
        const res = await fetch(req);
        if(res && (res.ok || res.type === 'opaque')) cache.put(req, res.clone());
        return res;
      }catch(err){
        return Response.error();
      }
    })());
  }
});
