# GlassAgent iPhone

App SwiftUI cho iPhone (iOS 17 trở lên): chat AI, Agent chia việc cho Sub-Agent, trợ lý giọng nói và Siri,
ra lệnh cho PC và Android, chuyển ảnh, video, đồng bộ API key.

## Cài lên iPhone từ máy Windows, không cần máy Mac

1. Tải `GlassAgent.ipa` ở mục Releases, bản `latest-ios`.
2. Cài [Sideloadly](https://sideloadly.io) và iTunes (bản tải từ trang Apple) trên máy tính.
3. Cắm iPhone bằng cáp, bấm Tin cậy trên iPhone. Mở Sideloadly, kéo tệp IPA vào, nhập Apple ID, bấm Start.
4. Trên iPhone: Cài đặt > Quyền riêng tư và bảo mật > Chế độ nhà phát triển, bật rồi khởi động lại máy.
5. Cài đặt > Cài đặt chung > VPN và quản lý thiết bị > chọn Apple ID của bạn > Tin cậy.

Apple ID miễn phí: app hết hạn sau 7 ngày. Sideloadly tự gia hạn khi máy tính đang mở và cùng Wi-Fi với iPhone.

Ghép với PC: PC mở Cài đặt > Kết nối điện thoại; iPhone mở Cài đặt > Kết nối PC LAN > Quét mã QR.

## Mã nguồn

- `GlassCore/`: phần lõi không có giao diện (chọn key, Điều phối và Sub-Agent, hiểu câu nói, giao thức nối máy). Test: `swift test`, chạy được cả trên Linux.
- `App/`: giao diện, giọng nói, Siri, Lời nhắc, Lịch, thư viện Ảnh.
- `Widgets/`, `Shared/`: thẻ lệnh đang chạy trên màn hình khóa, Dynamic Island và widget Lumi. Không cần App Group nên ký bằng Apple ID miễn phí được. Khi Sideloadly hỏi về app extension thì giữ lại, bỏ đi là mất hai phần này.
- `project.yml`: cấu hình XcodeGen. Dựng trên máy Mac (CI tải bản dựng sẵn bằng `scripts/install_xcodegen.sh`): `brew install xcodegen && xcodegen generate`, rồi mở `GlassAgent.xcodeproj`.
- `scripts/test_bridge.py`: kiểm thử chéo với cầu nối PC thật và Android giả.
- `scripts/screenshots.sh`: chụp các màn hình trên iPhone ảo, CI in ảnh vào log.

Giao thức: [docs/giao-thuc-mobile-bridge.md](../docs/giao-thuc-mobile-bridge.md).

## Giới hạn của iOS

- App không tự bấm trong ứng dụng khác và không có cửa sổ nổi. Việc cần tự bấm thì giao cho PC hoặc Android.
- Thẻ trên màn hình khóa đếm giờ liên tục, nhưng số bước chỉ đổi khi app còn chạy. Bấm nút trên thẻ thì iOS đánh thức app để gửi lệnh.
- Ra nền vài chục giây là iOS dừng app: kết nối rớt, mở lại app thì tự nối và nhận kết quả còn thiếu.
