# 쇼다운 맵 그림(930x930, 60x60칸) → 칸 지도 글자: . 땅  B 부쉬  W 벽(상자 포함)  ~ 물
import json, sys
import numpy as np
from PIL import Image

GROUND = {   # 환경별 바닥 (체크무늬 두 색)
    "sand": [(252, 156, 108), (228, 156, 108)],
    "Scrapyardshowdown": [(36, 36, 84), (60, 36, 84)],
    "Mortuaryshowdownhw": [(84, 60, 84), (60, 60, 84)],
    "Arcadeshowdown": [(60, 36, 84), (36, 36, 84)],
    "Duolingoshowdown": [(228, 204, 180), (204, 204, 180)],
}
SAND = {"Loveswampshowdown", "Defaultshowdown", "Loveswampislandshowdown", "Hubshowdown"}

def grid(path, env):
    """픽셀마다 땅/물/부쉬/벽으로 나눈 뒤, 칸마다 비율로 정함 (칸 평균색은 밀밭처럼 무늬가 있으면 틀림)"""
    a = np.asarray(Image.open(path).convert("RGB")).astype(int)
    # 맵 그림은 15px(또는 30px) 칸 62개(가장자리 테두리 포함), 1174px 그림은 칸 60개
    size = a.shape[0]
    n = size // 15 if size % 15 == 0 and size // 15 in (62,) else size // 30 if size % 30 == 0 else 60
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    gr = GROUND["sand"] if env in SAND else GROUND.get(env, GROUND["sand"])
    ground = np.zeros(r.shape, bool)
    for (q0, q1, q2) in gr:
        ground |= (np.abs(r - q0) + np.abs(g - q1) + np.abs(b - q2)) < 60
    ground |= (np.max(a, 2) - np.min(a, 2) < 25) & (r > 140)          # 시작 자리 동그라미
    cyan = (r < 80) & (b > 120) & (g > 85) & (b - r > 70)
    blue = (b > r + 60) & (b > 140) & (g > 100) & (r < 90)   # 보라·연보라 벽돌(빨강 큼)은 물 아님
    green = (g - r > 30) & (g - b > 20) & (g > 100)
    wheat = (r > 200) & (b < 80) & (g > 115) & (r - b > 140)
    if env in SAND or env == "Arcadeshowdown":
        water = blue; bush = green | wheat
    else:
        # 어두운 테마: 청록 풀이 부쉬, 물은 진한 청록초록 (0, 147, 93) — 부쉬 초록 규칙보다 먼저
        dwater = (r < 40) & (g > 110) & (g < 180) & (b > 60) & (b < 125) & (g - b > 25)
        water = (blue & ~cyan) | dwater; bush = (green & ~dwater) | wheat | cyan
    water &= ~ground; bush &= ~ground & ~water
    wall = ~ground & ~water & ~bush
    S = a.shape[0] / n
    rows = []
    for j in range(n):
        row = ""
        for k in range(n):
            y0, y1 = int(j * S + S * 0.15), int(j * S + S * 0.85)
            x0, x1 = int(k * S + S * 0.15), int(k * S + S * 0.85)
            fb = bush[y0:y1, x0:x1].mean(); fw = water[y0:y1, x0:x1].mean(); fl = wall[y0:y1, x0:x1].mean()
            row += "B" if fb >= 0.3 else "~" if fw >= 0.45 else "W" if fl >= 0.35 else "."
        rows.append(row)
    return rows, n

if __name__ == "__main__":
    maps, pngdir, out = sys.argv[1], sys.argv[2], sys.argv[3]
    lst = json.load(open(maps))
    sd = [m for m in lst if "showdown" in m["gameMode"]["name"].lower()]
    # 같은 이름(같은 모양) 맵은 색이 가장 확실한 모래 테마 그림으로 한 번만 읽음
    pick = {}
    for m in sd:
        cur = pick.get(m["name"])
        sand = m["environment"]["name"] in SAND
        if cur is None or (sand and cur["environment"]["name"] not in SAND) or (sand == (cur["environment"]["name"] in SAND) and not m["disabled"] and cur["disabled"]):
            pick[m["name"]] = m
    active_names = {m["name"] for m in sd if not m["disabled"]}
    lines = []
    for name, m in pick.items():
        try:
            rows, n = grid(f"{pngdir}/{m['id']}.png", m["environment"]["name"])
        except Exception as e:
            print("skip", m["id"], e); continue
        lines.append(f"{m['id']}|{name}|{1 if name in active_names else 0}|{n}|{''.join(rows)}")
    open(out, "w").write("\n".join(lines) + "\n")
    print(len(lines), "unique layouts")
