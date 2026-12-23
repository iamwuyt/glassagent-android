#!/bin/bash
# Tải xcodegen dựng sẵn (đúng bản, đúng mã băm). Trên máy Intel, brew phải tự dựng từ mã nguồn, mất khoảng 10 phút.
set -euo pipefail
dir=$(mktemp -d)
curl -fsSL --retry 3 -o "$dir/xcodegen.zip" https://github.com/yonaskolb/XcodeGen/releases/download/2.44.1/xcodegen.zip
echo "a2e905fb68446e9bb4008cdfe2e13e3f176d0cbcca828b71770f8e53fca91b73  $dir/xcodegen.zip" | shasum -a 256 -c -
unzip -q "$dir/xcodegen.zip" -d "$dir"
chmod +x "$dir/xcodegen/bin/xcodegen"
echo "$dir/xcodegen/bin" >> "$GITHUB_PATH"
