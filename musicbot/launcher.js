// 폰의 브라우저에서 봇을 켜고 끄는 작은 서버. 이 폰 안에서만 접속된다.
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import net from 'node:net';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const DIR = path.dirname(fileURLToPath(import.meta.url));
const PORT = Number(process.env.LAUNCHER_PORT || 8766);
const BOT_PORT = Number(process.env.PORT || 8080);
const LOG = path.join(DIR, 'bot.log');
const HOSTS = [`127.0.0.1:${PORT}`, `localhost:${PORT}`];
let bot = null;

const listening = () => new Promise((resolve) => {
  const socket = net.connect(BOT_PORT, '127.0.0.1', () => { socket.destroy(); resolve(true); });
  socket.on('error', () => resolve(false));
});

function start() {
  const out = fs.openSync(LOG, 'w');
  // detached: 끌 때 터널까지 한 묶음으로 끄기 위해 따로 묶는다
  bot = spawn('bash', [path.join(DIR, 'start.sh')], { detached: true, stdio: ['ignore', out, out] });
  fs.closeSync(out);
  bot.on('exit', () => { bot = null; });
  bot.on('error', (err) => { bot = null; console.error(err.message); });
}

async function status() {
  let log = '';
  try { log = fs.readFileSync(LOG, 'utf8').slice(-3000); } catch { /* 아직 켠 적 없음 */ }
  const ready = log.includes('로그인 완료');
  const state = bot ? (ready ? '켜져 있음' : '켜는 중') : (await listening() ? 'Termux에서 직접 켠 상태' : '꺼져 있음');
  return { state, managed: !!bot, url: bot ? log.match(/웹 주소: (\S+)/)?.[1] ?? null : null, log: log.split('\n').slice(-12).join('\n') };
}

const PAGE = `<!DOCTYPE html><html lang="ko"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>노래 봇 켜기</title><style>
body{margin:0 auto;max-width:480px;padding:32px 16px;background:#10201d;color:#f1f6ee;font:16px/1.5 system-ui,sans-serif;text-align:center}
button{width:100%;height:64px;margin-top:12px;border:0;border-radius:16px;font:700 20px system-ui;background:#ffd23f;color:#1c1a08}
#stop{background:#19302b;color:#f1f6ee}button:disabled{opacity:.35}
pre{text-align:left;white-space:pre-wrap;word-break:break-all;font-size:12px;color:#9db5ab;margin-top:24px}
a{color:#ffd23f;word-break:break-all}</style></head><body>
<h1 id="state">확인 중</h1><p><a id="url" target="_blank" rel="noreferrer"></a></p>
<button id="start" disabled>켜기</button><button id="stop" disabled>끄기</button><pre id="log"></pre>
<script>
const $=(id)=>document.getElementById(id);
async function show(){try{const s=await(await fetch('status')).json();
$('state').textContent=s.state;$('start').disabled=s.state!=='꺼져 있음';$('stop').disabled=!s.managed;
$('url').textContent=s.url??'';$('url').href=s.url??'';$('log').textContent=s.log;}
catch{$('state').textContent='Termux를 한 번 열어 주세요';$('start').disabled=$('stop').disabled=true;}}
for(const id of ['start','stop'])$(id).onclick=async()=>{$(id).disabled=true;await fetch(id,{method:'POST'}).catch(()=>{});show();};
show();setInterval(show,2000);
</script></body></html>`;

http.createServer(async (req, res) => {
  const send = (code, body, type = 'application/json') => {
    res.writeHead(code, { 'Content-Type': `${type}; charset=utf-8`, 'Cache-Control': 'no-store', 'X-Frame-Options': 'DENY' });
    res.end(body);
  };
  // 다른 웹사이트가 몰래 켜고 끄지 못하게 한다
  if (!HOSTS.includes(req.headers.host)) return send(403, '{}');
  if (req.method === 'POST') {
    if (req.headers.origin !== `http://${req.headers.host}`) return send(403, '{}');
    if (req.url === '/start') {
      if (!bot && !(await listening()) && !bot) start();
    } else if (req.url === '/stop') {
      if (bot) process.kill(-bot.pid, 'SIGTERM');
    } else return send(404, '{}');
    return send(200, '{}');
  }
  if (req.url === '/') return send(200, PAGE, 'text/html');
  if (req.url === '/status') return send(200, JSON.stringify(await status()));
  return send(404, '{}');
}).listen(PORT, '127.0.0.1');
