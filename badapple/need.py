"""Bad Apple 에 필요한데 지금 캡처로는 안 맞는 명암 배치를 찾아, 그런 장면만 더 받습니다.

python need.py badapple.mp4        # capture.py 를 먼저 실행해야 합니다

1. 영상 120장면을 실제 배치대로 나눠 칸의 8x8 명암 무늬를 모으고 150가지로 묶는다.
2. 무늬마다 한 화면에 몇 장 필요한지(q) 세고, 지금 q번째로 잘 맞는 캡처의 오차를 구한다.
3. 골랐던 영상의 장면 중 그 오차를 가장 많이 줄이는 것부터 --count 장을 받는다.
"""
import argparse, concurrent.futures as cf, json, pathlib, sys, time
import cv2
import numpy as np
import capture as C
import faces

p = argparse.ArgumentParser()
p.add_argument("video")
p.add_argument("--count", type=int, default=300)
args = p.parse_args()
began = time.time()
CACHE = pathlib.Path("need_cache")
CACHE.mkdir(exist_ok=True)

# mosaic.py 의 배치와 특징 계산을 그대로 쓴다
m = {}
source = pathlib.Path(__file__).with_name("mosaic.py").read_text(encoding="utf-8").split('vf = f"fps=')[0]
sys.argv = ["mosaic", args.video, str(C.OUT), "unused"]
exec(source, m)

if (CACHE / "demand.npz").exists():
    z = np.load(CACHE / "demand.npz")
    patterns, weight, need = z["patterns"], z["weight"], z["need"]
else:
    cap = cv2.VideoCapture(args.video)
    total = cap.get(cv2.CAP_PROP_FRAME_COUNT) / cap.get(cv2.CAP_PROP_FPS)
    patches, sizes, frame_of = [], [], []
    for n, t in enumerate(np.linspace(1, total - 1, 120)):
        cap.set(cv2.CAP_PROP_POS_MSEC, t * 1000)
        g = cv2.resize(cv2.cvtColor(cap.read()[1], cv2.COLOR_BGR2GRAY), (m["SW"], m["SH"]),
                       interpolation=cv2.INTER_AREA).astype(np.float32) / 255
        m["was_split"].clear()
        for key in m["layout"](g):
            x0, y0, x1, y1 = (v // m["S"] for v in m["box"](key))
            patches.append(m["small"](g[y0:y1, x0:x1] * 255))
            sizes.append(0.25 ** key[0])
            frame_of.append(n)
    cv2.setRNGSeed(0)
    _, label, patterns = cv2.kmeans(np.array(patches, np.float32), 150, None,
                                    (cv2.TERM_CRITERIA_MAX_ITER, 40, 1e-4), 3, cv2.KMEANS_PP_CENTERS)
    label, sizes, frame_of = label.ravel(), np.array(sizes), np.array(frame_of)
    weight = np.array([sizes[label == k].sum() for k in range(150)])
    need = np.array([max(1, int(np.percentile(np.bincount(frame_of[label == k], minlength=120), 90)))
                     for k in range(150)])
    np.savez(CACHE / "demand.npz", patterns=patterns, weight=weight, need=need)

def mse(feats):                        # (캡처, 64) -> (캡처, 무늬)
    return ((feats[:, None, :] - patterns[None]) ** 2).mean(2)

have_err = mse(m["feat"])              # 지금 캡처의 오차
best = [np.sort(have_err[:, k])[:need[k]] for k in range(150)]
limit = np.array([b[-1] for b in best])

templates = faces.load(pathlib.Path("ref"))
videos = [line.split()[1] for line in (C.OUT / "videos.txt").read_text(encoding="utf-8").splitlines()]
for i, vid in enumerate(videos, 1):
    if (CACHE / f"{vid}.npz").exists() or time.time() - began > 420:
        continue
    try:
        info = json.loads(C.ytdlp("-J", f"https://www.youtube.com/watch?v={vid}"))
        have = [int(f.stem.rsplit("_t", 1)[1]) for f in C.OUT.glob(f"{vid}_t*.jpg")]
        found = []
        for t, img in C.candidates(info):
            lum = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
            if (lum < 35).mean() <= 0.85 and (lum > 220).mean() <= 0.85 and all(abs(t - h) > 8 for h in have):
                found.append((t, img, m["small"](lum)))
        feats = np.array([f for _, _, f in found], np.float32)
        gain = (np.clip(limit - mse(feats), 0, None) * weight).sum(1)
        order = [j for j in np.argsort(-gain)[:250] if gain[j] > 0]      # 도움이 될 것만 얼굴 확인
        with cf.ThreadPoolExecutor(8) as pool:
            scores = list(pool.map(lambda j: faces.score((found[j][1], templates))[1], order))
        keep = [j for j, s in zip(order, scores) if s >= 0.72]
        np.savez(CACHE / f"{vid}.npz", t=np.array([found[j][0] for j in keep]), feat=feats[keep])
        print(f"[{i}/15] {vid}: 쓸 만한 장면 {len(keep)}", flush=True)
    except Exception as e:
        print(f"[{i}/15] {vid}: 실패 {e}", flush=True)

left = [v for v in videos if not (CACHE / f"{v}.npz").exists()]
if left:
    sys.exit(f"남은 영상 {len(left)}개. 다시 실행하세요")

pool_items, pool_feat = [], []
for vid in videos:
    z = np.load(CACHE / f"{vid}.npz")
    pool_items += [(vid, float(t)) for t in z["t"]]
    pool_feat += list(z["feat"])
err = mse(np.array(pool_feat, np.float32))
before = float((weight * np.array([b.mean() for b in best])).sum() / weight.sum())
chosen, free = [], np.ones(len(pool_items), bool)
while len(chosen) < args.count:
    gain = (np.clip(limit - err, 0, None) * weight).sum(1) * free
    j = int(gain.argmax())
    if gain[j] <= 0:
        break
    vid, t = pool_items[j]
    # 같은 영상의 바로 옆 장면은 거의 같으므로 건너뛴다
    free &= np.array([not (v == vid and abs(u - t) < 15) for v, u in pool_items])
    chosen.append((vid, t))
    for k in np.nonzero(err[j] < limit)[0]:
        best[k] = np.sort(np.append(best[k], err[j, k]))[:need[k]]
        limit[k] = best[k][-1]
after = float((weight * np.array([b.mean() for b in best])).sum() / weight.sum())
print(f"필요한 장면 {len(chosen)}개. 무늬 평균 오차 {before:.4f} -> {after:.4f}")

for vid in videos:
    times = [t for v, t in chosen if v == vid]
    if not times:
        continue
    info = json.loads(C.ytdlp("-J", f"https://www.youtube.com/watch?v={vid}"))
    url = next(f["url"] for want in (720, 1080, 480, 360) for f in info["formats"]
               if f.get("height") == want and f.get("protocol") == "https" and f.get("vcodec") != "none")
    with cf.ThreadPoolExecutor(6) as pool:
        list(pool.map(lambda t: C.grab(url, t, C.OUT / f"{vid}_t{int(t):06d}.jpg"), times))
    got = sum((C.OUT / f"{vid}_t{int(t):06d}.jpg").exists() for t in times)
    print(f"{vid}: {got}/{len(times)}장 받음", flush=True)
print("전체", len(list(C.OUT.glob("*.jpg"))), "장")
