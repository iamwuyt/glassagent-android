import AppIntents

/// App đặt hàm này lúc mở. Nút ở Trung tâm điều khiển và màn hình khóa luôn chạy trong app, không chạy trong widget.
@MainActor
enum QuickCall {
    enum Job { case talk, pc, stop }

    /// Trả về câu để Siri đọc.
    static var perform: ((Job) async -> String)?
}

/// Mở khung trợ lý và nghe ngay. Gán được cho Phím tắt giọng nói, Trung tâm điều khiển, nút Tác vụ, Chạm mặt sau.
struct OpenAssistantIntent: AppIntent {
    static let title: LocalizedStringResource = "Mở trợ lý GlassAgent"
    static let description = IntentDescription("Mở GlassAgent và nghe yêu cầu của bạn ngay.")
    static let openAppWhenRun = true

    func perform() async throws -> some IntentResult {
        _ = await QuickCall.perform?(.talk)
        return .result()
    }
}

/// Nghe một lệnh rồi giao thẳng cho máy tính.
struct PcCommandIntent: AppIntent {
    static let title: LocalizedStringResource = "Điều khiển máy tính"
    static let description = IntentDescription("Mở GlassAgent, nghe lệnh rồi giao cho máy tính làm.")
    static let openAppWhenRun = true

    func perform() async throws -> some IntentResult {
        _ = await QuickCall.perform?(.pc)
        return .result()
    }
}

/// Dừng mọi việc iPhone đã giao, không mở app.
struct StopLumiIntent: LiveActivityIntent {
    static let title: LocalizedStringResource = "Dừng Lumi"
    static let description = IntentDescription("Dừng ngay việc Lumi đang làm trên iPhone và các việc iPhone đã giao cho máy khác.")

    func perform() async throws -> some IntentResult & ProvidesDialog {
        let text = await QuickCall.perform?(.stop) ?? "Hãy mở GlassAgent rồi thử lại."
        return .result(dialog: "\(text)")
    }
}
