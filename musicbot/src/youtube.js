import { execFile, spawn } from 'node:child_process';
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { UserError } from './player.js';

const TIMEOUT_MS = 10 * 60_000;
const SHOW_ERROR_MS = 30_000;
const MAX_JOBS = 10;
const HOSTS = new Set(['youtube.com', 'www.youtube.com', 'm.youtube.com', 'music.youtube.com']);

/** 유튜브 영상 주소면 영상 ID, 아니면 null. yt-dlp에는 이 ID로 새로 만든 주소만 넘긴다. */
export function videoId(text) {
  let url;
  try { url = new URL(String(text).trim()); } catch { return null; }
  if (!/^https?:$/.test(url.protocol)) return null;
  const [, first, second] = url.pathname.split('/');
  let id = null;
  if (url.hostname === 'youtu.be') id = first;
  else if (HOSTS.has(url.hostname)) id = ['shorts', 'live', 'embed'].includes(first) ? second : url.searchParams.get('v');
  return /^[\w-]{11}$/.test(id ?? '') ? id : null;
}

export function ytdlpArgs(url, dir, maxFileMb) {
  return [
    '--ignore-config', '--no-playlist', '--js-runtimes', 'node',
    '-f', 'bestaudio[ext=m4a]/bestaudio/best',
    '--max-filesize', `${maxFileMb}M`,
    '--match-filters', '!is_live',
    '--print', 'before_dl:INFO %(.{title,uploader})j',
    '--progress', '--newline', '--progress-template', 'download:PROGRESS %(progress._percent)s',
    '-o', path.join(dir, 'audio.%(ext)s'),
    '--', url,
  ];
}

function explain(stderr) {
  if (/Sign in to confirm|HTTP Error 429/i.test(stderr)) return '유튜브가 다운로드를 막았습니다. 잠시 뒤 다시 시도해 주세요.';
  if (/private video|unavailable|removed|members-only|confirm your age/i.test(stderr)) return '볼 수 없거나 제한된 영상입니다.';
  return '영상을 받지 못했습니다. 계속 안 되면 yt-dlp를 업데이트해 주세요.';
}

/** 소리만 dir에 받고 { file, title, artist }를 돌려준다 */
export function download(url, dir, maxFileMb, onUpdate) {
  return new Promise((resolve, reject) => {
    const proc = spawn('yt-dlp', ytdlpArgs(url, dir, maxFileMb), { stdio: ['ignore', 'pipe', 'pipe'], timeout: TIMEOUT_MS });
    let info = {};
    let rest = '';
    let stderr = '';
    const read = (chunk) => {
      const lines = (rest + chunk).split('\n');
      rest = lines.pop();
      for (const line of lines) {
        if (line.startsWith('INFO ')) {
          info = JSON.parse(line.slice(5));
          onUpdate({ title: info.title });
        } else if (line.startsWith('PROGRESS ')) {
          onUpdate({ progress: Math.floor(Number(line.slice(9))) || 0 });
        }
      }
    };
    proc.stdout.setEncoding('utf8').on('data', read);
    proc.stderr.setEncoding('utf8').on('data', (d) => { stderr = (stderr + d).slice(-4000); });
    proc.on('error', (err) => reject(err.code === 'ENOENT'
      ? new UserError('yt-dlp가 설치되어 있지 않습니다. 설치 명령을 다시 실행해 주세요.', 503) : err));
    proc.on('close', (code) => {
      if (code !== 0) {
        console.warn('[yt-dlp]', stderr.trim());
        return reject(new UserError(explain(stderr)));
      }
      const name = fs.readdirSync(dir).find((f) => f.startsWith('audio.') && !f.endsWith('.part'));
      if (!name) return reject(new UserError(`실시간 방송이거나 ${maxFileMb}MB보다 큰 영상입니다.`));
      resolve({ file: path.join(dir, name), title: info.title, artist: info.uploader });
    });
  });
}

/** 유튜브에서 검색해 [{ id, title, channel, duration }]를 돌려준다. 실시간 방송은 뺀다. */
export function search(query) {
  return new Promise((resolve, reject) => {
    const args = ['--ignore-config', '--js-runtimes', 'node', '--flat-playlist', '-J', '--', `ytsearch10:${query}`];
    execFile('yt-dlp', args, { timeout: 30_000, maxBuffer: 8 * 1024 * 1024 }, (err, stdout, stderr) => {
      if (err?.code === 'ENOENT') return reject(new UserError('yt-dlp가 설치되어 있지 않습니다. 설치 명령을 다시 실행해 주세요.', 503));
      if (err) {
        console.warn('[yt-dlp]', stderr.trim());
        return reject(new UserError('검색하지 못했습니다. 잠시 뒤 다시 시도해 주세요.', 502));
      }
      resolve(JSON.parse(stdout).entries
        .filter((v) => /^[\w-]{11}$/.test(v.id) && v.live_status !== 'is_live')
        .map((v) => ({ id: v.id, title: v.title ?? v.id, channel: v.channel ?? v.uploader ?? null, duration: v.duration ?? null })));
    });
  });
}

/** 디스코드 서버별로 한 번에 하나씩 받는다. 오래 걸리므로 진행 상황은 상태 조회로 알려 준다. */
export class YoutubeQueue {
  #jobs = new Map(); // guildId → 작업 목록
  #tails = new Map(); // guildId → 마지막 작업의 Promise

  constructor(maxFileMb) { this.maxFileMb = maxFileMb; }

  list(guildId) { return this.#jobs.get(guildId) ?? []; }

  add(guildId, player, link, onFile) {
    const id = videoId(link);
    if (!id) throw new UserError('유튜브 영상 링크가 아닙니다.');
    const jobs = this.list(guildId);
    if (jobs.filter((j) => !j.error).length >= MAX_JOBS) throw new UserError(`한 번에 ${MAX_JOBS}개까지 받을 수 있습니다.`, 429);
    const job = { id: crypto.randomUUID(), title: `youtu.be/${id}`, progress: null, error: null };
    this.#jobs.set(guildId, [...jobs, job]);
    const drop = () => this.#jobs.set(guildId, this.list(guildId).filter((j) => j !== job));

    const run = async () => {
      const dir = path.join(player.dir, `${job.id}.part`);
      try {
        fs.mkdirSync(dir);
        job.progress = 0;
        const got = await download(`https://www.youtube.com/watch?v=${id}`, dir, this.maxFileMb, (u) => Object.assign(job, u));
        await onFile(got);
        drop();
      } catch (err) {
        if (!(err instanceof UserError)) console.error('[유튜브 오류]', err);
        job.error = err instanceof UserError ? err.message : '문제가 생겼습니다. 잠시 뒤 다시 시도해 주세요.';
        setTimeout(drop, SHOW_ERROR_MS).unref();
      } finally {
        fs.rmSync(dir, { recursive: true, force: true });
      }
    };
    const done = (this.#tails.get(guildId) ?? Promise.resolve()).then(run).then(() => job);
    this.#tails.set(guildId, done);
    return done;
  }
}
