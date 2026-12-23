import Foundation

/// Cách trả lại các việc vừa làm tại máy, chỉ nhớ trong lúc app đang mở. Quy tắc giống PC (registry.py) và Android (Undo.kt).
/// `Back` là hàm trả lại; nil nghĩa là việc đó không trả lại được.
public struct UndoList<Back> {
    private struct Step {
        let id: Int
        let label: String
        let back: Back?
    }

    private var steps: [Step] = []
    /// Tăng sau mỗi lần ghi, để biết một việc đã tự ghi cách hoàn tác hay chưa.
    public private(set) var mark = 0

    public init() {}

    public mutating func push(_ label: String, _ back: Back?) {
        mark += 1
        steps.append(Step(id: mark, label: label, back: back))
        if steps.count > 20 { steps.removeFirst() }
    }

    /// Gộp mọi việc ghi được từ sau `old` thành một lần hoàn tác. `join` nhận các hàm theo thứ tự cần chạy: việc sau trả lại trước.
    public mutating func merge(since old: Int, _ label: String, _ join: ([Back]) -> Back) {
        let backs = steps.filter { $0.id > old }.compactMap(\.back)
        steps.removeAll { $0.id > old }
        if !backs.isEmpty { push(label, join(backs.reversed())) }
    }

    /// Lấy việc cần trả lại ra khỏi danh sách, kèm câu trả lời.
    public mutating func take() -> (text: String, ok: Bool, back: Back?) {
        guard let last = steps.popLast() else { return ("Chưa có việc nào để hoàn tác kể từ lúc mở GlassAgent.", false, nil) }
        if let back = last.back { return ("Đã hoàn tác: \(last.label).", true, back) }
        while let s = steps.last, s.back == nil { steps.removeLast() }
        let more = steps.last.map { " Nói \"hoàn tác\" lần nữa nếu bạn muốn trả lại việc trước đó: \($0.label)." } ?? ""
        return ("Việc vừa rồi (\(last.label)) không hoàn tác được." + more, true, nil)
    }
}
