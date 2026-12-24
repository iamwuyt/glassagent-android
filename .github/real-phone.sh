#!/usr/bin/env bash
# Chay RealPhoneTest tren may ao dang mo, roi in anh man hinh ra nhat ky (tai anh dinh kem cua CI khong phai luc nao cung duoc).
set -u
APP=com.glassagent.android
adb install -r -g app/build/outputs/apk/debug/app-debug.apk
adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w -r "$APP.test/androidx.test.runner.AndroidJUnitRunner" | tee /tmp/run.txt | grep -v "^INSTRUMENTATION_STATUS: \(class\|current\|id\|numtests\)"
echo "---- Loi cua app"
adb logcat -d -b crash | tail -40
adb logcat -d | grep -i -A4 "untrusted touch\|ANR in" | tail -40
for f in $(adb shell ls "/sdcard/Android/data/$APP/files/" | tr -d '\r' | grep jpg); do
  echo "SHOT_BEGIN $f"
  adb exec-out cat "/sdcard/Android/data/$APP/files/$f" | base64 -w 0
  echo
  echo "SHOT_END"
done
grep -q "^OK (" /tmp/run.txt
