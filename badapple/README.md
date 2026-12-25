# 다시보기 장면 캡처로 만드는 Bad Apple

    pip install yt-dlp pillow numpy     # ffmpeg 도 필요
    python fetch.py frames
    python extract.py --count 12          # (본인 PC) 영상당 더 많이 캡처
    python mosaic.py badapple.mp4 frames out.mp4 --seconds 10   # 미리보기
    python mosaic.py badapple.mp4 frames out.mp4

`badapple.mp4`(영상 원본)는 직접 준비해 주세요. 캡처 이미지와 영상은 저장소에 올리지 않습니다.

## 배치 알고리즘

1. 명암이 복잡한 칸부터 4등분해 127칸 이하로 나눕니다. 균일 격자가 아닙니다. (`--tiles`)
2. 칸과 캡처를 8x8 흑백 패치로 줄여 평균 제곱 오차가 작은 캡처를 고릅니다.
3. 한 화면에서 같은 캡처는 쓰지 않고, 거의 똑같이 생긴 캡처도 하나만 남깁니다.
4. 지금 사진보다 확실히 나아질 때만 교체합니다. (`--hysteresis`)
5. 원본을 5% 덧입힙니다. (`--blend`)
