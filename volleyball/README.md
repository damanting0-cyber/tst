# 9인제 배구 뒷줄 수비 강의 영상

`volleyball-receive-9.mp4` — 3분, 1920×1080, 30fps, 한국어 내레이션·자막 포함 (`volleyball-receive-9.srt`는 별도 자막)

| 순서 | 내용 |
|---|---|
| 수비 위치 | 9인제 뒷줄의 역할, 서브 리시브 대형, 스파이크 수비 대형, 콜 |
| 1~4단계 | 준비 자세 → 읽기와 스플릿 스텝 → 팔로 면 만들기 → 충격 흡수 |
| 상황 1~5 | 스파이크 서브, 정면 스파이크, 옆으로 빠지는 공, 가슴보다 높은 공, 앞에 떨어지는 공 |
| 정리 | 네 가지 핵심 |

## 다시 만들기

- `src/script.json` 대본, `src/poses.js` 자세, `src/rig.js` 관절 리그, `src/main.js` 장면·카메라·자막, `src/gym.js` 경기장
- `src/tts.py` 음성 합성(sherpa-onnx + Supertonic 3), `src/render.js` 프레임 렌더링(Playwright + ffmpeg), `src/mix.py` 음성·효과음·자막
- 렌더러는 `http://127.0.0.1:8123`에서 `src/`를 `/`로, three.js 0.180의 `build/`를 `/three/`로, Pretendard OTF 폴더를 `/font/`로, 음성 길이 `dur.json`(`{"intro_0": 초, …}`)이 든 폴더를 `/work/`로 제공해야 합니다.
- 믹스에 필요한 `meta.json`은 렌더러 페이지의 `meta()` 반환값입니다.

글꼴: Pretendard (SIL OFL 1.1)
