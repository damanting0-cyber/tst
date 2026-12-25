# 다시보기 장면 캡처로 만드는 Bad Apple

    pip install yt-dlp pillow numpy     # ffmpeg 도 필요
    python fetch.py frames
    python mosaic.py badapple.mp4 frames out.mp4 --seconds 10   # 미리보기
    python mosaic.py badapple.mp4 frames out.mp4

`badapple.mp4`(영상 원본)는 직접 준비해 주세요. 캡처 이미지와 영상은 저장소에 올리지 않습니다.

## 배치 알고리즘

1. 캡처와 칸을 8x8 흑백 패치로 줄여 평균 제곱 오차가 작은 캡처를 고릅니다. (`--patch`)
2. 지금 캡처보다 확실히 나아질 때만 교체해 깜빡임을 막습니다. (`--hysteresis`)
3. 주변 3x3 칸의 중복을 금지하고, 많이 쓰인 캡처에 벌점을 줍니다. (`--penalty`)
4. 원본을 5% 덧입힙니다. (`--blend`)
5. 한 화면에는 최대 128장만 씁니다. 장면이 크게 바뀌면 새로 뽑습니다. (`--max-photos`)
