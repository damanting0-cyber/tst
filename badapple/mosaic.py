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
p.add_argument("--cols", type=int, default=30, choices=[15, 18, 30, 45, 90], help="가로 칸 수 (클수록 윤곽이 선명, 캡처는 작아짐)")
p.add_argument("--fps", type=int, default=30)
p.add_argument("--keep", type=float, default=0.6, help="원래 장면을 남기는 비율. 높이면 캡처가 잘 보이고 낮추면 윤곽이 또렷함")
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

# 배치 알고리즘
#  1. 칸과 캡처를 4x3 구역의 밝기로 요약한다.
#  2. 칸의 원본을 흑백 12비트 무늬로 바꾸고, 그 무늬와 가장 닮은 캡처들을 후보로 삼는다.
#  3. 후보 중 무엇을 쓸지는 칸 위치로 고정한다. 무늬가 같으면 캡처도 그대로라 깜빡이지 않는다.
#  4. 캡처를 keep 비율, 원본을 (1 - keep) 비율로 섞어 윤곽을 살린다.
def zones(x):                          # (..., th, tw) -> (..., 12)
    return x.reshape(*x.shape[:-2], 3, th // 3, 4, tw // 4).mean((-3, -1)).reshape(*x.shape[:-2], 12)

feat = zones(tiles @ np.array([0.299, 0.587, 0.114], np.float32)) / 255
bits = 1 << np.arange(12)
pools = {}

def pool(code):
    if code not in pools:
        size = len(tiles) // 8 if code in (0, 4095) else 12   # 단색 칸: 가장 어두운/밝은 캡처 1/8
        pattern = (code & bits) > 0
        pools[code] = np.argsort(((feat - pattern) ** 2).sum(1))[:max(size, 1)]
    return pools[code]

pos = np.random.default_rng(0).integers(0, 2**31, (rows, a.cols))     # 칸마다 고정된 난수
order = np.zeros((rows, a.cols), int)
on = np.zeros((rows, a.cols, 12), bool)
codes = np.full((rows, a.cols), -1)

def compose(gray):
    global on, codes
    z = zones(gray.reshape(rows, th, a.cols, tw).swapaxes(1, 2))
    on = np.where(z > 0.6, True, np.where(z < 0.4, False, on))   # 경계값 근처에서 떨리지 않게
    new = (on * bits).sum(-1)
    for r, c in zip(*np.nonzero(new != codes)):
        cand = pool(int(new[r, c]))
        order[r, c] = cand[pos[r, c] % len(cand)]
    codes = new
    canvas = tiles[order].swapaxes(1, 2).reshape(H, W, 3)
    return a.keep * canvas + (1 - a.keep) * 255 * gray[..., None]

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
