"""Bad Apple 영상을 장면 캡처 모자이크로 다시 그립니다. (pip install pillow numpy, ffmpeg 필요)

python mosaic.py badapple.mp4 frames out.mp4
"""
import argparse, pathlib, subprocess
import numpy as np
from PIL import Image, ImageOps

p = argparse.ArgumentParser()
p.add_argument("video")
p.add_argument("frames")
p.add_argument("output")
p.add_argument("--cols", type=int, default=45, choices=[15, 18, 30, 45, 90], help="가로 칸 수 (클수록 윤곽이 선명, 캡처는 작아짐)")
p.add_argument("--fps", type=int, default=30)
p.add_argument("--patch", type=int, default=8, help="매칭에 쓰는 패치 크기 (4~8)")
p.add_argument("--hysteresis", type=float, default=0.01, help="이만큼 더 좋아져야 캡처를 교체")
p.add_argument("--max-photos", type=int, default=128, help="한 화면에 쓰는 서로 다른 캡처 수의 상한")
p.add_argument("--penalty", type=float, default=0.0005, help="화면에 이미 쓰인 횟수당 벌점")
p.add_argument("--blend", type=float, default=0.05, help="원본을 덧입히는 비율")
p.add_argument("--seconds", type=float, help="앞부분만 만들어 보기")
a = p.parse_args()

W, H = 1440, 1080                      # Bad Apple 원본과 같은 4:3
tw = W // a.cols
th = tw * 9 // 16
rows = H // th

files = sorted(pathlib.Path(a.frames).glob("*.jpg"))
if not files:
    p.error(f"{a.frames} 에 캡처가 없습니다")
tiles = np.stack([np.asarray(ImageOps.fit(Image.open(f).convert("RGB"), (tw, th))) for f in files])
if len(tiles) < 9 or a.max_photos < 24:
    p.error("캡처 9장 이상, --max-photos 24 이상이 필요합니다")

# 배치 알고리즘
#  1. 캡처와 칸을 patch x patch 흑백으로 줄이고, 평균 제곱 오차(MSE)가 작은 캡처를 고른다.
#  2. 지금 캡처보다 hysteresis 이상 좋아질 때만 바꿔 깜빡임을 막는다.
#  3. 주변 3x3 칸에 있는 캡처는 쓰지 않고, 이미 많이 쓰인 캡처에는 벌점을 준다.
#  4. 원본을 blend 비율만 덧입힌다.
#  5. 장면마다 max-photos 장을 뽑아 그 안에서만 고른다. 장면이 크게 바뀌면 다시 뽑는다.
def small(img):
    return np.asarray(img.resize((a.patch, a.patch), Image.BOX), np.float32).ravel() / 255

D = a.patch ** 2
feat = np.stack([small(Image.fromarray(t).convert("L")) for t in tiles])
feat_sq = (feat ** 2).sum(1)
rng = np.random.default_rng(0)
# 어두운 것 3/8, 밝은 것 3/8, 나머지는 반반 나뉜 경계 모양(상하좌우, 대각선)에서 뽑는다
yy, xx = (np.mgrid[:a.patch, :a.patch] + 0.5) / a.patch - 0.5
shapes = [m.ravel().astype(np.float32) for m in (xx > 0, xx < 0, yy > 0, yy < 0,
                                                 xx + yy > 0, xx + yy < 0, xx > yy, xx < yy)]
ranks = [np.argsort(((feat - m) ** 2).sum(1)) for m in [0, 1, *shapes]]

def pick_palette():
    share = a.max_photos * 3 // 8
    quota = [share, share] + [(a.max_photos - 2 * share) // len(shapes)] * len(shapes)
    chosen = np.zeros(len(tiles), bool)
    for rank, n in zip(ranks, quota):
        cand = rank[~chosen[rank]][:n * 3]                  # 상위 후보 중 무작위라 장면마다 달라진다
        chosen[rng.choice(cand, min(n, len(cand)), replace=False)] = True
    return np.nonzero(chosen)[0]

palette = None
last = None
usage = np.zeros(len(tiles))
order = np.full((rows, a.cols), -1)
prev = np.full((rows, a.cols, D), -1.0, np.float32)

def compose(gray):
    global palette, last
    thumb = gray[::20, ::20]
    if palette is None or np.abs(thumb - last).mean() > 0.25:   # 장면 전환
        palette = pick_palette()
        order[:] = -1
        usage[:] = 0
        prev[:] = -1
    last = thumb
    frame = Image.fromarray((gray * 255).astype(np.uint8))
    z = np.asarray(frame.resize((a.cols * a.patch, rows * a.patch), Image.BOX), np.float32) / 255
    z = z.reshape(rows, a.patch, a.cols, a.patch).swapaxes(1, 2).reshape(rows, a.cols, D)
    r, c = np.nonzero(np.abs(z - prev).max(-1) > 0.03)     # 내용이 바뀐 칸만 다시 고른다
    if len(r):
        q = z[r, c]
        mse = ((q ** 2).sum(1)[:, None] - 2 * q @ feat[palette].T + feat_sq[palette]) / D
        for i, (y, x) in enumerate(zip(r, c)):
            old = order[y, x]
            if old >= 0:
                usage[old] -= 1
            score = mse[i] + a.penalty * usage[palette]
            near = order[max(y - 1, 0):y + 2, max(x - 1, 0):x + 2].ravel()
            score[np.isin(palette, near[near != old])] = np.inf
            k = int(score.argmin())
            best = palette[k]
            if old >= 0 and score[k] + a.hysteresis >= score[np.searchsorted(palette, old)]:
                best = old
            order[y, x] = best
            usage[best] += 1
        prev[r, c] = q
    canvas = tiles[order].swapaxes(1, 2).reshape(H, W, 3)
    return (1 - a.blend) * canvas + a.blend * 255 * gray[..., None]

vf = f"fps={a.fps},scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2,format=gray"
limit = ["-t", str(a.seconds)] if a.seconds else []
reader = subprocess.Popen(
    ["ffmpeg", "-v", "error", "-i", a.video, *limit, "-vf", vf, "-f", "rawvideo", "-"],
    stdout=subprocess.PIPE)
writer = subprocess.Popen(
    ["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}",
     "-r", str(a.fps), "-i", "-", *limit, "-i", a.video, "-map", "0:v", "-map", "1:a?",
     "-c:v", "libx264", "-crf", "20", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", a.output],
    stdin=subprocess.PIPE)

n = most = 0
while len(buf := reader.stdout.read(W * H)) == W * H:
    gray = np.frombuffer(buf, np.uint8).reshape(H, W).astype(np.float32) / 255
    writer.stdin.write(compose(gray).astype(np.uint8).tobytes())
    n += 1
    most = max(most, len(np.unique(order)))
    if n % 300 == 0:
        print(f"{n} 프레임")

writer.stdin.close()
if reader.wait() or writer.wait() or n == 0:
    raise SystemExit("ffmpeg 처리에 실패했습니다")
print(f"완료: {a.output} ({n} 프레임, 한 화면 최대 {most}장)")
