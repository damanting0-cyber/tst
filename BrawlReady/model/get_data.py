# Roboflow 공개 데이터셋 여러 개(브롤스타즈 화면)를 받아서 하나로 합침.
# 종류를 통일: bush, wall, water, poison, enemy, player, teammate, box
# 다각형(segment) 라벨은 감싸는 사각형으로 바꿈.
import os, json, glob, shutil, urllib.request, yaml
from roboflow import Roboflow

key = os.environ["ROBOFLOW_KEY"]
SETS = [
    ("brawlstars-pzsnm", "brawlstars-vhvry"),
    ("ivan-yordanov-cxrbb", "brawl-stars-everything-2"),
    ("ai-training-wheiu", "brawl-stars-bot-bnvxv"),
    ("brawl-stars-nyluk", "brawl-stars-7hhuk"),
    ("yolo-ifkzx", "brawl-stars-7ybb6"),
    ("brawl-vtmsf", "brawl-hpedg"),
]
NAMES = ["bush", "wall", "water", "poison", "enemy", "player", "teammate", "box"]

def unify(n):
    n = n.lower().strip()
    if "bush" in n: return "bush"
    if "water" in n: return "water"
    if n.startswith("wall") or n in ("wa", "walls"): return "wall"
    if "poison" in n or "gas" in n or "storm" in n: return "poison"
    if "enemy" in n or "enemies" in n: return "enemy"
    if "teammate" in n or n == "team": return "teammate"
    if n in ("player", "me", "self", "circle_my"): return "player"
    if "box" in n or "crate" in n: return "box"
    return None

out = os.path.abspath("merged")
for sp in ("train", "valid"):
    os.makedirs(f"{out}/{sp}/images", exist_ok=True); os.makedirs(f"{out}/{sp}/labels", exist_ok=True)
rf = Roboflow(api_key=key)
total = {"train": 0, "valid": 0}
for ws, pj in SETS:
    try:
        info = json.loads(urllib.request.urlopen(f"https://api.roboflow.com/{ws}/{pj}?api_key={key}").read())
        vers = info.get("versions", [])
        if not vers: print("no versions", pj); continue
        num = max(int(v["id"].split("/")[-1]) for v in vers)
        print(pj, "images:", info.get("project", {}).get("images"), "version", num)
        ds = rf.workspace(ws).project(pj).version(num).download("yolov8", location=f"dl/{pj}", overwrite=True)
        d = yaml.safe_load(open(f"{ds.location}/data.yaml"))
        names = d["names"] if isinstance(d["names"], list) else [d["names"][k] for k in sorted(d["names"])]
        remap = {i: (NAMES.index(unify(n)) if unify(n) else None) for i, n in enumerate(names)}
        print("  classes", names, "->", {names[i]: (NAMES[v] if v is not None else None) for i, v in remap.items()})
        for sp_src in ("train", "valid", "test"):
            sp = "train" if sp_src == "train" else "valid"
            for img in glob.glob(f"{ds.location}/{sp_src}/images/*"):
                base = os.path.splitext(os.path.basename(img))[0]
                lab = f"{ds.location}/{sp_src}/labels/{base}.txt"
                rows = []
                if os.path.exists(lab):
                    for line in open(lab):
                        p = line.split()
                        if len(p) < 5: continue
                        c = remap.get(int(p[0]))
                        if c is None: continue
                        v = list(map(float, p[1:]))
                        if len(v) == 4: x, y, w, h = v
                        else:   # 다각형 → 사각형
                            xs, ys = v[0::2], v[1::2]
                            x0, x1, y0, y1 = min(xs), max(xs), min(ys), max(ys)
                            x, y, w, h = (x0 + x1) / 2, (y0 + y1) / 2, x1 - x0, y1 - y0
                        if w <= 0 or h <= 0: continue
                        rows.append(f"{c} {x:.6f} {y:.6f} {w:.6f} {h:.6f}")
                if not rows: continue
                name = f"{pj}_{base}"
                shutil.copy(img, f"{out}/{sp}/images/{name}{os.path.splitext(img)[1]}")
                open(f"{out}/{sp}/labels/{name}.txt", "w").write("\n".join(rows) + "\n")
                total[sp] += 1
    except Exception as e:
        print("skip", pj, e)
print("merged", total)
yaml.safe_dump({"path": out, "train": "train/images", "val": "valid/images", "names": NAMES}, open(f"{out}/data.yaml", "w"))
open("data_path.txt", "w").write(f"{out}/data.yaml")
