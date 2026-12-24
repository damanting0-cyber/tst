import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { NoSubscriberBehavior } from '@discordjs/voice';
import { GuildPlayer, UserError } from '../src/player.js';
import { Tokens } from '../src/token.js';
import { createWeb } from '../src/web.js';

export const tmp = () => fs.mkdtempSync(path.join(os.tmpdir(), 'musicbot-'));

export function song(file, seconds, tags = {}) {
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', `sine=frequency=440:duration=${seconds}`,
    ...Object.entries(tags).flatMap(([k, v]) => ['-metadata', `${k}=${v}`]), file]);
  return fs.readFileSync(file);
}

/** 디스코드 대신 가짜 봇을 붙인 웹 서버. 음성 연결만 가짜이고 변환과 재생은 진짜다. */
export async function start({ maxFileMb = 1, maxGuildMb = 2, port = 0 } = {}) {
  const dir = tmp();
  const player = new GuildPlayer('1', dir, { behaviors: { noSubscriber: NoSubscriberBehavior.Play } });
  const tokens = new Tokens(dir);
  const fake = { inVoice: true, member: true, joined: false };
  const bot = {
    player: () => player,
    isMember: async () => fake.member,
    info: () => ({ guild: '테스트 서버', channel: fake.joined ? '일반' : null }),
    async ensureJoined() {
      if (!fake.inVoice) throw new UserError('먼저 음성 채널에 들어가 주세요.', 409);
      fake.joined = true;
    },
  };
  const server = createWeb({ bot, tokens, maxFileMb, maxGuildMb }).listen(port);
  await new Promise((r) => server.once('listening', r));
  const url = `http://localhost:${server.address().port}`;
  const token = tokens.create('1', '2');
  const call = async (p, options = {}) => {
    const res = await fetch(`${url}/api/${p}`, { ...options, headers: { Authorization: `Bearer ${token}`, ...options.headers } });
    return { status: res.status, body: await res.json() };
  };
  return {
    dir, player, tokens, fake, url, token, call,
    upload: (name, data) => call(`tracks?name=${encodeURIComponent(name)}`, { method: 'POST', body: data }),
    control: (action, args) => call('control', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ action, ...args }) }),
    close() { player.stop(); server.closeAllConnections(); server.close(); fs.rmSync(dir, { recursive: true }); },
  };
}
