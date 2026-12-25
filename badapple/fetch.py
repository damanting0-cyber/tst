"""네네코 마시로 다시보기 채널의 썸네일을 모읍니다. (pip install yt-dlp)"""
import pathlib, subprocess, sys, urllib.request

CHANNEL = "https://www.youtube.com/channel/UCW3wobzj-JJE_TNs7ysJPiQ/videos"
out = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "thumbs")
out.mkdir(parents=True, exist_ok=True)

ids = subprocess.run(
    [sys.executable, "-m", "yt_dlp", "--flat-playlist", "--print", "id", CHANNEL],
    check=True, capture_output=True, text=True).stdout.split()

failed = []
for i, vid in enumerate(ids, 1):
    path = out / f"{vid}.jpg"
    if path.exists():
        continue
    try:
        with urllib.request.urlopen(f"https://i.ytimg.com/vi/{vid}/mqdefault.jpg", timeout=20) as r:
            path.write_bytes(r.read())
    except OSError as e:
        failed.append((vid, str(e)))
    if i % 50 == 0:
        print(f"{i}/{len(ids)}")

print(f"목록 {len(ids)}개, 저장된 썸네일 {len(list(out.glob('*.jpg')))}개, 실패 {len(failed)}개")
for vid, err in failed[:10]:
    print(" ", vid, err)
