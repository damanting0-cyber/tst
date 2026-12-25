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
p.add_argument("--penalty", type=float, default=0.002, help="화면에 이미 쓰인 횟수당 벌점")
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
if len(tiles) < 9:
    p.error("캡처가 9장 이상 필요합니다")

# 배치 알고리즘
#  1. 캡처와 칸을 patch x patch 흑백으로 줄이고, 평균 제곱 오차(MSE)가 작은 캡처를 고른다.
#  2. 지금 캡처보다 hysteresis 이상 좋아질 때만 바꿔 깜빡임을 막는다.
#  3. 주변 3x3 칸에 있는 캡처는 쓰지 않고, 이미 많이 쓰인 캡처에는 벌점을 준다.
#  4. 원본을 blend 비율만 덧입힌다.
def small(img):
    return np.asarray(img.resize((a.patch, a.patch), Image.BOX), np.float32).ravel() / 255

D = a.patch ** 2
feat = np.stack([small(Image.fromarray(t).convert("L")) for t in tiles])
feat_sq = (feat ** 2).sum(1)
usage = np.zeros(len(tiles))
order = np.full((rows, a.cols), -1)
prev = np.full((rows, a.cols, D), -1.0, np.float32)

def compose(gray):
    frame = Image.fromarray((gray * 255).astype(np.uint8))
    z = np.asarray(frame.resize((a.cols * a.patch, rows * a.patch), Image.BOX), np.float32) / 255
    z = z.reshape(rows, a.patch, a.cols, a.patch).swapaxes(1, 2).reshape(rows, a.cols, D)
    r, c = np.nonzero(np.abs(z - prev).max(-1) > 0.03)     # 내용이 바뀐 칸만 다시 고른다
    if len(r):
        q = z[r, c]
        mse = ((q ** 2).sum(1)[:, None] - 2 * q @ feat.T + feat_sq) / D
        for i, (y, x) in enumerate(zip(r, c)):
            old = order[y, x]
            if old >= 0:
                usage[old] -= 1
            score = mse[i] + a.penalty * usage
            near = order[max(y - 1, 0):y + 2, max(x - 1, 0):x + 2].ravel()
            score[near[(near >= 0) & (near != old)]] = np.inf
            best = int(score.argmin())
            if old >= 0 and score[best] + a.hysteresis >= score[old]:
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

n = 0
while len(buf := reader.stdout.read(W * H)) == W * H:
    gray = np.frombuffer(buf, np.uint8).reshape(H, W).astype(np.float32) / 255
    writer.stdin.write(compose(gray).astype(np.uint8).tobytes())
    n += 1
    if n % 300 == 0:
        print(f"{n} 프레임")

writer.stdin.close()
if reader.wait() or writer.wait() or n == 0:
    raise SystemExit("ffmpeg 처리에 실패했습니다")
print(f"완료: {a.output} ({n} 프레임)")
