import LocalAuthentication
import UIKit
import UserNotifications

/// Thông báo của iPhone, chỉ gửi khi app đang ẩn. Đang mở app thì đã có tiếng và Mini-Bar.
@MainActor
enum Notifier {
    private static let center = UNUserNotificationCenter.current()
    private static let taps = Taps()

    /// Gọi lúc app khởi động, để chạm vào thông báo thì mở đúng cuộc trò chuyện.
    static func start() { center.delegate = taps }

    /// Hỏi quyền đúng lúc có việc cần chờ; iPhone chỉ hiện câu hỏi một lần.
    static func ask() {
        guard AppModel.shared.settings.notify else { return }
        Task { _ = try? await center.requestAuthorization(options: [.alert, .sound]) }
    }

    static func post(_ title: String, _ body: String, open conversation: UUID?, id: String = UUID().uuidString) {
        guard UIApplication.shared.applicationState != .active else { return }
        let c = UNMutableNotificationContent()
        c.title = title
        c.body = String(body.prefix(180))
        c.sound = .default
        if let conversation { c.userInfo = ["conversation": conversation.uuidString] }
        center.add(UNNotificationRequest(identifier: id, content: c, trigger: nil))
    }

    /// Đã vào app thì các thông báo cũ không còn ích gì.
    static func clear() { center.removeAllDeliveredNotifications() }

    private final class Taps: NSObject, UNUserNotificationCenterDelegate {
        /// Chuông hẹn giờ và lời nhắc vẫn phải hiện khi app đang mở.
        func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions { [.banner, .sound] }

        func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
            let id = (response.notification.request.content.userInfo["conversation"] as? String).flatMap(UUID.init)
            await MainActor.run {
                let app = AppModel.shared
                if let c = app.conversations.first(where: { $0.id == id }) { app.open(c) }
            }
        }
    }
}

/// Xác nhận đúng chủ máy bằng Face ID, Touch ID hoặc mật mã iPhone.
enum Owner {
    /// iPhone không đặt mật mã thì không có gì để hỏi, coi như đồng ý.
    static func confirm(_ reason: String) async -> Bool {
        let context = LAContext()
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) else { return true }
        return (try? await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)) == true
    }
}
