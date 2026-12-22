import Foundation

/// Danh sách âm thanh của Lumi, đọc từ `sounds/catalog.json` dùng chung với app Android.
public struct SoundCatalog: Codable, Sendable {
    public struct Sfx: Codable, Identifiable, Sendable { public let id: String, name: String, group: String }
    public struct Track: Codable, Identifiable, Sendable { public let id: String, name: String, sec: Double }

    public let sfx: [Sfx]
    public let tracks: [Track]

    public init(json: Data) throws { self = try JSONDecoder().decode(Self.self, from: json) }
    public init() { sfx = []; tracks = [] }

    public static let groups = [("task", "Công việc"), ("safety", "An toàn"), ("mood", "Biểu cảm"), ("ui", "Thao tác"), ("intro", "Mở và đóng app")]
}

public enum Cue: Equatable, Sendable {
    case sfx(String), track(String)

    /// Việc của Agent kết thúc: việc dài được chúc mừng lâu hơn, từ 5 phút trở lên có nhạc.
    public static func finished(after seconds: Double) -> Cue {
        if seconds >= 300 { return .track("sunset") }
        return .sfx(seconds >= 60 ? "celebrate_long" : "done")
    }

    /// Lệnh đang chạy ở máy khác đổi trạng thái.
    public static func command(_ s: CommandState) -> Cue? {
        switch s {
        case .approval: return .sfx("ask")
        case .done: return .sfx("done")
        case .error: return .sfx("confused_tilt")
        case .rejected: return .sfx("reject_cancel")
        case .paused: return .sfx("pause")
        case .sent, .queued, .running: return nil
        }
    }

    /// Chạm vào Lumi lần thứ `n`.
    public static func poke(_ n: Int) -> Cue { .sfx(["wink_pop", "giggle_trill", "shy_blush", "pet_purr"][n % 4]) }
}
