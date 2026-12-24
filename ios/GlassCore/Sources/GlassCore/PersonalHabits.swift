import Foundation

/// Một câu Lumi đã học.
public struct Habit: Codable, Equatable, Identifiable, Sendable {
    /// Câu người dùng nói, để hiện trong Cài đặt.
    public let said: String
    /// Mã tác vụ, hoặc `PersonalHabits.ai`.
    public let to: String
    public var op = ""
    /// Câu mẫu của lệnh gần nghĩa đã chọn; rỗng khi chính câu nói đã khớp lệnh đó.
    public var say = ""
    public var count = 1

    public var id: String { PersonalHabits.key(said) }
    public var ai: Bool { to == PersonalHabits.ai }

    public init(said: String, to: String, op: String = "", say: String = "", count: Int = 1) {
        (self.said, self.to, self.op, self.say, self.count) = (said, to, op, say, count)
    }
}

/// Thói quen nói của riêng người dùng: câu nào thì chạy lệnh nào, câu nào thì để AI. Chỉ nằm trong máy này.
///
/// Lumi học từ thẻ hỏi lại (xem LocalRunner.decide). Thói quen chỉ giúp hiểu đúng câu nói: lệnh và tầng an toàn luôn được đọc lại từ
/// rules.json mỗi lần chạy, nên việc Tầng Cam vẫn hỏi như thường. Cùng cách làm với habits_store.py (PC) và PersonalHabits.kt (Android).
public struct PersonalHabits: Codable, Equatable, Sendable {
    public static let ai = "always_ai"
    /// Đầy thì bỏ câu lâu nhất chưa dùng.
    static let most = 300
    private static let tiers: Set<String> = ["green", "orange"]

    /// Mới dùng đứng trước.
    public private(set) var items: [Habit] = []

    public init() {}

    /// Tệp lưu là một danh sách; mục nào hỏng thì bỏ mục đó.
    public init(from decoder: Decoder) throws {
        struct Maybe: Decodable {
            let habit: Habit?
            init(from decoder: Decoder) throws { habit = try? Habit(from: decoder) }
        }
        var seen: Set<String> = []
        items = try decoder.singleValueContainer().decode([Maybe].self).compactMap(\.habit).filter { !$0.id.isEmpty && seen.insert($0.id).inserted }
    }

    public func encode(to encoder: Encoder) throws {
        var box = encoder.singleValueContainer()
        try box.encode(items)
    }

    static func key(_ text: String) -> String { LocalActions.clean(text).lowercased() }

    /// Nhớ lệnh người dùng đã chọn cho câu này, nil là để AI. false: câu này không học được.
    ///
    /// Câu hẹn "6 giờ" chưa rõ sáng hay chiều thì không học, vì mỗi lần nói có thể là một giờ khác.
    @discardableResult
    public mutating func learn(_ text: String, _ picked: LocalMatch?, _ actions: LocalActions) -> Bool {
        guard let picked else {
            put(Habit(said: text.trimmed, to: Self.ai))
            return true
        }
        guard Self.tiers.contains(picked.tier) else { return false }
        for say in ["", picked.eg] {
            guard actions.matches(say.isEmpty ? text : say).contains(where: { $0.id == picked.id && $0.op == picked.op && $0.args == picked.args }) else { continue }
            put(Habit(said: text.trimmed, to: picked.id, op: picked.op, say: say))
            return true
        }
        return false
    }

    private mutating func put(_ habit: Habit) {
        var h = habit
        if let old = find(h.said), old.to == h.to, old.op == h.op, old.say == h.say { h.count = old.count + 1 }
        forget(h.said)
        items.insert(h, at: 0)
        if items.count > Self.most { items.removeLast(items.count - Self.most) }
    }

    public func find(_ text: String) -> Habit? {
        let k = Self.key(text)
        return items.first { $0.id == k }
    }

    /// Lệnh của thói quen này theo luật đang có. nil: câu để AI, hoặc bản mới đã bỏ lệnh đó.
    func match(_ h: Habit, _ text: String?, _ actions: LocalActions) -> LocalMatch? {
        actions.matches(h.say.isEmpty ? text ?? h.said : h.say).first { $0.id == h.to && $0.op == h.op && Self.tiers.contains($0.tier) }
    }

    public mutating func used(_ text: String) {
        guard var h = find(text) else { return }
        h.count += 1
        forget(text)
        items.insert(h, at: 0)
    }

    /// Tên việc của một câu đã học: "Tắt Wi-Fi", hoặc "Hỏi AI".
    public func name(_ h: Habit, _ actions: LocalActions?, now: Date = Date(), _ cal: Calendar = .local) -> String {
        if h.ai { return "Hỏi AI" }
        let s = actions.flatMap { match(h, nil, $0) }.map { LocalGuess.label($0, now: now, cal) } ?? actions?.names[h.to] ?? "Lệnh không còn nữa"
        return s.prefix(1).uppercased() + s.dropFirst()
    }

    public mutating func forget(_ text: String) {
        let k = Self.key(text)
        items.removeAll { $0.id == k }
    }

    /// Hoàn tác một lần xóa, đặt lại đúng chỗ cũ.
    public mutating func restore(_ h: Habit, at place: Int) {
        forget(h.said)
        items.insert(h, at: min(max(place, 0), items.count))
    }

    public mutating func clear() { items = [] }
}
