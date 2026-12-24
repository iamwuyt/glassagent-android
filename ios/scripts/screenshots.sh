#!/bin/bash
# Chụp từng màn hình với dữ liệu mẫu (App/Demo.swift) và in ảnh JPEG nhỏ (base64) vào log CI để xem không cần tải tệp.
set -e
app=$1
# Chỉ chụp vài màn hình: truyền tên ở tham số thứ hai, để trống là chụp hết.
names=${2:-empty suggest faces lan intro tour tour-send chat local shortcut image-empty image code talk video agent device device-empty assistant sound files history quota key offline liquid dark splash minibar minibar-ask minibar-red minibar-pill minibar-orb live settings settings-keys settings-link settings-empty settings-look settings-log settings-access settings-assistant settings-mcp ask-tool bug bug-done ask confirm habits guide guide-safety guide-lumi glass calm-clock calm-breathe}
# PART=1/3 thì chụp các màn hình thứ 1, 4, 7..., PART=2/3 thì chụp thứ 2, 5, 8...
part=${PART:-1/1}
names=$(echo $names | tr ' ' '\n' | awk -v p="${part%/*}" -v n="${part#*/}" '(NR - 1) % n == p - 1')
xcrun simctl boot "iPhone 17" || true
xcrun simctl bootstatus "iPhone 17" -b >/dev/null
xcrun simctl status_bar booted override --time 9:41 --batteryState charged --batteryLevel 100 || true
xcrun simctl install booted "$app"
mkdir -p shots
ready="$(xcrun simctl get_app_container booted com.glassagent.ios data)/tmp/demo-ready"
for name in $names; do
  xcrun simctl terminate booted com.glassagent.ios 2>/dev/null || true
  rm -f "$ready"
  xcrun simctl launch booted com.glassagent.ios -demo "$name" >/dev/null
  for _ in $(seq 150); do [ -e "$ready" ] && break; sleep 1; done
  # Khung web và ảnh lớn cần thêm thời gian trên máy CI chậm.
  case $name in image|code) sleep 20 ;; *) sleep 4 ;; esac
  for _ in 1 2 3 4 5 6; do
    xcrun simctl io booted screenshot "shots/$name.png" >/dev/null 2>&1
    sips -Z 1000 -s format jpeg -s formatOptions 60 "shots/$name.png" --out "shots/$name.jpg" >/dev/null
    # Ảnh nén dưới 12 KB là màn hình còn trắng: máy CI chưa vẽ xong khung hình đầu, chờ rồi chụp lại.
    [ "$(wc -c < "shots/$name.jpg")" -ge 12000 ] && break
    sleep 10
  done
  # App bị sập thì không còn trong danh sách tiến trình.
  xcrun simctl spawn booted launchctl list | grep -q com.glassagent.ios || { echo "::error::App sập ở màn hình $name"; exit 1; }
  echo "SHOT_BEGIN $name"
  base64 -i "shots/$name.jpg" | fold -w 4000
  echo "SHOT_END $name"
done
