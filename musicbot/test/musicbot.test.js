import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { after, test } from 'node:test';
import { setTimeout as wait } from 'node:timers/promises';
import { watchStalls } from '../src/pacing.js';
import { GuildPlayer } from '../src/player.js';
import { Tokens } from '../src/token.js';
import { song, start, tmp } from './helpers.js';

const files = tmp();
after(() => fs.rmSync(files, { recursive: true }));
const tagged = song(path.join(files, 'a.mp3'), 5, { title: '첫 곡', artist: '가수' });
const plain = song(path.join(files, 'b.ogg'), 5);
const short = song(path.join(files, 'c.wav'), 0.4);

async function until(check, ms = 5000) {
  const end = Date.now() + ms;
  while (!check()) {
    assert.ok(Date.now() < end, `시간 초과: ${check}`);
    await wait(20);
  }
}

test('토큰: 위조와 만료를 거른다', () => {
  const dir = tmp();
  const t = new Tokens(dir);
  const token = t.create('1', '2');
  assert.deepEqual(new Tokens(dir).verify(token), { guildId: '1', userId: '2' });
  assert.equal(t.verify(token.replace(/^1/, '9')), null);
  assert.equal(t.verify(token, Date.now() + 8 * 86400_000), null);
  for (const bad of [undefined, '', 'a.b.c.d']) assert.equal(t.verify(bad), null);
  fs.rmSync(dir, { recursive: true });
});

test('올리면 바로 재생되고, 끝나면 다음 곡으로 넘어간다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  const one = await s.upload('짧은 곡.wav', short);
  assert.equal(one.status, 201);
  assert.equal(one.body.tracks[0].title, '짧은 곡');
  assert.equal(one.body.currentId, one.body.tracks[0].id);
  const two = await s.upload('a.mp3', tagged);
  assert.equal(two.body.tracks[1].title, '첫 곡');
  assert.equal(two.body.tracks[1].artist, '가수');
  await until(() => s.player.currentId === two.body.tracks[1].id);
  await until(() => s.player.position > 0.3);
});

test('위치 이동, 일시정지, 음량', async (t) => {
  const s = await start();
  t.after(() => s.close());
  await s.upload('a.mp3', tagged);
  await until(() => s.player.position > 0.2);
  await s.control('seek', { value: 2 });
  await until(() => s.player.position > 2.1);
  const paused = await s.control('toggle');
  assert.equal(paused.body.paused, true);
  const at = s.player.position;
  await s.control('volume', { value: 50 });
  await wait(200);
  assert.equal(s.player.position, at);
  await s.control('toggle');
  await until(() => s.player.position > at + 0.1);
  assert.ok(s.player.position < at + 1);
  assert.equal(s.player.volume, 50);
  assert.equal((await s.control('volume', { value: 'x' })).status, 400);
});

test('소리가 나기 전에 일시정지해도 멈춰 있는다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  await s.upload('a.mp3', tagged);
  s.player.play(s.player.currentId);
  s.player.pause();
  await wait(300);
  assert.equal(s.player.position, 0);
  assert.ok(s.player.currentId);
  s.player.resume();
  await until(() => s.player.position > 0.1);
});

test('반복 안 함이면 마지막 곡 뒤에 멈추고, 한 곡 반복이면 되풀이한다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  await s.control('loop', { value: 'one' });
  await s.upload('c.wav', short);
  await wait(1200);
  assert.ok(s.player.currentId);
  await s.control('loop', { value: 'off' });
  await until(() => s.player.currentId === null);
});

test('재생할 수 없는 곡만 있으면 무한 반복하지 않는다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  s.fake.inVoice = false;
  await s.upload('a.mp3', tagged);
  await s.upload('b.ogg', plain);
  for (const track of s.player.tracks) fs.writeFileSync(s.player.fileOf(track.id), 'x');
  s.player.play(s.player.tracks[0].id);
  await until(() => s.player.currentId === null);
});

test('음성 채널에 없으면 목록에만 담고, 재생하면 안내한다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  s.fake.inVoice = false;
  const up = await s.upload('b.ogg', plain);
  assert.equal(up.status, 201);
  assert.equal(up.body.currentId, null);
  assert.equal((await s.control('toggle')).status, 409);
});

test('노래가 아니거나 너무 크거나 권한이 없으면 거절하고 파일을 남기지 않는다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  assert.equal((await s.upload('x.mp3', 'hello')).status, 415);
  const playlist = `#EXTM3U\n#EXTINF:5,\n${path.join(files, 'a.mp3')}\n#EXT-X-ENDLIST\n`;
  assert.equal((await s.upload('x.mp3', playlist)).status, 415);
  assert.equal((await s.upload('x.mp3', `ffconcat version 1.0\nfile '${path.join(files, 'a.mp3')}'\n`)).status, 415);
  assert.equal((await s.upload('x.mp3', Buffer.alloc(1024 * 1024 + 1))).status, 413);
  assert.deepEqual(fs.readdirSync(s.player.dir), []);
  s.fake.member = false;
  assert.equal((await s.call('state')).status, 401);
  assert.equal((await fetch(`${s.url}/api/state`)).status, 401);
});

test('목록: 다음에 재생, 삭제, 저장', async (t) => {
  const s = await start();
  t.after(() => s.close());
  for (const name of ['가', '나', '다']) await s.upload(`${name}.ogg`, plain);
  const [a, b, c] = s.player.tracks.map((x) => x.id);
  await s.control('playNext', { id: c });
  assert.deepEqual(s.player.tracks.map((x) => x.id), [a, c, b]);
  await s.call(`tracks/${a}`, { method: 'DELETE' });
  assert.equal(s.player.currentId, c);
  assert.equal(fs.existsSync(s.player.fileOf(a)), false);
  await s.control('shuffle');
  assert.equal(s.player.tracks[0].id, c);
  assert.deepEqual(new GuildPlayer('1', s.dir).tracks, s.player.tracks);
  assert.equal((await s.call('tracks/..%2Fsecret', { method: 'DELETE' })).status, 404);
});

test('프로그램이 잠깐 멈춰도 밀린 만큼 빨리 재생하지 않는다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  await s.upload('a.mp3', tagged);
  await until(() => s.player.position > 0.3);
  const before = s.player.position;
  const frozenUntil = performance.now() + 1000;
  while (performance.now() < frozenUntil); // 1초 동안 완전히 멈춤
  const resumed = performance.now();
  await wait(500);
  const played = s.player.position - before;
  const real = (performance.now() - resumed) / 1000;
  assert.ok(Math.abs(played - real) < 0.15, `${real.toFixed(2)}초 동안 ${played.toFixed(2)}초 재생`);
});

test('음량은 재생을 다시 시작하지 않고 바뀐다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  await s.upload('a.mp3', tagged);
  await until(() => s.player.position > 0.3);
  const resource = s.player.audio.state.resource;
  const before = s.player.position;
  await s.control('volume', { value: 30 });
  assert.equal(s.player.audio.state.resource, resource);
  assert.equal(resource.volume.volume, 0.3);
  assert.equal(s.player.audio.state.status, 'playing');
  await wait(300);
  assert.ok(s.player.position > before + 0.2);
});

test('제때 못 보낸 시간만 알려 준다', async (t) => {
  const resource = {};
  let lag = 0;
  const reports = [];
  const began = performance.now();
  const timer = watchStalls(() => ({ resource, pauses: 0, position: (performance.now() - began) / 1000 + 1 - lag }), (m) => reports.push(m), 100);
  t.after(() => clearInterval(timer));
  await wait(350);
  assert.equal(reports.length, 0);
  lag = 0.5;
  await wait(250);
  assert.equal(reports.length, 1);
  assert.ok(Math.abs(reports[0] - 0.5) < 0.05);
});
