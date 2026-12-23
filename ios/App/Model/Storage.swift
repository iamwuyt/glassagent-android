import Foundation
import Security
import UIKit

/// API key và mã ghép nối nằm trong Keychain của iPhone, không ghi ra tệp thường.
enum Keychain {
    private static func query(_ account: String) -> [CFString: Any] {
        [kSecClass: kSecClassGenericPassword, kSecAttrService: "com.glassagent.ios", kSecAttrAccount: account]
    }

    static func load<T: Decodable>(_ account: String, as type: T.Type) -> T? {
        var q = query(account)
        q[kSecReturnData] = true
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return try? JSONDecoder().decode(type, from: d)
    }

    @discardableResult
    static func save<T: Encodable>(_ account: String, _ value: T?) -> Bool {
        guard let value, let d = try? JSONEncoder().encode(value) else {
            return SecItemDelete(query(account) as CFDictionary) == errSecSuccess
        }
        let change = [kSecValueData: d] as CFDictionary
        if SecItemUpdate(query(account) as CFDictionary, change) == errSecSuccess { return true }
        var q = query(account)
        q[kSecValueData] = d
        // Siri và Phím tắt có thể chạy app khi máy đang khóa.
        q[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(q as CFDictionary, nil) == errSecSuccess
    }
}

/// Ảnh Lumi đã vẽ, mỗi ảnh một tệp trong thư mục riêng của app.
enum Pictures {
    static func url(_ name: String) -> URL { folder.appending(path: name) }

    private static var folder: URL { URL.applicationSupportDirectory.appending(path: "images") }

    /// Trả về tên tệp; nil nếu dữ liệu không phải ảnh hoặc không ghi được.
    static func save(_ data: Data) -> String? {
        guard UIImage(data: data) != nil else { return nil }
        let name = UUID().uuidString + ".img"
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try data.write(to: url(name), options: .atomic)
            return name
        } catch { return nil }
    }

    static func delete(_ names: [String]) { names.forEach { try? FileManager.default.removeItem(at: url($0)) } }

    /// Xóa ảnh không còn nằm trong cuộc trò chuyện nào, ví dụ ảnh của phiên tạm đã đóng.
    static func sweep(keep: Set<String>) {
        Task.detached(priority: .background) {
            let all = (try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []
            delete(all.filter { !keep.contains($0) })
        }
    }
}

/// Lưu JSON trong thư mục riêng của app.
enum Disk {
    private static let fresh = 600.0

    /// Tổng số byte của mọi tệp trong một thư mục.
    static func weigh(_ folder: URL) -> Int {
        guard let all = FileManager.default.enumerator(at: folder, includingPropertiesForKeys: [.fileSizeKey]) else { return 0 }
        return all.reduce(0) { $0 + ((($1 as? URL).flatMap { try? $0.resourceValues(forKeys: [.fileSizeKey]).fileSize }) ?? 0) }
    }

    /// Xóa tệp tạm cũ hơn 10 phút, tệp mới hơn có thể đang được gửi. Trả về số byte lấy lại được.
    static func dropTemporary(except busy: Set<String>) -> Int {
        let all = (try? FileManager.default.contentsOfDirectory(at: .temporaryDirectory, includingPropertiesForKeys: [.contentModificationDateKey, .fileSizeKey, .isDirectoryKey])) ?? []
        var freed = 0
        for f in all where !busy.contains(f.lastPathComponent) {
            let about = try? f.resourceValues(forKeys: [.contentModificationDateKey, .fileSizeKey, .isDirectoryKey])
            guard let at = about?.contentModificationDate, Date().timeIntervalSince(at) > fresh else { continue }
            let size = about?.isDirectory == true ? weigh(f) : about?.fileSize ?? 0
            if (try? FileManager.default.removeItem(at: f)) != nil { freed += size }
        }
        return freed
    }

    private static func url(_ name: String) -> URL {
        let dir = URL.applicationSupportDirectory
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appending(path: name + ".json")
    }

    static func load<T: Decodable>(_ name: String, as type: T.Type) -> T? {
        (try? Data(contentsOf: url(name))).flatMap { try? JSONDecoder().decode(type, from: $0) }
    }

    /// Đọc cài đặt cũ đè lên giá trị mặc định, để thêm mục mới ở bản sau không làm mất cài đặt đã lưu.
    static func load<T: Codable>(_ name: String, over defaults: T) -> T {
        func object(_ d: Data?) -> [String: Any] { d.flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? [:] }
        let merged = object(try? JSONEncoder().encode(defaults)).merging(object(try? Data(contentsOf: url(name)))) { $1 }
        return (try? JSONSerialization.data(withJSONObject: merged)).flatMap { try? JSONDecoder().decode(T.self, from: $0) } ?? defaults
    }

    /// Tệp đã lưu có mục này chưa, để chuyển cài đặt cũ sang bản mới đúng một lần.
    static func has(_ name: String, key: String) -> Bool {
        let saved = (try? Data(contentsOf: url(name))).flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] }
        return saved?[key] != nil
    }

    static func save<T: Encodable>(_ name: String, _ value: T) {
        try? JSONEncoder().encode(value).write(to: url(name), options: .atomic)
    }
}
