import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { after, test } from 'node:test';
import { createLibrary } from '../src/library.js';
import { controls, createPanel, orderView, render } from '../src/panel.js';
import { song, start, tmp } from './helpers.js';

const files = tmp();
after(() => fs.rmSync(files, { recursive: true }));
const audio = song(path.join(files, 'a.ogg'), 5);
const json = (message) => JSON.stringify(message.components.map((c) => c.toJSON()));

test('/세팅: 채널을 만들고, 버튼으로 조작하면 조작판이 바뀐다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  await s.upload('@everyone [링크](x).ogg', audio);
  const sent = []; const edits = []; const created = [];
  const channel = { id: '10', send: async (m) => { sent.push(m); return { id: '20' }; }, messages: { edit: async (_id, m) => edits.push(m), delete: async () => {} } };
  const bot = { player: () => s.player, info: () => ({ channel: '일반' }), channel: async () => channel, inviteUrl: () => 'INVITE', ensureJoined: async () => {} };
  const library = createLibrary({ bot, maxFileMb: 1, maxGuildMb: 2 });
  const panel = createPanel({ bot, library, dataDir: s.dir, webUrl: () => 'http://x/#t' });
  const replies = [];
  let allowed = false;
  const guild = { channels: { fetch: async () => channel, create: async (o) => { created.push(o); return channel; } }, members: { me: { id: '9', permissions: { has: () => allowed } } } };
  const setup = () => panel.setup({ guild, guildId: '1', editReply: async (m) => replies.push(m) });
  await assert.rejects(setup(), /INVITE/);
  allowed = true;
  await setup();
  await setup();
  assert.equal(created.length, 1);
  assert.match(replies.at(-1), /<#10>/);
  assert.ok(!json(sent[0]).includes('[링크]'), '제목의 서식은 풀려야 한다');
  assert.deepEqual(sent[0].allowedMentions, { parse: [] });
  assert.deepEqual(controls().map((r) => r.toJSON().components.length), [4, 3, 1]);

  const press = (action) => panel.handle({ customId: `panel:${action}`, guildId: '1', user: { id: '2' }, deferUpdate: async () => {}, editReply: async (m) => edits.push(m) });
  await press('quieter');
  assert.equal(s.player.volume, 95);
  assert.match(json(edits.at(-1)), /음량 95%/);
  await press('toggle');
  assert.equal(s.player.paused, true);
  await panel.handle({ customId: 'panel:more', values: ['loop'], guildId: '1', user: { id: '2' }, deferUpdate: async () => {}, editReply: async (m) => edits.push(m) });
  assert.equal(s.player.loop, 'one');
  assert.ok(!json(edits.at(-1)).includes('ytimg'));
  s.player.tracks[0].video = 'goodgoodgoo';
  await press('quieter');
  assert.match(json(edits.at(-1)), /i\.ytimg\.com\/vi\/goodgoodgoo/);

  const before = edits.length;
  await panel.refresh();
  assert.equal(edits.length, before, '바뀐 게 없으면 고치지 않는다');
  s.player.resume();
  await panel.refresh();
  assert.equal(edits.length, before + 1);
  assert.match(render(s.player, null, [])[0], /지금 재생/);

  // 예전 메시지를 고치지 못하면 새로 올린다
  const edit = channel.messages.edit;
  channel.messages.edit = async () => { throw Object.assign(new Error('Invalid Form Body'), { code: 50035 }); };
  const posted = sent.length;
  s.player.pause();
  await panel.refresh();
  assert.equal(sent.length, posted + 1);
  channel.messages.edit = edit;
  s.player.resume();
  await panel.refresh();

  let modal;
  await panel.handle({ customId: 'panel:search', guildId: '1', user: { id: '2' }, showModal: async (m) => { modal = m.toJSON(); } });
  assert.equal(modal.custom_id, 'panel:query');

  const asked = [];
  const click = (action) => panel.handle({ customId: `panel:${action}`, guildId: '1', user: { id: '2' }, reply: async (m) => asked.push(m), update: async (m) => asked.push(m) });
  await click('clear');
  assert.equal(s.player.tracks.length, 1, '확인 전에는 지우지 않는다');
  const file = s.player.fileOf(s.player.tracks[0].id);
  await click('clearConfirm');
  assert.equal(s.player.tracks.length, 0);
  assert.equal(s.player.currentId, null);
  assert.equal(fs.existsSync(file), false);
  assert.match(json(edits.at(-1)), /재생 중인 노래 없음/);
});

test('순서 버튼: 노래를 골라 옮긴다', async (t) => {
  const s = await start();
  t.after(() => s.close());
  for (const name of ['가', '나', '다']) await s.upload(`${name}.ogg`, audio);
  const bot = { player: () => s.player, info: () => ({ channel: null }) };
  const panel = createPanel({ bot, library: { jobs: () => [] }, dataDir: s.dir, webUrl: () => '' });
  const got = [];
  const press = (id, values) => panel.handle({
    customId: id, values, guildId: '1', user: { id: '2' },
    reply: async (m) => got.push(m), update: async (m) => got.push(m),
  });
  const titles = () => s.player.tracks.map((x) => x.title).join('');
  const [a, , c] = s.player.tracks.map((x) => x.id);
  const rows = () => got.at(-1).components.map((r) => r.toJSON().components);

  await press('panel:order');
  assert.match(got.at(-1).content, /옮길 노래를 고르세요/);
  assert.equal(rows().length, 1);
  await press('panel:orderPick', [c]);
  assert.match(got.at(-1).content, /어디로/);
  assert.deepEqual(rows()[1].map((b) => b.disabled), [false, false, true, false, true]);
  await press(`panel:move:up:${c}`);
  assert.equal(titles(), '가다나');
  await press(`panel:move:bottom:${c}`);
  assert.equal(titles(), '가나다');
  await press(`panel:move:next:${c}`);
  assert.equal(titles(), '가다나');
  await press(`panel:move:down:${a}`);
  assert.equal(titles(), '다가나');
  assert.equal(s.player.currentId, a, '재생 중인 곡은 그대로');
  s.player.remove(c);
  await press(`panel:move:up:${c}`);
  assert.equal(titles(), '가나');

  // 25곡이 넘으면 쪽을 나눈다
  const many = { currentId: null, tracks: Array.from({ length: 30 }, (_, i) => ({ id: `id${i}`, title: '긴 제목 [*_] '.repeat(10) })) };
  const second = orderView(many, 'id29');
  assert.equal(second.components[0].toJSON().components[0].options.length, 5);
  assert.equal(second.components.length, 3);
  assert.ok(orderView(many).content.length <= 2000);
});
