"""Bad Apple 영상을 장면 캡처 모자이크로 다시 그립니다. (pip install pillow numpy, ffmpeg 필요)

python mosaic.py badapple.mp4 frames out.mp4

한 화면의 사진은 128장 미만이고 서로 다릅니다. 단색 부분은 큰 사진, 윤곽 부분은 작은 사진을 씁니다.
"""
import argparse, heapq, pathlib, subprocess
import numpy as np
from PIL import Image, ImageOps

p = argparse.ArgumentParser()
p.add_argument("video")
p.add_argument("frames")
p.add_argument("output")
p.add_argument("--tiles", type=int, default=127, help="한 화면의 사진 수 상한 (12~127)")
p.add_argument("--blend", type=float, default=0.05, help="원본을 덧입히는 비율. 높일수록 윤곽이 또렷함")
p.add_argument("--hysteresis", type=float, default=0.01, help="이만큼 더 좋아져야 사진을 교체")
p.add_argument("--fps", type=int, default=30)
p.add_argument("--seconds", type=float, help="앞부분만 만들어 보기")
a = p.parse_args()
if not 12 <= a.tiles <= 127:
    p.error("--tiles 는 12~127 이어야 합니다")

W, H = 1440, 1080                      # Bad Apple 원본과 같은 4:3

# 거의 똑같이 생긴 캡처(대기 화면 등)는 하나만 남긴다
images, signs = [], np.empty((0, 16 * 9 * 3), np.float32)
for f in sorted(pathlib.Path(a.frames).glob("*.jpg")):
    img = Image.open(f).convert("RGB")
    sign = np.asarray(img.resize((16, 9), Image.BOX), np.float32).ravel()
    if not images or np.abs(signs - sign).mean(1).min() > 12:
        images.append(img)
        signs = np.vstack([signs, sign])
if len(images) < a.tiles:
    p.error(f"서로 다른 캡처가 {a.tiles}장 이상 필요합니다 (지금 {len(images)}장)")

def small(img):
    return np.asarray(img.resize((8, 8), Image.BOX), np.float32).ravel() / 255

feat = np.stack([small(i.convert("L")) for i in images])
resized = {}

def tile(k, size):
    if (k, size) not in resized:
        resized[k, size] = ImageOps.fit(images[k], size, Image.LANCZOS)
    return resized[k, size]

was_split = set()

def layout(gray):
    """명암이 가장 복잡한 칸부터 4등분해서 a.tiles 칸 이하로 나눈다."""
    global was_split
    def entry(box):
        x0, y0, x1, y1 = box
        cost = gray[y0:y1, x0:x1].std() * ((x1 - x0) * (y1 - y0)) ** 0.5
        if box in was_split:
            cost *= 1.3                # 직전에 나눈 칸은 계속 나눠 두어 배치가 덜 흔들리게
        return (-cost, box)
    heap = [entry((x * 480, y * 270, (x + 1) * 480, (y + 1) * 270)) for y in range(4) for x in range(3)]
    heapq.heapify(heap)
    done, split = [], set()
    while heap and len(heap) + len(done) + 3 <= a.tiles:
        cost, box = heapq.heappop(heap)
        x0, y0, x1, y1 = box
        if cost > -1 or x1 - x0 <= 60:
            done.append(box)
            continue
        split.add(box)
        xm, ym = (x0 + x1) // 2, (y0 + y1) // 2
        for child in ((x0, y0, xm, ym), (xm, y0, x1, ym), (x0, ym, xm, y1), (xm, ym, x1, y1)):
            heapq.heappush(heap, entry(child))
    was_split = split
    return done + [box for _, box in heap]

placed = {}                            # 칸 -> 사진 번호

def compose(gray):
    global placed
    frame = Image.fromarray((gray * 255).astype(np.uint8))
    boxes = sorted(layout(gray), key=lambda b: (b[0] - b[2], b[1], b[0]))     # 큰 칸부터
    used = np.zeros(len(images), bool)
    used[[placed[b] for b in boxes if b in placed]] = True
    chosen = {}
    out = Image.new("RGB", (W, H))
    for box in boxes:
        score = ((feat - small(frame.crop(box))) ** 2).mean(1)
        old = placed.get(box)
        if old is not None:
            used[old] = False
        score[used] = np.inf
        best = int(score.argmin())
        if old is not None and score[best] + a.hysteresis >= score[old]:
            best = old
        used[best] = True
        chosen[box] = best
        out.paste(tile(best, (box[2] - box[0], box[3] - box[1])), box[:2])
    placed = chosen
    return (1 - a.blend) * np.asarray(out, np.float32) + a.blend * 255 * gray[..., None]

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
    most = max(most, len(placed))
    n += 1
    if n % 300 == 0:
        print(f"{n} 프레임")

writer.stdin.close()
if reader.wait() or writer.wait() or n == 0:
    raise SystemExit("ffmpeg 처리에 실패했습니다")
print(f"완료: {a.output} ({n} 프레임, 한 화면 최대 {most}장)")
