# Roboflow 공개 데이터셋(브롤스타즈 화면: 부쉬·벽·독구름·상대·상자 등, CC BY 4.0) 받기
import os, json, urllib.request
from roboflow import Roboflow
key = os.environ["ROBOFLOW_KEY"]
WS, PJ = "brawl-stars-nyluk", "brawl-stars-7hhuk"
info = json.loads(urllib.request.urlopen(f"https://api.roboflow.com/{WS}/{PJ}?api_key={key}").read())
vers = info.get("versions", [])
print("project:", info.get("project", {}).get("name"), "images:", info.get("project", {}).get("images"), "versions:", [v.get("id") for v in vers])
num = max(int(v["id"].split("/")[-1]) for v in vers)
ds = Roboflow(api_key=key).workspace(WS).project(PJ).version(num).download("yolov8", location="dataset")
path = os.path.join(ds.location, "data.yaml")
# 경로를 절대경로로
import yaml
d = yaml.safe_load(open(path)); base = ds.location
for k in ("train", "val", "test"):
    if k in d:
        p = d[k].replace("../", "")
        d[k] = os.path.join(base, p if not p.startswith(base) else p)
yaml.safe_dump(d, open(path, "w"))
print(d)
open("data_path.txt", "w").write(path)
