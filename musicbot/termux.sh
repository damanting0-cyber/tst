#!/data/data/com.termux/files/usr/bin/bash
# 노래 봇을 안드로이드 Termux에 설치. 한 번만 실행하면 이후에는 켤 때마다 알아서 업데이트한다.
set -eo pipefail
DIR="$HOME/musicbot"
RAW=https://raw.githubusercontent.com/damanting0-cyber/tst/claude/upbeat-goodall-0gc10v/musicbot

echo "[1/3] 필요한 프로그램 설치"
command -v ffmpeg >/dev/null || pkg install -y ffmpeg
command -v node >/dev/null || pkg install -y nodejs
command -v python >/dev/null || pkg install -y python
command -v cloudflared >/dev/null || pkg install -y cloudflared || echo "cloudflared 설치 실패: 친구에게 줄 주소는 못 만듭니다."
if ! node -e 'const [a,b]=process.versions.node.split(".");process.exit(a>22||a==22&&b>=12?0:1)'; then
  echo "Node.js가 오래됐습니다. 'pkg upgrade'를 실행한 뒤 다시 시도해 주세요."; exit 1
fi

echo "[2/3] 봇 받기"
mkdir -p "$DIR"
curl -fsSL -o "$DIR/start.sh" "$RAW/start.sh"
bash "$DIR/start.sh" update || { echo "봇을 받지 못했습니다. 인터넷 연결을 확인해 주세요."; exit 1; }

echo "[3/3] 설정"
cd "$DIR"
if ! grep -qs '^DISCORD_TOKEN=.' .env; then
  echo "디스코드 봇 토큰을 붙여넣고 엔터를 누르세요. (화면에 안 보이는 게 정상입니다)"
  read -rs token </dev/tty
  token=$(printf %s "$token" | tr -d '[:space:]')
  [ -n "$token" ] || { echo "토큰이 비어 있습니다. 다시 실행해 주세요."; exit 1; }
  (umask 077; printf 'DISCORD_TOKEN=%s\n' "$token" > .env)
fi
printf '#!/data/data/com.termux/files/usr/bin/bash\nexec bash "$HOME/musicbot/start.sh" "$@"\n' > "$PREFIX/bin/musicbot"
chmod +x "$PREFIX/bin/musicbot"
if ! grep -qs '# musicbot launcher' "$HOME/.bashrc"; then
  printf '%s\n' '' '# musicbot launcher' \
    'pgrep -f musicbot/launcher.js >/dev/null || nohup node "$HOME/musicbot/launcher.js" >/dev/null 2>&1 &' >> "$HOME/.bashrc"
fi
pgrep -f musicbot/launcher.js >/dev/null || nohup node "$DIR/launcher.js" >/dev/null 2>&1 &
echo "폰 브라우저에서 http://127.0.0.1:8766 을 열면 버튼으로 켤 수 있습니다."
echo
echo "설치 끝! 이제 musicbot 을 입력하면 켜집니다. 업데이트는 켤 때마다 자동입니다."
