# Tunebox

YouTube 영상을 음악 플레이어처럼 재생하는 웹앱. 빌드 과정 없는 정적 사이트(`index.html` 하나)입니다.

- YouTube 링크(영상·쇼츠·재생목록)를 붙여넣어 플레이리스트에 추가
- 셔플, 반복, 탐색, 볼륨, 드래그로 순서 변경
- 키보드: Space 재생/정지 · ←/→ 5초 이동 · ↑/↓ 볼륨 · N/P 다음/이전
- 플레이리스트는 브라우저 localStorage에 저장

## 로컬 실행

```bash
python3 -m http.server 8000
```
http://localhost:8000 접속 (`file://`로 열면 YouTube 플레이어가 오류를 낼 수 있음)

## 배포

저장소의 GitHub Pages가 `main` 브랜치 루트에서 배포되면 `https://damanting0-cyber.github.io/tst/tunebox/` 에서 열립니다.
