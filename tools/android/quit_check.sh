#!/usr/bin/env bash
# Quit everywhere check (DS3 port's tools/device/quit_check.sh, for DS2): starts the game, removes its task as a swipe
# in Recents does (am stack remove), then the app process must be gone within 8 s. Reports the leftover process's CPU
# when it is not.
# Usage (Git Bash, from C:\ds2): ANDROID_SERIAL=<serial> [INSTALL_APK=<apk>] tools/android/quit_check.sh <out dir>
# Same guard as build_android.sh (no game app running, screen asleep); ends with force-stop + sleep.
set -uo pipefail
: "${ANDROID_SERIAL:?set ANDROID_SERIAL}"
OUT=${1:?out dir}; mkdir -p "$OUT"
ADB=${ADB:-adb}
a() { MSYS_NO_PATHCONV=1 "$ADB" "$@" </dev/null; }
PKG=com.ds2recomp.android
OTHERS="com.ds3recomp.android app.gamenative com.sekirorecomp.android com.ducvd89.bloodborne com.lazaer.ds3 com.lrrecomp.android com.ds3recomp.probe bb-probe"
log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" | tee -a "$OUT/check.log"; }
for p in $PKG $OTHERS; do
  [ -n "$(a shell pidof $p | tr -d '\r')" ] && { log "$p is running: not touching the device"; exit 1; }
done
a shell dumpsys power | grep -q "mWakefulness=Awake" && [ "${DS2_DEVICE_OK:-0}" != 1 ] \
  && { log "screen is on (someone may be using it): abort"; exit 1; }
finish() { a shell am force-stop $PKG; a shell input keyevent KEYCODE_SLEEP; }
trap finish EXIT
if [ -n "${INSTALL_APK:-}" ]; then
  log "install $INSTALL_APK"
  a install -r "$(cygpath -m "$INSTALL_APK")" | tail -1 | tee -a "$OUT/check.log"
fi
a logcat -c
a shell input keyevent KEYCODE_WAKEUP; a shell wm dismiss-keyguard
a shell am start -n "$PKG/.GpuDriverActivity" ${DS2_AM_EXTRAS:-} > /dev/null
sleep 45
pid=$(a shell pidof $PKG | tr -d '\r')
log "running: pid '$pid', $(a shell top -b -n 1 -p "$pid" | tr -d '\r' | tail -1 | awk '{print "cpu " $9 "%"}')"
a exec-out screencap -p > "$OUT/running.png"
task=$(a shell am stack list | tr -d '\r' | grep "$PKG" | grep -o "taskId=[0-9]*" | head -1 | cut -d= -f2)
log "task '$task': am stack remove (as a swipe in Recents)"
[ -n "$task" ] && a shell am stack remove "$task"
sleep 8
left=$(a shell pidof $PKG | tr -d '\r')
if [ -z "$left" ]; then
  log "PASS: no $PKG process 8 s after the swipe"
else
  sleep 2
  log "FAIL: pid '$left' still alive 8 s after the swipe; $(a shell top -b -n 1 -p "$left" | tr -d '\r' | tail -1 | awk '{print "cpu " $9 "%, state " $8}')"
  a shell "cat /proc/$left/status" | tr -d '\r' | grep -E "^(State|Threads|VmRSS)" | tee -a "$OUT/check.log"
fi
a logcat -d | tr -d '\r' | grep -E "ds2recomp: quit|SDLActivity: onDestroy|Killing $pid|$PKG.*died" | tail -8 | tee -a "$OUT/check.log"
