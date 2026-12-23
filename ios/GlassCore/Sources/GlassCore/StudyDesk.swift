import Foundation

/// Thẻ từ vựng và ghi chú hằng ngày, nằm trong thư mục GlassAgent ở app Tệp. Cùng dạng tệp với PC và Android.
public struct StudyDesk {
    public static let cards = "Từ vựng.csv", notes = "Ghi chú"
    private static let maxCards = 5000, hardMark = "x", columns = ["Từ", "Nghĩa", "Khó", "Lần xem"]
    private static let means = try! NSRegularExpression(pattern: #"\s+(?:nghĩa là|là|=)\s+"#, options: .caseInsensitive)
    private static let tags = ["quan-trong": "Quan trọng", "y-tuong": "Ý tưởng"]

    struct Card: Equatable {
        var word: String, means: String, hard = false, seen = 0
    }

    let folder: URL
    /// Từ trên thẻ đang mở.
    public var shown: String

    public init(folder: URL, shown: String = "") {
        self.folder = folder
        self.shown = shown
    }

    /// Tệp mà tác vụ này sẽ sửa hoặc tạo, để app nhớ bản trước khi sửa. nil: chỉ đọc.
    public func touched(_ m: LocalMatch, _ d: LocalDesk) -> URL? {
        switch m.act {
        case "371": return m.op == "export" ? folder.appending(path: Self.hardFile(d)) : m.op == "flip" ? nil : folder.appending(path: Self.cards)
        case "372": return folder.appending(path: Self.cards)
        case "321", "322": return today(d)
        case "325": return papers().first?.url
        default: return nil
        }
    }

    /// nil: không thuộc nhóm này.
    public mutating func run(_ m: LocalMatch, _ d: LocalDesk) throws -> Said? {
        let text = m.args["text"] ?? ""
        switch m.act {
        case "371": return try study(m.op, d)
        case "372": return try add(text)
        case "321":
            if !FileManager.default.fileExists(atPath: today(d).path) { try write(head(d), to: today(d)) }
            return Said("Ghi chú hôm nay, trong \(Self.place(today(d), folder)):\n\n\(body(today(d)))")
        case "322":
            let old = read(today(d)) ?? head(d)
            try write(old + "- \(d.clock(d.now)) \(text)\n", to: today(d))
            return Said("Đã ghi vào ghi chú hôm nay: \(text)")
        case "325":
            let paper = try last(), mark = "#" + (m.args["tag"] ?? ""), name = Self.tags[m.args["tag"] ?? ""] ?? "", now = read(paper.url) ?? ""
            if now.contains(mark) { return Said("\"\(paper.title)\" đã có thẻ \(name) rồi.") }
            try write(now + "\n\(mark)\n", to: paper.url)
            return Said("Đã gắn thẻ \(name) cho \"\(paper.title)\".")
        case "326":
            let paper = try last(), c = d.cal.dateComponents([.day, .month], from: paper.at)
            return Said("\"\(paper.title)\", sửa lần cuối lúc \(d.clock(paper.at)) \(String(format: "%02d/%02d", c.day!, c.month!)).\n\n\(body(paper.url))")
        default: return nil
        }
    }

    /// "GlassAgent/Ghi chú/2026-12-23.md" cho người dùng đọc.
    public static func place(_ url: URL, _ folder: URL) -> String {
        url.deletingLastPathComponent().lastPathComponent == notes ? "GlassAgent/\(notes)/\(url.lastPathComponent)" : "GlassAgent/\(url.lastPathComponent)"
    }

    // MARK: Tệp

    private func read(_ url: URL) -> String? { try? String(contentsOf: url, encoding: .utf8) }

    private func write(_ text: String, to url: URL) throws {
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try Data(text.utf8).write(to: url, options: .atomic)
        } catch { throw DayBook.Problem(text: "Không ghi được tệp \(url.lastPathComponent), máy có thể đã đầy.") }
    }

    private func today(_ d: LocalDesk) -> URL { folder.appending(path: Self.notes).appending(path: d.today + ".md") }
    private func head(_ d: LocalDesk) -> String { "# Ghi chú \(d.full(d.now, padded: true))\n\n" }
    private func body(_ url: URL) -> String { String((read(url) ?? "").trimmed.prefix(4000)) }

    /// Mọi ghi chú .md và .txt, mới sửa đứng trước.
    private func papers() -> [(url: URL, title: String, at: Date)] {
        [folder, folder.appending(path: Self.notes)].flatMap { (try? FileManager.default.contentsOfDirectory(at: $0, includingPropertiesForKeys: [.contentModificationDateKey])) ?? [] }
            .filter { ["md", "txt"].contains($0.pathExtension.lowercased()) }
            .map { ($0, $0.deletingPathExtension().lastPathComponent, (try? $0.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate ?? .distantPast) }
            .sorted { ($0.at, $0.title) > ($1.at, $1.title) }
    }

    private func last() throws -> (url: URL, title: String, at: Date) {
        guard let p = papers().first else { throw DayBook.Problem(text: "Bạn chưa có ghi chú nào. Nói \"thêm vào ghi chú hôm nay\" rồi tới nội dung nhé.") }
        return p
    }

    // MARK: Thẻ từ

    private static func hardFile(_ d: LocalDesk) -> String { "Từ khó \(d.today).csv" }

    func deck() -> [Card] {
        guard let text = read(folder.appending(path: Self.cards)) else { return [] }
        return LocalCommon.csvRows(text.replacingOccurrences(of: "\u{FEFF}", with: "")).dropFirst().map { $0 + ["", "", ""] }.filter { !$0[0].isEmpty }
            .map { Card(word: $0[0], means: $0[1], hard: !$0[2].trimmed.isEmpty, seen: Int($0[3]) ?? 0) }
    }

    private static func table(_ cards: [Card]) -> String {
        "\u{FEFF}" + LocalCommon.csvRow(columns) + cards.map { LocalCommon.csvRow([$0.word, $0.means, $0.hard ? hardMark : "", String($0.seen)]) }.joined()
    }

    private mutating func study(_ op: String, _ d: LocalDesk) throws -> Said {
        var all = deck()
        let file = folder.appending(path: Self.cards)
        guard !all.isEmpty else { throw DayBook.Problem(text: "Bạn chưa có thẻ từ nào. Ví dụ: \"thêm từ mới resilient là kiên cường\".") }
        if op == "export" {
            let hard = all.filter(\.hard), to = folder.appending(path: Self.hardFile(d))
            guard !hard.isEmpty else { throw DayBook.Problem(text: "Chưa có từ nào được đánh dấu khó. Lúc ôn thẻ bạn nói \"từ này khó\" nhé.") }
            try write(Self.table(hard), to: to)
            return Said("Đã xuất \(hard.count) từ khó vào \(Self.place(to, folder))")
        }
        let here = all.firstIndex { $0.word == shown }
        if op == "next" {
            // Từ khó được hỏi lại sớm hơn: coi như đã xem ít hơn ba lần.
            func turn(_ i: Int) -> Int { all[i].seen - (all[i].hard ? 3 : 0) }
            let others = all.indices.filter { $0 != here }, pool = others.isEmpty ? Array(all.indices) : others, low = pool.map(turn).min()!
            let i = pool.filter { turn($0) == low }.randomElement()!
            all[i].seen += 1
            try write(Self.table(all), to: file)
            shown = all[i].word
            return Said("\(all[i].word)\nBạn thử nhớ nghĩa, rồi nói \"lật thẻ\" để xem.")
        }
        guard let here else { throw DayBook.Problem(text: "Chưa có thẻ nào đang mở. Bạn nói \"thẻ tiếp theo\" trước nhé.") }
        if op == "flip" { return Said("\(all[here].word): \(all[here].means)") }
        all[here].hard = true
        try write(Self.table(all), to: file)
        return Said("Đã đánh dấu \"\(all[here].word)\" là từ khó, mình sẽ hỏi lại sớm hơn.")
    }

    private func add(_ said: String) throws -> Said {
        let cut = Self.means.firstMatch(in: said, range: NSRange(said.startIndex..., in: said)).flatMap { Range($0.range, in: said) }
        let trim = CharacterSet(charactersIn: " .\"'")
        let parts = cut.map { [said[..<$0.lowerBound], said[$0.upperBound...]].map { String($0).trimmingCharacters(in: trim) } } ?? []
        guard parts.count == 2, !parts.contains(where: \.isEmpty) else { throw DayBook.Problem(text: "Bạn nói đủ từ và nghĩa, ví dụ: \"thêm từ mới resilient là kiên cường\".") }
        let word = String(parts[0].prefix(120)), means = String(parts[1].prefix(500))
        var all = deck()
        let old = all.firstIndex { LocalMath.fold($0.word) == LocalMath.fold(word) }
        guard old != nil || all.count < Self.maxCards else { throw DayBook.Problem(text: "Bộ thẻ đã có \(Self.maxCards) từ, bạn xóa bớt trong tệp \(Self.cards) nhé.") }
        if let old { all[old].means = means } else { all.append(Card(word: word, means: means)) }
        try write(Self.table(all), to: folder.appending(path: Self.cards))
        return Said(old != nil ? "Đã sửa nghĩa của \"\(word)\" thành \(means)." : "Đã thêm \"\(word)\": \(means). Bộ thẻ có \(all.count) từ.")
    }
}
