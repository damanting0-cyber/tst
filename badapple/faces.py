"""네네코 마시로 얼굴이 있는 캡처만 골라 복사합니다. (pip install opencv-python-headless)

python faces.py frames faces
"""
import multiprocessing as mp, pathlib, shutil, sys
import cv2

# 견본: (캡처 파일, 얼굴 영역 x0 y0 x1 y1). 320x180 좌표
TEMPLATES = """
rvkuYbtLO5g_2.jpg 90 45 212 140
iR0e07Iq2tM_3.jpg 160 50 228 100
cZu1qNFzvsE_3.jpg 108 58 188 118
W9WOPLxBkw0_2.jpg 75 48 160 112
ZKS0RByHgXw_1.jpg 105 58 195 122
OQxk2vNVWtg_2.jpg 105 30 215 120
UlwJbZAo6vQ_2.jpg 195 45 275 105
""".split("\n")

def load(src):
    out = []
    for line in TEMPLATES:
        if line:
            name, *box = line.split()
            x0, y0, x1, y1 = map(int, box)
            img = cv2.imread(str(src / name), 0)
            if img is not None:
                out.append(img[y0:y1, x0:x1])
    return out

def score(args):
    path, templates = args
    g = cv2.cvtColor(path, cv2.COLOR_BGR2GRAY) if hasattr(path, "shape") else cv2.imread(str(path), 0)
    best = 0.0
    for t in templates:
        for w in (56, 66, 78, 92, 108, 126, 150):
            h = t.shape[0] * w // t.shape[1]
            if h < g.shape[0] and w < g.shape[1]:
                s = cv2.resize(t, (w, h), interpolation=cv2.INTER_AREA)
                best = max(best, float(cv2.matchTemplate(g, s, cv2.TM_CCOEFF_NORMED).max()))
    return path, best

if __name__ == "__main__":
    src, dst = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
    dst.mkdir(parents=True, exist_ok=True)
    templates = load(src)
    if not templates:
        sys.exit("견본 캡처가 없습니다. fetch.py 를 먼저 실행하세요")
    with mp.Pool() as pool:
        found = [p for p, s in pool.map(score, [(p, templates) for p in sorted(src.glob("*.jpg"))]) if s >= 0.72]
    for p in found:
        shutil.copy(p, dst / p.name)

    print(f"얼굴 있는 캡처 {len(found)}장")
