"""본인 PC에서 실행: 영상당 원하는 장수만큼 장면을 캡처합니다. (pip install yt-dlp, ffmpeg 필요)

python extract.py --count 12
"""
import argparse, pathlib, subprocess, sys

CHANNELS = ["https://www.youtube.com/channel/UCW3wobzj-JJE_TNs7ysJPiQ/videos",   # 마시로 다시보기
            "https://www.youtube.com/channel/UC_eeSpMBz8PG4ssdBPnP07g/videos"]   # 공식 채널

p = argparse.ArgumentParser()
p.add_argument("--count", type=int, default=12, help="영상당 캡처 수")
p.add_argument("--out", default="frames")
a = p.parse_args()
out = pathlib.Path(a.out)
out.mkdir(parents=True, exist_ok=True)

def ytdlp(*args):
    r = subprocess.run([sys.executable, "-m", "yt_dlp", *args], capture_output=True, text=True, encoding="utf-8")
    return r.stdout.split()

ids = [v for c in CHANNELS for v in ytdlp("--flat-playlist", "--print", "id", c)]
for i, vid in enumerate(ids, 1):
    todo = [n for n in range(a.count) if not (out / f"{vid}_x{n}.jpg").exists()]
    if not todo:
        continue
    info = ytdlp("-f", "bv*[height<=360]/b[height<=360]", "--print", "duration", "--print", "urls",
                 f"https://www.youtube.com/watch?v={vid}")
    if len(info) < 2:
        print(f"[{i}/{len(ids)}] {vid} 건너뜀")
        continue
    duration, url = float(info[0]), info[1]
    for n in todo:                       # 영상 전체에 고르게, 필요한 지점만 읽는다
        t = duration * (n + 0.5) / a.count
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-ss", str(t), "-i", url, "-frames:v", "1",
                        "-vf", "scale=320:-2", str(out / f"{vid}_x{n}.jpg")])
    print(f"[{i}/{len(ids)}] {vid}")
