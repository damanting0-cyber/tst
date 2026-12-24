import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { after, test } from 'node:test';
import { setTimeout as wait } from 'node:timers/promises';
import { createLibrary } from '../src/library.js';
import { pickSong, searchCommand } from '../src/search-command.js';
import { videoId } from '../src/youtube.js';
import { song, start, tmp } from './helpers.js';

// 진짜 유튜브 대신, 영상 ID에 따라 다르게 행동하는 가짜 yt-dlp
const bin = tmp();
after(() => fs.rmSync(bin, { recursive: true }));
song(path.join(bin, 'song.m4a'), 3);
fs.writeFileSync(path.join(bin, 'yt-dlp'), `#!/bin/bash
url="\${@: -1}"
case "$url" in ytsearch*) echo '{"entries":[{"id":"goodgoodgoo","title":"찾은 노래","channel":"채널","duration":61},{"id":"livelivelil","title":"방송","live_status":"is_live"}]}'; exit;; esac
while [ $# -gt 0 ]; do [ "$1" = -o ] && out="$2"; shift; done
case "$url" in
  *goodgoodgoo) echo 'INFO {"title": "영상 제목", "uploader": "채널"}'; echo 'PROGRESS 42.7'; sleep 0.5; cp "${bin}/song.m4a" "\${out/\\%(ext)s/m4a}";;
  *livelivelil) ;;
  *) echo 'ERROR: Private video' >&2; exit 1;;
esac
`, { mode: 0o755 });
process.env.PATH = `${bin}:${process.env.PATH}`;

async function until(check) {
  const end = Date.now() + 5000;
  while (!check()) { assert.ok(Date.now() < end, `시간 초과: ${check}`); await wait(20); }
}

test('유튜브 영상 주소만 받는다', () => {
  const id = 'dQw4w9WgXcQ';
  for (const url of [`https://youtu.be/${id}?si=x`, `https://www.youtube.com/watch?v=${id}&list=PL1`, `https://m.youtube.com/watch?v=${id}`,
    `https://music.youtube.com/watch?v=${id}`, `https://youtube.com/shorts/${id}`]) assert.equal(videoId(url), id);
  for (const url of [undefined, '', 'hi', '--exec=x', 'file:///etc/passwd', `https://evil.com/watch?v=${id}`, `https://youtube.com.evil.com/watch?v=${id}`,
    'https://youtube.com/watch?v=short', 'https://www.youtube.com/playlist?list=PL1']) assert.equal(videoId(url), null);
});

test('링크를 넣으면 받아서 재생하고, 실패하면 이유를 알려 준다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  const add = (id) => s.call('youtube', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ url: `https://youtu.be/${id}` }) });
  const jobs = async () => (await s.call('state')).body.jobs;
  assert.equal((await add('nope')).status, 400);
  assert.equal((await add('goodgoodgoo')).status, 202);
  await add('livelivelil');
  await add('privateprvt');
  await wait(250);
  const [first, second] = await jobs();
  assert.deepEqual([first.title, first.progress], ['영상 제목', 42]);
  assert.equal(second.progress, null);
  await until(() => s.player.currentId);
  assert.equal(s.player.tracks[0].title, '영상 제목');
  assert.equal(s.player.tracks[0].artist, '채널');
  await until(() => s.player.position > 0.1);
  await wait(300);
  const failed = (await jobs()).map((j) => j.error);
  assert.match(failed[0], /실시간/);
  assert.match(failed[1], /제한된/);
  assert.deepEqual(fs.readdirSync(s.player.dir).filter((f) => f.endsWith('.part')), []);
});

test('검색하면 실시간 방송을 뺀 결과를 준다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  const find = (query) => s.call('search', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ query }) });
  assert.equal((await find('  ')).status, 400);
  assert.deepEqual((await find('노래')).body.results, [{ id: 'goodgoodgoo', title: '찾은 노래', channel: '채널', duration: 61 }]);
});

test('디스코드 /검색: 결과를 고르면 담고 알려 준다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  const library = createLibrary({ bot: { player: () => s.player, ensureJoined: async () => {} }, maxFileMb: 1, maxGuildMb: 2 });
  const replies = [];
  const base = { guildId: '1', user: { id: '2' }, editReply: async (m) => replies.push(m), deferUpdate: async () => {} };
  await searchCommand(library, { ...base, options: { getString: () => '노래' } });
  const menu = replies[0].components[0].toJSON().components[0];
  assert.deepEqual(JSON.parse(JSON.stringify(menu.options)), [{ label: '찾은 노래', value: 'goodgoodgoo', description: '채널 · 1:01' }]);
  await pickSong(library, { ...base, values: ['goodgoodgoo'] });
  assert.match(replies[1].content, /받는 중/);
  assert.match(replies[2], /담았습니다: 영상 제목/);
  assert.equal(s.player.tracks.length, 1);
  assert.equal(s.player.tracks[0].video, 'goodgoodgoo');
  await pickSong(library, { ...base, values: ['privateprvt'] });
  assert.match(replies.at(-1), /실패/);
});
