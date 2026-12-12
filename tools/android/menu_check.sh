#!/usr/bin/env bash
# Menu check (MenuDialog): starts the game, opens the menu with the controller shortcut (Back + Start held, sent as a
# gamepad key combination; Android 13+), then drives it with controller key events and screenshots every step:
# the first tab, d-pad moves, A chooses a row and right changes it, B leaves the row, R1 / L1 switch tabs, B closes
# without applying. Nothing is applied (Cancel / B only).
# Usage (Git Bash, from C:\ds2): ANDROID_SERIAL=<serial> [INSTALL_APK=<apk>] [DS2_AM_EXTRAS=...] tools/android/menu_check.sh <out>
set -uo pipefail
: "${ANDROID_SERIAL:?set ANDROID_SERIAL}"
OUT=${1:?out dir}; mkdir -p "$OUT"
a() { MSYS_NO_PATHCONV=1 adb "$@" </dev/null; }
PKG=com.ds2recomp.android
log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" | tee -a "$OUT/check.log"; }
for p in $PKG com.ds3recomp.android app.gamenative com.sekirorecomp.android com.ducvd89.bloodborne com.lazaer.ds3 com.lrrecomp.android com.ds3recomp.probe bb-probe; do
  [ -n "$(a shell pidof $p | tr -d '\r')" ] && { log "$p is running: not touching the device"; exit 1; }
done
a shell dumpsys power | grep -q "mWakefulness=Awake" && [ "${DS2_DEVICE_OK:-0}" != 1 ] \
  && { log "screen is on (someone may be using it): abort"; exit 1; }
finish() { a shell am force-stop $PKG; a shell input keyevent KEYCODE_SLEEP; }
trap finish EXIT
if [ -n "${INSTALL_APK:-}" ]; then a install -r "$(cygpath -m "$INSTALL_APK")" | tail -1 | tee -a "$OUT/check.log"; fi
a shell input keyevent KEYCODE_WAKEUP; a shell wm dismiss-keyguard
a shell am start -n "$PKG/.GpuDriverActivity" ${DS2_AM_EXTRAS:-} > /dev/null
sleep 40
# Only the game gets keys: a launch that stopped at the GPU driver page (boot_pending) or elsewhere ends the check.
# Any display's focus or the resumed activity (the Thor's second screen has its own launcher in focus).
top=$( (a shell dumpsys window; a shell dumpsys activity activities) | tr -d '\r' \
  | grep -E "mCurrentFocus|ResumedActivity" | grep -m1 RuntimeActivity || echo none)
echo "$top" | grep -q "RuntimeActivity" || { log "the game is not in front ($top): no keys sent"; exit 1; }
size=$(a shell wm size | tr -d '\r' | grep -o '[0-9]*x[0-9]*' | tail -1); w=${size%x*}; h=${size#*x}
[ "$w" -lt "$h" ] && { t=$w; w=$h; h=$t; }  # landscape
shot() { a exec-out screencap -p > "$OUT/$1.png"; log "shot $1"; }
key() { a shell input gamepad keyevent "$1"; sleep 0.7; }
# The menu opens with Back + Start held (Android 13+ can hold a key combination), else by touch: the Menu button's tab
# at the top centre (the first tap brings it back, the second opens the menu; a fresh install's default place).
open_menu() {
  if a shell input 2>&1 | grep -q "keycombination \[-t"; then
    a shell input gamepad keycombination -t 1600 KEYCODE_BUTTON_SELECT KEYCODE_BUTTON_START; sleep 2
  else
    a shell input tap $((w / 2)) 12; sleep 1; a shell input tap $((w / 2)) $((h * 111 / 1000)); sleep 2
  fi
}
# Bounds centre of the first view whose text is $1 (uiautomator), "x y".
at() {
  a shell uiautomator dump /sdcard/menu_ui.xml > /dev/null
  a shell cat /sdcard/menu_ui.xml | tr -d '\r' | python -I -c "
import re,sys
t=sys.stdin.read()
m=re.search(r'text=\"'+re.escape(sys.argv[1])+r'\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]', t)
print('%d %d'%((int(m[1])+int(m[3]))//2,(int(m[2])+int(m[4]))//2) if m else '')" "$1"
}
tap_text() { local p; p=$(at "$1"); [ -z "$p" ] && { log "no view '$1'"; return 1; }; a shell input tap $p; sleep 0.8; }
open_menu
shot 01_open
# Touch: a tab, a setting's arrow, a tap on a row, another tab, on the menu as it first opens (B closes it later; nothing applied). Places as fractions of the
# screen (the menu fills 96 % x 94 % of it; uiautomator cannot dump while the game draws).
tap_at() { a shell input tap $((w * $1 / 1000)) $((h * $2 / 1000)); sleep 0.9; }
tap_at 287 104; shot 18_touch_tab_image
tap_at 461 230; shot 19_touch_arrow
tap_at 175 341; shot 20_touch_row
tap_at 378 104; shot 21_touch_tab_controls
tap_at 287 104; tap_at 180 104  # back to the first tab for the controller steps
key KEYCODE_DPAD_DOWN; shot 02_down
key KEYCODE_DPAD_RIGHT; shot 03_right_column
key KEYCODE_DPAD_LEFT; key KEYCODE_DPAD_UP; key KEYCODE_DPAD_UP; shot 04_up_to_pause
key KEYCODE_DPAD_DOWN; key KEYCODE_BUTTON_A; shot 05_chosen
key KEYCODE_DPAD_RIGHT; shot 06_changed
key KEYCODE_BUTTON_B; shot 07_left_row
key KEYCODE_BUTTON_R1; shot 08_tab_image
key KEYCODE_BUTTON_R1; shot 09_tab_controls
key KEYCODE_BUTTON_R1; shot 10_tab_next
key KEYCODE_BUTTON_R1; shot 11_tab_next
key KEYCODE_BUTTON_R1; shot 12_tab_next
key KEYCODE_BUTTON_L1; shot 13_back_one
for i in 1 2 3 4 5 6 7 8 9 10 11 12; do a shell input gamepad keyevent KEYCODE_DPAD_DOWN; done; sleep 0.7; shot 14_bottom
key KEYCODE_BUTTON_B; shot 15_closed
# Start applies (nothing changed: no restart offer), the menu closes.
if a shell input 2>&1 | grep -q "keycombination \[-t"; then
  open_menu; shot 16_reopened
  key KEYCODE_BUTTON_START; sleep 1; shot 17_applied
fi
# QUIT_CHECK=1: Quit's "Exit the game?" with the controller: A opens it, B cancels it, A twice quits (the game exits).
if [ "${QUIT_CHECK:-0}" = 1 ] && a shell input 2>&1 | grep -q "keycombination \[-t"; then
  open_menu; key KEYCODE_DPAD_UP; key KEYCODE_DPAD_UP; key KEYCODE_DPAD_RIGHT; shot 30_quit_focused
  key KEYCODE_BUTTON_A; shot 31_quit_dialog
  key KEYCODE_BUTTON_B; shot 32_quit_cancelled  # Quit closed the menu before asking: back in the game
  open_menu; key KEYCODE_DPAD_UP; key KEYCODE_DPAD_UP; key KEYCODE_DPAD_RIGHT
  key KEYCODE_BUTTON_A; shot 33_quit_dialog_again
  key KEYCODE_BUTTON_A; sleep 4
  if [ -z "$(a shell pidof $PKG | tr -d '\r')" ]; then log "quit: A confirmed, the game exited"
  else log "quit: the game is still running"; shot 34_after_quit; fi
fi
a shell dumpsys window | tr -d '\r' | grep -E "mCurrentFocus" | tee -a "$OUT/check.log"
a logcat -d | tr -d '\r' | grep -E "AndroidRuntime|FATAL" | tail -5 | tee -a "$OUT/check.log"
