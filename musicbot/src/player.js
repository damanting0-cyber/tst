import fs from 'node:fs';
import path from 'node:path';
import {
  AudioPlayerStatus, StreamType, VoiceConnectionStatus,
  createAudioPlayer, createAudioResource, entersState, joinVoiceChannel,
} from '@discordjs/voice';
import { transcode } from './audio.js';
import { steadyPace, watchStalls } from './pacing.js';

const LOOPS = ['off', 'all', 'one'];
const BITRATE = 96_000;

/** 사용자에게 그대로 보여 줄 수 있는 오류 */
export class UserError extends Error {
  constructor(message, status = 400) {
    super(message);
    this.status = status;
  }
}

/** 디스코드 서버 하나의 노래 목록과 재생 상태 */
export class GuildPlayer {
  tracks = [];
  volume = 100;
  loop = 'all';

  connection = null;
  currentId = null;
  paused = false;

  #offset = 0; // 지금 리소스가 시작된 곡 내 위치(초)
  #resource = null;
  #proc = null;
  #stale = false; // 일시정지 중에 위치가 바뀌어 다시 변환해야 함
  #failures = 0;
  #pauses = 0;

  constructor(guildId, dataDir, audioOptions = {}) {
    this.dir = path.join(dataDir, 'guilds', guildId);
    this.stateFile = path.join(this.dir, 'state.json');
    fs.mkdirSync(this.dir, { recursive: true });
    this.#load();

    this.audio = steadyPace(createAudioPlayer(audioOptions));
    this.audio.on('error', (err) => console.warn('[재생 오류]', err.message));
    this.audio.on(AudioPlayerStatus.Idle, (old) => {
      if (old.resource && old.resource === this.#resource) this.#onEnd(old.resource);
    });
    watchStalls(
      () => (this.audio.state.status === 'playing' ? { resource: this.#resource, position: this.position, pauses: this.#pauses } : null),
      (missing, real) => console.warn(`[끊김] 최근 ${real.toFixed(0)}초 중 ${missing.toFixed(1)}초를 제때 못 보냈습니다. (폰 성능·절전 문제)`),
    );
  }

  #load() {
    if (fs.existsSync(this.stateFile)) {
      const saved = JSON.parse(fs.readFileSync(this.stateFile, 'utf8'));
      this.tracks = saved.tracks.filter((t) => fs.existsSync(this.fileOf(t.id)));
      this.volume = saved.volume;
      this.loop = saved.loop;
    }
    // 업로드 도중 꺼졌을 때 남은 조각 정리
    for (const f of fs.readdirSync(this.dir)) if (f.endsWith('.part')) fs.rmSync(path.join(this.dir, f), { recursive: true });
  }

  save() {
    const tmp = `${this.stateFile}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify({ tracks: this.tracks, volume: this.volume, loop: this.loop }));
    fs.renameSync(tmp, this.stateFile);
  }

  fileOf(id) { return path.join(this.dir, `${id}.audio`); }
  get usedBytes() { return this.tracks.reduce((sum, t) => sum + t.size, 0); }
  get channelId() { return this.connection?.joinConfig.channelId ?? null; }
  get position() { return this.#offset + (this.#stale ? 0 : (this.#resource?.playbackDuration ?? 0) / 1000); }
  #index(id) { return this.tracks.findIndex((t) => t.id === id); }

  // ── 음성 채널 ──

  async join(channel) {
    const connection = joinVoiceChannel({
      channelId: channel.id,
      guildId: channel.guild.id,
      adapterCreator: channel.guild.voiceAdapterCreator,
      selfDeaf: true,
    });
    if (connection !== this.connection) {
      this.connection = connection;
      connection.subscribe(this.audio);
      connection.on('error', (err) => console.warn('[음성 연결 오류]', err.message));
      connection.on(VoiceConnectionStatus.Disconnected, async () => {
        // 채널 이동이나 일시적 끊김이면 곧 다시 연결된다. 아니면 내보내진 것.
        try {
          await Promise.race([
            entersState(connection, VoiceConnectionStatus.Signalling, 5_000),
            entersState(connection, VoiceConnectionStatus.Connecting, 5_000),
          ]);
        } catch {
          if (connection.state.status !== VoiceConnectionStatus.Destroyed) connection.destroy();
        }
      });
      connection.on(VoiceConnectionStatus.Destroyed, () => {
        if (this.connection !== connection) return;
        this.connection = null;
        this.stop();
      });
    }
    try {
      await entersState(connection, VoiceConnectionStatus.Ready, 20_000);
    } catch {
      if (connection.state.status !== VoiceConnectionStatus.Destroyed) connection.destroy();
      throw new UserError('음성 채널에 연결하지 못했습니다. 잠시 뒤 다시 시도해 주세요.', 503);
    }
  }

  leave() {
    if (this.connection) this.connection.destroy();
    else this.stop();
  }

  // ── 재생 ──

  play(id, start = 0) {
    if (this.#index(id) < 0) throw new UserError('없는 노래입니다.', 404);
    this.#proc?.kill('SIGKILL');
    this.currentId = id;
    this.paused = false;
    this.#stale = false;
    this.#offset = start;
    this.#proc = transcode(this.fileOf(id), { start });
    this.#resource = createAudioResource(this.#proc.stdout, { inputType: StreamType.Raw, inlineVolume: true });
    this.#resource.volume.setVolume(this.volume / 100);
    this.#resource.encoder.setBitrate(BITRATE);
    this.audio.play(this.#resource);
  }

  stop() {
    this.#resource = null;
    this.#proc?.kill('SIGKILL');
    this.#proc = null;
    this.currentId = null;
    this.paused = false;
    this.#stale = false;
    this.#offset = 0;
    this.#failures = 0;
    this.audio.stop(true);
  }

  #onEnd(resource) {
    // 한 번도 소리가 안 나온 곡이 계속되면 무한 반복하지 않고 멈춘다
    this.#failures = resource.playbackDuration > 0 ? 0 : this.#failures + 1;
    if (this.#failures >= Math.max(1, this.tracks.length)) return this.stop();
    if (this.loop === 'one' && this.#failures === 0) return this.play(this.currentId);
    this.skip(1);
  }

  skip(step) {
    if (!this.currentId) return;
    let i = this.#index(this.currentId) + step;
    if (this.loop === 'off' && i >= this.tracks.length) return this.stop();
    i = (i + this.tracks.length) % this.tracks.length;
    this.play(this.tracks[i].id);
  }

  pause() {
    if (!this.currentId || this.paused) return;
    const at = this.position;
    this.#pauses++;
    if (!this.audio.pause(true)) {
      // 아직 소리가 나기 전이면 멈출 수 없으므로, 끄고 이 위치부터 다시 시작한다
      this.#resource = null;
      this.#proc?.kill('SIGKILL');
      this.audio.stop(true);
      this.#restartLater(at);
    }
    this.paused = true;
  }

  resume() {
    if (!this.currentId || !this.paused) return;
    if (this.#stale) return this.play(this.currentId, this.#offset);
    this.audio.unpause();
    this.paused = false;
  }

  seek(seconds) {
    const track = this.tracks[this.#index(this.currentId)];
    if (!track) return;
    const to = Math.min(Math.max(0, seconds), Math.max(0, track.duration - 1));
    if (this.paused) this.#restartLater(to);
    else this.play(this.currentId, to);
  }

  setVolume(volume) {
    this.volume = Math.round(Math.min(Math.max(0, volume), 150));
    this.save();
    this.#resource?.volume.setVolume(this.volume / 100);
  }

  #restartLater(seconds) {
    this.#offset = seconds;
    this.#stale = true;
  }

  setLoop(loop) {
    if (!LOOPS.includes(loop)) throw new UserError('알 수 없는 반복 방식입니다.');
    this.loop = loop;
    this.save();
  }

  // ── 목록 ──

  // 윈도우에서는 ffmpeg가 파일을 놓기 전에 지우면 실패하므로 잠깐 다시 시도한다
  #deleteFile(id) { fs.rmSync(this.fileOf(id), { force: true, recursive: true, maxRetries: 10 }); }

  add(track) {
    this.tracks.push(track);
    this.save();
  }

  remove(id) {
    const i = this.#index(id);
    if (i < 0) throw new UserError('없는 노래입니다.', 404);
    if (id === this.currentId) {
      const last = i === this.tracks.length - 1;
      if (this.tracks.length === 1 || this.paused || (last && this.loop === 'off')) this.stop();
      else this.skip(1);
    }
    this.tracks.splice(i, 1);
    this.save();
    this.#deleteFile(id);
  }

  clear() {
    const ids = this.tracks.map((t) => t.id);
    this.stop();
    this.tracks = [];
    this.save();
    for (const id of ids) this.#deleteFile(id);
  }

  /** 지금 곡 바로 다음(재생 중이 아니면 맨 앞)으로 옮긴다 */
  playNext(id) {
    const i = this.#index(id);
    if (i < 0) throw new UserError('없는 노래입니다.', 404);
    if (id === this.currentId) return;
    const [track] = this.tracks.splice(i, 1);
    this.tracks.splice(this.#index(this.currentId) + 1, 0, track);
    this.save();
  }

  /** where: top | up | down | bottom | next(지금 곡 바로 다음) */
  move(id, where) {
    if (where === 'next') return this.playNext(id);
    const i = this.#index(id);
    if (i < 0) throw new UserError('없는 노래입니다.', 404);
    const to = { top: 0, up: i - 1, down: i + 1, bottom: this.tracks.length - 1 }[where];
    if (to === undefined) throw new UserError('알 수 없는 위치입니다.');
    const [track] = this.tracks.splice(i, 1);
    this.tracks.splice(Math.min(Math.max(0, to), this.tracks.length), 0, track);
    this.save();
  }

  /** 지금 곡을 맨 앞에 두고 나머지를 섞는다 */
  shuffle() {
    const current = this.tracks.filter((t) => t.id === this.currentId);
    const rest = this.tracks.filter((t) => t.id !== this.currentId);
    for (let i = rest.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [rest[i], rest[j]] = [rest[j], rest[i]];
    }
    this.tracks = [...current, ...rest];
    this.save();
  }
}
