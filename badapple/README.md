# 다시보기 장면 캡처로 만드는 Bad Apple

    pip install yt-dlp numpy scipy opencv-python-headless     # ffmpeg 도 필요
    python fetch.py frames
    python faces.py frames faces                              # 마시로 얼굴이 있는 캡처만
    python mosaic.py badapple.mp4 faces out.mp4 --seconds 10  # 미리보기
    python mosaic.py badapple.mp4 faces out.mp4
    python score.py badapple.mp4 out.mp4                      # 유사도 채점

`badapple.mp4`(영상 원본)는 직접 준비해 주세요. 캡처 이미지와 영상은 저장소에 올리지 않습니다.
본인 PC에서는 `python extract.py --count 12` 로 영상당 캡처를 늘릴 수 있습니다.

## 배치 알고리즘

1. 16:9 칸 12개에서 시작해 명암이 복잡한 칸을 16:9 네 칸으로 나눕니다. 127칸 이하, 캡처는 자르지 않습니다.
2. 칸과 캡처를 8x8 흑백 패치로 비교합니다.
3. 헝가리안 알고리즘으로 모든 칸을 한꺼번에 배정합니다. 같은 캡처는 두 번 쓰지 않습니다.
4. 지금 사진보다 확실히 나아질 때만 교체하고, 직전 화면의 사진은 남기도록 유도합니다. (`--hysteresis`, `--keep`)

밝기가 비슷한 영역은 큰 사진 하나로 합칩니다. (`--merge`)
5. 원본을 5% 덧입힙니다. (`--blend`) `--tone 1` 은 사진 밝기를 칸에 맞춰 유사도를 올립니다.
