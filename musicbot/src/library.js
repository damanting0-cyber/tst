// 웹과 디스코드 명령이 함께 쓰는 "목록에 노래 넣기" 기능
import crypto from 'node:crypto';
import fs from 'node:fs';
import { probe } from './audio.js';
import { UserError } from './player.js';
import { YoutubeQueue, search, videoId } from './youtube.js';

const MB = 1024 * 1024;

export function createLibrary({ bot, maxFileMb, maxGuildMb }) {
  const youtube = new YoutubeQueue(maxFileMb);
  const searching = new Set(); // 한 서버에서 검색은 한 번에 하나
  const full = () => new UserError('저장 공간이 가득 찼습니다. 안 듣는 노래를 지워 주세요.', 413);

  /** 받은 파일을 검사해 목록에 넣는다. 아무것도 안 틀고 있으면 바로 재생한다. */
  async function addFile(who, player, id, file, { name, artist, video }) {
    const info = await probe(file);
    if (!info) throw new UserError('재생할 수 있는 노래 파일이 아닙니다.', 415);
    const { size } = fs.statSync(file);
    if (player.usedBytes + size > maxGuildMb * MB) throw full();
    fs.renameSync(file, player.fileOf(id));
    const track = {
      id, size,
      title: info.title || name?.slice(0, 200) || '제목 없음',
      artist: info.artist || artist?.slice(0, 200) || null,
      duration: info.duration,
      by: who.userId,
      ...(video ? { video } : {}), // 조작판에 섬네일을 보여 줄 유튜브 영상 ID
    };
    player.add(track);
    if (player.currentId) return track;
    try {
      await bot.ensureJoined(who.guildId, who.userId);
      if (!player.currentId) player.play(id);
    } catch (err) {
      if (!(err instanceof UserError)) throw err; // 음성 채널에 없으면 목록에만 담는다
    }
    return track;
  }

  return {
    full,
    addFile,
    jobs: (guildId) => youtube.list(guildId),

    /** 유튜브 링크를 받기 시작한다. 끝나면 { title, error }가 되는 Promise를 돌려준다. */
    addYoutube(who, link) {
      const player = bot.player(who.guildId);
      if (player.usedBytes >= maxGuildMb * MB) throw full();
      return youtube.add(who.guildId, player, link, ({ file, title, artist }) =>
        addFile(who, player, crypto.randomUUID(), file, { name: title, artist, video: videoId(link) }));
    },

    async search(guildId, text) {
      const query = String(text ?? '').trim().slice(0, 200);
      if (!query) throw new UserError('검색어를 입력해 주세요.');
      if (searching.has(guildId)) throw new UserError('검색 중입니다. 잠시만 기다려 주세요.', 429);
      searching.add(guildId);
      try {
        return await search(query);
      } finally {
        searching.delete(guildId);
      }
    },
  };
}
