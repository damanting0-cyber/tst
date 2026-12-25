"""Bad Apple 영상을 장면 캡처 모자이크로 다시 그립니다. (pip install numpy scipy opencv-python-headless, ffmpeg 필요)

python mosaic.py badapple.mp4 faces out.mp4

한 화면의 사진은 128장 미만이고 서로 다릅니다.
"""
import argparse, functools, heapq, json, pathlib, subprocess
import cv2
import numpy as np
from scipy.optimize import linear_sum_assignment

p = argparse.ArgumentParser()
p.add_argument("video")
p.add_argument("frames")
p.add_argument("output")
p.add_argument("--tiles", type=int, default=127, help="한 화면의 사진 수 상한 (12~127)")
p.add_argument("--blend", type=float, default=0.05, help="원본을 덧입히는 비율")
p.add_argument("--tone", type=float, default=0.0, help="사진 밝기를 칸 밝기에 맞추는 정도 (0~1, 0이면 원본 색 그대로)")
p.add_argument("--hysteresis", type=float, default=0.01, help="이만큼 더 좋아져야 사진을 교체")
p.add_argument("--fps", type=int, default=30)
p.add_argument("--seconds", type=float, help="앞부분만 만들어 보기")
a = p.parse_args()
if not 12 <= a.tiles <= 127:
    p.error("--tiles 는 12~127 이어야 합니다")

W, H = 1440, 1080                      # 출력 크기 (원본과 같은 4:3)
SW, SH, S = 360, 270, 4                # 계산은 1/4 크기에서 한다
MIN_SIDE, MAX_AREA = 10, SW * SH / 16
ASPECTS = np.array([0.8, 1.0, 1.33, 1.78, 2.35, 3.0])

def crop(img, aspect, center=(0.5, 0.5)):
    h, w = img.shape[:2]
    cw, ch = min(w, round(h * aspect)), min(h, round(w / aspect))
    x = min(max(round(center[0] * w - cw / 2), 0), w - cw)
    y = min(max(round(center[1] * h - ch / 2), 0), h - ch)
    return img[y:y + ch, x:x + cw]

# 후보: 완전히 검은 사진과 거의 똑같은 사진은 뺀다
index = pathlib.Path(a.frames) / "faces.json"
face_at = json.loads(index.read_text()) if index.exists() else {}
images, centers, signs = [], [], np.empty((0, 16 * 9 * 3), np.float32)
for f in sorted(pathlib.Path(a.frames).glob("*.jpg")):
    img = cv2.imread(str(f))
    if img is None or np.percentile(cv2.cvtColor(img, cv2.COLOR_BGR2GRAY), 97) < 40:
        continue
    sign = cv2.resize(img, (16, 9), interpolation=cv2.INTER_AREA).astype(np.float32).ravel()
    if not images or np.abs(signs - sign).mean(1).min() > 10:
        images.append(img)
        centers.append(face_at.get(f.name, (0.5, 0.5)))
        signs = np.vstack([signs, sign])
if len(images) < a.tiles:
    p.error(f"서로 다른 캡처가 {a.tiles}장 이상 필요합니다 (지금 {len(images)}장)")

def small(img):
    return cv2.resize(img, (8, 8), interpolation=cv2.INTER_AREA).astype(np.float32).ravel() / 255

feat = np.stack([[small(cv2.cvtColor(crop(i, r, c), cv2.COLOR_BGR2GRAY)) for i, c in zip(images, centers)] for r in ASPECTS])
feat_sq = (feat ** 2).sum(2)

@functools.lru_cache(maxsize=6000)
def tile(k, w, h):
    return cv2.resize(crop(images[k], w / h, centers[k]), (w, h), interpolation=cv2.INTER_AREA)

# 배치: 명암 경계가 가장 잘 갈라지는 위치에서 화면을 둘로 나누기를 반복한다
def best_split(ii, sq, box, old):
    x0, y0, x1, y1 = box
    w, h = x1 - x0, y1 - y0
    area = w * h
    total = ii[y1, x1] - ii[y0, x1] - ii[y1, x0] + ii[y0, x0]
    total2 = sq[y1, x1] - sq[y0, x1] - sq[y1, x0] + sq[y0, x0]
    sse = total2 - total * total / area
    found = []
    for axis, length, other in ((0, w, h), (1, h, w)):
        cut = np.arange(MIN_SIDE, length - MIN_SIDE + 1, 2)
        first, second = (cut, length - cut)
        asp = [(s / other if axis == 0 else other / s) for s in (first, second)]
        ok = (asp[0] >= 0.75) & (asp[0] <= 3.2) & (asp[1] >= 0.75) & (asp[1] <= 3.2)
        cut = cut[ok]
        if not len(cut):
            continue
        if axis == 0:
            part = ii[y1, x0 + cut] - ii[y0, x0 + cut] - ii[y1, x0] + ii[y0, x0]
            part2 = sq[y1, x0 + cut] - sq[y0, x0 + cut] - sq[y1, x0] + sq[y0, x0]
        else:
            part = ii[y0 + cut, x1] - ii[y0, x1] - ii[y0 + cut, x0] + ii[y0, x0]
            part2 = sq[y0 + cut, x1] - sq[y0, x1] - sq[y0 + cut, x0] + sq[y0, x0]
        n1 = cut * other
        gain = sse - (part2 - part ** 2 / n1) - (total2 - part2 - (total - part) ** 2 / (area - n1))
        gain -= np.abs(cut - length / 2) * 1e-6            # 단색이면 가운데를 자른다
        i = int(gain.argmax())
        found.append((float(gain[i]), axis, int(cut[i])))
        if old and old[0] == axis and old[1] in cut:
            kept = float(gain[np.searchsorted(cut, old[1])])
            found.append((kept * 1.15 + 1e-3, axis, old[1]))  # 직전 위치를 우대해 덜 흔들리게
    if not found:
        return None
    gain, axis, cut = max(found)
    if area > MAX_AREA:
        gain += area                                       # 너무 큰 칸은 먼저 나눈다
    return gain, axis, cut

splits = {}

def layout(g):
    global splits
    ii, sq = cv2.integral2(g, sdepth=cv2.CV_64F, sqdepth=cv2.CV_64F)
    heap, leaves, used = [], {}, {}

    def push(key, box):
        s = best_split(ii, sq, box, splits.get(key))
        if s is None or (s[0] < 0.02 and (box[2] - box[0]) * (box[3] - box[1]) <= MAX_AREA):
            leaves[key] = box
        else:
            heapq.heappush(heap, (-s[0], key, box, s[1], s[2]))

    # 시작 칸: 가로 3, 세로 4
    for y in range(4):
        for x in range(3):
            push(f"{x}{y}", (x * 120, y * SH // 4, (x + 1) * 120, (y + 1) * SH // 4))
    while heap and len(heap) + len(leaves) < a.tiles:
        _, key, (x0, y0, x1, y1), axis, cut = heapq.heappop(heap)
        used[key] = (axis, cut)
        if axis == 0:
            push(key + "a", (x0, y0, x0 + cut, y1))
            push(key + "b", (x0 + cut, y0, x1, y1))
        else:
            push(key + "a", (x0, y0, x1, y0 + cut))
            push(key + "b", (x0, y0 + cut, x1, y1))
    splits = used
    leaves.update({key: box for _, key, box, _, _ in heap})
    return leaves

placed = {}                            # 칸 이름 -> 사진 번호

def compose(gray):
    """gray: 1440x1080 uint8 -> 같은 크기의 BGR"""
    global placed
    g = cv2.resize(gray, (SW, SH), interpolation=cv2.INTER_AREA).astype(np.float32) / 255
    leaves = layout(g)
    keys = list(leaves)
    cost = np.empty((len(keys), len(images)))
    patches = []
    for i, key in enumerate(keys):
        x0, y0, x1, y1 = leaves[key]
        q = small(g[y0:y1, x0:x1] * 255)
        b = int(np.abs(np.log(ASPECTS / ((x1 - x0) / (y1 - y0)))).argmin())
        mse = ((q ** 2).sum() - 2 * feat[b] @ q + feat_sq[b]) / 64
        if a.tone:                     # 밝기 보정을 쓰면 평균 차이는 나중에 메워지므로 덜 본다
            mse -= a.tone * (feat[b].mean(1) - q.mean()) ** 2
        weight = (x1 - x0) * (y1 - y0) / MAX_AREA
        cost[i] = mse * weight
        if key in placed:
            cost[i, placed[key]] -= a.hysteresis * weight
        patches.append(q)
    rows, cols = linear_sum_assignment(cost)       # 모든 칸을 한꺼번에 최적 배정 (중복 없음)
    placed = {keys[r]: int(c) for r, c in zip(rows, cols)}
    out = np.empty((H, W, 3), np.uint8)
    for r, c in zip(rows, cols):
        x0, y0, x1, y1 = (v * S for v in leaves[keys[r]])
        piece = tile(int(c), x1 - x0, y1 - y0)
        if a.tone:
            shift = a.tone * (patches[r].mean() * 255 - cv2.mean(cv2.cvtColor(piece, cv2.COLOR_BGR2GRAY))[0])
            piece = np.clip(piece.astype(np.int16) + int(shift), 0, 255).astype(np.uint8)
        out[y0:y1, x0:x1] = piece
    return cv2.addWeighted(out, 1 - a.blend, cv2.cvtColor(gray, cv2.COLOR_GRAY2BGR), a.blend, 0)

vf = f"fps={a.fps},scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2,format=gray"
limit = ["-t", str(a.seconds)] if a.seconds else []
reader = subprocess.Popen(
    ["ffmpeg", "-v", "error", "-i", a.video, *limit, "-vf", vf, "-f", "rawvideo", "-"],
    stdout=subprocess.PIPE)
writer = subprocess.Popen(
    ["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{W}x{H}",
     "-r", str(a.fps), "-i", "-", *limit, "-i", a.video, "-map", "0:v", "-map", "1:a?",
     "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", a.output],
    stdin=subprocess.PIPE)

n = most = 0
last = frame = None
while len(buf := reader.stdout.read(W * H)) == W * H:
    gray = np.frombuffer(buf, np.uint8).reshape(H, W)
    if last is None or cv2.absdiff(gray, last).mean() > 0.3:       # 화면이 그대로면 다시 계산하지 않는다
        frame, last = compose(gray).tobytes(), gray
    writer.stdin.write(frame)
    most = max(most, len(placed))
    n += 1
    if n % 300 == 0:
        print(f"{n} 프레임", flush=True)

writer.stdin.close()
if reader.wait() or writer.wait() or n == 0:
    raise SystemExit("ffmpeg 처리에 실패했습니다")
print(f"완료: {a.output} ({n} 프레임, 한 화면 최대 {most}장)")
