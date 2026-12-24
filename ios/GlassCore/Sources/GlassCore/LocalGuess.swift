import Foundation

/// Điều Lumi hiểu từ một câu. `best` đứng đầu, `others` là tối đa hai lệnh gần nghĩa khác. `exact` false: không luật nào khớp trọn câu,
/// `best` chỉ là lệnh có lời nói giống nhất. `learned`: `best` lấy từ thói quen của người dùng, xem PersonalHabits.
public struct LocalGuess: Equatable, Sendable {
    /// Lúc nào thì Lumi hỏi lại trước khi chạy lệnh nhanh.
    public enum Mode: String, Codable, CaseIterable, Identifiable, Sendable {
        case auto, always, off
        public var id: String { rawValue }

        public var label: String {
            switch self {
            case .auto: return "Chỉ hỏi khi dễ nhầm"
            case .always: return "Luôn xác nhận mọi lệnh nhanh"
            case .off: return "Chạy ngay lệnh an toàn"
            }
        }

        public var hint: String {
            switch self {
            case .auto: return "Câu không dấu, thiếu thông tin, có lệnh gần nghĩa, hoặc lệnh đổi trạng thái máy, dọn xóa và điều khiển máy khác."
            case .always: return "Lệnh nào làm ngay trên iPhone cũng hỏi trước."
            case .off: return "Chỉ hỏi việc Tầng Cam."
            }
        }
    }

    /// Câu trả lời bằng lời cho câu hỏi của Lumi.
    public enum Answer: String, Sendable { case yes, no, ai }

    static let sure = 80

    public var best: LocalMatch
    public var others: [LocalMatch] = []
    public var confidence = 100
    public var exact = true
    public var learned = false

    public init(_ best: LocalMatch, others: [LocalMatch] = [], confidence: Int = 100, exact: Bool = true, learned: Bool = false) {
        self.best = best
        self.others = others
        self.confidence = confidence
        self.exact = exact
        self.learned = learned
    }

    /// Có hỏi lại trước khi chạy không. Việc Tầng Cam đã có câu hỏi riêng nên chỉ hỏi thêm khi câu dễ nhầm.
    public func mustAsk(_ mode: Mode) -> Bool {
        if learned, best.tier == "green" { return mode == .always }
        let unsure = confidence < Self.sure
        if !exact { return true }
        if mode == .off { return false }
        return best.tier == "orange" ? unsure : mode == .always || unsure || !best.risk.isEmpty
    }

    /// Việc sắp làm, viết thành lời: "đặt báo thức 06:30 ngày mai".
    public static func label(_ m: LocalMatch, now: Date = Date(), _ cal: Calendar = .local) -> String {
        if m.eg.isEmpty { return m.name.prefix(1).lowercased() + m.name.dropFirst() }
        return m.args["time"] == nil ? m.eg : m.eg.replacingOccurrences(of: "{time}", with: LocalClock.spokenTime(LocalGuesser.due(m, now, cal), now: now, cal))
    }

    public func question(now: Date = Date(), _ cal: Calendar = .local) -> String { "Ý bạn là \(Self.label(best, now: now, cal)) phải không?" }
}

/// Chấm độ tin cậy của một câu và tìm các lệnh gần nghĩa. Cùng cách tính với router.py (PC) và LocalGuess.kt (Android), đối chiếu bằng mục "guess" của local_phrases.json.
struct LocalGuesser {
    private struct Sample {
        let match: LocalMatch
        let folded: [String]
        let marked: Set<String>
    }

    /// Điểm giống tối thiểu để đoán một câu không luật nào khớp, và để đứng vào các lệnh gần nghĩa khác.
    private static let near = 80, kin = 62
    /// Việc hẹn theo giờ, giá trị là `guess` mà hàm của việc đó dùng.
    private static let timed = ["44": false, "283": true, "358": true, "362": false]

    private let samples: [Sample]
    private let weight: [String: Int]

    init(_ actions: LocalActions) {
        var rows: [Sample] = [], count: [String: Int] = [:]
        for e in actions.examples {
            guard let m = actions.match(e.eg), m.id == e.id, m.op == e.op, !rows.contains(where: { $0.match.id == m.id && $0.match.op == m.op && $0.match.eg == m.eg }) else { continue }
            let marked = LocalActions.clean(m.eg).lowercased().components(separatedBy: " ")
            var folded: [String] = []
            for w in marked.map(LocalMath.fold) where !folded.contains(w) { folded.append(w) }
            rows.append(Sample(match: m, folded: folded, marked: Set(marked)))
            for w in folded { count[w, default: 0] += 1 }
        }
        samples = rows
        // Tiếng càng hiếm trong các câu mẫu thì càng nặng.
        weight = count.mapValues { max(2, 10 - (Int.bitWidth - $0.leadingZeroBitCount)) }
    }

    /// `near`: đoán cả câu chưa luật nào khớp trọn. `habits`: thói quen nói của người dùng, được xét trước mọi luật.
    /// Câu đã học là để AI thì trả về nil.
    func guess(_ text: String, _ actions: LocalActions, near: Bool, habits: PersonalHabits? = nil, now: Date, _ cal: Calendar) -> LocalGuess? {
        if let habits, let h = habits.find(text) {
            if h.ai { return nil }
            if let known = habits.match(h, text, actions) {
                let usual = guess(text, actions, near: near, now: now, cal)
                let all = Self.apart([known] + (usual.map { [$0.best] + $0.others } ?? []))
                return LocalGuess(known, others: Array(all.dropFirst().prefix(2)), learned: true)
            }
        }
        let found = actions.matches(text), said = LocalActions.clean(text)
        guard var best = found.first else {
            guard near else { return nil }
            let tries = actions.missing(said)
            if let first = tries.first { return LocalGuess(first, others: Array(tries.dropFirst().prefix(2)), confidence: 50, exact: false) }
            let close = alike(said, actions, Self.near)
            return close.first.map { LocalGuess($0.match, others: close.dropFirst().prefix(2).map(\.match), confidence: $0.score - 21, exact: false) }
        }
        var rest = Array(Self.apart(found).dropFirst().prefix(2))
        var score = 100 - 25 * rest.count
        if best.args["vague"] != nil, Self.timed[best.id] != nil {
            score -= 25
            let at = Self.due(best, now, cal)
            rest.insert(Self.atHour(best, at.addingTimeInterval(12 * 3600), cal), at: 0)
            best = Self.atHour(best, at, cal)
        }
        if LocalActions.unmarked(said), !sameWithMarks(said, best, actions) { score -= 30 }
        let kin = score < LocalGuess.sure || !best.risk.isEmpty ? alike(said, actions, Self.kin, skip: best).map(\.match) : []
        return LocalGuess(best, others: Array(Self.apart([best] + rest + kin).dropFirst().prefix(2)), confidence: score)
    }

    /// Câu vốn không cần dấu, như "15*23" hay "ping": luật có dấu cũng nhận ra đúng việc đó.
    private func sameWithMarks(_ said: String, _ best: LocalMatch, _ actions: LocalActions) -> Bool {
        if best.id == "59" || best.id == "138" { return true }
        let m = actions.tried(said, plain: false, most: 1).first
        return m?.id == best.id && m?.op == best.op
    }

    /// Các lệnh có câu mẫu giống câu này, điểm từ 0 đến 100, giống nhất đứng trước.
    private func alike(_ said: String, _ actions: LocalActions, _ least: Int, skip: LocalMatch? = nil) -> [(match: LocalMatch, score: Int)] {
        let plain = LocalActions.unmarked(said)
        if actions.elsewhere(said) { return [] }
        let words = actions.bare(said).lowercased().components(separatedBy: " ").filter { !$0.isEmpty }
        guard (2...10).contains(words.count) else { return [] }
        let mine = Set(words.map(LocalMath.fold)), spoken = Set(words)
        func list(_ all: [String]) -> Set<String> { Set(plain ? all.map(LocalMath.fold) : all) }
        let guards = list(actions.guards).intersection(spoken), heavy = list(actions.heavy)
        let total = mine.reduce(0) { $0 + (weight[$1] ?? 10) }
        var out: [(match: LocalMatch, score: Int)] = []
        for s in samples {
            if let skip, s.match.id == skip.id, s.match.op == skip.op { continue }
            let theirs = plain ? Set(s.folded) : s.marked
            // Không đoán "hẹn giờ" thành "dừng hẹn giờ".
            if !guards.isSubset(of: theirs) || skip == nil && !heavy.intersection(theirs).isSubset(of: spoken) { continue }
            let both = s.folded.reduce(0) { $0 + (mine.contains($1) ? weight[$1]! : 0) }
            let score = 200 * both / (total + s.folded.reduce(0) { $0 + weight[$1]! })
            if score >= least { out.append((s.match, score)) }
        }
        // Điểm bằng nhau thì giữ thứ tự của tệp luật.
        return out.enumerated().sorted { ($1.element.score, $0.offset) < ($0.element.score, $1.offset) }.map(\.element)
    }

    static func due(_ m: LocalMatch, _ now: Date, _ cal: Calendar) -> Date { LocalClock.at(m.args, now: now, guess: timed[m.id] ?? false, cal) }

    /// Câu nói "6 giờ" chưa rõ sáng hay chiều, giờ đã chọn một nửa ngày.
    private static func atHour(_ m: LocalMatch, _ at: Date, _ cal: Calendar) -> LocalMatch {
        let c = cal.dateComponents([.hour, .minute], from: at)
        var out = m
        out.args["vague"] = nil
        out.args["time"] = String(format: "%02d:%02d", c.hour!, c.minute!)
        return out
    }

    /// Bỏ các lệnh trùng, và bỏ "mở ứng dụng" khi đã có lệnh khớp hơn: luật đó nhận mọi câu bắt đầu bằng "mở".
    private static func apart(_ found: [LocalMatch]) -> [LocalMatch] {
        var out: [LocalMatch] = []
        for m in found {
            let same = out.contains { $0.id == m.id && $0.op == m.op && $0.args["time"] == m.args["time"] || $0.eg.lowercased() == m.eg.lowercased() && $0.args == m.args }
            if !same, out.isEmpty || m.id != "171" { out.append(m) }
        }
        return out
    }
}
