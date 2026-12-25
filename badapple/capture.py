"""본인 PC에서 실행: 다시보기 15개에서 영상당 100장을 밝기가 고르게 캡처합니다.
(pip install yt-dlp numpy opencv-python-headless, ffmpeg 와 node 필요)

python capture.py            # frames15/ 에 저장
"""
import concurrent.futures as cf, datetime, io, json, pathlib, re, subprocess, sys, urllib.request
import cv2
import numpy as np
import faces

CHANNEL = "https://www.youtube.com/channel/UCW3wobzj-JJE_TNs7ysJPiQ/videos"   # 마시로 다시보기
DEBUT = ("_1z4AhxlI-I", datetime.date(2023, 6, 10))
PER_VIDEO = 100
OUT = pathlib.Path("frames15")

def ytdlp(*args):
    r = subprocess.run([sys.executable, "-m", "yt_dlp", "--js-runtimes", "node", "--no-warnings", *args],
                       capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r.returncode:
        raise RuntimeError(r.stderr.strip()[-300:])
    return r.stdout

def pick_videos():
    """데뷔방송, 가장 최근 방송, 그 사이를 날짜 간격이 같게 13개."""
    dated = {}
    for line in ytdlp("--flat-playlist", "--print", "%(id)s\t%(title)s", CHANNEL).splitlines():
        vid, _, title = line.partition("\t")
        m = re.match(r"\s*(20\d\d)\D?(\d\d)\D?(\d\d)", title)
        if m:
            try:
                dated[vid] = (datetime.date(*map(int, m.groups())), title)
            except ValueError:
                pass
    last = max(dated, key=lambda v: dated[v][0])
    start, end = DEBUT[1], dated[last][0]
    chosen = [(DEBUT[0], start, "데뷔방송")]
    used = {DEBUT[0], last}
    for i in range(1, 14):
        target = start + (end - start) * i / 14
        vid = min((v for v in dated if v not in used), key=lambda v: abs(dated[v][0] - target))
        used.add(vid)
        chosen.append((vid, *dated[vid]))
    chosen.append((last, *dated[last]))
    return chosen

def get(url):
    with urllib.request.urlopen(url, timeout=30) as r:
        return r.read()

def decode(data):
    return cv2.imdecode(np.frombuffer(data, np.uint8), cv2.IMREAD_COLOR)

def candidates(info):
    """10초 안팎 간격의 미리보기 장면을 (시각, 이미지)로."""
    sb = max((f for f in info["formats"] if f["format_id"].startswith("sb")), key=lambda f: f["width"])
    w, h, t = sb["width"], sb["height"], 0.0
    with cf.ThreadPoolExecutor(6) as pool:
        sheets = list(pool.map(lambda f: decode(get(f["url"])), sb["fragments"]))
    for frag, sheet in zip(sb["fragments"], sheets):
        step = frag["duration"] / (sb["rows"] * sb["columns"])
        for r in range(sheet.shape[0] // h):
            for c in range(sheet.shape[1] // w):
                at = t + (r * sb["columns"] + c + 0.5) * step
                if at < info["duration"]:
                    yield at, cv2.resize(sheet[r*h:(r+1)*h, c*w:(c+1)*w], (320, 180))
        t += frag["duration"]

def luma(img):
    return float(cv2.cvtColor(img, cv2.COLOR_BGR2GRAY).mean())

def choose(cands, count):
    """밝기 10구간에서 돌아가며 뽑는다. 거의 같은 장면은 건너뛴다."""
    bins = [[] for _ in range(10)]
    for t, img in cands:
        bins[min(int(luma(img) / 25.6), 9)].append((t, img))
    for b in bins:
        order = np.random.default_rng(0).permutation(len(b))
        b[:] = [b[i] for i in order]
    picked, signs = [], []
    for limit in (6.0, 2.0, 0.0):                      # 모자라면 비슷한 장면도 허용
        queues = [list(b) for b in bins]
        while len(picked) < count and any(queues):
            for q in queues:
                while q and len(picked) < count:
                    t, img = q.pop()
                    sign = cv2.resize(img, (16, 9), interpolation=cv2.INTER_AREA).astype(np.float32).ravel()
                    if t not in picked and (not signs or np.abs(np.array(signs) - sign).mean(1).min() > limit):
                        picked.append(t)
                        signs.append(sign)
                        break
    return picked

def grab(url, t, path):
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-rw_timeout", "30000000", "-ss", f"{t:.2f}", "-i", url,
                    "-frames:v", "1", "-vf", "scale=1280:720:force_original_aspect_ratio=decrease,"
                    "pad=1280:720:(ow-iw)/2:(oh-ih)/2", "-q:v", "2", str(path)], timeout=180)

def main():
    OUT.mkdir(exist_ok=True)
    ref = pathlib.Path("ref")
    ref.mkdir(exist_ok=True)
    for line in filter(None, faces.TEMPLATES):
        name = line.split()[0]
        vid, n = name[:-4].rsplit("_", 1)
        if not (ref / name).exists():
            (ref / name).write_bytes(get(f"https://i.ytimg.com/vi/{vid}/mq{n}.jpg"))
    templates = faces.load(ref)

    videos = pick_videos()
    (OUT / "videos.txt").write_text("".join(f"{d}  {v}  {t}\n" for v, d, t in videos), encoding="utf-8")
    for i, (vid, date, title) in enumerate(videos, 1):
        have = len(list(OUT.glob(f"{vid}_t*.jpg")))
        if have >= PER_VIDEO * 0.95:
            continue
        try:
            info = json.loads(ytdlp("-J", f"https://www.youtube.com/watch?v={vid}"))
            url = next(f["url"] for want in (720, 1080, 480, 360) for f in info["formats"]
                       if f.get("height") == want and f.get("protocol") == "https" and f.get("vcodec") != "none")
            found = list(candidates(info))
            with cf.ThreadPoolExecutor(8) as pool:
                scores = list(pool.map(lambda c: faces.score((c, templates))[1], [img for _, img in found]))
            good = [c for c, s in zip(found, scores) if s >= 0.72 and luma(c[1]) > 12]
            times = choose(good, PER_VIDEO)
            with cf.ThreadPoolExecutor(6) as pool:
                list(pool.map(lambda t: grab(url, t, OUT / f"{vid}_t{int(t):06d}.jpg"), times))
            print(f"[{i}/15] {date} {vid}: 후보 {len(found)} -> 얼굴 {len(good)} -> "
                  f"저장 {len(list(OUT.glob(f'{vid}_t*.jpg')))}", flush=True)
        except Exception as e:
            print(f"[{i}/15] {date} {vid}: 실패 {e}", flush=True)
    print("전체", len(list(OUT.glob("*.jpg"))), "장")

if __name__ == "__main__":
    main()
