import ActivityKit
import AppIntents
import GlassCore

/// Lệnh đang chạy ở máy khác, hiện trên màn hình khóa và Dynamic Island.
struct RunAttributes: ActivityAttributes {
    struct ContentState: Codable, Hashable {
        var card: LiveRun.Card
        /// iOS đã cho app ngủ nên tiến độ không còn cập nhật nữa.
        var asleep = false
    }

    let run: String
    let device: String
}

/// App đặt hàm này lúc mở. Nút trên màn hình khóa luôn chạy trong app, không chạy trong widget.
@MainActor
enum RunControl {
    static var perform: ((_ run: String, _ action: RunAction, _ ask: String) async -> Void)?
}

/// Nút Tạm dừng, Tiếp tục, Cho phép, Từ chối trên màn hình khóa.
struct RunControlIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Điều khiển lệnh đang chạy"
    static let isDiscoverable = false

    @Parameter(title: "Lệnh") var run: String
    @Parameter(title: "Việc") var action: String
    @Parameter(title: "Câu hỏi") var ask: String

    init() {}

    init(_ run: String, _ action: RunAction, ask: String = "") {
        self.run = run
        self.action = action.rawValue
        self.ask = ask
    }

    func perform() async throws -> some IntentResult {
        if let a = RunAction(rawValue: action) { await RunControl.perform?(run, a, ask) }
        return .result()
    }
}
