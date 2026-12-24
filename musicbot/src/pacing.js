const FRAME_MS = 20;
const EARLY_MS = 10; // 타이머 오차로 조금 일찍 불리는 것은 허용
const MAX_DEBT_MS = 60; // 이보다 많이 밀리면 따라잡기를 포기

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
