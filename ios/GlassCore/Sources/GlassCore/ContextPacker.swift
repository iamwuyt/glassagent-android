import Foundation

/// Ước lượng hơi dư số token (so với bộ đếm o200k thì dư khoảng 5 đến 30%).
/// PC (context_packer.py) và Android (TokenBudget.kt) dùng đúng công thức này; dữ liệu đối chiếu ở lumi-doi-chieu/tokens.json.
public enum TokenBudget {
    private enum Kind { case letters, digits, other }

    private static func kind(_ c: UInt32) -> Kind {
        switch c {
        case 0x30...0x39: return .digits
        case 0x61...0x7A, 0x41...0x5A, 0xC0...0x24F, 0x300...0x36F, 0x1E00...0x1EFF: return .letters
        default: return .other
        }
    }

    private static func single(_ c: UInt32) -> Int {
        if c == 0x0A { return 60 }
        if c <= 0x20 || c == 0xA0 { return 8 }
        if c <= 0xBF || (0x2000...0x2E7F).contains(c) { return 85 }
        return c < 0x2000 ? 70 : c < 0x10000 ? 125 : 300
    }

    public static func estimate(_ text: String) -> Int {
        var cost = 0, run = Kind.other, length = 0, ascii = true
        func close() {
            switch run {
            case .other: break
            case .digits: cost += max(100, length * 55)
            case .letters: cost += !ascii ? max(135, length * 34) : length > 16 ? length * 50 : max(105, length * 25)
            }
            length = 0
            ascii = true
        }
        for scalar in text.unicodeScalars {
            let c = scalar.value, k = kind(c)
            if k != run { close() }
            run = k
            if k == .other { cost += single(c) } else {
                length += 1
                if c > 0x7F { ascii = false }
            }
        }
        close()
        return (cost + 99) / 100
    }

    /// Cắt chữ cho vừa số token. `ends` giữ cả đầu và cuối (câu hỏi thường nằm ở một trong hai đầu).
    public static func cut(_ text: String, _ limit: Int, ends: Bool = false) -> String {
        if estimate(text) <= limit { return text }
        let mark = ends ? "\n… (đã rút gọn phần giữa) …\n" : "… (đã rút gọn)"
        if limit <= estimate(mark) { return "" }
        let chars = Array(text)
        func build(_ size: Int) -> String {
            let tail = ends ? size / 3 : 0
            return String(chars.prefix(size - tail)).trimmed + mark + String(chars.suffix(tail)).trimmed
        }
        var low = 0, high = chars.count
        while low < high {
            let mid = (low + high + 1) / 2
            if estimate(build(mid)) <= limit { low = mid } else { high = mid - 1 }
        }
        return low == 0 ? "" : build(low)
    }
}

/// Gói mỗi lượt gọi AI vào 8.000 token, tính cả chỗ chừa cho câu trả lời và ảnh, giống bản PC và Android.
public enum ContextPacker {
    public static let total = 8000
    /// Chỉ dùng khi chữ của chính người dùng (câu dán dài, tệp) không lọt vào `total` và hãng đọc được nhiều hơn.
    static let wide = 32000
    static let imageTokens = 1600
    static let keepTurns = 3
    static let output = 2000
    private static let summaryTokens = 700

    public static let lumiCore = """
    Bạn là Lumi, trợ lý AI của GlassAgent.
    - Viết tiếng Việt tự nhiên, ngắn gọn, vào thẳng việc (người dùng muốn ngôn ngữ khác thì theo họ). Xưng "Lumi", gọi người dùng bằng tên nếu biết, không thì gọi "bạn".
    - Không dùng emoji. Câu chữ cho người đọc viết "và" thay cho ký tự "&"; địa chỉ web, lệnh và mã nguồn thì giữ nguyên.
    - Lumi không có giọng nói: không viết lời thoại hay ghi chú để đọc thành tiếng.
    - Chỉ nói đã gửi, đã xóa, đã làm xong khi hệ thống báo thành công. Không bịa; thiếu dữ liệu thì nói thẳng là thiếu.
    - Gặp lỗi thì giải thích dễ hiểu trong 1 đến 2 câu kèm 1 cách khắc phục, không chép mã lỗi thô.
    """
    static let jsonGuard = "\n\nĐẦU RA: đúng 1 đối tượng JSON hợp lệ theo mẫu trên, không bọc markdown, không thêm chữ nào ngoài JSON."
    static let textGuard = "\n\nĐẦU RA: câu trả lời bằng chữ hoặc Markdown gọn, không trả về JSON trừ khi được hỏi."

    static func isSmallWindow(_ provider: String) -> Bool { provider == "groq" }

    public static func chatSystem(now: Date = Date(), zone: TimeZone = .current) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let c = cal.dateComponents([.year, .month, .day, .weekday, .hour, .minute], from: now)
        let hour = c.hour ?? 0
        let part = hour < 5 || hour >= 22 ? "đêm" : hour < 11 ? "sáng" : hour < 13 ? "trưa" : hour < 18 ? "chiều" : "tối"
        let day = ["Chủ nhật", "thứ Hai", "thứ Ba", "thứ Tư", "thứ Năm", "thứ Sáu", "thứ Bảy"][(c.weekday ?? 1) - 1]
        let time = String(format: "%02d:%02d", hour, c.minute ?? 0)
        let date = String(format: "%02d/%02d/%d", c.day ?? 0, c.month ?? 0, c.year ?? 0)
        return lumiCore + "\n\nBây giờ: \(time) \(part), \(day) ngày \(date). Máy: iPhone. Không gian: Trò chuyện." + textGuard
    }

    /// Số token của cả lượt gọi, chưa kể câu trả lời.
    static func size(system: String?, _ turns: [ChatTurn]) -> Int {
        TokenBudget.estimate(system ?? "") + turns.reduce(0) { $0 + TokenBudget.estimate($1.text) + $1.images.count * imageTokens }
    }

    /// Câu hỏi hiện tại và 3 lượt gần nhất giữ nguyên, lượt cũ hơn nén thành tóm tắt ngắn đặt trước tin đầu.
    /// Hãng có cửa sổ nhỏ thì phần quá dài bị cắt bớt.
    static func fit(system: String?, _ turns: [ChatTurn], provider: String) -> [ChatTurn] {
        let all = ChatTurn.normalize(turns)
        guard var ask = all.last else { return all }
        // Mỗi lượt bắt đầu bằng tin của người dùng và gồm cả câu trả lời sau đó.
        var rounds: [[ChatTurn]] = []
        for t in all.dropLast() {
            if t.role == .user || rounds.isEmpty { rounds.append([t]) } else { rounds[rounds.count - 1].append(t) }
        }
        let recent = rounds.suffix(keepTurns).flatMap { $0 }
        let older = Array(rounds.dropLast(keepTurns))

        let fixed = size(system: system, (recent + [ask]).map { ChatTurn($0.role, "", images: $0.images) }) + output
        var room = max(total - fixed, 500)
        let fromUser = (recent + [ask]).filter { $0.role == .user }.reduce(0) { $0 + TokenBudget.estimate($1.text) }
        if fromUser > room && !isSmallWindow(provider) { room = wide - fixed }

        // Câu hỏi hiện tại được chỗ trước, nhưng vẫn chừa một ít cho hội thoại để AI hiểu "cái đó" là cái gì.
        ask.text = TokenBudget.cut(ask.text, room - (recent.isEmpty ? 0 : room / 8), ends: true)
        room -= TokenBudget.estimate(ask.text)
        var out = shrink(recent, room)
        room -= size(system: nil, out.map { ChatTurn($0.role, $0.text) })
        out.append(ask)
        let summary = summarize(older, min(room - 20, summaryTokens))
        if !summary.isEmpty { out[0].text = summary + "\n\n" + out[0].text }
        return out
    }

    /// Lượt gần nhất giữ nguyên khi còn chỗ; chật thì cắt ngắn tin dài, tin ngắn vẫn nguyên.
    private static func shrink(_ turns: [ChatTurn], _ room: Int) -> [ChatTurn] {
        let sizes = turns.map { TokenBudget.estimate($0.text) }
        if sizes.reduce(0, +) <= room { return turns }
        var left = room, out = turns
        for (n, i) in turns.indices.sorted(by: { sizes[$0] < sizes[$1] }).enumerated() {
            let limit = min(sizes[i], left / (turns.count - n))
            left -= limit
            out[i].text = TokenBudget.cut(turns[i].text, limit, ends: true)
        }
        return ChatTurn.normalize(out)
    }

    private static func summarize(_ rounds: [[ChatTurn]], _ limit: Int) -> String {
        let title = "(Tóm tắt phần trò chuyện trước, để tham khảo)"
        var room = limit - TokenBudget.estimate(title)
        var lines: [String] = []
        for r in rounds.reversed() {
            let line = "- " + r.prefix(2).map { t in
                let flat = t.text.split(whereSeparator: \.isWhitespace).joined(separator: " ")
                return (t.role == .user ? "Người dùng: " : "Lumi: ") + flat.prefix(110) + (flat.count > 110 ? "…" : "")
            }.joined(separator: " | ")
            let cost = TokenBudget.estimate(line) + 1
            if cost > room { break }
            room -= cost
            lines.insert(line, at: 0)
        }
        return lines.isEmpty ? "" : title + "\n" + lines.joined(separator: "\n")
    }
}
