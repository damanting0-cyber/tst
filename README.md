# Uper

유튜브(모바일 웹)에서 영상을 꾹 누르면 섬네일 위에 팝업이 뜨는 유저스크립트입니다.

- **링크 복사** — 영상 주소를 클립보드에 복사
- **팁** — 영상을 팁 유리통에 담기
- **팁 유리통** — 오른쪽 아래 버튼. 담을수록 빨간색이 차오르고, 누르면 바텀시트로 목록이 열림
  - 왼쪽으로 스와이프하면 삭제, 스낵바에서 실행 취소
  - 손잡이를 아래로 끌거나 바깥을 누르면 닫힘
- 유튜브 다크/라이트 테마를 자동으로 따라감

## 설치

Tampermonkey에서 아래 주소를 열면 설치됩니다. 이후 새 버전은 자동으로 업데이트됩니다.

https://raw.githubusercontent.com/damanting0-cyber/tst/main/Uper.user.js

## 업데이트하는 법

`Uper.user.js`를 고친 뒤 맨 위의 `@version` 숫자를 올려서 커밋하면 됩니다. Tampermonkey는 버전이 올라갔을 때만 새로 받아요.

## Termux로 보내기 (음악 저장)

영상 페이지의 다운로드 버튼이나 꾹 누르기 팝업의 **Termux**를 누르면, 공유창 없이 바로 Termux의 `~/bin/termux-url-opener`가 실행됩니다.
이를 위해 Termux에서 작은 서버(`termux/uper-server.py`, 휴대폰 안에서만 접속 가능)가 돌고 있어야 해요.

Termux에서 한 번만 실행:

```
curl -sL https://raw.githubusercontent.com/damanting0-cyber/tst/main/termux/setup.sh | bash
```

- 이후 Termux를 열 때마다 서버가 꺼져 있으면 자동으로 켜집니다.
- 서버가 꺼져 있으면 Uper는 공유창 → 링크 복사 순으로 대신 동작합니다.
- M4A는 받기 전에 제목·가수를 정할 수 있고, 받은 뒤에도 유리병 → 설정 → 다운로드 기록의 연필 버튼으로 바꿀 수 있습니다 (파일 이름도 '가수 - 제목'으로 바뀜).
- 받는 동안 버튼 위에 진행률 카드가 뜹니다 (MP3 변환·MP4 합치기 단계 포함).
- 기록은 `~/uper-server.log`에 남습니다.


## 바로 번역 (웹앱)

입력하는 동안 Google 번역으로 바로 번역하고, 다음 단어 후보를 칩으로 보여 주는 번역 페이지입니다.

https://damanting0-cyber.github.io/tst/translate/

- 키 없이 바로 쓸 수 있어요 (Google 번역 웹 방식, 비공식). 설정(⚙️)에 Google Cloud Translation API 키를 넣으면 공식 API로 바뀝니다. 키는 그 기기 브라우저에만 저장돼요.
- 단어 후보는 번역한 문장으로 기기 안에서 학습해서, 쓸수록 정확해집니다.
- 읽어주기·말로 입력은 브라우저 기능을 씁니다 (Android Chrome 지원).

## 내 재산 변화 (웹앱)

날짜별로 재산을 기록하고, 주·월·전체 추이를 그래프와 달력으로 보여 주는 페이지입니다.

https://damanting0-cyber.github.io/tst/asset/

- 아이폰 사파리에서 열고 공유 → '홈 화면에 추가'를 누르면 앱처럼 전체 화면으로 열려요.
- 한 번 열어 두면 인터넷이 없어도 열려요 (서비스 워커 `asset/sw.js`).
- 기록은 그 기기 브라우저에만 저장돼요. 다른 기기나 다른 주소로 옮길 때는 '백업 복사' → '백업 복원'을 쓰면 됩니다.

## Tunebox (YouTube 음악 플레이어)

YouTube 영상을 음악 플레이어처럼 재생하는 웹앱입니다. → [`tunebox/`](tunebox/)

https://damanting0-cyber.github.io/tst/tunebox/

## 루미 페이스 트래킹 (웹앱)

카메라로 내 표정과 고개 움직임을 읽어서 버츄얼 캐릭터 '루미'가 따라 하는 페이지입니다.

https://damanting0-cyber.github.io/tst/vtuber/

- 눈 깜빡임·윙크, 눈동자, 입 벌림·미소·오므림, 눈썹, 고개 좌우·상하·기울기를 따라 해요.
- 얼굴 인식은 MediaPipe Face Landmarker로 기기 안에서만 처리하고, 영상은 어디에도 전송되지 않아요.
- 카메라를 켜고 정면을 본 상태에서 '정면 맞추기'를 누르면 고개 움직임이 더 정확해져요.

## 둘이서 오목 (웹게임)

친구와 둘이 폰으로 하는 온라인 오목 + 채팅. 한 명이 방을 만들고 **링크 복사**로 보내면 친구가 바로 들어옵니다.

https://damanting0-cyber.github.io/tst/omok/

## 순발력 대결 (웹게임)

친구와 둘이 하는 반응속도 배틀. 신호 반응 · 5초 연타 · 다른 하나 찾기 · 1→9 순서 중 라운드마다 바뀌고 먼저 3점이면 승리. 방 목록·채팅·전적 포함.

https://damanting0-cyber.github.io/tst/reflex/

## 땡끝 (웹게임)

화투로 하는 1:1 칩 베팅 게임(놀이용 칩). 방 만들 때 모드 선택:
- **두 장**: 섯다식 족보(38광땡·땡·알리…끗, 암행어사·땡잡이·구사)
- **한 장**: 인디언식 — 내 카드는 못 보고 상대 카드만 보며 베팅, 끝나면 공개

https://damanting0-cyber.github.io/tst/ddaeng/

## 끝말잇기 (웹게임)

끄투 공개 단어 DB(약 34만 8천 단어) 기반 1:1 끝말잇기. 두음법칙 허용, 한방 단어 금지, 한 턴 12초, 먼저 3점.

https://damanting0-cyber.github.io/tst/wordchain/

## 내 핑 · 인터넷 속도 (웹앱)

들어가면 브롤스타즈 예상 핑과 다운로드·업로드 속도를 바로 재 주는 페이지입니다.

https://damanting0-cyber.github.io/tst/ping/

- 핑은 게임 서버에 직접 잰 값이 아니라, 아시아·오세아니아 AWS 리전(도쿄·홍콩·싱가포르·뭄바이·시드니)까지의 왕복 시간으로 추정합니다. 한국이 속한 동아시아의 대회 서버는 도쿄입니다.
- 속도는 Cloudflare 측정 서버(`speed.cloudflare.com`)를 쓰며, 한 번에 데이터를 최대 약 80MB 씁니다.

## 민들레 (웹 애니메이션)

하늘·씨앗·민들레·캐릭터 4겹 레이어가 둥실거리는 페이지입니다. 오른쪽 아래 설정 버튼에서 속도·패럴랙스·화면 비율을 바꿀 수 있어요.

https://damanting0-cyber.github.io/tst/dandelion/
