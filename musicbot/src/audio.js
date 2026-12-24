import { execFile, spawn } from 'node:child_process';
import { promisify } from 'node:util';

const run = promisify(execFile);

// 올라온 파일은 믿을 수 없다. 재생목록 형식(m3u8, concat 등)은 서버의 다른 파일이나
// 내부 주소를 읽게 만들 수 있어서, 실제 오디오 형식만 열도록 제한한다.
const SAFE_INPUT = [
  '-protocol_whitelist', 'file,pipe',
  '-format_whitelist', 'mp3,flac,wav,w64,aiff,ogg,mov,mp4,m4a,matroska,webm,aac,asf,ac3,amr,caf,ape,wv',
];

/** 오디오 파일이면 { title, artist, duration }, 아니면 null */
export async function probe(file) {
  try {
    const { stdout } = await run('ffprobe', [
      '-v', 'error', ...SAFE_INPUT,
      '-select_streams', 'a:0',
      '-show_entries', 'stream=codec_type,duration:stream_tags=title,artist:format=duration:format_tags=title,artist',
      '-of', 'json', file,
    ], { timeout: 20_000, maxBuffer: 1024 * 1024 });
    const info = JSON.parse(stdout);
    const stream = info.streams?.[0];
    if (!stream) return null;
    const tags = {};
    for (const [k, v] of Object.entries({ ...stream.tags, ...info.format?.tags })) tags[k.toLowerCase()] = String(v).trim();
    const duration = Number(info.format?.duration ?? stream.duration);
    return {
      title: tags.title?.slice(0, 200) || null,
      artist: tags.artist?.slice(0, 200) || null,
      duration: Number.isFinite(duration) ? duration : 0,
    };
  } catch (err) {
    if (err.code === 'ENOENT') throw new Error('ffprobe를 찾을 수 없습니다. ffmpeg를 설치해 주세요.');
    return null;
  }
}

/** 파일을 디스코드가 바로 받는 Ogg Opus(48kHz 스테레오)로 변환하는 ffmpeg 프로세스 */
export function transcode(file, { start = 0, volume = 100 } = {}) {
  const proc = spawn('ffmpeg', [
    '-v', 'error', '-nostdin', ...SAFE_INPUT,
    ...(start > 0 ? ['-ss', start.toFixed(2)] : []),
    '-i', file,
    '-map', '0:a:0', '-map_metadata', '-1',
    '-af', `volume=${volume / 100}`,
    '-ar', '48000', '-ac', '2',
    '-c:a', 'libopus', '-b:a', '128k', '-frame_duration', '20',
    '-f', 'ogg', 'pipe:1',
  ], { stdio: ['ignore', 'pipe', 'pipe'] });
  proc.stderr.on('data', (d) => console.warn('[ffmpeg]', d.toString().trim()));
  proc.on('error', (err) => console.error('[ffmpeg] 실행 실패:', err.message));
  return proc;
}
