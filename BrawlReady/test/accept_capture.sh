#!/bin/sh
# 테스트용: 화면 공유 허용 창에서 '전체 화면' 선택 후 시작 버튼을 눌러 줌 (에뮬레이터 전용)
for i in 1 2 3 4 5 6; do
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null 2>&1
  for label in "Share screen" "Start now" "Start recording" "Start" "Share" "Entire screen" "A single app"; do
    b=$(grep -o "text=\"$label\"[^>]*bounds=\"\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]\"" /tmp/ui.xml | head -1 | grep -o '\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]')
    if [ -n "$b" ]; then
      set -- $(echo "$b" | tr '[],' '   ')
      x=$(( ($1 + $3) / 2 )); y=$(( ($2 + $4) / 2 ))
      echo "tap $label at $x,$y"
      adb shell input tap $x $y
      sleep 1.5
      break
    fi
  done
  grep -q "MediaProjection\|Start recording\|Share your screen\|start recording\|Start sharing" /tmp/ui.xml || { grep -q "brawlstars\|FakeGame" /tmp/ui.xml && break; }
done
grep -o 'text="[^"]*"[^>]*bounds="[^"]*"' /tmp/ui.xml | grep -v 'text=""' | head -20
