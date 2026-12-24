import Foundation

public typealias JSONObject = [String: Any]

/// Đọc và ghi JSON dạng từ điển (các gói tin và API đều có trường tùy chọn, nên không ép kiểu cứng).
public enum Json {
    public static func object(_ data: Data) -> JSONObject? {
        (try? JSONSerialization.jsonObject(with: data)) as? JSONObject
    }

    public static func object(_ text: String) -> JSONObject? { object(Data(text.utf8)) }

    public static func data(_ o: JSONObject) -> Data {
        (try? JSONSerialization.data(withJSONObject: o, options: [.sortedKeys, .withoutEscapingSlashes])) ?? Data("{}".utf8)
    }

    public static func string(_ o: JSONObject) -> String { String(decoding: data(o), as: UTF8.self) }

    /// Một giá trị bất kỳ viết thành chữ: chuỗi giữ nguyên, còn lại theo cách viết của JSON.
    public static func text(_ value: Any) -> String {
        value as? String ?? String(string(["v": value]).dropFirst(5).dropLast())
    }

    /// Lấy đối tượng JSON đầu tiên nằm lẫn trong câu trả lời của AI (có thể kèm ```json hoặc lời dẫn).
    public static func embedded(in text: String) -> JSONObject? {
        guard let a = text.firstIndex(of: "{"), let b = text.lastIndex(of: "}"), a < b else { return nil }
        return object(String(text[a...b]))
    }
}

public extension Dictionary where Key == String, Value == Any {
    func str(_ key: String, _ fallback: String = "") -> String { self[key] as? String ?? fallback }
    func int(_ key: String, _ fallback: Int = 0) -> Int { (self[key] as? NSNumber)?.intValue ?? fallback }
    func bool(_ key: String, _ fallback: Bool = false) -> Bool { (self[key] as? NSNumber)?.boolValue ?? fallback }
    func obj(_ key: String) -> JSONObject? { self[key] as? JSONObject }
    func list(_ key: String) -> [JSONObject] { (self[key] as? [Any])?.compactMap { $0 as? JSONObject } ?? [] }
    func strings(_ key: String) -> [String] { (self[key] as? [Any])?.compactMap { $0 as? String } ?? [] }
}

public extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
