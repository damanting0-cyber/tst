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

def classify(rgb, env):
    r, g, b = rgb
    gr = GROUND["sand"] if env in SAND else GROUND.get(env, GROUND["sand"])
    if min(abs(r - a) + abs(g - c) + abs(b - d) for a, c, d in gr) < 55: return "."
    if max(r, g, b) - min(r, g, b) < 25 and r > 140: return "."          # 시작 자리 동그라미
    if g - r > 40 and g - b > 30: return "B"                              # 초록 풀
    if r > 185 and b < 50 and 90 < g < 205: return "B"                    # 밀밭(사막 부쉬)
    cyan = r < 70 and b > 120 and g > 85 and b - r > 70
    if cyan: return "~" if (env in SAND or env == "Arcadeshowdown") else "B"   # 어두운 맵은 청록 풀이 부쉬
    return "W"

def grid(path, env, n=60):
    a = np.asarray(Image.open(path).convert("RGB")).astype(int)
    S = a.shape[0] / n
    rows = []
    for j in range(n):
        row = ""
        for k in range(n):
            y0, y1 = int(j * S + S * 0.25), int(j * S + S * 0.75)
            x0, x1 = int(k * S + S * 0.25), int(k * S + S * 0.75)
            row += classify(tuple(a[y0:y1, x0:x1].reshape(-1, 3).mean(0)), env)
        rows.append(row)
    return rows

if __name__ == "__main__":
    maps, pngdir, out = sys.argv[1], sys.argv[2], sys.argv[3]
    lst = json.load(open(maps))
    sd = [m for m in lst if "showdown" in m["gameMode"]["name"].lower()]
    seen = {}
    lines = []
    for m in sd:
        try:
            rows = grid(f"{pngdir}/{m['id']}.png", m["environment"]["name"])
        except Exception as e:
            print("skip", m["id"], e); continue
        key = "".join(rows)
        if key in seen: continue          # 솔로·듀오·트리오 같은 모양은 하나만
        seen[key] = m["id"]
        lines.append(f"{m['id']}|{m['name']}|{0 if m['disabled'] else 1}|{''.join(rows)}")
    open(out, "w").write("\n".join(lines) + "\n")
    print(len(lines), "unique layouts")
