#if canImport(AlarmKit)
import AlarmKit
#endif
import Foundation
import GlassCore
import SwiftUI
import UserNotifications

/// Hẹn giờ, báo thức và lời nhắc do GlassAgent giữ. Từ iOS 26 thì báo thức và hẹn giờ kêu như báo thức thật, kể cả khi
/// máy đang im lặng; còn lại dùng thông báo.
struct LocalTimer: Codable, Identifiable {
    enum Kind: String, Codable { case alarm, timer, focus, rest, reminder, later }

    var id = UUID()
    let kind: Kind
    let label: String
    let at: Date
    /// Số giây giữa hai lần nhắc, 0 là chỉ báo một lần.
    var every = 0
    /// Đã giao cho hệ thống báo thức của iOS 26.
    var system = false
    /// Nhắc vào ngày này hằng tháng, giờ lấy theo `at`. Tháng thiếu ngày thì nhắc vào ngày cuối tháng.
    var month: Int?
    /// Câu lệnh làm tiếp khi người dùng chạm vào thông báo.
    var then: String?

    /// Còn báo nữa không.
    var lives: Bool { every > 0 || month != nil || at > Date() }
    var rings: Bool { kind == .alarm || kind == .timer }
}

@MainActor
enum LocalTimers {
    enum Sound { case alarm, notification, silent }

    private static let center = UNUserNotificationCenter.current()
    private static var list: [LocalTimer] {
        get { (Disk.load("timers", as: [LocalTimer].self) ?? []).filter(\.lives) }
        set { Disk.save("timers", newValue) }
    }

    /// Trả về cách máy sẽ báo, để câu trả lời nói đúng điều người dùng sẽ nghe thấy.
    static func add(_ kind: LocalTimer.Kind, _ label: String, at: Date, every: Int = 0, month: Int? = nil, then: String? = nil) async -> Sound {
        await put(LocalTimer(kind: kind, label: label, at: at, every: every, month: month, then: then))
    }

    static var all: [LocalTimer] { list }

    /// Đặt lại một mục đã có, giữ nguyên mã của nó.
    @discardableResult
    static func put(_ old: LocalTimer) async -> Sound {
        var t = old
        t.system = false
        if t.kind == .focus { note(t.id, from: focus[t.id.uuidString]?.first ?? Date(), to: t.at) }
        if t.rings, await ring(t) {
            t.system = true
            hold(t)
            return .alarm
        }
        guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return .silent }
        guard await schedule(t) else { return .silent }
        hold(t)
        return .notification
    }

    private static func hold(_ t: LocalTimer) { list = list.filter { $0.id != t.id } + [t] }

    private static func schedule(_ t: LocalTimer) async -> Bool {
        let c = UNMutableNotificationContent()
        c.title = "Lumi"
        switch t.kind {
        case .reminder: c.body = t.label
        case .alarm: c.body = "Đến giờ báo thức."
        case .later: c.body = "\(t.label): chạm để mình \(t.then ?? "làm tiếp")."
        default: c.body = "Hết giờ: \(t.label)."
        }
        c.sound = .default
        if let then = t.then { c.userInfo = ["then": then] }
        for (i, trigger) in triggers(t).enumerated() {
            guard (try? await center.add(UNNotificationRequest(identifier: ids(t)[i], content: c, trigger: trigger))) != nil else { return false }
        }
        return true
    }

    private static let monthsAhead = 12, day = 86400

    /// Mã các thông báo của một lần hẹn.
    private static func ids(_ t: LocalTimer) -> [String] { [t.id.uuidString] + (1..<monthsAhead).map { "\(t.id.uuidString)-\($0)" } }

    private static func triggers(_ t: LocalTimer) -> [UNNotificationTrigger] {
        let cal = Calendar.local
        var at = cal.dateComponents([.hour, .minute], from: t.at)
        if let day = t.month {
            guard day > 28 else {
                at.day = day
                return [UNCalendarNotificationTrigger(dateMatching: at, repeats: true)]
            }
            // iPhone bỏ qua tháng không có ngày 29, 30, 31, nên đặt sẵn từng tháng một.
            var next = Date()
            return (0..<monthsAhead).map { _ in
                next = LocalClock.monthly(day, hour: at.hour ?? 9, minute: at.minute ?? 0, now: next, cal)
                return UNCalendarNotificationTrigger(dateMatching: cal.dateComponents([.year, .month, .day, .hour, .minute], from: next), repeats: false)
            }
        }
        // Lặp hằng ngày thì bám theo giờ đồng hồ, không đếm 24 tiếng từ lúc đặt.
        if t.every == day { return [UNCalendarNotificationTrigger(dateMatching: at, repeats: true)] }
        return [UNTimeIntervalNotificationTrigger(timeInterval: max(1, t.every >= 60 ? Double(t.every) : t.at.timeIntervalSinceNow), repeats: t.every >= 60)]
    }

    /// Đặt thêm các tháng sau cho lời nhắc vào ngày 29, 30, 31. Gọi mỗi khi mở app.
    static func refill() {
        let long = list.filter { ($0.month ?? 0) > 28 }
        Task { for t in long { _ = await schedule(t) } }
    }

    /// Trả về số mục đã hủy.
    @discardableResult
    static func cancel(_ which: (LocalTimer) -> Bool) -> Int {
        let gone = list.filter(which)
        for t in gone {
            if t.kind == .focus, let from = focus[t.id.uuidString]?.first { note(t.id, from: from, to: Date()) }
            center.removePendingNotificationRequests(withIdentifiers: ids(t))
            #if canImport(AlarmKit)
            if #available(iOS 26, *), t.system { try? AlarmManager.shared.cancel(id: t.id) }
            #endif
        }
        let ids = Set(gone.map(\.id))
        list = list.filter { !ids.contains($0.id) }
        return gone.count
    }

    /// Tắt chuông đang kêu.
    static func silence() -> Bool {
        #if canImport(AlarmKit)
        if #available(iOS 26, *) {
            let loud = ((try? AlarmManager.shared.alarms) ?? []).filter { $0.state == .alerting }
            for a in loud { try? AlarmManager.shared.stop(id: a.id) }
            return !loud.isEmpty
        }
        #endif
        return false
    }

    private static func ring(_ t: LocalTimer) async -> Bool {
        #if canImport(AlarmKit)
        if #available(iOS 26, *) {
            guard (try? await AlarmManager.shared.requestAuthorization()) == .authorized else { return false }
            let stop = AlarmButton(text: "Tắt", textColor: .white, systemImageName: "stop.fill")
            let alert = AlarmPresentation.Alert(title: "\(t.kind == .alarm ? "Báo thức của Lumi" : "Lumi: hết giờ")", stopButton: stop)
            let look = AlarmAttributes<LumiAlarm>(presentation: AlarmPresentation(alert: alert), tintColor: Color.lumiOrange)
            let config = AlarmManager.AlarmConfiguration<LumiAlarm>(schedule: .fixed(t.at), attributes: look)
            return (try? await AlarmManager.shared.schedule(id: t.id, configuration: config)) != nil
        }
        #endif
        return false
    }

    // MARK: Tập trung

    /// Lúc bắt đầu và kết thúc của từng phiên tập trung hôm nay.
    private static var focus: [String: [Date]] {
        get { (Disk.load("focus", as: [String: [Date]].self) ?? [:]).filter { $0.value.count == 2 && $0.value[1] >= Calendar.local.startOfDay(for: Date()) } }
        set { Disk.save("focus", newValue) }
    }

    private static func note(_ id: UUID, from: Date, to: Date) { focus[id.uuidString] = [from, to] }

    /// Số giây tập trung hôm nay, kể cả phần đã qua của phiên đang chạy.
    static var focusSeconds: Int {
        let now = Date(), day = Calendar.local.startOfDay(for: now)
        return Int(focus.values.reduce(0) { $0 + max(0, min(now, $1[1]).timeIntervalSince(max(day, $1[0]))) })
    }

    // MARK: Bấm giờ

    /// Lúc bắt đầu bấm giờ, 0 là chưa chạy.
    static var stopwatch: Double {
        get { UserDefaults.standard.double(forKey: "stopwatch") }
        set { UserDefaults.standard.set(newValue, forKey: "stopwatch") }
    }

    static func startStopwatch() { stopwatch = Date().timeIntervalSince1970 }

    static func stopStopwatch() -> Int? {
        let from = stopwatch
        guard from > 0 else { return nil }
        stopwatch = 0
        return max(0, Int(Date().timeIntervalSince1970 - from))
    }
}

#if canImport(AlarmKit)
@available(iOS 26, *)
private struct LumiAlarm: AlarmMetadata {}
#endif
