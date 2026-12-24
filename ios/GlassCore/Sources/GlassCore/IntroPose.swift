import Foundation

/// Dáng của Lumi tại một thời điểm trong đoạn mở đầu.
/// Cùng công thức với desktop/src/lumi/introPose.mjs và ui/lumi/IntroPose.kt; sửa một nơi thì sửa cả ba.
public struct IntroPose: Equatable, Sendable {
    public var scaleX = 1.0
    public var scaleY = 1.0
    /// Lệch dọc theo khung thiết kế 260 đơn vị.
    public var y = 0.0
    /// Góc nghiêng, tính bằng radian.
    public var tilt = 0.0
    public var gaze = 0.0
    /// Độ rõ của mắt, 0...1.
    public var eyes = 1.0
    /// Phần vòng đã vẽ, 0...1.
    public var arc = 1.0
    public var wobble = 4.8
    public var speed = 0.95
    /// Quầng sáng loang ra, 0...1.
    public var pulse = 0.0
    public var sparkles = false
    /// Mắt nhìn theo ngón tay.
    public var follow = false

    public init() {}

    /// Co giãn đều hai chiều.
    private init(even s: Double) {
        scaleX = s
        scaleY = s
    }

    /// Co giãn giữ nguyên diện tích: cao lên thì hẹp lại.
    private init(squash k: Double) {
        scaleX = 1 / k
        scaleY = k
    }

    private init(wobble: Double, speed: Double) {
        self.wobble = wobble
        self.speed = speed
    }

    /// `e` là số giây đã chạy.
    public static func at(_ id: String, _ e: Double) -> IntroPose {
        switch id {
        case "minimal": return minimal(e)
        case "dynamic": return dynamic(e)
        case "cute": return cute(e)
        case "cinematic": return cinematic(e)
        default: return interactive(e)
        }
    }

    private static func clamp(_ x: Double) -> Double { min(1, max(0, x)) }
    private static func ease(_ x: Double) -> Double { 1 - pow(1 - clamp(x), 3) }

    private static func minimal(_ e: Double) -> IntroPose {
        if e < 1.8 {
            let k = ease(e / 1.8)
            var p = IntroPose(even: 0.38 + 0.62 * k)
            p.eyes = k * 0.85
            p.wobble = 2.2
            p.speed = 0.55
            return p
        }
        if e < 3.8 { return IntroPose(wobble: 3.8, speed: 0.8) }
        if e < 5.3 {
            var p = IntroPose(even: 1.02)
            p.gaze = sin((e - 3.8) / 1.5 * .pi * 2) * 0.45
            p.wobble = 4.2
            p.speed = 0.85
            return p
        }
        return IntroPose(wobble: 3.6, speed: 0.78)
    }

    private static func dynamic(_ e: Double) -> IntroPose {
        func pulse(_ from: Double, _ length: Double) -> Double { e - from < length ? ease((e - from) / length) : 0 }
        var p: IntroPose
        if e < 1.7 {
            let k = ease(e / 1.35)
            p = IntroPose(even: 0.56 + 0.44 * k)
            p.eyes = k
            p.speed = 1.45
            p.wobble = 4.4
            p.pulse = pulse(0, 1.25)
        } else if e < 3.7 {
            p = IntroPose(even: 1 + sin((e - 1.7) / 2 * .pi) * 0.03)
            p.speed = 1.5
            p.wobble = 4.2
            p.pulse = pulse(1.7, 1.35)
        } else if e < 5.5 {
            p = IntroPose(even: 1 + sin((e - 3.7) / 1.8 * .pi) * 0.025)
            p.speed = 1.35
            p.wobble = 4
            p.pulse = pulse(3.7, 1.25)
        } else {
            p = IntroPose(wobble: 3.6, speed: 1)
        }
        return p
    }

    private static func cute(_ e: Double) -> IntroPose {
        var p: IntroPose
        if e < 1.8 {
            let k = clamp(e / 1.35)
            let wave = sin(k * .pi * 2)
            p = IntroPose(squash: 1 + wave * 0.075 * (1 - k))
            p.y = (1 - ease(k)) * 44 - exp(-4.8 * k) * wave * 10
            p.eyes = ease(e / 0.45)
            p.speed = 1.15
            p.wobble = 4.6
        } else if e < 3.9 {
            let look = sin((e - 1.8) / 2.1 * .pi * 2)
            p = IntroPose(wobble: 4.5, speed: 1)
            p.y = -look * 2.5
            p.gaze = look * 0.82
            p.tilt = look * 0.11
        } else if e < 6 {
            let wave = (1 - cos((e - 3.9) / 2.1 * .pi * 4)) * 0.5
            let hop = pow(wave, 0.82)
            p = IntroPose(squash: 1 + (hop - 0.35) * 0.055)
            p.y = -hop * 14
            p.sparkles = true
            p.speed = 1.1
            p.wobble = 4.6
        } else {
            let u = e - 6
            p = IntroPose(wobble: 4.2, speed: 0.92)
            p.y = -sin(u * 2.2) * 2.5
            p.tilt = sin(u * 1.4) * 0.035
            p.sparkles = true
        }
        return p
    }

    private static func cinematic(_ e: Double) -> IntroPose {
        var p: IntroPose
        if e < 2.3 {
            let k = ease(e / 2.2)
            p = IntroPose(even: 0.85 + 0.15 * k)
            p.arc = k
            p.eyes = 0
            p.wobble = 2
            p.speed = 0.65
        } else if e < 4.7 {
            p = IntroPose(wobble: 4.4, speed: 0.9)
            p.eyes = ease((e - 2.3) / 1.4)
            p.sparkles = true
        } else if e < 6.8 {
            p = IntroPose(even: 1.03)
            p.wobble = 4.8
            p.speed = 1.3
            p.sparkles = true
        } else {
            p = IntroPose(wobble: 3.8, speed: 0.85)
        }
        return p
    }

    private static func interactive(_ e: Double) -> IntroPose {
        if e < 1.8 {
            let k = ease(e / 1.8)
            var p = IntroPose(even: 0.72 + 0.28 * k)
            p.eyes = k
            p.wobble = 3
            p.speed = 0.6
            return p
        }
        var p = e < 3.9 ? IntroPose(wobble: 4.5, speed: 0.9) : IntroPose(wobble: 4.8, speed: 1)
        p.follow = true
        return p
    }
}

/// Lời thoại của Lumi trong thư mục `lumi` của repo, dùng chung với app Android.
public enum LumiScript {
    public struct Beat: Decodable, Equatable, Sendable {
        public let at: Double
        public let title, sub: String
        public let mood: LumiMood
        public let sfx: String
    }

    public struct Intro: Decodable, Equatable, Identifiable, Sendable {
        public let id: String
        public let sec: Double
        public let track, button: String
        public let sheen: Bool?
        public let beats: [Beat]
    }

    public struct Step: Decodable, Equatable, Sendable {
        /// Tên nút được khoanh sáng; nil thì thẻ nằm giữa màn hình.
        public let target: String?
        public let mood: LumiMood
        public let sfx, title, body, tip: String
    }

    /// Một chuyên mục của Trung tâm Hướng dẫn.
    public struct Section: Identifiable, Equatable, Sendable {
        public struct Row: Equatable, Sendable {
            public let key, text: String
            /// Màu chấm tròn đứng trước, rỗng là không có.
            public let tone: String
        }

        public struct Block: Equatable, Sendable {
            public let title, text: String
            /// Các bước làm lần lượt, đánh số thay vì in đậm từng ý.
            public let steps: Bool
            public let rows: [Row]
            /// Câu mẫu để nói thử.
            public let say: [String]
        }

        public struct Link: Equatable, Sendable { public let label, to: String }

        public let id, title, lead: String
        public let mood: LumiMood
        public let blocks: [Block]
        public let links: [Link]
    }

    /// Trung tâm Hướng dẫn, chỉ giữ phần dành cho iPhone.
    public static func guide(json: Data) throws -> [Section] {
        struct Item: Decodable {
            struct Row: Decodable { let k, t: String; let tone: String?; let on: [String]? }
            struct Block: Decodable { let title: String; let text: String?; let steps: Bool?; let rows: [Row]?; let say: [String]?; let on: [String]? }
            struct Link: Decodable { let label: String; let ios: String? }
            let id, mood, title, lead: String
            let blocks: [Block]
            let links: [Link]
        }
        func here(_ on: [String]?) -> Bool { on?.contains("ios") ?? true }
        return try JSONDecoder().decode([Item].self, from: json).map { s in
            let words = s.mood.components(separatedBy: "_") // red_lock là redLock
            return Section(
                id: s.id, title: s.title, lead: s.lead, mood: LumiMood(rawValue: words[0] + words.dropFirst().map(\.capitalized).joined()) ?? .happy,
                blocks: s.blocks.filter { here($0.on) }.map { b in
                    Section.Block(title: b.title, text: b.text ?? "", steps: b.steps ?? false, rows: (b.rows ?? []).filter { here($0.on) }.map { .init(key: $0.k, text: $0.t, tone: $0.tone ?? "") }, say: b.say ?? [])
                },
                links: s.links.compactMap { l in l.ios.map { .init(label: l.label, to: $0) } }
            )
        }
    }

    public static func intros(json: Data) throws -> [Intro] { try JSONDecoder().decode([Intro].self, from: json) }

    public static func tour(json: Data) throws -> [Step] {
        struct File: Decodable { let iphone: [Step] }
        return try JSONDecoder().decode(File.self, from: json).iphone
    }

    /// Chọn ngẫu nhiên một đoạn, không lặp lại đoạn vừa xem lần trước.
    public static func pick(_ all: [Intro], last: String, random: Double = .random(in: 0..<1)) -> Intro? {
        let pool = all.filter { $0.id != last }
        return pool.isEmpty ? nil : pool[Int(random * Double(pool.count))]
    }
}
