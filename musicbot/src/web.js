import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { Transform } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { fileURLToPath } from 'node:url';
import express from 'express';
import { UserError } from './player.js';
import { createLibrary } from './library.js';

const PUBLIC = fileURLToPath(new URL('../public', import.meta.url));
const MB = 1024 * 1024;

/**
 * bot: {
 *   player(guildId), isMember(guildId, userId), info(guildId) → { guild, channel },
 *   ensureJoined(guildId, userId) → 봇이 음성 채널에 없으면 사용자의 채널로 들어감
 * }
 */
export function createWeb({ bot, tokens, maxFileMb, maxGuildMb, library = createLibrary({ bot, maxFileMb, maxGuildMb }) }) {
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
      jobs: library.jobs(req.who.guildId),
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

  api.get('/state', (req, res) => res.json(state(req)));

  api.post('/tracks', async (req, res) => {
    const { player } = req;
    const tooBig = () => new UserError(`파일 하나는 ${maxFileMb}MB까지 올릴 수 있습니다.`, 413);
    const declared = Number(req.get('content-length')) || 0;
    if (declared > maxFileMb * MB) throw tooBig();
    if (player.usedBytes + declared > maxGuildMb * MB) throw library.full();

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
      await library.addFile(req.who, player, id, part, { name });
    } finally {
      fs.rmSync(part, { force: true });
    }

    res.status(201).json(state(req));
  });

  api.post('/youtube', express.json(), (req, res) => {
    library.addYoutube(req.who, req.body?.url);
    res.status(202).json(state(req));
  });

  api.post('/search', express.json(), async (req, res) => {
    res.json({ results: await library.search(req.who.guildId, req.body?.query) });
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
    clear: ({ player }) => player.clear(),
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
