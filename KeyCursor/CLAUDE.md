# 키커서 (KeyCursor) — 인수인계

사용자: 한국어로 답할 것 (진행 메시지·요약 모두). PC 사용은 최소화하고 싶어함 → 빌드·시험은 GitHub Actions로.

## 무엇
Galaxy Z Flip 5의 **펼친 화면(내부) 터치가 완전히 고장**. 커버 화면 터치는 정상.
→ 커버 화면에서 설치·설정만 하고, 폰을 펴면 **볼륨키 + 기울기**로 펼친 화면을 조작하는 안드로이드 앱.
- 펴짐 판단: 기본 디스플레이가 켜져 있고 세로/가로 비율 > 1.4 (커버는 거의 정사각형)
- 접으면 꺼짐 → 볼륨키 원래대로
- 작동 중엔 오버레이로 화면 가장자리(베젤)에 흐르는 그라데이션

## 조작 (기본: 기울기 방식)
- 기울이면 커서가 굴러감 (각도 기반, 데드존 ~2.5°, 작게 = 정밀)
- ▲(볼륨 위) = 마우스 버튼: 짧게 클릭 / 누른 채 기울이기 끌기 / 가만히 누르기 = 길게 누르기
- ▼ 누른 채 기울이기 = 스크롤 (앞으로 기울이면 아래 내용), ▼ 짧게 = 메뉴 (첫 칸 '뒤로')
- 메뉴에서 ▲▼ 동시 = 메뉴만 닫기 (길게 눌러 닫기도 유지). 전원 키는 접근성에 전달되지 않아 못 씀
- ▲▼ 동시 = 기울기 기준 다시 잡기 + 커서 가운데 (스캔 방식에선 일시정지/재개). 일시정지는 메뉴에서, 풀 때는 ▲▼ 동시 (일시정지 중엔 볼륨키 통과)
- 스캔 방식(세로선→가로선)도 설정에서 선택 가능

## 구조
- `core/` Rust 두뇌 (`engine.rs`: 키·기울기 → 커서/동작 계산, 상태기계. `anim.rs`: 그리기용 애니메이션(ease-out)·다시 그릴지 결정·/proc 에서 CPU/메모리 측정, `lib.rs`: JNI). `cargo test --release` 로 단위 시험 20개
- `app/src/main/java/com/daman/keycursor/`
  - `KeyService.kt` 접근성 서비스: 볼륨키 가로채기(onKeyEvent), 오버레이, Choreographer 루프, 동작 실행
  - `Input.kt` `TiltSensor`(중력 센서, 화면 회전 반영) / `TouchStream`(continueStroke로 끌기·스크롤을 이어지는 한 번의 터치로)
  - `Drawer.kt` 그라데이션·커서·선·메뉴·안내 그리기 (오버레이·미리보기·연습 공용)
  - `Views.kt` 앱 화면 미리보기(실제 화면 축소판 자동 시연) / 연습 화면(과녁)
  - `MainActivity.kt` 커버 화면용 설정 화면, `Core.kt` JNI 래퍼·프레임 해석, `Prefs.kt` 설정
- 화면 흐름: `Core.tick`(JNI, 배열 재사용) → `Core.animate`(Rust가 메뉴 열림·선택 이동·테두리 색/밝기·안내 전환 값과 '이번에 그릴지' 결정) → `Drawer.draw(…, AnimState)`. 안내(위쪽 [키]동작 칩)·자원 표시(CPU·RAM·fps)는 화면 위, 메뉴 열면 뒤 화면 블러(API 31+)
- Rust ↔ 코틀린 약속: `encode()` 배열 레이아웃, 메뉴 순서(`MENU`)가 양쪽에서 같아야 함

## 꼭 알아야 할 함정 (이미 해결함)
- 설치 확인 창 버튼이 커서로 안 눌림(실기기 보고) → `isAccessibilityTool="true"` + 설치/권한/설정 창에선 노드 `ACTION_CLICK` (**실기기 재확인 필요**). Flip 5 커버 화면은 기본으로 일반 앱을 못 엶(MultiStar 필요)
- `continueStroke` 이어 붙이기는 앞 조각 끝점과 다음 시작점이 **정확히 같아야** 함 → 좌표를 정수로 반올림
- **길이 0 조각은 탭으로 처리돼 이어 붙이기 거부** → 가만히 있을 땐 1px 왕복 경로
- 중력 성분 차이로 기울기를 재면 세워 들 때 위아래가 둔함 → 각도(atan2)로 계산
- 일시정지 중 볼륨키 누름을 흘려보냈으면 뗌도 흘려보내야 함 (`passed` 플래그)
- `adb input keyevent`는 접근성 키 필터를 안 거침 → 시험은 /dev/input 에 직접 이벤트 쓰기

## 빌드·배포·시험
- 브랜치 `keycursor`에 푸시하면 `.github/workflows/keycursor.yml` 실행
  - build: Rust 시험 → cargo-ndk(arm64 + x86_64) → APK → 릴리스 `keycursor-latest`
  - test: 에뮬레이터(API 34, pixel_6)에서 `test/run.sh` (실제 키 경로 + `adb emu sensor`로 기울기) → 스크린샷·로그를 릴리스 `keycursor-test`에
- 설치 주소: https://github.com/damanting0-cyber/tst/releases/download/keycursor-latest/KeyCursor.apk
- 서명 키 `app/keycursor.jks` 고정 (덮어 설치용, 개인용)
- 로컬 확인: `ANDROID_HOME` 있으면 `gradle :app:assembleRelease` (Rust .so 없이도 컴파일 확인 가능)

- 메뉴(19칸, Rust `MENU`와 코틀린 `Core.MENU` 순서 같아야 함)에 전원+볼륨 조합 대응 항목: 스크린샷(=전원+볼륨↓), 전원 메뉴, 화면 잠금, 빠른 설정. 전원 키 자체는 접근성으로 못 가로채서 전역 동작으로 대신함
- 음성 명령(`Voice.kt`): 메뉴 ‘음성 명령’ → SpeechRecognizer(ko-KR) → 낱말을 말한 순서대로 이어서 실행("홈 스크린샷"). 마이크 권한은 앱 화면 버튼으로 허용
- 기울기 기준 맞추기: 낡은 중력값 버리고 0.35초 가만히 둔 뒤 새 값으로 한 번에 잡음

- 핫스팟(`Hotspot.kt`): 일반 앱은 테더링을 직접 못 켬 → 접근성으로 빠른 설정을 열어 ‘핫스팟’ 버튼을 클릭(`canRetrieveWindowContent=true`). 메뉴 항목 + 상시 알림 버튼 + 빠른 설정 타일. **실기기(특히 커버 화면)에서 미확인**

## 자동 업데이트
- `Updater.kt`: 앱을 열 때 릴리스 `keycursor-latest` 설명의 `build=N`(워크플로가 기록)이 현재 versionCode(=Actions 실행 번호)보다 크면 APK를 받아 PackageInstaller로 설치(안드로이드 12+는 확인 창 없이 조용히 될 수도). ‘이 앱에서 설치’ 권한을 한 번 허용해야 함. **이 기능이 들어간 첫 빌드는 직접 설치 필요**

## 상태
- 2026-12 디자인 개편(마젠타 테두리, 얇은 베젤, 안내 위쪽 칩, 메뉴 전환 애니메이션, 자원 표시): **코틀린은 로컬에서 컴파일 못 해봄(SDK 없음) → Actions 빌드 결과 확인 필요**
- 에뮬레이터에서 클릭·뒤로·메뉴·스크롤·끌기(알림창 끌어내리기)·일시정지·홈 확인
- **실제 Z Flip 5에서는 아직 미확인** — 펴짐 감지, 기울기 감도·방향, 끌기/스크롤 느낌을 사용자 피드백으로 다듬을 차례
