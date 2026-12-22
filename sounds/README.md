# Âm thanh của Lumi

Dùng chung cho app Android (assets) và iPhone (thư mục `sounds` trong bundle).

- `glass_*`, `water_*`, `minimal_*`: 40 hiệu ứng, mỗi hiệu ứng ba chất âm.
- `track_*`: 10 bản nhạc theo tác vụ, chỉ phát một lần.
- `catalog.json`: tên và nhóm của từng tiếng.

Các tệp được kết xuất từ công thức trong `desktop/src/lumi/sounds.json` của repo GlassAgent-Workspace bằng
`node scripts/render-sounds.cjs <thư mục ra>` (chạy trong `desktop/`). Muốn đổi tiếng thì sửa công thức rồi kết xuất lại,
không sửa tay các tệp này.
