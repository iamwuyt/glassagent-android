import AppIntents
import GlassCore

/// Hỏi hoặc nhờ việc ngay trong Siri, không mở app.
struct AskIntent: AppIntent {
    static let title: LocalizedStringResource = "Hỏi GlassAgent"
    static let description = IntentDescription("Trả lời câu hỏi, hẹn giờ, tính nhanh, tạo lời nhắc, thêm lịch hoặc giao việc cho máy tính.")

    @Parameter(title: "Yêu cầu", requestValueDialog: "Bạn cần gì?")
    var request: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog & ReturnsValue<String> {
        let app = AppModel.shared
        if case .remote = VoiceRouter.local(request) { _ = await app.link.waitOnline(seconds: 8) }
        let o = await app.assistant.perform(request, allowRemote: true)
        let text = await finalText(o)
        return .result(value: text, dialog: "\(text)")
    }
}

/// Giao thẳng một việc cho máy tính.
struct SendToPCIntent: AppIntent {
    static let title: LocalizedStringResource = "Bảo máy tính làm"
    static let description = IntentDescription("Gửi lệnh cho GlassAgent trên máy tính và đọc kết quả.")

    @Parameter(title: "Việc cần làm", requestValueDialog: "Bạn muốn máy tính làm gì?")
    var request: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog & ReturnsValue<String> {
        let link = AppModel.shared.link
        guard await link.waitOnline(seconds: 8) else {
            let text = "Chưa kết nối được với máy tính."
            return .result(value: text, dialog: "\(text)")
        }
        let text = await finalText(.init(text: "", command: link.command(request, to: "pc")))
        return .result(value: text, dialog: "\(text)")
    }
}

/// Đưa ảnh chụp màn hình hoặc tài liệu cho Lumi. Ghép sau tác vụ Chụp ảnh màn hình trong Phím tắt là hỏi được ngay về màn hình đang xem.
struct ShowLumiIntent: AppIntent {
    static let title: LocalizedStringResource = "Đưa ảnh cho Lumi"
    static let description = IntentDescription("Mở GlassAgent với ảnh hoặc tài liệu đã đính kèm, bạn chỉ cần gõ câu hỏi.")
    static let openAppWhenRun = true

    @Parameter(title: "Ảnh hoặc tệp", supportedTypeIdentifiers: ["public.image", "public.content"])
    var file: IntentFile

    @MainActor
    func perform() async throws -> some IntentResult {
        try AppModel.shared.receive(shared: file.filename, file.data)
        return .result()
    }
}

/// Gửi nội dung vừa sao chép sang máy tính. iOS chỉ cho đọc clipboard khi app đang mở, nên phải mở app.
struct SendClipboardToPcIntent: AppIntent {
    static let title: LocalizedStringResource = "Gửi clipboard sang máy tính"
    static let description = IntentDescription("Gửi nội dung vừa sao chép trên iPhone sang máy tính.")
    static let openAppWhenRun = true

    @MainActor
    func perform() async throws -> some IntentResult {
        AppModel.shared.sendClipboardToPc()
        return .result()
    }
}

/// Bật đèn pin nếu đang tắt, tắt nếu đang bật.
struct ToggleTorchIntent: AppIntent {
    static let title: LocalizedStringResource = "Bật hoặc tắt đèn pin"
    static let description = IntentDescription("Đảo trạng thái đèn pin của iPhone.")

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let text = AppModel.shared.local.flipTorch().text
        return .result(dialog: "\(text)")
    }
}

/// Siri chỉ chờ khoảng 30 giây, nên việc dài thì báo đang làm và xem kết quả trong app.
@MainActor
private func finalText(_ o: AssistantModel.Outcome) async -> String {
    guard let c = o.command else { return o.text.isEmpty ? "Đã dừng." : VoiceRouter.speakable(o.text) }
    if let m = await AppModel.shared.link.result(of: c, seconds: 15) { return VoiceRouter.speakable(m.text) }
    return "Đã giao việc, máy đang làm. Mở GlassAgent để xem kết quả."
}

struct GlassShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: OpenAssistantIntent(),
            phrases: ["Mở trợ lý \(.applicationName)", "Gọi \(.applicationName)", "Nói chuyện với \(.applicationName)", "Open \(.applicationName) assistant"],
            shortTitle: "Mở trợ lý", systemImageName: "waveform"
        )
        AppShortcut(
            intent: AskIntent(),
            phrases: ["Hỏi \(.applicationName)", "Nhờ \(.applicationName)", "Ask \(.applicationName)"],
            shortTitle: "Hỏi GlassAgent", systemImageName: "bubble.left.and.text.bubble.right"
        )
        AppShortcut(
            intent: SendToPCIntent(),
            phrases: ["Bảo máy tính bằng \(.applicationName)", "Ra lệnh máy tính bằng \(.applicationName)", "Control my PC with \(.applicationName)"],
            shortTitle: "Bảo máy tính làm", systemImageName: "desktopcomputer"
        )
        AppShortcut(
            intent: PcCommandIntent(),
            phrases: ["Điều khiển máy tính bằng \(.applicationName)", "\(.applicationName) máy tính"],
            shortTitle: "Điều khiển PC", systemImageName: "display"
        )
        AppShortcut(
            intent: StopLumiIntent(),
            phrases: ["Dừng \(.applicationName)", "\(.applicationName) dừng lại", "Stop \(.applicationName)"],
            shortTitle: "Dừng nhanh", systemImageName: "stop.fill"
        )
        AppShortcut(
            intent: SendClipboardToPcIntent(),
            phrases: ["Gửi clipboard bằng \(.applicationName)", "\(.applicationName) gửi máy tính"],
            shortTitle: "Gửi clipboard", systemImageName: "doc.on.clipboard"
        )
        AppShortcut(
            intent: ToggleTorchIntent(),
            phrases: ["Đèn pin bằng \(.applicationName)", "\(.applicationName) đèn pin"],
            shortTitle: "Đèn pin", systemImageName: "flashlight.on.fill"
        )
    }
}
