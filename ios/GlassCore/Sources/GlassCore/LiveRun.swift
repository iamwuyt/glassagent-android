import Foundation

/// Tiến độ PC gửi kèm `cmd_status` (tài liệu giao thức, mục 7.5). PC bản cũ không gửi.
public struct CommandProgress: Equatable, Sendable {
    public var step = 0
    public var action = ""
    public var remaining: Int?
    public var limit = 0
    /// Mã câu hỏi duyệt đang chờ.
    public var ask = ""
    /// PC cho máy này tạm dừng, dừng và duyệt từ xa.
    public var control = false
    /// PC tự dừng vì Tầng Đỏ ("red") hoặc Smart Stop ("smart_stop").
    public var guarded = ""
    /// Ảnh kèm theo câu trả lời, dạng Base64, chỉ có khi iPhone nhờ PC chụp màn hình.
    public var image = ""

    public init(step: Int = 0, action: String = "", remaining: Int? = nil, limit: Int = 0, ask: String = "", control: Bool = false, guarded: String = "", image: String = "") {
        self.step = step
        self.action = action
        self.remaining = remaining
        self.limit = limit
        self.ask = ask
        self.control = control
        self.guarded = guarded
        self.image = image
    }

    init(json p: JSONObject) {
        self.init(
            step: p.int("step"), action: p.str("action"), remaining: (p["remaining"] as? NSNumber)?.intValue, limit: p.int("limit"),
            ask: p.str("ask"), control: p.bool("control"), guarded: p.str("guard"), image: p.str("image")
        )
    }
}

public enum RunAction: String, Sendable { case pause, resume, stop, allow, deny }

/// Một lệnh đang chạy ở máy khác, dữ liệu cho Mini-Bar và màn hình khóa.
public struct LiveRun: Codable, Identifiable, Equatable, Sendable {
    public let id: String
    public let prompt: String
    public let device: String
    public let started: Date
    public private(set) var state = CommandState.sent
    public private(set) var message = ""
    public private(set) var step = 0
    public private(set) var action = ""
    public private(set) var ask = ""
    public private(set) var control = false
    /// Để trống được vì các lệnh đã lưu từ bản cũ không có mục này.
    public private(set) var guarded: String?
    public private(set) var startsAt: Date?
    public private(set) var endsAt: Date?
    public private(set) var left: Int?
    /// Đã bấm nút, đang chờ PC trả lời.
    public var pending = false

    public init(id: String, prompt: String, device: String, started: Date = Date()) {
        self.id = id
        self.prompt = prompt
        self.device = device
        self.started = started
    }

    public mutating func apply(_ state: CommandState, _ message: String, _ p: CommandProgress, now: Date = Date()) {
        self.state = state
        self.message = message
        pending = false
        // PC bỏ trống phần chưa biết thì giữ số cũ.
        step = max(step, p.step)
        if !p.action.isEmpty { action = p.action }
        ask = state == .approval ? p.ask : ""
        control = p.control
        guarded = state == .paused && !p.guarded.isEmpty ? p.guarded : nil
        left = p.remaining ?? left
        // Đồng hồ chỉ chạy khi PC đang làm; chờ duyệt và tạm dừng thì đứng yên.
        if state == .running, let left = p.remaining {
            endsAt = now.addingTimeInterval(Double(left))
            startsAt = now.addingTimeInterval(Double(min(left, left - p.limit)))
        } else if state != .running {
            startsAt = nil
            endsAt = nil
        }
    }

    /// Lệnh cần hiện trước: đang chờ duyệt, rồi tới lệnh mới nhất.
    public static func front(_ runs: [LiveRun]) -> LiveRun? {
        runs.last { $0.state == .approval } ?? runs.last
    }

    /// Phần hiện ra trên Mini-Bar và màn hình khóa.
    public struct Card: Codable, Hashable, Sendable {
        public enum Phase: String, Codable, Sendable { case working, asking, paused, locked, frozen, offline, done, failed }

        public var phase: Phase
        public var title: String
        public var line: String
        public var step: Int
        public var startsAt: Date?
        public var endsAt: Date?
        /// Số giây còn lại khi đồng hồ đứng yên.
        public var left: Int?
        /// Có mã này thì duyệt được ngay trên iPhone.
        public var ask: String
        public var control: Bool

        public var mood: LumiMood {
            switch phase {
            case .working: return .agentTimer
            case .asking: return .ask
            case .paused: return .pause
            case .locked: return .redLock
            case .frozen, .offline: return .freeze
            case .done: return .done
            case .failed: return .curious
            }
        }

        /// Đang dừng, bấm Tiếp tục là chạy tiếp.
        public var held: Bool { [.paused, .locked, .frozen].contains(phase) }

        public var stepText: String { step > 0 ? "Bước \(step)" : "" }

        public var leftText: String {
            guard let left else { return "" }
            let s = max(0, left)
            return s < 3600 ? String(format: "%d:%02d", s / 60, s % 60) : String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        }
    }

    /// Màn hình khóa chỉ nhận gói nhỏ nên câu dài bị cắt.
    static let maxLine = 180

    public func card(online: Bool = true) -> Card {
        var c = Card(phase: .working, title: "Lumi đang làm", line: action.isEmpty ? prompt : action, step: step, startsAt: startsAt, endsAt: endsAt, left: left, ask: "", control: control)
        switch state {
        case .sent: c.title = "Đang gửi lệnh"
        case .queued: c.title = "Đang chờ tới lượt"
        case .running: break
        case .approval:
            c.phase = .asking
            c.title = "Cần xác nhận"
            c.line = message.isEmpty ? "Một thao tác đang chờ duyệt" : message
            if control { c.ask = ask }
            if c.ask.isEmpty { c.title = "Đang chờ trên máy đó" }
        case .paused:
            c.phase = guarded == "red" ? .locked : guarded == nil ? .paused : .frozen
            c.title = guarded == "red" ? "Cần bạn tự làm" : guarded == nil ? "Đã tạm dừng" : "Lumi tự dừng"
            if !message.isEmpty { c.line = message }
        case .done, .error, .rejected:
            let ok = state == .done
            c = Card(phase: ok ? .done : .failed, title: ok ? "Đã xong việc" : "Chưa làm được", line: message.isEmpty ? prompt : message, step: step, ask: "", control: false)
        }
        if !online && !state.finished {
            c.phase = .offline
            c.title = "Đang nối lại"
            c.startsAt = nil
            c.endsAt = nil
            c.ask = ""
            c.control = false
        }
        if c.line.count > Self.maxLine { c.line = c.line.prefix(Self.maxLine - 1).trimmingCharacters(in: .whitespacesAndNewlines) + "…" }
        return c
    }
}

/// Bốn nhịp của màn chào: chấm cam, sóng nở, Lumi mở mắt, lời chào. Cùng số đo với bản PC và Android (mili giây).
public enum SplashPose {
    public static let bloom = 140.0, lumi = 300.0, title = 420.0, ready = 600.0, end = 1050.0

    public static func ramp(_ ms: Double, _ from: Double, _ to: Double) -> Double { min(1, max(0, (ms - from) / (to - from))) }

    /// Thanh tiến độ dừng ở 8, 42, 78 rồi 100 phần trăm theo bốn nhịp.
    public static func bar(_ ms: Double) -> Double {
        0.08 + 0.34 * ramp(ms, bloom, lumi) + 0.36 * ramp(ms, lumi, title) + 0.22 * ramp(ms, title, ready)
    }

    public static func fade(_ ms: Double) -> Double { 1 - ramp(ms, end - 200, end) }
}
