#!/data/data/com.termux/files/usr/bin/bash
# musicbot          새 버전을 받은 뒤 켜기 (친구도 열 수 있는 임시 https 주소)
# musicbot local    웹 페이지를 이 폰에서만 열리게 켜기
# musicbot update   받기만 하기
set -o pipefail
DIR="$HOME/musicbot"
REPO=damanting0-cyber/tst
BRANCHES="claude/upbeat-goodall-0gc10v main"   # 앞의 브랜치가 없어지면(합쳐진 뒤 삭제) main을 쓴다

# GitHub의 최신 musicbot 폴더를 받는다. 실패하면 지금 있는 것은 그대로 둔다. 토큰(.env)과 노래(data/)는 건드리지 않는다.
update() {
  local stage="$DIR/.update" branch got= new tag url
  for branch in $BRANCHES; do
    url="https://codeload.github.com/$REPO/tar.gz/refs/heads/$branch"
    # 저장소가 그대로면 내려받지 않는다 (데이터 절약)
    tag=$(curl -fsSI --connect-timeout 10 --max-time 20 "$url" 2>/dev/null | tr -d '\r' | grep -i '^etag:') || tag=
    [ -n "$tag" ] && [ "$tag" = "$(cat "$DIR/.etag" 2>/dev/null)" ] && [ -d "$DIR/node_modules" ] && return 0
    rm -rf "$stage"; mkdir -p "$stage"
    if curl -fsSL --connect-timeout 10 --max-time 180 "$url" 2>/dev/null |
      tar xz -C "$stage" --strip-components=2 --wildcards '*/musicbot/*' 2>/dev/null; then got=1; break; fi
  done
  [ -n "$got" ] && [ -f "$stage/src/index.js" ] || return 1
  new=$(cd "$stage" && find . -type f | LC_ALL=C sort | xargs sha256sum | sha256sum)
  if [ "$new" != "$(cat "$DIR/.version" 2>/dev/null)" ] || [ ! -d "$DIR/node_modules" ]; then
    echo "새 버전을 설치합니다..."
    if ! cmp -s "$stage/package-lock.json" "$DIR/package-lock.json" || [ ! -d "$DIR/node_modules" ]; then
      (cd "$stage" && npm ci --omit=dev --no-audit --no-fund) || return 1
      rm -rf "$DIR/node_modules" && mv "$stage/node_modules" "$DIR/" || return 1
    fi
    rm -rf "$DIR/src" "$DIR/public" "$DIR/test"
    cp -r "$stage/." "$DIR/" || return 1
    echo "$new" > "$DIR/.version"
  fi
  echo "$tag" > "$DIR/.etag"
  rm -rf "$stage"
}

# 유튜브가 자주 바뀌므로 yt-dlp는 하루에 한 번 업데이트
update_ytdlp() {
  [ -n "$(find "$DIR/.ytdlp" -mtime -1 2>/dev/null)" ] && return
  pip install -qU "yt-dlp[default]" && touch "$DIR/.ytdlp" || echo "yt-dlp 업데이트 실패: 유튜브 링크가 안 될 수 있습니다."
}

# 브라우저의 켜기 버튼(http://127.0.0.1:8766)을 받는 서버. Termux를 열 때마다 자동으로 켜지게 한다.
ensure_launcher() {
  if ! grep -qs '# musicbot launcher' "$HOME/.bashrc"; then
    printf '%s\n' '' '# musicbot launcher' \
      'pgrep -f musicbot/launcher.js >/dev/null || nohup node "$HOME/musicbot/launcher.js" >/dev/null 2>&1 &' >> "$HOME/.bashrc"
    echo "이제 폰 브라우저에서 http://127.0.0.1:8766 을 열어 켜고 끌 수 있습니다."
  fi
  pgrep -f musicbot/launcher.js >/dev/null || nohup node "$DIR/launcher.js" >/dev/null 2>&1 &
}

run() {
  local tunnel=
  trap '[ -n "$tunnel" ] && kill "$tunnel" 2>/dev/null; termux-wake-unlock 2>/dev/null' EXIT
  trap : INT TERM
  termux-wake-lock 2>/dev/null   # 화면이 꺼져도 노래가 끊기지 않게
  if [ "$1" != local ]; then
    : > tunnel.log
    cloudflared tunnel --url http://localhost:8080 >tunnel.log 2>&1 &
    tunnel=$!
    echo "주소를 만드는 중..."
    for _ in $(seq 30); do
      PUBLIC_URL=$(grep -om1 'https://[a-z0-9-]*-[a-z0-9-]*\.trycloudflare\.com' tunnel.log) && break
      sleep 1
    done
    if [ -n "$PUBLIC_URL" ]; then
      export PUBLIC_URL
    else
      unset PUBLIC_URL
      echo "주소를 만들지 못해 이 폰에서만 열리게 켭니다. 껐다가 다시 켜면 재시도합니다."
    fi
  fi
  echo "끄려면 Ctrl+C"
  # 75는 "새 버전으로 다시 켜 달라"는 뜻. 공유 주소(터널)는 그대로 둔다.
  while :; do
    MUSICBOT_AUTO=1 node --env-file-if-exists=.env src/index.js
    [ $? = 75 ] || break
    echo "새 버전으로 다시 시작합니다..."
  done
}

main() {
  cd "$DIR" || exit 1
  if [ "$1" = update ]; then update && update_ytdlp; return; fi
  if [ -z "$MUSICBOT_CHECKED" ]; then
    echo "새 버전 확인 중..."
    update || echo "새 버전을 받지 못해 지금 버전으로 켭니다."
    update_ytdlp
    MUSICBOT_CHECKED=1 exec bash "$DIR/start.sh" "$@"   # 새로 받은 스크립트로 이어서 실행
  fi
  unset MUSICBOT_CHECKED
  ensure_launcher
  run "$@"
}

# 실행 중에 이 파일이 바뀌어도 안전하도록 한 줄에서 끝낸다
main "$@"; exit
