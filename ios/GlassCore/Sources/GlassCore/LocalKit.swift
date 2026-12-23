import Foundation

/// Người trong danh bạ. Cùng cách tìm với LumiActions.kt (Android).
public struct Contact: Equatable, Sendable {
    public let name, phone: String

    public init(name: String, phone: String) {
        self.name = name
        self.phone = phone
    }

    /// Tên không dấu, chữ thường, chỉ còn chữ và số.
    public static func plain(_ text: String) -> String { squeeze(LocalText.noTone(text).lowercased(), "[^a-z0-9]+") }

    private static func toned(_ text: String) -> String { squeeze(text.precomposedStringWithCanonicalMapping.lowercased(), #"[^\p{L}\p{Nd}]+"#) }

    private static func squeeze(_ s: String, _ junk: String) -> String { s.replacingOccurrences(of: junk, with: " ", options: .regularExpression).trimmed }

    /// Người khớp nhất với `said`: đúng cả tên trước, rồi mới tới tên có chứa đủ các chữ đã nói. Nói có dấu thì tìm người khớp
    /// cả dấu trước, để "Tuấn" không thành "Tuân".
    public static func matching(_ all: [Contact], _ said: String) -> [Contact] {
        func find(_ form: (String) -> String) -> [Contact] {
            let want = form(said)
            guard !want.isEmpty else { return [] }
            let same = all.filter { form($0.name) == want }
            return same.isEmpty ? all.filter { " \(form($0.name)) ".contains(" \(want) ") } : same
        }
        let exact = toned(said) == plain(said) ? [] : find(toned)
        var seen: Set<String> = []
        return (exact.isEmpty ? find(plain) : exact).filter { seen.insert(plain($0.name) + "|" + $0.phone.filter(\.isNumber)).inserted }
    }
}

/// Link phòng họp trong lịch và link điều khiển đèn.
public enum LocalLinks {
    private static let meet = #"^https://(?:[a-z0-9-]+\.)*(?:meet\.google\.com|zoom\.us|teams\.microsoft\.com|teams\.live\.com|webex\.com)/"#

    public static func meeting(in text: String) -> String? {
        LocalText.links(text).first { $0.range(of: meet, options: [.regularExpression, .caseInsensitive]) != nil }
    }

    /// Lý do link webhook không dùng được; nil là dùng được. Link http chỉ được trỏ vào mạng nhà vì nội dung đi không mã hóa.
    public static func hookProblem(_ link: String) -> String? {
        guard let u = URLComponents(string: link), let scheme = u.scheme?.lowercased(), ["http", "https"].contains(scheme), let host = u.host, !host.isEmpty else {
            return "Webhook cần là một link http hoặc https, ví dụ http://192.168.1.10:8123/api/webhook/den-ban"
        }
        return scheme == "https" || home(host.lowercased()) ? nil : "Link http chỉ dùng được cho thiết bị trong mạng nhà. Ra Internet thì cần https."
    }

    private static func home(_ host: String) -> Bool {
        let n = host.split(separator: ".", omittingEmptySubsequences: false).map { Int($0) }
        if n.count == 4, n.allSatisfy({ $0 != nil && (0...255).contains($0!) }) {
            let (a, b) = (n[0]!, n[1]!)
            return a == 10 || a == 127 || a == 192 && b == 168 || a == 172 && (16...31).contains(b) || a == 169 && b == 254
        }
        return host == "localhost" || !host.contains(".") || host.hasSuffix(".local") || host.hasSuffix(".lan") || host.hasSuffix(".home.arpa")
    }
}

/// Gói đánh thức máy tính đang tắt qua mạng nhà.
public enum WakeLan {
    /// 6 byte FF rồi 16 lần địa chỉ card mạng; nil nếu địa chỉ sai.
    public static func packet(_ mac: String) -> Data? {
        let parts = mac.components(separatedBy: CharacterSet(charactersIn: ":-")), bytes = parts.compactMap { $0.count == 2 ? UInt8($0, radix: 16) : nil }
        guard parts.count == 6, bytes.count == 6 else { return nil }
        return Data(repeating: 0xFF, count: 6) + (0..<16).flatMap { _ in bytes }
    }
}

/// Tính trên từng điểm ảnh, không cần thư viện đồ họa nên kiểm thử được. Cùng công thức với pictures.py (PC) và PictureActions.kt (Android).
public enum Pixels {
    /// Giấy trắng, chữ đậm: trừ nền sáng tối quanh từng chỗ rồi tăng tương phản. `gray` là ảnh xám, mỗi điểm một byte.
    public static func scanned(_ gray: [UInt8], _ w: Int, _ h: Int) -> [UInt8] {
        guard w > 0, h > 0, gray.count == w * h else { return gray }
        // Màu giấy: chỗ sáng nhất trong từng ô, rồi nội suy giữa các ô cho mượt.
        let cell = max(8, max(w, h) / 48), nx = (w + cell - 1) / cell, ny = (h + cell - 1) / cell
        var top = [Float](repeating: 0, count: nx * ny)
        for y in 0..<h {
            for x in 0..<w {
                let at = y / cell * nx + x / cell
                top[at] = max(top[at], Float(gray[y * w + x]))
            }
        }
        // Mỗi cột chỉ tính một lần xem nằm giữa hai ô nào.
        let across = (0..<w).map { x -> (Int, Int, Float) in
            let f = (Float(x) + 0.5) / Float(cell) - 0.5, low = Int(f.rounded(.down))
            return (min(nx - 1, max(0, low)), min(nx - 1, max(0, low + 1)), f - Float(low))
        }
        var out = gray
        for y in 0..<h {
            let f = (Float(y) + 0.5) / Float(cell) - 0.5, low = Int(f.rounded(.down)), v = f - Float(low)
            let a = min(ny - 1, max(0, low)) * nx, b = min(ny - 1, max(0, low + 1)) * nx
            for x in 0..<w {
                let (l, r, u) = across[x]
                let upper = top[a + l] * (1 - u) + top[a + r] * u, lower = top[b + l] * (1 - u) + top[b + r] * u
                let light = upper * (1 - v) + lower * v
                let flat = 255 - max(0, light - Float(gray[y * w + x]))
                out[y * w + x] = UInt8(min(255, max(0, (flat - 90) * 255 / 125)))
            }
        }
        return out
    }

    /// Các màu chiếm nhiều diện tích nhất, bỏ những màu gần như trùng nhau. `rgba` có 4 byte mỗi điểm.
    public static func palette(_ rgba: [UInt8], count: Int = 5) -> [[Int]] {
        var bins: [Int: [Int]] = [:]
        for i in stride(from: 0, to: rgba.count - 3, by: 4) {
            let (r, g, b) = (Int(rgba[i]), Int(rgba[i + 1]), Int(rgba[i + 2])), key = (r >> 5) * 64 + (g >> 5) * 8 + (b >> 5)
            var s = bins[key] ?? [0, 0, 0, 0]
            s[0] += r
            s[1] += g
            s[2] += b
            s[3] += 1
            bins[key] = s
        }
        var out: [[Int]] = []
        for (_, s) in bins.sorted(by: { ($1.value[3], $0.key) < ($0.value[3], $1.key) }) where out.count < count {
            let c = [s[0] / s[3], s[1] / s[3], s[2] / s[3]]
            if out.allSatisfy({ zip($0, c).reduce(0) { $0 + abs($1.0 - $1.1) } > 48 }) { out.append(c) }
        }
        return out
    }

    public static func code(_ c: [Int]) -> String { String(format: "#%02X%02X%02X", c[0], c[1], c[2]) }
}
