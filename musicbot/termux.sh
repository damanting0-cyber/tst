#!/data/data/com.termux/files/usr/bin/bash
# 노래 봇을 안드로이드 Termux에 설치 (다시 실행하면 업데이트, 노래와 토큰은 유지)
set -eo pipefail
DIR="$HOME/musicbot"
REPO=damanting0-cyber/tst

echo "[1/3] 필요한 프로그램 설치"
command -v ffmpeg >/dev/null || pkg install -y ffmpeg
command -v node >/dev/null || pkg install -y nodejs
command -v python >/dev/null || pkg install -y python
pip install -qU "yt-dlp[default]" || echo "yt-dlp 설치 실패: 유튜브 링크만 못 씁니다."
command -v cloudflared >/dev/null || pkg install -y cloudflared || echo "cloudflared 설치 실패: 'musicbot share'만 못 씁니다."
if ! node -e 'const [a,b]=process.versions.node.split(".");process.exit(a>22||a==22&&b>=12?0:1)'; then
  echo "Node.js가 오래됐습니다. 'pkg upgrade'를 실행한 뒤 다시 시도해 주세요."; exit 1
fi

echo "[2/3] 봇 받기"
mkdir -p "$DIR"
got=
for branch in main claude/upbeat-goodall-0gc10v; do
  if curl -fsSL "https://codeload.github.com/$REPO/tar.gz/refs/heads/$branch" 2>/dev/null |
    tar xz -C "$DIR" --strip-components=2 --wildcards '*/musicbot/*' 2>/dev/null; then got=1; break; fi
done
[ -n "$got" ] || { echo "봇을 받지 못했습니다. 인터넷 연결을 확인해 주세요."; exit 1; }
cd "$DIR"
npm ci --omit=dev --no-audit --no-fund

echo "[3/3] 설정"
if ! grep -qs '^DISCORD_TOKEN=.' .env; then
  echo "디스코드 봇 토큰을 붙여넣고 엔터를 누르세요. (화면에 안 보이는 게 정상입니다)"
  read -rs token </dev/tty
  token=$(printf %s "$token" | tr -d '[:space:]')
  [ -n "$token" ] || { echo "토큰이 비어 있습니다. 다시 실행해 주세요."; exit 1; }
  (umask 077; printf 'DISCORD_TOKEN=%s\n' "$token" > .env)
fi

cat > "$PREFIX/bin/musicbot" <<'RUN'
#!/data/data/com.termux/files/usr/bin/bash
# musicbot        이 폰에서만 웹 페이지 열기
# musicbot share  친구도 열 수 있는 임시 https 주소 만들기 (켤 때마다 바뀜)
cd "$HOME/musicbot" || exit 1
tunnel=
trap '[ -n "$tunnel" ] && kill "$tunnel" 2>/dev/null; termux-wake-unlock 2>/dev/null' EXIT
trap : INT TERM
termux-wake-lock 2>/dev/null   # 화면이 꺼져도 노래가 끊기지 않게
if [ "$1" = share ]; then
  : > tunnel.log
  cloudflared tunnel --url http://localhost:8080 >tunnel.log 2>&1 &
  tunnel=$!
  echo "주소를 만드는 중..."
  for _ in $(seq 30); do
    PUBLIC_URL=$(grep -om1 'https://[a-z0-9-]*-[a-z0-9-]*\.trycloudflare\.com' tunnel.log) && break
    sleep 1
  done
  [ -n "$PUBLIC_URL" ] || { echo "주소를 만들지 못했습니다. 잠시 뒤 다시 시도해 주세요."; exit 1; }
  export PUBLIC_URL
fi
echo "끄려면 Ctrl+C"
npm start --silent
RUN
chmod +x "$PREFIX/bin/musicbot"
echo
echo "설치 끝! 이제 musicbot 을 입력하면 켜집니다."
