import Foundation

/// Việc Apple không cho app tự làm (âm lượng, Wi-Fi, khóa máy…) thì nhờ một phím tắt một tác vụ trong app Phím tắt.
/// Người dùng tạo mỗi phím tắt đúng một lần, tên phải trùng với `name`.
public struct AppleShortcut: Equatable, Sendable, Identifiable {
    public let name: String
    /// Từ khóa để tìm tác vụ, tên tiếng Anh, và lựa chọn trong tác vụ.
    let search, action, choice: String
    /// Quay lại GlassAgent khi xong. Khóa màn hình thì không.
    var returns = true

    public var id: String { name }

    public var steps: [String] {
        [
            "Trong app Phím tắt vừa mở, bấm Tìm kiếm tác vụ, gõ \"\(search)\" rồi chọn tác vụ có tên tiếng Anh là \(action).",
            choice,
            "Bấm tên phím tắt ở đầu màn hình, chọn Đổi tên, dán tên \"\(name)\" (đã sao chép sẵn) rồi bấm Xong.",
        ]
    }

    public static let create = URL(string: "shortcuts://create-shortcut")!

    /// Mọi phím tắt mà app có thể cần, để tìm lại theo tên khi ứng dụng Phím tắt gọi về.
    public static let all: [AppleShortcut] = [
        ("01", "", ""), ("04", "on", ""), ("04", "off", ""), ("05", "on", "wifi"), ("05", "off", "wifi"), ("05", "on", "bluetooth"), ("05", "off", "bluetooth"),
        ("06", "", ""), ("10", "on", ""), ("10", "off", ""), ("61", "play", ""), ("61", "pause", ""), ("62", "next", ""), ("62", "prev", ""),
        ("87", "on", ""), ("87", "off", ""), ("88", "", ""),
        ("137", "on", ""), ("137", "off", ""), ("151", "on", ""), ("151", "off", ""), ("154", "on", ""), ("154", "off", ""), ("179", "on", ""), ("179", "off", ""),
    ].compactMap { of(LocalMatch(id: $0.0, name: "", tier: "", op: $0.1, args: ["what": $0.2])) }

    public static func of(_ m: LocalMatch) -> AppleShortcut? {
        let on = m.op == "on"
        let turn = on ? "Bật" : "Tắt"
        func toggle(_ what: String, _ search: String, _ action: String, _ extra: String = "") -> AppleShortcut {
            AppleShortcut(name: "Lumi \(turn) \(what)", search: search, action: action, choice: "Trong tác vụ đó, chọn \(turn)\(extra).")
        }
        switch m.id {
        case "01", "02":
            return AppleShortcut(name: "Lumi Âm lượng", search: "âm lượng", action: "Set Volume", choice: "Giữ vào số phần trăm trong tác vụ, chọn Đầu vào phím tắt (Shortcut Input).")
        case "04": return toggle("Không làm phiền", "tập trung", "Set Focus", " Không làm phiền")
        case "05" where m.op != "open":
            return m.args["what"] == "wifi" ? toggle("Wi-Fi", "Wi-Fi", "Set Wi-Fi") : toggle("Bluetooth", "Bluetooth", "Set Bluetooth")
        case "06": return AppleShortcut(name: "Lumi Khóa màn hình", search: "khóa màn hình", action: "Lock Screen", choice: "Tác vụ này không cần chọn gì thêm.", returns: false)
        case "10": return toggle("Tiết kiệm pin", "nguồn điện thấp", "Set Low Power Mode")
        case "61":
            let play = m.op == "play"
            return AppleShortcut(name: play ? "Lumi Phát nhạc" : "Lumi Dừng nhạc", search: "phát", action: "Play/Pause", choice: "Trong tác vụ đó, chọn \(play ? "Phát" : "Tạm dừng").")
        case "62":
            let next = m.op == "next"
            return AppleShortcut(name: next ? "Lumi Bài sau" : "Lumi Bài trước", search: "bỏ qua", action: next ? "Skip Forward" : "Skip Back", choice: "Để nguyên là \(next ? "bài tiếp theo" : "bài trước").")
        case "87": return toggle("Lái xe", "tập trung", "Set Focus", " Lái xe")
        case "88": return AppleShortcut(name: "Lumi Điểm phát", search: "điểm truy cập", action: "Set Personal Hotspot", choice: "Trong tác vụ đó, chọn Bật/Tắt (Toggle).")
        case "137": return toggle("Máy bay", "máy bay", "Set Airplane Mode")
        case "151": return toggle("Night Shift", "Night Shift", "Set Night Shift")
        case "154": return toggle("Đen trắng", "bộ lọc màu", "Set Color Filters", ". Rồi vào Cài đặt iPhone, Trợ năng, Màn hình và Cỡ chữ, Bộ lọc màu, chọn Thang độ xám một lần")
        case "179": // tự xoay là khi khóa hướng đang tắt
            return AppleShortcut(name: "Lumi \(turn) Tự xoay", search: "khóa hướng", action: "Set Orientation Lock", choice: "Trong tác vụ đó, chọn \(on ? "Tắt" : "Bật").")
        default: return nil
        }
    }

    /// Liên kết chạy phím tắt. Chưa có phím tắt thì app Phím tắt gọi lại glassagent://shortcut để hiện hướng dẫn.
    public func url(input: String) -> URL {
        var ok = CharacterSet.alphanumerics
        ok.insert(charactersIn: "-._~")
        func enc(_ s: String) -> String { s.addingPercentEncoding(withAllowedCharacters: ok) ?? "" }
        let back = "glassagent://shortcut?name=" + enc(name) + "&result="
        return URL(string: "shortcuts://x-callback-url/run-shortcut?name=\(enc(name))&input=text&text=\(enc(input))"
            + (returns ? "&x-success=\(enc(back + "ok"))" : "") + "&x-cancel=\(enc(back + "cancel"))&x-error=\(enc(back + "error"))")!
    }
}
