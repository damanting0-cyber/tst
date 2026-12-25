# 다시보기 썸네일로 만드는 Bad Apple

    pip install yt-dlp pillow numpy     # ffmpeg 도 필요
    python fetch.py thumbs
    python mosaic.py badapple.mp4 thumbs out.mp4 --seconds 10   # 미리보기
    python mosaic.py badapple.mp4 thumbs out.mp4

`badapple.mp4`(영상 원본)는 직접 준비해 주세요. 썸네일과 영상은 저장소에 올리지 않습니다.
