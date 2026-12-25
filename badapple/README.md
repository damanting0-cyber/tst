# 다시보기 장면 캡처로 만드는 Bad Apple

    pip install yt-dlp pillow numpy     # ffmpeg 도 필요
    python fetch.py frames
    python mosaic.py badapple.mp4 frames out.mp4 --seconds 10   # 미리보기
    python mosaic.py badapple.mp4 frames out.mp4

`badapple.mp4`(영상 원본)는 직접 준비해 주세요. 캡처 이미지와 영상은 저장소에 올리지 않습니다.

## 배치 알고리즘

칸마다 원본 윤곽을 4x3 흑백 무늬로 바꾸고 가장 닮은 캡처를 고른 뒤, 원본 65% + 캡처 35%로 섞습니다.
후보는 칸 위치로 고정해 무늬가 같으면 같은 캡처를 쓰므로 깜빡이지 않습니다.
`--keep` 으로 비율을, `--cols` 로 칸 크기를 조절합니다.
