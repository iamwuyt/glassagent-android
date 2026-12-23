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
    static func clear() {
        Task {
            // Danh sách mua ghim ở màn hình khóa thì để người dùng tự gỡ.
            let old = await center.deliveredNotifications().map(\.request.identifier).filter { $0 != pinned }
            center.removeDeliveredNotifications(withIdentifiers: old)
        }
    }

    private static let pinned = "danh-sach-mua", pinDelay = 10.0

    /// Ghim một danh sách ra màn hình khóa. Trả về false khi người dùng chưa cho gửi thông báo.
    static func pin(_ title: String, _ body: String) async -> Bool {
        guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return false }
        let c = UNMutableNotificationContent()
        c.title = title
        c.body = body
        // Chờ vài giây để người dùng kịp khóa máy, vì thông báo tới lúc đang mở máy thì không nằm ngoài màn hình khóa.
        let ask = UNNotificationRequest(identifier: pinned, content: c, trigger: UNTimeIntervalNotificationTrigger(timeInterval: pinDelay, repeats: false))
        return (try? await center.add(ask)) != nil
    }

    static func unpin() {
        center.removePendingNotificationRequests(withIdentifiers: [pinned])
        center.removeDeliveredNotifications(withIdentifiers: [pinned])
    }

    /// Báo một việc xảy ra trên iPhone này: đang mở app thì hiện ngay trong app.
    static func tell(_ title: String, _ body: String) {
        if UIApplication.shared.applicationState == .active { AppModel.shared.link.notice = body } else { post(title, body, open: nil) }
    }

    private final class Taps: NSObject, UNUserNotificationCenterDelegate {
        /// Chuông hẹn giờ và lời nhắc vẫn phải hiện khi app đang mở.
        func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
            // App đang mở thì việc hẹn làm sau chạy luôn, khỏi bắt chạm.
            await Self.carryOn(notification) ? [] : [.banner, .sound]
        }

        /// Trả về false khi thông báo không kèm việc nào.
        private static func carryOn(_ n: UNNotification) async -> Bool {
            guard let phrase = n.request.content.userInfo["then"] as? String else { return false }
            await MainActor.run { _ = Task { await AppModel.shared.local.carryOn(phrase) } }
            return true
        }

        func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
            if await Self.carryOn(response.notification) { return }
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
    /// iPhone đã đặt mật mã, nên khóa được.
    static var ready: Bool { LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) }

    /// iPhone không đặt mật mã thì không có gì để hỏi, coi như đồng ý.
    static func confirm(_ reason: String) async -> Bool {
        let context = LAContext()
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) else { return true }
        return (try? await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)) == true
    }
}
