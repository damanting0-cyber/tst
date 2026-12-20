#!/bin/bash
# 에뮬레이터 시험: 실제 하드웨어 키처럼 커널 입력(sendevent)으로 볼륨키를 눌러 봄
set -x
mkdir -p shots
adb root; sleep 4; adb wait-for-device
adb install -r apk/*.apk
adb shell svc power stayon true; adb shell settings put system screen_off_timeout 1800000
adb logcat -c
shot() { adb exec-out screencap -p > "shots/$1.png"; }
adb shell am start -W -n com.daman.keycursor/.MainActivity; sleep 5; shot 0_app
adb shell settings put secure enabled_accessibility_services com.daman.keycursor/.KeyService
adb shell settings put secure accessibility_enabled 1; sleep 6
shot 1_app_ready
DEV=$(timeout 8 adb shell getevent -pl 2>/dev/null | tr -d '\r' | awk '/^add device/{d=$4} /KEY_VOLUMEUP/{print d; exit}')
echo "키 장치: $DEV" | tee shots/dev.txt
key() {  # key <코드> <누르고 있을 초>
  adb shell "sendevent $DEV 1 $1 1; sendevent $DEV 0 0 0; sleep $2; sendevent $DEV 1 $1 0; sendevent $DEV 0 0 0"
}
UP=115; DN=114
# 설정 앱 목록에서 시험 (스크롤·클릭 결과가 눈에 보이게)
adb shell am start -W -a android.settings.SETTINGS; sleep 4; shot 2_idle
key $UP 0.05; sleep 1.0; shot 3_sweep_x
key $DN 0.05; sleep 0.5; shot 3b_reversed
key $UP 0.05; sleep 1.2; shot 4_sweep_y
key $UP 0.05; sleep 0.15; shot 5_tap
sleep 2.5; shot 6_after_tap
key $UP 0.9; sleep 2; shot 6b_back_long
key $DN 0.05; sleep 0.6; shot 7_menu
key $UP 0.05; sleep 1.2; shot 7b_scrolled
key $DN 0.05; sleep 0.4; key $DN 0.05; sleep 0.4; shot 7c_menu_back
key $DN 0.9; sleep 1; shot 8_menu_closed
# 두 키 같이 → 일시정지
adb shell "sendevent $DEV 1 $UP 1; sendevent $DEV 0 0 0; sendevent $DEV 1 $DN 1; sendevent $DEV 0 0 0; sleep 0.2; sendevent $DEV 1 $UP 0; sendevent $DEV 1 $DN 0; sendevent $DEV 0 0 0"
sleep 1; shot 9_paused
key $UP 0.05; sleep 1.5; shot 9b_paused_volume
adb shell "sendevent $DEV 1 $UP 1; sendevent $DEV 0 0 0; sendevent $DEV 1 $DN 1; sendevent $DEV 0 0 0; sleep 0.2; sendevent $DEV 1 $UP 0; sendevent $DEV 1 $DN 0; sendevent $DEV 0 0 0"
sleep 1; shot 9c_resumed
key $DN 0.9; sleep 3; shot 10_home_long
adb shell dumpsys activity activities | grep -iE 'topResumedActivity|ResumedActivity' | head -3 > shots/top.txt || true
adb shell dumpsys accessibility | grep -iE 'Bound|Enabled services' | head -5 > shots/acc.txt || true
adb logcat -d -b crash > shots/crash.txt || true
adb logcat -d -s KeyCursor:* | tail -150 > shots/log.txt || true
adb logcat -d | grep -iE 'AndroidRuntime|FATAL' | tail -40 > shots/sys.txt || true
true
