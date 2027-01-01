# 노래 봇

웹 페이지에 올린 노래 파일을 디스코드 음성 채널에서 재생하는 봇입니다. 봇과 웹 페이지가 한 프로그램으로 돌아갑니다.

1. 음성 채널에 들어가서 `/노래`를 입력하면 봇이 들어오고, 나만 쓰는 웹 링크를 줍니다.
2. 링크에서 노래 파일을 올리면 바로 재생됩니다. 재생 중이면 목록에 쌓입니다.

| 명령 | 하는 일 |
|---|---|
| `/노래` | 봇을 내 음성 채널로 부르고 웹 링크 받기 |
| `/세팅` | 노래 전용 채널과 버튼 조작판 만들기 (채널 관리 권한 필요) |
| `/검색` | 유튜브에서 찾아 골라 담기 (링크도 가능) |
| `/다음` | 다음 노래 |
| `/나가기` | 재생을 멈추고 봇 내보내기 |

일시정지, 위치 이동, 음량, 반복, 섞기, 순서 바꾸기, 삭제는 웹에서 합니다. mp3, m4a, flac, wav, ogg 등 대부분의 오디오 파일을 쓸 수 있습니다.

유튜브는 검색어로 찾아 담거나 링크를 붙여넣어도 됩니다. `yt-dlp`로 소리만 받아 목록에 넣습니다. 유튜브가 바뀌어 안 받아지면 `yt-dlp`를 업데이트하세요(Termux는 자동, Docker는 `docker compose build --no-cache` 뒤 `docker compose up -d`). 유튜브 약관은 허락 없는 다운로드를 금지하므로, 받을 권리가 있는 영상에만 쓰고 공개 봇으로 운영하지 마세요.

## 1. 디스코드에서 봇 만들기

1. [디스코드 개발자 포털](https://discord.com/developers/applications)에서 **New Application**을 누릅니다.
2. 왼쪽 **Bot** → **Reset Token**으로 토큰을 받아 둡니다. 토큰은 비밀번호와 같으니 남에게 보여 주거나 커밋하지 마세요.
3. 봇을 실행하면 콘솔에 초대 링크가 나옵니다. 그 링크로 내 디스코드 서버에 초대합니다.

특별 권한(Privileged Intents)은 켜지 않아도 됩니다.

## 2. 서버에서 실행하기

이 폴더(`musicbot/`)에서 설정 파일을 만들고 `DISCORD_TOKEN`과 `PUBLIC_URL`을 채웁니다.

```
cp .env.example .env
```

`PUBLIC_URL`은 사람들이 브라우저로 접속할 주소입니다(예: `http://서버IP:8080`, `https://music.example.com`).

**Docker로 실행** (항상 켜 두기 좋음)

```
docker compose up -d --build
docker compose logs -f
```

**직접 실행** (Node.js 22.12 이상과 ffmpeg 필요, 유튜브 링크는 yt-dlp도 필요)

```
npm install
npm start
```

**안드로이드폰에서 실행** (서버가 없을 때)

[F-Droid의 Termux](https://f-droid.org/packages/com.termux/)에 아래 줄을 붙여넣으면 설치하고 토큰을 물어봅니다. 한 번만 하면 되고, 이후에는 `musicbot`을 켤 때마다 자동으로 업데이트됩니다.

```
curl -fsSL https://raw.githubusercontent.com/damanting0-cyber/tst/claude/upbeat-goodall-0gc10v/musicbot/termux.sh | bash
```

- `musicbot`: 친구도 열 수 있는 임시 주소로 켜기(Cloudflare 터널). 주소는 켤 때마다 바뀝니다.
- `musicbot local`: 웹 링크가 그 폰에서만 열리게 켜기.
- 폰과 Termux가 켜져 있는 동안만 작동합니다. 안드로이드 설정에서 Termux의 배터리 사용을 '제한 없음'으로 두세요.

**브라우저에서 켜고 끄기**: 봇이 있는 폰에서 http://127.0.0.1:8766 을 엽니다. Termux 앱이 뒤에 떠 있어야 합니다.

**잠깐 돌려 보기** (윈도우, 우분투): [서버컴-임시실행.md](서버컴-임시실행.md)

## 서버 고를 때

- 항상 켜져 있고, 디스크가 유지되고, 밖으로 나가는 UDP가 되는 서버가 필요합니다. 보통의 VPS면 됩니다. GitHub Pages나 서버리스에서는 돌아가지 않습니다.
- 방화벽에서 `PORT`(기본 8080, TCP)를 열어 주세요.
- 인터넷에 공개한다면 Caddy나 nginx를 앞에 두고 HTTPS를 쓰는 것이 안전합니다. nginx는 `client_max_body_size`를 `MAX_FILE_MB`보다 크게 잡아야 합니다.

## 알아 둘 점

- 링크에는 접속 권한이 들어 있습니다. 7일 뒤 만료되고, 디스코드 서버에서 나간 사람은 쓸 수 없습니다. 링크를 모두 무효로 만들려면 `data/secret`을 지우고 다시 시작하세요.
- 링크가 있는 사람은 누구나 그 디스코드 서버의 목록을 조작하고 지울 수 있습니다.
- 노래와 목록은 `data/`에 저장되어 다시 시작해도 남습니다.
- 음성 채널에 사람이 없으면 3분 뒤 나갑니다.

## 테스트

```
npm test
```
