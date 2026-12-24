import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { Transform } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { fileURLToPath } from 'node:url';
import express from 'express';
import { probe } from './audio.js';
import { UserError } from './player.js';
import { YoutubeQueue, search } from './youtube.js';

const PUBLIC = fileURLToPath(new URL('../public', import.meta.url));
const MB = 1024 * 1024;

/**
 * bot: {
 *   player(guildId), isMember(guildId, userId), info(guildId) → { guild, channel },
 *   ensureJoined(guildId, userId) → 봇이 음성 채널에 없으면 사용자의 채널로 들어감
 * }
 */
export function createWeb({ bot, tokens, maxFileMb, maxGuildMb }) {
  const youtube = new YoutubeQueue(maxFileMb);
  const app = express();
  app.disable('x-powered-by');
  app.use((req, res, next) => {
    res.set({
      'Content-Security-Policy': "default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'",
      'X-Content-Type-Options': 'nosniff',
      'Referrer-Policy': 'no-referrer',
    });
    next();
  });
  app.use(express.static(PUBLIC));

  const api = express.Router();
  app.use('/api', api);

  api.use(async (req, res, next) => {
    const who = tokens.verify(req.get('authorization')?.replace(/^Bearer /, ''));
    if (!who || !(await bot.isMember(who.guildId, who.userId))) {
      throw new UserError('링크가 만료됐거나 올바르지 않습니다. 디스코드에서 /노래 를 다시 입력해 주세요.', 401);
    }
    req.who = who;
    req.player = bot.player(who.guildId);
    res.set('Cache-Control', 'no-store');
    next();
  });

  const state = (req) => {
    const p = req.player;
    return {
      ...bot.info(req.who.guildId),
      tracks: p.tracks,
      jobs: youtube.list(req.who.guildId),
      currentId: p.currentId,
      paused: p.paused,
      position: p.position,
      volume: p.volume,
      loop: p.loop,
      usedBytes: p.usedBytes,
      maxBytes: maxGuildMb * MB,
      maxFileBytes: maxFileMb * MB,
    };
  };

  const full = () => new UserError('저장 공간이 가득 찼습니다. 안 듣는 노래를 지워 주세요.', 413);

  /** 받은 파일을 검사해 목록에 넣는다. 아무것도 안 틀고 있으면 바로 재생한다. */
  async function addFile(who, player, id, file, { name, artist }) {
    const info = await probe(file);
    if (!info) throw new UserError('재생할 수 있는 노래 파일이 아닙니다.', 415);
    const { size } = fs.statSync(file);
    if (player.usedBytes + size > maxGuildMb * MB) throw full();
    fs.renameSync(file, player.fileOf(id));
    player.add({
      id, size,
      title: info.title || name?.slice(0, 200) || '제목 없음',
      artist: info.artist || artist?.slice(0, 200) || null,
      duration: info.duration,
      by: who.userId,
    });
    if (player.currentId) return;
    try {
      await bot.ensureJoined(who.guildId, who.userId);
      if (!player.currentId) player.play(id);
    } catch (err) {
      if (!(err instanceof UserError)) throw err; // 음성 채널에 없으면 목록에만 담는다
    }
  }

  api.get('/state', (req, res) => res.json(state(req)));

  api.post('/tracks', async (req, res) => {
    const { player } = req;
    const tooBig = () => new UserError(`파일 하나는 ${maxFileMb}MB까지 올릴 수 있습니다.`, 413);
    const declared = Number(req.get('content-length')) || 0;
    if (declared > maxFileMb * MB) throw tooBig();
    if (player.usedBytes + declared > maxGuildMb * MB) throw full();

    const id = crypto.randomUUID();
    const part = path.join(player.dir, `${id}.part`);
    let size = 0;
    try {
      const limit = new Transform({
        transform(chunk, _enc, done) {
          size += chunk.length;
          done(size > maxFileMb * MB ? tooBig() : null, chunk);
        },
      });
      await pipeline(req, limit, fs.createWriteStream(part));
      const name = path.parse(String(req.query.name ?? '')).name;
      await addFile(req.who, player, id, part, { name });
    } finally {
      fs.rmSync(part, { force: true });
    }

    res.status(201).json(state(req));
  });

  api.post('/youtube', express.json(), (req, res) => {
    const { who, player } = req;
    if (player.usedBytes >= maxGuildMb * MB) throw full();
    youtube.add(who.guildId, player, req.body?.url, ({ file, title, artist }) =>
      addFile(who, player, crypto.randomUUID(), file, { name: title, artist }));
    res.status(202).json(state(req));
  });

  const searching = new Set(); // 한 서버에서 검색은 한 번에 하나
  api.post('/search', express.json(), async (req, res) => {
    const { guildId } = req.who;
    const query = String(req.body?.query ?? '').trim().slice(0, 200);
    if (!query) throw new UserError('검색어를 입력해 주세요.');
    if (searching.has(guildId)) throw new UserError('검색 중입니다. 잠시만 기다려 주세요.', 429);
    searching.add(guildId);
    try {
      res.json({ results: await search(query) });
    } finally {
      searching.delete(guildId);
    }
  });

  api.delete('/tracks/:id', (req, res) => {
    req.player.remove(req.params.id);
    res.json(state(req));
  });

  const actions = {
    async play({ player, who }, { id }) {
      await bot.ensureJoined(who.guildId, who.userId);
      const target = id ?? player.tracks[0]?.id;
      if (!target) throw new UserError('먼저 노래를 올려 주세요.');
      player.play(target);
    },
    async toggle(req) {
      const { player } = req;
      if (!player.currentId) return actions.play(req, {});
      if (player.paused) player.resume(); else player.pause();
    },
    next: ({ player }) => player.skip(1),
    // 3초 넘게 들었으면 처음으로, 아니면 이전 곡으로
    prev: ({ player }) => (player.position > 3 ? player.seek(0) : player.skip(-1)),
    seek: ({ player }, { value }) => player.seek(number(value)),
    volume: ({ player }, { value }) => player.setVolume(number(value)),
    loop: ({ player }, { value }) => player.setLoop(value),
    shuffle: ({ player }) => player.shuffle(),
    playNext: ({ player }, { id }) => player.playNext(id),
    leave: ({ player }) => player.leave(),
  };

  api.post('/control', express.json(), async (req, res) => {
    const { action, ...args } = req.body ?? {};
    if (!Object.hasOwn(actions, action)) throw new UserError('알 수 없는 동작입니다.');
    await actions[action](req, args);
    res.json(state(req));
  });

  app.use((err, req, res, _next) => {
    if (req.destroyed && !req.complete) return res.destroy(); // 업로드 취소
    const status = err.status ?? 500;
    if (status >= 500 && !(err instanceof UserError)) console.error('[웹 오류]', err);
    res.status(status).json({ error: err instanceof UserError ? err.message : '문제가 생겼습니다. 잠시 뒤 다시 시도해 주세요.' });
  });

  return app;
}

function number(value) {
  if (typeof value !== 'number' || !Number.isFinite(value)) throw new UserError('숫자가 필요합니다.');
  return value;
}
