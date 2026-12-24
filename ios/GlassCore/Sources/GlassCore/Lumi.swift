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
}

public enum LumiTone: Sendable { case prism, amber, crimson, frozen }

/// Màu mắt do người dùng chọn.
public enum LumiEyes: String, Codable, CaseIterable, Identifiable, Sendable {
    case auto, white, black
    public var id: String { rawValue }

    public var label: String {
        switch self {
        case .auto: return "Tự động"
        case .white: return "Trắng"
        case .black: return "Đen"
        }
    }
}

/// Mọi thứ cần để vẽ một khung hình. Để nguyên giá trị sẵn có thì ra một hình tĩnh.
public struct LumiFrame: Sendable {
    public var mood: LumiMood
    /// Nét 0...29 trong `LumiFaces`; nil thì vẽ theo `mood`.
    public var face: Int?
    /// Quãng đường sóng của vòng đã chạy. Cộng dồn theo tốc độ nên đổi tốc độ không làm vòng giật.
    public var flow = 0.0
    public var lidX = 1.0, lidY = 1.0
    public var squash = 0.0
    public var lookX = 0.0, lookY = 0.0
    public var tilt = 0.0
    /// Độ rõ của ký hiệu phụ (?, z) vừa hiện ra.
    public var symbol = 1.0
    /// Đã mang nét này được bao nhiêu giây.
    public var age = Double.infinity
    /// Hướng nhìn theo ngón tay, từ -1 đến 1.
    public var gazeX = 0.0, gazeY = 0.0

    public init(mood: LumiMood = .happy, face: Int? = nil, flow: Double = 0) {
        self.mood = mood
        self.face = face
        self.flow = flow
    }
}

/// Quyết định Lumi đang mang nét nào và chuyển động ra sao, cùng cách tính với lớp LumiMotion trên PC và Android.
/// Lúc rảnh và lúc Agent chạy, Lumi đi theo các chuỗi 30 nét, mỗi nét 3 đến 6 giây.
/// Mỗi lần đổi nét đều chớp mắt và nảy nhẹ: khép 95 ms, đổi nét lúc mắt đang khép, rồi mở 155 ms.
public final class LumiMotion {
    public static let sleepAfter = 300.0
    private static let beat = 1.0 / 60
    private static let livelyKick = 0.085

    public private(set) var frame = LumiFrame(face: LumiFaces.chains[1][0])
    public var asleep: Bool { frame.mood == .sleep }

    private let random: () -> Double
    private var chain = 1
    private var at = 0
    private var pending: (mood: LumiMood, face: Int?)?
    private var changedAt = -Double.infinity
    private var shownAt: Double
    private var nextFace: Double
    private var lastActive: Double
    private var last: Double
    private var squashSpeed = 0.0
    private var speed = 0.65

    /// Mọi mốc thời gian tính bằng giây.
    public init(start: Double, random: @escaping () -> Double = { Double.random(in: 0..<1) }) {
        self.random = random
        shownAt = start
        nextFace = start + 3 + random() * 3
        lastActive = start
        last = start
    }

    public func wake(_ now: Double) { lastActive = now }

    /// Đổi sang một nét mặt khác, hoặc về nét thở bình thường khi `rest`.
    public func jump(_ now: Double, rest: Bool) {
        lastActive = now
        let spots = LumiFaces.chains.indices.flatMap { c in LumiFaces.chains[c].indices.map { (c, $0) } }.filter { c, i in
            let face = LumiFaces.chains[c][i]
            return rest ? face == 18 : c > 0 && face != frame.face
        }
        guard !spots.isEmpty else { return }
        (chain, at) = spots[min(spots.count - 1, Int(random() * Double(spots.count)))]
        nextFace = now + 3 + random() * 3
    }

    /// Nảy lên một cái, ví dụ khi được chạm vào.
    public func kick() { squashSpeed = Self.livelyKick }

    public func look(_ x: Double, _ y: Double) {
        frame.gazeX = x
        frame.gazeY = y
    }

    /// `forced` là nét mặt do app yêu cầu; nil thì Lumi tự đổi. `near`: ngón tay đang ở gần.
    public func step(_ now: Double, forced: LumiMood? = nil, near: Bool = false, hour: Int = 12) {
        if forced != nil || near { lastActive = now }
        let working = forced == .agentTimer
        let mood = forced ?? (near ? .curious : now - lastActive > Self.sleepAfter ? .sleep : .happy)
        let story = mood == .happy || working
        if story && (now >= nextFace || (working && chain == 0)) {
            advance(working)
            nextFace = now + 3 + random() * 3
        }
        let face = story ? LumiFaces.chains[chain][at] : nil
        if pending == nil && (mood != frame.mood || face != frame.face) {
            pending = (mood, face)
            changedAt = now
            squashSpeed = face.map(LumiFaces.lively.contains) == true || LumiFaces.loud.contains(mood) ? Self.livelyKick : 0.032
        }
        let ms = (now - changedAt) * 1000
        if let next = pending, ms >= LumiFaces.closeMs {
            frame.mood = next.mood
            frame.face = next.face
            pending = nil
            shownAt = now
        }
        let lid = LumiFaces.lid(at: ms)
        frame.lidX = lid.x
        frame.lidY = max(0.06, lid.y)
        frame.age = now - shownAt
        frame.symbol = min(1, max(0, (frame.age - 0.035) / 0.24))
        move(now, hour)
    }

    private func advance(_ working: Bool) {
        at += 1
        if at < LumiFaces.chains[chain].count && !(working && chain == 0) { return }
        let choices = LumiFaces.chains.indices.filter { $0 != chain && !(working && $0 == 0) }
        chain = choices[min(choices.count - 1, Int(random() * Double(choices.count)))]
        at = 0
    }

    // Lò xo và các độ lệch tính theo từng nhịp 1/60 giây, nên màn hình 60 hay 120 Hz đều chuyển động như nhau.
    private func move(_ now: Double, _ hour: Int) {
        let f = frame.face
        let x = f == 0 ? -7.0 : f == 1 ? 7 : 0
        let y = f == 2 ? -7.0 : f == 9 || f == 20 ? 3 : 0
        let tilt = f == 11 ? -0.09 : f == 24 ? 0.11 : 0
        let target = Self.speed(frame.mood, face: f, hour: hour)
        if now - last > 0.5 { last = now - Self.beat }
        while now - last >= Self.beat - 0.00001 {
            last += Self.beat
            squashSpeed = (squashSpeed - frame.squash * 0.22) * 0.76
            frame.squash += squashSpeed
            frame.lookX += (x - frame.lookX) * 0.16
            frame.lookY += (y - frame.lookY) * 0.16
            frame.tilt += (tilt - frame.tilt) * 0.14
            speed += (target - speed) * 0.06
            frame.flow += speed * Self.beat
        }
    }

    /// Tốc độ lượn sóng của vòng.
    static func speed(_ mood: LumiMood, face: Int?, hour: Int) -> Double {
        switch mood {
        case .agentTimer, .resume: return 1.45
        case .voice: return 2
        case .pause: return 0.14
        case .sleep: return 0.35
        case .think, .curious: return 1.02
        default:
            let base = hour >= 22 || hour < 5 ? 0.42 : 0.65
            guard let face else { return base }
            return base * (LumiFaces.slow.contains(face) ? 0.6 : LumiFaces.fast.contains(face) ? 1.6 : 1)
        }
    }
}

/// Bốn khung giờ trong ngày, dùng cho câu chào và hình nền tự đổi.
public enum DaySlot: String, CaseIterable, Sendable {
    case morning, afternoon, evening, night

    /// Sáng 5 đến 11, chiều 12 đến 17, tối 18 đến 21, còn lại là khuya.
    public init(hour: Int) {
        switch hour {
        case 5...11: self = .morning
        case 12...17: self = .afternoon
        case 18...21: self = .evening
        default: self = .night
        }
    }
}

/// 30 câu chào ngắn ở màn hình chính, giống hệt bản Android (data/Greetings.kt) và PC (lumi/looks.js).
public enum Greetings {
    static let morning = [
        "Chào buổi sáng, {name}",
        "Sáng nay làm gì trước, {name}?",
        "{name} ơi, vào việc thôi",
        "Một ngày mới, {name}",
        "Sáng nay có gì mới, {name}?",
        "Chúc {name} buổi sáng vui",
        "Lumi sẵn sàng rồi, {name}",
        "Bắt đầu nhẹ nhàng nhé, {name}",
    ]
    static let afternoon = [
        "Chào buổi chiều, {name}",
        "Chiều nay làm gì, {name}?",
        "{name} ơi, làm tiếp nhé",
        "Giữ nhịp tốt nhé, {name}",
        "Lumi phụ gì được, {name}?",
        "Chúc {name} buổi chiều vui",
        "Còn việc nào nữa, {name}?",
        "Làm gọn rồi nghỉ, {name}",
    ]
    static let evening = [
        "Chào buổi tối, {name}",
        "Tối nay làm gì, {name}?",
        "{name} ơi, Lumi nghe đây",
        "Buổi tối thư thái, {name}",
        "Khép ngày thật êm, {name}",
        "Mai có kế hoạch gì, {name}?",
        "Còn gì cần xong, {name}?",
    ]
    static let night = [
        "Khuya rồi, {name}",
        "Đêm yên tĩnh nhé, {name}",
        "Để Lumi làm nốt, {name}",
        "Làm nhanh rồi nghỉ, {name}",
        "Ghi lại ý tưởng, {name}?",
        "Lumi vẫn ở đây, {name}",
        "Ngủ sớm nhé, {name}",
    ]

    public static func list(_ slot: DaySlot) -> [String] {
        switch slot {
        case .morning: return morning
        case .afternoon: return afternoon
        case .evening: return evening
        case .night: return night
        }
    }

    public static func pick(name: String, hour: Int, seed: Int) -> String {
        let all = list(DaySlot(hour: hour))
        let i = ((seed % all.count) + all.count) % all.count
        return fill(all[i], name: name)
    }

    public static func fill(_ greeting: String, name: String) -> String {
        greeting.replacingOccurrences(of: "{name}", with: name.trimmed.isEmpty ? "Quýt" : name.trimmed)
    }
}

/// Thời gian gọn trong danh sách phiên, cùng cách viết với PC và Android.
public enum ShortTime {
    public static func ago(_ then: Date, now: Date = Date()) -> String {
        let min = Int(max(0, now.timeIntervalSince(then))) / 60
        switch min {
        case ..<1: return "Mới đây"
        case ..<60: return "\(min) phút"
        case ..<1440: return "\(min / 60) giờ"
        case ..<2880: return "Hôm qua"
        default: return "\(min / 1440) ngày"
        }
    }
}
