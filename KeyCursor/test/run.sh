#!/bin/bash
# 에뮬레이터 시험: 실제 하드웨어 키처럼 커널 입력으로 볼륨키를 누르고, 가속도 값을 바꿔 기울기를 흉내냄
set -x
mkdir -p shots
adb root; sleep 4; adb wait-for-device
adb install -r apk/*.apk
adb shell settings put global hide_error_dialogs 1; adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
adb shell svc power stayon true; adb shell settings put system screen_off_timeout 1800000
adb logcat -c
shot() { adb exec-out screencap -p > "shots/$1.png"; }
G0="0:9.776:0.813"   # 에뮬레이터 기본 자세
tilt() { adb emu sensor set acceleration "$1"; }
tilt $G0
adb shell am start -W -n com.daman.keycursor/.MainActivity; sleep 5; shot 0_app
adb shell settings put secure enabled_accessibility_services com.daman.keycursor/.KeyService
adb shell settings put secure accessibility_enabled 1; sleep 6
shot 1_app_ready
adb shell input swipe 540 2000 540 300 300; sleep 1; shot 1b_app_settings
adb shell input swipe 540 2000 540 300 300; sleep 1; shot 1c_app_settings2
adb shell input swipe 540 2000 540 300 300; sleep 1; shot 1d_app_settings3
DEV=$(timeout 8 adb shell getevent -pl 2>/dev/null | tr -d '\r' | awk '/^add device/{d=$4} /KEY_VOLUMEUP/{print d; exit}')
echo "키 장치: $DEV" | tee shots/dev.txt
# input_event 24바이트 (시간 16 + 종류 2 + 코드 2 + 값 4)를 8진수 이스케이프로
ev() { local z='\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0\0'; printf '%s\\%03o\\0\\%03o\\0\\%03o\\0\\0\\0' "$z" "$1" "$2" "$3"; }
SYN=$(ev 0 0 0)
kd() { echo "$(ev 1 $1 1)$SYN"; }
ku() { echo "$(ev 1 $1 0)$SYN"; }
UP=115; DN=114
# 누름/뗌 바이트를 파일로 만들어 폰에 올려 두고 cat으로 한 번에 써 넣음 (정확한 누름 시간)
for c in $UP $DN; do printf "$(kd $c)" > kd_$c.bin; printf "$(ku $c)" > ku_$c.bin; adb push kd_$c.bin ku_$c.bin /data/local/tmp/; done
press() { adb shell "cat /data/local/tmp/kd_$1.bin > $DEV"; }
release() { adb shell "cat /data/local/tmp/ku_$1.bin > $DEV"; }
key() {  # key <코드> <누르고 있을 초>
  adb shell "cat /data/local/tmp/kd_$1.bin > $DEV; sleep $2; cat /data/local/tmp/ku_$1.bin > $DEV"
}
adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS >/dev/null
adb shell am start -W -a android.settings.SETTINGS; sleep 4; shot 2_idle
# 오른쪽 아래로 기울임 → 커서 오른쪽
tilt "-3.2:9.2:0.8"; sleep 0.5; shot 3_moving_right; sleep 0.4; tilt $G0; sleep 0.5; shot 3b_stopped
# 위쪽을 멀리 → 커서 위로
tilt "0:8.6:4.6"; sleep 0.35; tilt $G0; sleep 0.5; shot 4_moved_up
key $UP 0.03; sleep 0.15; shot 5_click
sleep 2.5; shot 6_after_click
# 메뉴 → 첫 칸 '뒤로'
key $DN 0.03; sleep 0.5; shot 7_menu
key $UP 0.03; sleep 2; shot 8_back
# ▼ 누른 채 앞으로 기울이기 → 스크롤
press $DN; sleep 0.5
tilt "0:8.0:5.6"; sleep 0.9; shot 9_scrolling; sleep 1.2
tilt $G0; sleep 0.3
release $DN; sleep 1.5; shot 10_scrolled
# 반대로 (위로 스크롤)
press $DN; sleep 0.5
tilt "0:9.5:-2.4"; sleep 1.6; tilt $G0; sleep 0.2
release $DN; sleep 1.5; shot 11_scrolled_back
# ▲ 누른 채 기울이기 → 끌기 (알림창 끌어내리기 흉내: 화면 위쪽으로 가서)
tilt "0:8.0:5.6"; sleep 1.2; tilt $G0; sleep 0.4; shot 12_cursor_top
press $UP; sleep 0.5
tilt "0:9.5:-2.4"; sleep 0.7; shot 13_dragging; sleep 0.5; tilt $G0; sleep 0.2
release $UP; sleep 1.5; shot 14_dragged
key $DN 0.03; sleep 0.3; key $UP 0.03; sleep 1
# 스캔 방식으로 바꿔도 되는지
adb shell am start -W -n com.daman.keycursor/.MainActivity; sleep 3
adb shell dumpsys accessibility | grep -iE 'Bound|Enabled services' | head -5 > shots/acc.txt || true
adb logcat -d -b crash > shots/crash.txt || true
adb logcat -d -s KeyCursor:* | tail -150 > shots/log.txt || true
adb logcat -d | grep -iE 'AndroidRuntime|FATAL' | tail -40 > shots/sys.txt || true
adb shell dumpsys sensorservice | grep -iE 'gravity|accel' | head -8 > shots/sensors.txt || true
true
