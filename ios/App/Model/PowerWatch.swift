import Observation
import UIKit

/// Theo dõi pin của iPhone khi GlassAgent đang chạy: báo khi sạc tới 85%, và cho Lumi chuyển động thưa hơn khi pin yếu.
@MainActor
@Observable
final class PowerWatch {
    static let shared = PowerWatch()
    static let full = 85, lowMark = 30

    /// Pin dưới 30% và chưa cắm sạc.
    private(set) var low = false
    /// Đang chờ pin sạc tới 85%.
    var waiting = UserDefaults.standard.bool(forKey: "fullCharge") {
        didSet { UserDefaults.standard.set(waiting, forKey: "fullCharge") }
    }

    private init() {
        UIDevice.current.isBatteryMonitoringEnabled = true
        for name in [UIDevice.batteryLevelDidChangeNotification, UIDevice.batteryStateDidChangeNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { _ in Task { @MainActor in PowerWatch.shared.look() } }
        }
        look()
    }

    /// Phần trăm pin; nil khi máy không cho biết.
    var level: Int? {
        let v = UIDevice.current.batteryLevel
        return v < 0 ? nil : Int((v * 100).rounded())
    }

    var charging: Bool { [.charging, .full].contains(UIDevice.current.batteryState) }

    func look() {
        guard let level else { return }
        let now = level < Self.lowMark && !charging
        if now != low { low = now }
        if waiting, charging, level >= Self.full {
            waiting = false
            sounds.sfx("done")
            Notifier.tell("Pin đã \(level)%", "Pin đã \(level)%, bạn rút sạc để pin bền hơn nhé.")
        }
    }
}
