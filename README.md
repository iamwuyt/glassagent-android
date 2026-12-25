# GlassAgent Android

Bản Android (Kotlin, Jetpack Compose) của GlassAgent: giao diện kính, 4 chế độ Chat, Tạo ảnh, Agent, Code Web,
Agent điều khiển hệ điều hành qua Dịch vụ Trợ năng với 3 tầng an toàn, Mini-Bar nổi, Kĩ Năng và kết nối PC qua LAN.

## Tải APK để thử trên điện thoại
1. Vào tab Actions của repo, chọn lần chạy mới nhất, tải artifact `GlassAgent-Android-Debug-APK`.
2. Hoặc vào mục Releases, bản `latest-debug`, tải `glass-agent.apk` trực tiếp trên điện thoại.
3. Cho phép cài ứng dụng từ nguồn này, cài đặt, mở ứng dụng.
4. Vào Cài đặt, tab Model AI để dán API Key; tab Quyền để cấp Trợ năng và Hiển thị trên ứng dụng khác.

## Build
Máy cần JDK 17 và Gradle 8.9 (hoặc mở bằng Android Studio):

    gradle assembleDebug

## Ghi chú
- minSdk 26, targetSdk 35. APK là bản debug để thử nghiệm.
- Hiệu ứng kính dùng gradient mờ, viền và vệt sáng (Compose không có làm mờ nền thật).
- Nền video phát từ internet; thiếu mạng thì dùng nền gradient dự phòng.

## Kiểm tra và phát hành
- Bài kiểm Android: `gradle testDebugUnitTest`. Chỉ phần gửi tin: `gradle testDebugUnitTest --tests '*ChatSendTest' --tests '*ChatScreenTest'`.
- Nối với PC thật: `python .github/real-pc.py <thư mục GlassAgent-Workspace>` (cần `pip install -r backend/requirements.txt` của kho PC).
- Bài kiểm iPhone (máy Mac): `cd ios && xcodegen generate`, rồi `xcodebuild test -project GlassAgent.xcodeproj -scheme GlassAgent -destination 'platform=iOS Simulator,name=iPhone 17'`.
- Bản mới chỉ lên `latest-debug` và `latest-ios` khi mọi bài kiểm đạt. Mười bản gần nhất được giữ riêng ở mục Releases với thẻ `android-<số>` và `ios-<số>`.
- Quay về bản cũ: tab Actions, chọn `Build GlassAgent Android APK` hoặc `Build GlassAgent iPhone`, bấm Run workflow, ghi thẻ của bản cũ vào ô `ref`. Mã cũ được dựng lại với số bản mới, nên app tự thấy như một bản cập nhật.
