# KakaoRust (카톡 Rust)

실제 카카오톡 계정으로 접속하는 **비공식** 안드로이드 클라이언트 실험.
코어는 Rust(`core/`), 화면은 Kotlin(`app/`). 프로토콜 구현은 [KiwiTalk](https://github.com/KiwiTalk/KiwiTalk)의 `talk-loco-client` 크레이트를 사용.

> 카카오가 만들거나 허가한 앱이 아니며, 이용약관 위반으로 계정이 제한될 수 있음. PC 카톡과 같은 자리로 접속하므로 PC 카톡이 로그아웃됨.

## 받기
`kakaorust` 브랜치에 푸시하면 GitHub Actions가 빌드해서 릴리스 `kakaorust-latest`에 `KakaoRust.apk`를 올림.

## 1단계 (지금)
- 이메일/비밀번호 로그인 → 기기 인증 → 채팅방 목록 불러오기까지 되는지 확인
- 서버 응답 원문을 화면에 그대로 보여줌 (토큰은 가림)
