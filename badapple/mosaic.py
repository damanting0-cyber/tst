"""Bad Apple 영상을 썸네일 모자이크로 다시 그립니다. (pip install pillow numpy, ffmpeg 필요)

python mosaic.py badapple.mp4 thumbs out.mp4
"""
import argparse, pathlib, subprocess
import numpy as np
from PIL import Image, ImageOps

p = argparse.ArgumentParser()
p.add_argument("video")
p.add_argument("thumbs")
p.add_argument("output")
p.add_argument("--cols", type=int, default=30, help="가로 칸 수 (클수록 윤곽이 선명, 썸네일은 작아짐)")
p.add_argument("--fps", type=int, default=30)
p.add_argument("--blocky", action="store_true", help="칸 단위 밝기만 사용 (정통 모자이크)")
p.add_argument("--seconds", type=float, help="앞부분만 만들어 보기")
a = p.parse_args()

W, H = 1440, 1080                      # Bad Apple 원본과 같은 4:3
if W % a.cols or (W // a.cols) % 16:
    p.error("--cols 는 90, 45, 30, 18, 15, 10 중에서 고르세요")
tw = W // a.cols
th = tw * 9 // 16
rows = H // th

files = sorted(pathlib.Path(a.thumbs).glob("*.jpg"))
if not files:
    p.error(f"{a.thumbs} 에 썸네일이 없습니다")
tiles = np.stack([np.asarray(ImageOps.fit(Image.open(f).convert("RGB"), (tw, th))) for f in files])

# 모든 썸네일을 골고루 섞어 배치 (위치는 고정되어 화면이 깜빡이지 않음)
rng = np.random.default_rng(0)
need = a.cols * rows
order = np.concatenate([rng.permutation(len(tiles)) for _ in range(need // len(tiles) + 1)])[:need]
canvas = tiles[order].reshape(rows, a.cols, th, tw, 3).swapaxes(1, 2).reshape(rows * th, a.cols * tw, 3)
canvas = np.asarray(Image.fromarray(canvas).resize((W, H)), dtype=np.float32)

dark = canvas * 0.22                   # 검은 부분
light = 255 - (255 - canvas) * 0.22    # 흰 부분
diff = light - dark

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
    gray = Image.frombytes("L", (W, H), buf)
    if a.blocky:
        gray = gray.resize((a.cols, rows), Image.BOX).resize((W, H), Image.NEAREST)
    mask = np.asarray(gray, dtype=np.float32)[..., None] / 255
    writer.stdin.write((dark + diff * mask).astype(np.uint8).tobytes())
    n += 1
    if n % 300 == 0:
        print(f"{n} 프레임")

writer.stdin.close()
if reader.wait() or writer.wait() or n == 0:
    raise SystemExit("ffmpeg 처리에 실패했습니다")
print(f"완료: {a.output} ({n} 프레임)")
