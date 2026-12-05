# 맵 목록(Brawlify)에서 쇼다운 맵 그림을 받아 묶음
import json, os, sys, urllib.request, zipfile
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
def get(u):
    req = urllib.request.Request(u, headers={"User-Agent": "BrawlReady/1.0"})
    return urllib.request.urlopen(req, timeout=60).read()
data = json.loads(get("https://api.brawlapi.com/v1/maps"))
lst = data["list"] if isinstance(data, dict) else data
open(f"{out}/maps.json", "w").write(json.dumps(lst))
sd = [m for m in lst if "showdown" in (m.get("gameMode") or {}).get("name", "").lower()]
print(len(lst), "maps,", len(sd), "showdown")
with zipfile.ZipFile(f"{out}/showdown_png.zip", "w") as z:
    for m in sd:
        try:
            z.writestr(f"{m['id']}.png", get(m["imageUrl"]))
        except Exception as e:
            print("fail", m["id"], e)
