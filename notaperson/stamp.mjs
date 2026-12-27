// node stamp.mjs : 올리기 전에 실행. 파일 내용으로 버전을 만들어 index.html에 적는다.
// 브라우저에 남은 이전 파일과 새 파일이 섞이면 게임이 멈추기 때문이다. --check는 맞는지만 본다.
import fs from 'node:fs'; import { createHash } from 'node:crypto';
const dir = new URL('.', import.meta.url), js = fs.readdirSync(dir).filter(f => f.endsWith('.js')).sort();
const v = createHash('sha1').update(js.map(f => fs.readFileSync(new URL(f, dir))).join('\0')).digest('hex').slice(0, 8);
const file = new URL('index.html', dir), old = fs.readFileSync(file, 'utf8');
const map = JSON.stringify({ imports: { three: 'https://cdn.jsdelivr.net/npm/three@0.170.0/build/three.module.min.js', ...Object.fromEntries(js.map(f => ['./' + f, `./${f}?v=${v}`])) } });
const now = old.replace(/<script type="importmap">.*?<\/script>/s, `<script type="importmap">${map}</script>`).replace(/src="\.\/game\.js[^"]*"/, `src="./game.js?v=${v}"`);
if (process.argv[2] === '--check') { if (now !== old) { console.error('index.html의 버전이 맞지 않습니다. node stamp.mjs를 실행하세요.'); process.exit(1); } } else fs.writeFileSync(file, now);
console.log('버전', v);
