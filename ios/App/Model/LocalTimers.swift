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
    enum Kind: String, Codable { case alarm, timer, focus, rest, reminder }

    var id = UUID()
    let kind: Kind
    let label: String
    let at: Date
    /// Số giây giữa hai lần nhắc, 0 là chỉ báo một lần.
    var every = 0
    /// Đã giao cho hệ thống báo thức của iOS 26.
    var system = false

    var rings: Bool { kind == .alarm || kind == .timer }
}

@MainActor
enum LocalTimers {
    enum Sound { case alarm, notification, silent }

    private static let center = UNUserNotificationCenter.current()
    private static var list: [LocalTimer] {
        get { (Disk.load("timers", as: [LocalTimer].self) ?? []).filter { $0.every > 0 || $0.at > Date() } }
        set { Disk.save("timers", newValue) }
    }

    /// Trả về cách máy sẽ báo, để câu trả lời nói đúng điều người dùng sẽ nghe thấy.
    static func add(_ kind: LocalTimer.Kind, _ label: String, at: Date, every: Int = 0) async -> Sound {
        await put(LocalTimer(kind: kind, label: label, at: at, every: every))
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
            list.append(t)
            return .alarm
        }
        guard (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return .silent }
        let c = UNMutableNotificationContent()
        c.title = "Lumi"
        c.body = t.kind == .reminder ? t.label : t.kind == .alarm ? "Đến giờ báo thức." : "Hết giờ: \(t.label)."
        c.sound = .default
        let trigger = UNTimeIntervalNotificationTrigger(timeInterval: max(1, t.every >= 60 ? Double(t.every) : t.at.timeIntervalSinceNow), repeats: t.every >= 60)
        guard (try? await center.add(UNNotificationRequest(identifier: t.id.uuidString, content: c, trigger: trigger))) != nil else { return .silent }
        list.append(t)
        return .notification
    }

    /// Trả về số mục đã hủy.
    @discardableResult
    static func cancel(_ which: (LocalTimer) -> Bool) -> Int {
        let gone = list.filter(which)
        for t in gone {
            if t.kind == .focus, let from = focus[t.id.uuidString]?.first { note(t.id, from: from, to: Date()) }
            center.removePendingNotificationRequests(withIdentifiers: [t.id.uuidString])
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
