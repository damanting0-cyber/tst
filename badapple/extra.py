"""capture.py 로 고른 영상에서 밝은 장면과 어두운 장면을 더 받습니다.

python extra.py
"""
import concurrent.futures as cf, json, pathlib, time
import cv2
import numpy as np
import capture as C
import faces

PER_SIDE = 10                      # 영상당 밝은 것, 어두운 것 각각

def side(img):
    g = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    if (g < 35).mean() > 0.85 or (g > 220).mean() > 0.85:
        return None
    m = g.mean()
    return "dark" if m < 55 else "bright" if m > 170 else None

done = pathlib.Path("extra_done.txt")
finished = set(done.read_text().split()) if done.exists() else set()
templates = faces.load(pathlib.Path("ref"))
videos = [line.split()[1] for line in (C.OUT / "videos.txt").read_text(encoding="utf-8").splitlines()]
began = time.time()
for i, vid in enumerate(videos, 1):
    if vid in finished or time.time() - began > 420:        # 10분 제한 안에 끝내고, 다시 실행하면 이어서
        continue
    try:
        info = json.loads(C.ytdlp("-J", f"https://www.youtube.com/watch?v={vid}"))
        url = next(f["url"] for want in (720, 1080, 480, 360) for f in info["formats"]
                   if f.get("height") == want and f.get("protocol") == "https" and f.get("vcodec") != "none")
        have = [int(p.stem.rsplit("_t", 1)[1]) for p in C.OUT.glob(f"{vid}_t*.jpg")]
        found = [(t, im) for t, im in C.candidates(info) if side(im) and all(abs(t - h) > 8 for h in have)]
        with cf.ThreadPoolExecutor(8) as pool:
            scores = list(pool.map(lambda c: faces.score((c[1], templates))[1], found))
        good = [c for c, s in zip(found, scores) if s >= 0.72]
        times = [t for name in ("dark", "bright")
                 for t in C.choose([c for c in good if side(c[1]) == name], PER_SIDE)]
        with cf.ThreadPoolExecutor(6) as pool:
            list(pool.map(lambda t: C.grab(url, t, C.OUT / f"{vid}_t{int(t):06d}.jpg"), times))
        with done.open("a") as f:
            f.write(vid + "\n")
        print(f"[{i}/15] {vid}: 추가 {len(times)}", flush=True)
    except Exception as e:
        print(f"[{i}/15] {vid}: 실패 {e}", flush=True)
left = len(videos) - len(done.read_text().split()) if done.exists() else len(videos)
print("남은 영상", left, "/ 전체", len(list(C.OUT.glob("*.jpg"))), "장")
