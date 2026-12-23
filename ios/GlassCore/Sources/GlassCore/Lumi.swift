import Foundation

/// Nét mặt của Lumi, tên giống bản PC (desktop/src/lumi/drawLumi.js) và Android (ui/lumi/LumiBrain.kt).
public enum LumiMood: String, CaseIterable, Decodable, Sendable {
    case happy, blinkCalm, lookLeft, zen, sleepy, smile, sleep
    case curious, wink, cute, ask, think, voice, infinite, done, agentTimer, pause, resume, freeze, redLock

    public var tone: LumiTone {
        switch self {
        case .redLock: return .crimson
        case .freeze: return .frozen
        case .ask, .voice, .done: return .amber
        default: return .prism
        }
    }

    /// Tốc độ lượn sóng của vòng.
    public func speed(hour: Int) -> Double {
        switch self {
        case .agentTimer, .resume: return 1.45
        case .voice: return 2
        case .pause: return 0.14
        case .sleep: return 0.35
        case .think, .curious: return 1.02
        default: return hour >= 22 || hour < 5 ? 0.42 : 0.65
        }
    }
}

public enum LumiTone: Sendable { case prism, amber, crimson, frozen }

/// Quyết định Lumi đang mang nét mặt nào.
/// Mỗi lần đổi nét đều chớp mắt: khép 95 ms, đổi nét lúc mắt đang khép, rồi mở 155 ms.
public final class LumiBrain {
    public static let idle: [LumiMood] = [.happy, .blinkCalm, .lookLeft, .zen, .sleepy, .smile]
    public static let closeTime = 0.095
    public static let openTime = 0.155
    public static let sleepAfter = 300.0

    public private(set) var shown = LumiMood.happy
    /// 0 là mắt mở, 1 là khép.
    public private(set) var blink = 0.0

    private let random: () -> Double
    private var pending: LumiMood?
    private var blinkAt = -Double.infinity
    private var idleIndex = 0
    private var nextIdle: Double
    private var lastActive: Double

    /// Mọi mốc thời gian tính bằng giây.
    public init(start: Double, random: @escaping () -> Double = { Double.random(in: 0..<1) }) {
        self.random = random
        nextIdle = start + 6.5
        lastActive = start
    }

    public func wake(_ now: Double) { lastActive = now }

    /// `forced` là nét mặt do app yêu cầu; nil thì Lumi tự đổi nét khi rảnh.
    public func step(_ now: Double, forced: LumiMood?) {
        if now >= nextIdle {
            idleIndex = (idleIndex + 1) % Self.idle.count
            nextIdle = now + 6.5 + random() * 3.5
        }
        if forced != nil { lastActive = now }
        let wanted = forced ?? (now - lastActive > Self.sleepAfter ? .sleep : Self.idle[idleIndex])
        if wanted != shown && pending == nil {
            pending = wanted
            blinkAt = now
        }
        let dt = now - blinkAt
        if dt < Self.closeTime {
            blink = max(0, dt / Self.closeTime)
            return
        }
        if let p = pending { shown = p }
        pending = nil
        blink = dt < Self.closeTime + Self.openTime ? 1 - (dt - Self.closeTime) / Self.openTime : 0
    }
}

/// Câu chào ở màn hình chính, cùng danh sách với bản Android (data/Greetings.kt).
public enum Greetings {
    static let morning = [
        "Chào buổi sáng {name}, hôm nay mình bắt đầu từ việc nào trước?",
        "Sáng nay {name} muốn ưu tiên việc gì trước?",
        "Chào sáng tốt lành {name}, mọi công cụ đã sẵn sàng",
        "{name} ơi, mở đầu buổi sáng thật mượt nào",
        "Một buổi sáng tràn năng lượng cùng {name}",
        "Chào {name}, sáng nay có kế hoạch gì mới không?",
        "Khởi động nhẹ nhàng rồi vào việc thôi {name}",
        "Chào buổi sáng {name}, bắt đầu ngày mới thật gọn nhé",
    ]
    static let afternoon = [
        "Buổi chiều vui vẻ nhé {name}, Lumi luôn sẵn sàng khi bạn cần.",
        "Chiều nay {name} cần mình phụ một tay việc gì?",
        "Giữ nhịp thật tốt cho buổi chiều nhé {name}",
        "Chào {name}, chiều nay tập trung hoàn thành mục tiêu nào?",
        "{name} ơi, xử lý gọn nốt đầu việc chiều nay nhé",
        "Một buổi chiều thật hiệu quả cùng {name}",
        "Chào {name}, mọi ý tưởng chiều nay bắt đầu từ đây",
        "Sẵn sàng tăng tốc buổi chiều cùng {name}",
    ]
    static let evening = [
        "Chào buổi tối {name}, cần Lumi phụ việc gì không?",
        "Tối nay {name} muốn tổng kết hay lên lịch cho ngày mai?",
        "Chào {name}, một buổi tối thật thư thái và gọn việc",
        "{name} ơi, để Lumi phụ bạn nốt phần việc tối nay nhé",
        "Chào buổi tối {name}, mình đang lắng nghe bạn đây",
        "Tối nay {name} có ý tưởng nào muốn thử nhanh không?",
        "Khép lại ngày thật êm và hiệu quả nhé {name}",
    ]
    static let night = [
        "Khuya rồi {name}, cần Lumi phụ nốt việc gì không?",
        "Chào {name}, không gian đêm yên tĩnh rất hợp lên ý tưởng",
        "{name} ơi, việc lặp lại cứ giao Lumi chạy thay cho nhẹ",
        "Đêm muộn rồi {name}, làm nhanh gọn rồi nghỉ ngơi nhé",
        "Một phiên làm việc đêm thật êm cùng {name}",
        "Chào {name}, cần ghi nhanh ý tưởng trước khi nghỉ không?",
        "Luôn sẵn sàng đồng hành cùng {name} dù đã về khuya",
    ]

    /// Khung giờ: sáng 5 đến 11, chiều 12 đến 17, tối 18 đến 21, còn lại là khuya.
    public static func list(hour: Int) -> [String] {
        switch hour {
        case 5...11: return morning
        case 12...17: return afternoon
        case 18...21: return evening
        default: return night
        }
    }

    public static func pick(name: String, hour: Int, seed: Int) -> String {
        let all = list(hour: hour)
        let i = ((seed % all.count) + all.count) % all.count
        let n = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return all[i].replacingOccurrences(of: "{name}", with: n.isEmpty ? "Quýt" : n)
    }
}
