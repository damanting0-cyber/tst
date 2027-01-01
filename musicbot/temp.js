// 서버 컴퓨터에서 잠깐 돌릴 때: npm run temp (윈도우, 리눅스, 맥 공통)
// 토큰이 없으면 물어보고, cloudflared가 있으면 밖에서 열 수 있는 임시 주소를 만든 뒤 봇을 켠다. Ctrl+C로 끈다.
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import readline from 'node:readline';
import { Writable } from 'node:stream';

process.chdir(import.meta.dirname);
if (!fs.existsSync('node_modules')) {
  console.error('먼저 npm install 을 실행해 주세요.');
  process.exit(1);
}

const saved = fs.existsSync('.env') ? fs.readFileSync('.env', 'utf8') : '';
if (!process.env.DISCORD_TOKEN && !/^DISCORD_TOKEN=\S/m.test(saved)) {
  console.log('디스코드 봇 토큰을 붙여넣고 엔터를 누르세요. (화면에 안 보이는 게 정상입니다)');
  const muted = new Writable({ write: (_chunk, _enc, done) => done() });
  const rl = readline.createInterface({ input: process.stdin, output: muted, terminal: true });
  const token = (await new Promise((resolve) => rl.question('', resolve))).trim();
  rl.close();
  if (!token) {
    console.error('토큰이 비어 있습니다. 다시 실행해 주세요.');
    process.exit(1);
  }
  const rest = saved.replace(/^DISCORD_TOKEN=.*\r?\n?/m, '');
  fs.writeFileSync('.env', `DISCORD_TOKEN=${token}\n${rest}`, { mode: 0o600 });
}

const port = process.env.PORT || '8080';
let tunnel = null;

function openTunnel() {
  return new Promise((resolve) => {
    let log = '';
    const done = (url) => { clearTimeout(timer); resolve(url); };
    const timer = setTimeout(() => done(null), 30_000);
    tunnel = spawn('cloudflared', ['tunnel', '--url', `http://localhost:${port}`], { stdio: ['ignore', 'pipe', 'pipe'] });
    const read = (chunk) => {
      log = (log + chunk).slice(-4000);
      const url = log.match(/https:\/\/[a-z0-9]+(?:-[a-z0-9]+)+\.trycloudflare\.com/)?.[0];
      if (url) done(url);
    };
    tunnel.stdout.on('data', read);
    tunnel.stderr.on('data', read);
    tunnel.on('error', () => done(null));
    tunnel.on('exit', () => done(null));
  });
}

console.log('임시 주소를 만드는 중...');
const url = await openTunnel();
if (!url) {
  tunnel?.kill();
  console.log('임시 주소를 만들지 못했습니다(cloudflared 확인). 웹 페이지는 이 컴퓨터에서만 열립니다.');
}

const bot = spawn(process.execPath, ['--env-file-if-exists=.env', 'src/index.js'], {
  stdio: 'inherit',
  env: { ...process.env, PORT: port, ...(url ? { PUBLIC_URL: url } : {}) },
});
// Ctrl+C는 봇에도 전달되므로, 봇이 정리하고 끝날 때까지 기다린다
process.on('SIGINT', () => {});
process.on('SIGTERM', () => bot.kill('SIGTERM'));
bot.on('exit', (code) => {
  tunnel?.kill();
  process.exit(code ?? 0);
});
