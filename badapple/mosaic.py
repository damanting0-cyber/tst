"""Bad Apple 영상을 장면 캡처 모자이크로 다시 그립니다. (pip install numpy scipy opencv-python-headless, ffmpeg 필요)

python mosaic.py badapple.mp4 faces out.mp4

한 화면의 사진은 128장 미만이고 서로 다릅니다. 캡처는 자르지 않고 16:9 그대로 씁니다.
"""
import argparse, functools, heapq, pathlib, subprocess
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
p.add_argument("--dedupe", type=float, default=4, help="이 값보다 차이가 작은 캡처는 같은 것으로 본다")
p.add_argument("--keep", type=float, default=0.02, help="직전 화면에 있던 사진을 버리지 않게 하는 벌점")
p.add_argument("--merge", type=float, default=0.08, help="명암 편차가 이보다 작은 영역은 큰 사진 하나로 합친다")
p.add_argument("--fps", type=int, default=30)
p.add_argument("--start", type=float, default=0, help="이 시각(초)부터. 나눠 렌더링할 때 사용")
p.add_argument("--seconds", type=float, help="앞부분만 만들어 보기")
a = p.parse_args()
if not 12 <= a.tiles <= 127:
    p.error("--tiles 는 12~127 이어야 합니다")

W, H = 1920, 1440                      # 출력 크기 (4:3). 16:9 칸이 정수로 나누어떨어진다
SW, SH, S = 480, 360, 4                # 배치 계산은 1/4 크기에서 한다
MIN_W = 80                             # 칸 너비 640 -> 320 -> 160 -> 80

# 후보: 완전히 검은 사진과 거의 똑같은 사진은 뺀다
images, paths, signs = [], [], np.empty((0, 16 * 9 * 3), np.float32)
for f in sorted(pathlib.Path(a.frames).glob("*.jpg")):
    img = cv2.imread(str(f))
    if img is None:
        continue
    lum = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
    if (lum < 35).mean() > 0.85 or (lum > 220).mean() > 0.85:   # 거의 다 검거나 거의 다 흰 사진은 뺀다
        continue
    if img.shape[1] > 640:             # 가장 큰 칸이 640x360 이라 메모리를 아낀다
        img = cv2.resize(img, (640, round(img.shape[0] * 640 / img.shape[1])), interpolation=cv2.INTER_AREA)
    sign = cv2.resize(img, (16, 9), interpolation=cv2.INTER_AREA).astype(np.float32).ravel()
    if not images or np.abs(signs - sign).mean(1).min() > a.dedupe:
        images.append(img)
        paths.append(str(f))
        signs = np.vstack([signs, sign])
if len(images) < a.tiles:
    p.error(f"서로 다른 캡처가 {a.tiles}장 이상 필요합니다 (지금 {len(images)}장)")

def small(img):
    return cv2.resize(img, (8, 8), interpolation=cv2.INTER_AREA).astype(np.float32).ravel() / 255

feat = np.stack([small(cv2.cvtColor(i, cv2.COLOR_BGR2GRAY)) for i in images])
feat_sq = (feat ** 2).sum(1)

@functools.lru_cache(maxsize=6000)
def tile(k, w, h):                     # 원본 16:9 를 그대로 크기만 바꾼다
    src = images[k] if w <= images[k].shape[1] else cv2.imread(paths[k])   # 큰 칸은 원본 화질로
    return cv2.resize(src, (w, h), interpolation=cv2.INTER_AREA if w < src.shape[1] else cv2.INTER_CUBIC)

def box(key):
    """칸 = (왼쪽, 위, 너비). 높이는 항상 너비의 9/16"""
    x, y, w = key
    return x, y, x + w, y + w * 9 // 16

def region(g, key):
    x0, y0, x1, y1 = (v // S for v in box(key))
    return g[y0:y1, x0:x1]

was_split = set()

def layout(g):
    """밝기가 비슷한 곳은 큰 칸 하나로 합치고, 명암이 섞인 칸만 16:9 네 칸으로 나눈다."""
    global was_split
    covered = np.zeros((4, 3), bool)                   # 640x360 기본 칸 12개
    big = []
    for n in (3, 2):                                   # 1920x1080, 1280x720 로 합치기
        for row in range(5 - n):
            for col in range(4 - n):
                key = (col * 640, row * 360, n * 640)
                if not covered[row:row + n, col:col + n].any() and region(g, key).std() < a.merge:
                    covered[row:row + n, col:col + n] = True
                    big.append(key)
    def entry(key):
        x, y, w = key
        part = region(g, key)
        if w <= MIN_W or part.std() < a.merge:
            return (0.0, key, None)
        children = [(x + i * w // 2, y + j * w * 9 // 32, w // 2) for j in (0, 1) for i in (0, 1)]
        gain = float(part.var()) * part.size - sum(float(c.var()) * c.size for c in (region(g, k) for k in children))
        if key in was_split:
            gain = gain * 1.2 + 0.5                    # 직전 배치를 우대해 덜 흔들리게
        return (-gain, key, children)
    heap = [entry((col * 640, row * 360, 640)) for row in range(4) for col in range(3) if not covered[row, col]]
    heapq.heapify(heap)
    leaves, split = list(big), set()
    while heap and len(heap) + len(leaves) + 3 <= a.tiles:
        gain, key, children = heapq.heappop(heap)
        if children is None or gain > -0.05:
            leaves.append(key)
            continue
        split.add(key)
        for child in children:
            heapq.heappush(heap, entry(child))
    was_split = split
    return leaves + [key for _, key, _ in heap]

placed = {}                            # 칸 이름 -> 사진 번호

def compose(gray):
    """gray: 1920x1440 uint8 -> 같은 크기의 BGR"""
    global placed
    g = cv2.resize(gray, (SW, SH), interpolation=cv2.INTER_AREA).astype(np.float32) / 255
    keys = layout(g)
    cost = np.empty((len(keys), len(images)))
    patches, weights = [], []
    for i, key in enumerate(keys):
        x0, y0, x1, y1 = (v // S for v in box(key))
        q = small(g[y0:y1, x0:x1] * 255)
        mse = ((q ** 2).sum() - 2 * feat @ q + feat_sq) / 64
        if a.tone:                     # 밝기 보정을 쓰면 평균 차이는 나중에 메워지므로 덜 본다
            mse -= a.tone * (feat.mean(1) - q.mean()) ** 2
        weight = (key[2] / 640) ** 2   # 칸 넓이
        cost[i] = mse * weight
        if key in placed:
            cost[i, placed[key]] -= a.hysteresis * weight
        patches.append(q)
        weights.append(weight)
    if placed:                         # 직전 화면의 사진을 빼면 벌점 = 남기면 그만큼 할인
        cost[:, list(set(placed.values()))] -= a.keep * np.array(weights)[:, None]
    rows, cols = linear_sum_assignment(cost)       # 모든 칸을 한꺼번에 최적 배정 (중복 없음)
    placed = {keys[r]: int(c) for r, c in zip(rows, cols)}
    out = np.empty((H, W, 3), np.uint8)
    for r, c in zip(rows, cols):
        x0, y0, x1, y1 = box(keys[r])
        piece = tile(int(c), x1 - x0, y1 - y0)
        if a.tone:
            shift = a.tone * (patches[r].mean() * 255 - cv2.mean(cv2.cvtColor(piece, cv2.COLOR_BGR2GRAY))[0])
            piece = np.clip(piece.astype(np.int16) + int(shift), 0, 255).astype(np.uint8)
        out[y0:y1, x0:x1] = piece
    return cv2.addWeighted(out, 1 - a.blend, cv2.cvtColor(gray, cv2.COLOR_GRAY2BGR), a.blend, 0)

vf = f"fps={a.fps},scale={W}:{H}:force_original_aspect_ratio=decrease,pad={W}:{H}:(ow-iw)/2:(oh-ih)/2,format=gray"
limit = ["-t", str(a.seconds)] if a.seconds else []
reader = subprocess.Popen(
    ["ffmpeg", "-v", "error", "-ss", str(a.start), "-i", a.video, *limit, "-vf", vf, "-f", "rawvideo", "-"],
    stdout=subprocess.PIPE)
writer = subprocess.Popen(
    ["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr24", "-s", f"{W}x{H}",
     "-r", str(a.fps), "-i", "-", "-ss", str(a.start), *limit, "-i", a.video, "-map", "0:v", "-map", "1:a?",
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
