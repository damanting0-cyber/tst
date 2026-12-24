const FRAME_MS = 20;
const EARLY_MS = 10; // 타이머 오차로 조금 일찍 불리는 것은 허용
const MAX_DEBT_MS = 60; // 이보다 많이 밀리면 따라잡기를 포기

/**
 * windowMs마다 재생이 실제 시간보다 얼마나 뒤처졌는지 알려 준다.
 * 폰이 멈추거나 변환이 늦으면 뒤처진다. 여기 안 잡히는 끊김은 인터넷 쪽이다.
 * sample()은 정상 재생 중이면 { resource, position(초) }, 아니면 null을 돌려준다.
 */
export function watchStalls(sample, report, windowMs = 10_000) {
  let last = null;
  const timer = setInterval(() => {
    const now = sample();
    const at = performance.now();
    if (now && last && now.resource === last.resource && now.pauses === last.pauses) {
      const real = (at - last.at) / 1000;
      const missing = real - (now.position - last.position);
      if (missing > 0.3) report(missing, real);
    }
    last = now && now.position > 0 ? { ...now, at } : null;
  }, windowMs);
  timer.unref();
  return timer;
}

/**
 * @discordjs/voice는 프로그램이 잠깐 멈추면 밀린 소리를 한꺼번에 보내 노래가 빨라진다.
 * 20ms마다 불리는 내부 단계를 감싸서, 밀린 몫은 건너뛰고 멈춘 곳부터 정상 속도로 잇는다.
 */
export function steadyPace(audioPlayer) {
  const dispatch = audioPlayer._stepDispatch.bind(audioPlayer);
  const prepare = audioPlayer._stepPrepare.bind(audioPlayer);
  let due = 0;
  let skip = false;
  audioPlayer._stepDispatch = () => {
    const now = performance.now();
    if (now - due > MAX_DEBT_MS) due = now;
    skip = now < due - EARLY_MS;
    if (skip) return;
    due += FRAME_MS;
    dispatch();
  };
  audioPlayer._stepPrepare = () => { if (!skip) prepare(); };
  return audioPlayer;
}
