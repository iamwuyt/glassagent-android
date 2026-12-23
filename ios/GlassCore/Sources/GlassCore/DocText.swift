import Foundation
#if canImport(FoundationXML)
import FoundationXML
#endif

/// Lấy chữ trong tệp đính kèm: Word, Excel, PowerPoint và mọi tệp văn bản. Trình bày giống bản PC (backend/file_analyzer.py)
/// và Android (ai/DocText.kt). PDF do app đọc bằng PDFKit.
public struct DocText: Sendable {
    public static let maxChars = 14_000
    private static let maxRows = 120
    private static let maxSheets = 4

    /// Giải nén dữ liệu DEFLATE; Foundation trên Linux không có nên truyền từ ngoài vào.
    let inflate: @Sendable (Data) -> Data?

    public init(inflate: @escaping @Sendable (Data) -> Data?) { self.inflate = inflate }

    /// nil là loại tệp không có chữ để đọc.
    public func read(_ name: String, _ data: Data) -> String? {
        let text: String?
        switch (name as NSString).pathExtension.lowercased() {
        case "docx": text = docx(data)
        case "xlsx": text = xlsx(data)
        case "pptx": text = pptx(data)
        default: text = Self.plain(data)
        }
        return text.map(Self.clip)
    }

    public static func clip(_ text: String) -> String {
        let t = text.trimmed
        return t.count > maxChars ? t.prefix(maxChars) + "\n...(đã rút gọn bớt phần cuối)" : t
    }

    /// Đoạn gửi kèm câu hỏi để AI biết phần nào là nội dung tệp.
    public static func block(_ name: String, _ text: String) -> String {
        "\n\n=== NỘI DUNG TỆP ĐÍNH KÈM (\(name)) ===\n\(text)\n=== HẾT TỆP ĐÍNH KÈM ==="
    }

    private static func plain(_ data: Data) -> String? {
        guard !data.prefix(4096).contains(0) else { return nil }
        let s = String(decoding: data, as: UTF8.self)
        return s.hasPrefix("\u{FEFF}") ? String(s.dropFirst()) : s
    }

    private func docx(_ data: Data) -> String? {
        guard let body = Zip(data, inflate)?.read("word/document.xml") else { return nil }
        var out = ""
        XmlTags.walk(body, text: ["w:t"]) { tag, _, text in
            switch tag {
            case "w:t": out += text
            case "w:tab": out += "\t"
            case "w:p": out += "\n"
            default: break
            }
        }
        return out.components(separatedBy: "\n").filter { !$0.trimmed.isEmpty }.joined(separator: "\n")
    }

    private func xlsx(_ data: Data) -> String? {
        guard let zip = Zip(data, inflate) else { return nil }
        var shared: [String] = []
        if let table = zip.read("xl/sharedStrings.xml") {
            var item = ""
            XmlTags.walk(table, text: ["t"]) { tag, _, text in
                if tag == "t" { item += text }
                if tag == "si" { shared.append(item); item = "" }
            }
        }
        let sheets = Self.numbered(zip.names.filter { $0.hasPrefix("xl/worksheets/sheet") && $0.hasSuffix(".xml") }).prefix(Self.maxSheets)
        guard !sheets.isEmpty else { return nil }
        var out: [String] = []
        for (i, name) in sheets.enumerated() {
            out.append("--- Sheet \(i + 1) ---")
            guard let sheet = zip.read(name) else { continue }
            var row: [String] = [], cell = "", rows = 0
            XmlTags.walk(sheet, text: ["v", "t"]) { tag, attrs, text in
                switch tag {
                case "v", "t": cell += text
                case "c":
                    if attrs["t"] == "s", let n = Int(cell), shared.indices.contains(n) { cell = shared[n] }
                    row.append(cell.trimmed)
                    cell = ""
                case "row":
                    if row.contains(where: { !$0.isEmpty }) {
                        rows += 1
                        if rows <= Self.maxRows { out.append(row.joined(separator: " | ")) } else if rows == Self.maxRows + 1 { out.append("...(đã rút gọn)") }
                    }
                    row = []
                default: break
                }
            }
        }
        return out.joined(separator: "\n")
    }

    private func pptx(_ data: Data) -> String? {
        guard let zip = Zip(data, inflate) else { return nil }
        let slides = Self.numbered(zip.names.filter { $0.hasPrefix("ppt/slides/slide") && $0.hasSuffix(".xml") })
        guard !slides.isEmpty else { return nil }
        var out: [String] = []
        for (i, name) in slides.enumerated() {
            guard let slide = zip.read(name) else { continue }
            var words: [String] = []
            XmlTags.walk(slide, text: ["a:t"]) { tag, _, text in if tag == "a:t", !text.trimmed.isEmpty { words.append(text.trimmed) } }
            if !words.isEmpty { out.append("[Slide \(i + 1)] " + words.joined(separator: " ")) }
        }
        return out.joined(separator: "\n")
    }

    private static func numbered(_ names: [String]) -> [String] {
        func number(_ s: String) -> Int { Int(s.filter(\.isNumber)) ?? 0 }
        return names.sorted { number($0) < number($1) }
    }
}

/// Đọc mục lục ở cuối tệp ZIP rồi lấy từng phần theo tên.
struct Zip {
    private struct Entry { let method: Int, packed: Int, offset: Int }
    private let bytes: [UInt8]
    private let entries: [String: Entry]
    private let inflate: (Data) -> Data?
    var names: [String] { Array(entries.keys) }

    init?(_ data: Data, _ inflate: @escaping (Data) -> Data?) {
        let b = [UInt8](data)
        func num(_ at: Int, _ size: Int) -> Int { at >= 0 && at + size <= b.count ? (0..<size).reduce(0) { $0 | Int(b[at + $1]) << (8 * $1) } : 0 }
        // Bản ghi cuối mục lục dài 22 byte, sau đó có thể còn lời ghi chú tối đa 64 KB.
        guard b.count >= 22, let end = stride(from: b.count - 22, through: max(0, b.count - 65_557), by: -1).first(where: { num($0, 4) == 0x0605_4B50 }) else { return nil }
        var found: [String: Entry] = [:]
        var at = num(end + 16, 4)
        for _ in 0..<num(end + 10, 2) {
            guard num(at, 4) == 0x0201_4B50 else { return nil }
            let name = num(at + 28, 2)
            guard at + 46 + name <= b.count else { return nil }
            // Tệp nén nhỏ có thể bung ra rất lớn.
            guard num(at + 24, 4) <= 24 << 20 else { return nil }
            found[String(decoding: b[(at + 46)..<(at + 46 + name)], as: UTF8.self)] = Entry(method: num(at + 10, 2), packed: num(at + 20, 4), offset: num(at + 42, 4))
            at += 46 + name + num(at + 30, 2) + num(at + 32, 2)
        }
        bytes = b
        entries = found
        self.inflate = inflate
    }

    func read(_ name: String) -> Data? {
        guard let e = entries[name], e.offset + 30 <= bytes.count else { return nil }
        func half(_ at: Int) -> Int { Int(bytes[at]) | Int(bytes[at + 1]) << 8 }
        let start = e.offset + 30 + half(e.offset + 26) + half(e.offset + 28)
        guard start + e.packed <= bytes.count else { return nil }
        let raw = Data(bytes[start..<(start + e.packed)])
        return e.method == 0 ? raw : e.method == 8 ? inflate(raw) : nil
    }
}

/// Báo mỗi khi một thẻ đóng lại, kèm thuộc tính và chữ của chính nó (chỉ lấy chữ của các thẻ cần đọc).
final class XmlTags: NSObject, XMLParserDelegate {
    typealias End = (_ tag: String, _ attrs: [String: String], _ text: String) -> Void

    private let wanted: Set<String>
    private let end: End
    private var open: [[String: String]] = []
    private var words = ""
    private var reading = false

    private init(_ wanted: Set<String>, _ end: @escaping End) { self.wanted = wanted; self.end = end }

    static func walk(_ data: Data, text: Set<String>, end: End) {
        withoutActuallyEscaping(end) { end in
            let reader = XmlTags(text, end)
            let parser = XMLParser(data: data)
            parser.delegate = reader
            parser.parse()
            parser.delegate = nil
        }
    }

    func parser(_ parser: XMLParser, didStartElement tag: String, namespaceURI: String?, qualifiedName: String?, attributes: [String: String] = [:]) {
        open.append(attributes)
        if wanted.contains(tag) { reading = true; words = "" }
    }

    func parser(_ parser: XMLParser, foundCharacters s: String) { if reading { words += s } }

    func parser(_ parser: XMLParser, didEndElement tag: String, namespaceURI: String?, qualifiedName: String?) {
        let mine = wanted.contains(tag)
        end(tag, open.popLast() ?? [:], mine ? words : "")
        if mine { reading = false }
    }
}
