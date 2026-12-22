#if DEBUG
import GlassCore
import SwiftUI

/// Dữ liệu mẫu để CI chụp ảnh từng màn hình: mở app với tham số "-demo <tên>". Không có trong bản phát hành.
@MainActor
enum Demo {
    static let name = UserDefaults.standard.string(forKey: "demo")
    static var group: SettingsGroup? { name.flatMap { $0.hasPrefix("settings-") ? SettingsGroup(rawValue: String($0.dropFirst(9))) : nil } }
    static var sheet: RootView.Sheet? { group != nil ? .settings : name == "files" ? .files : name == "history" ? .history : name == "sound" ? .sound : nil }

    static func applyIfAsked() {
        guard let name else { return }
        let app = AppModel.shared
        var c = Conversation(mode: .chat)
        switch name {
        case "chat":
            c.messages = [
                Message(fromUser: true, text: "Tóm tắt giúp mình cách giữ pin iPhone bền"),
                Message(fromUser: false, text: "## Ba việc nên làm\n- Bật **Giới hạn sạc 80%**.\n- Tránh để máy nóng khi sạc.\n- Dùng sạc chính hãng.\n\nBạn muốn mình tạo lời nhắc kiểm tra pin mỗi tháng không?", by: "Gemini · gemini-4-hydrogen · Điều phối"),
            ]
        case "agent":
            c.mode = .agent
            c.messages = [
                Message(fromUser: true, text: "So sánh 3 mẫu xe máy điện dưới 25 triệu"),
                Message(fromUser: false, text: "", parts: [
                    .init(id: 0, title: "Tìm thông số từng mẫu", by: "Groq · openai/gpt-oss-120b", state: "done"),
                    .init(id: 1, title: "So sánh giá và bảo hành"),
                    .init(id: 2, title: "Tổng hợp đánh giá", by: "", state: "failed", note: "Hết hạn mức gọi (HTTP 429)."),
                ]),
            ]
        case "device":
            c.mode = .device
            c.messages = [
                Message(fromUser: true, text: "Mở Chrome tìm giá vàng hôm nay"),
                Message(fromUser: false, text: "Đã mở trang giá vàng và ghi lại bảng giá.", commandId: "a", commandState: .done, device: "PC của Quýt"),
                Message(fromUser: true, text: "Tắt máy sau 30 phút"),
                Message(fromUser: false, text: "", commandId: "b", commandState: .running, device: "PC của Quýt"),
            ]
        case "device-empty": c.mode = .device
        case "minibar", "minibar-ask", "minibar-pill", "minibar-orb": runs(app, name)
        case "assistant": app.showAssistant = true
        case "sound": Task { try? await Task.sleep(for: .seconds(1)); sounds.sfx("done"); sounds.track("sunset") }
        case "quota", "key", "offline":
            c.messages = [Message(fromUser: true, text: "Viết giúp mình 3 ý tưởng bài đăng cho fanpage")]
        case "history": c.messages = [Message(fromUser: true, text: "Ý tưởng bài đăng")]
        case "settings-log":
            c.mode = .device
            for (i, (ask, state, text)) in [("Mở Chrome tìm giá vàng hôm nay", CommandState.done, "Đã mở trang giá vàng và ghi lại bảng giá."), ("Đăng bài lên fanpage", .error, "Đã dừng trên PC."), ("Dọn thư mục Tải về", .running, "")].enumerated() {
                c.messages.append(Message(fromUser: true, text: ask))
                c.messages.append(Message(fromUser: false, text: text, commandId: "\(i)", commandState: state, device: "PC của Quýt", at: Date().addingTimeInterval(Double(i) * 900 - 3600)))
            }
        default: break
        }
        app.settings.look = name == "dark" ? .dark : name == "liquid" ? .liquid : .light
        app.settings.theme = name == "dark" ? .black : name == "liquid" ? .sunset : .white
        // Báo cho screenshots.sh biết app đã chạy, vì máy CI có lúc mất cả phút để mở app.
        let ready = URL.temporaryDirectory.appending(path: "demo-ready")
        try? FileManager.default.removeItem(at: ready)
        Task {
            try? await Task.sleep(for: .seconds(2))
            try? Data().write(to: ready)
        }
        app.current = c
        app.conversations = c.messages.isEmpty ? [] : [c]
        func broken(_ e: Error) -> PendingProblem {
            PendingProblem(problem: .of(AllKeysFailedError(reasons: [], causes: [.init(provider: "groq", error: e)])), autoAt: e is URLError ? Date().addingTimeInterval(15) : nil) {}
        }
        switch name {
        case "quota": app.demo(problem: broken(ApiError(code: 429, detail: "rate limit", retryAfter: 8048)))
        case "key": app.demo(problem: broken(ApiError(code: 401, detail: "invalid")))
        case "offline": app.demo(problem: broken(URLError(.notConnectedToInternet)))
        case "history":
            let agent = Conversation(mode: .agent, updated: Date().addingTimeInterval(-840), messages: [Message(fromUser: true, text: "So sánh 3 mẫu xe máy điện dưới 25 triệu")])
            let mail = Conversation(mode: .chat, updated: Date().addingTimeInterval(-7200), messages: [Message(fromUser: true, text: "Soạn email báo giá")], pinned: true)
            let old = Conversation(mode: .chat, updated: Date().addingTimeInterval(-90000), messages: [Message(fromUser: true, text: "Bản nháp cũ")])
            app.conversations = [c, agent, mail, old]
            app.demo(busy: [agent.id], unseen: [mail.id], trash: old)
        default: break
        }
    }

    static var ask: LiveRun {
        var r = LiveRun(id: "demo", prompt: "Đăng bài lên fanpage", device: "PC của Quýt")
        r.apply(.running, "", CommandProgress(step: 4, action: "Nhập văn bản (212 ký tự)", remaining: 214, limit: 300, control: true))
        r.apply(.approval, "Bấm nút Đăng để đăng bài lên fanpage", CommandProgress(step: 4, remaining: 210, limit: 300, ask: "q1", control: true))
        return r
    }

    static var working: LiveRun {
        var r = LiveRun(id: "demo", prompt: "Mở Chrome tìm giá vàng hôm nay", device: "PC của Quýt")
        r.apply(.running, "", CommandProgress(step: 3, action: "Mở trang giavang.net", remaining: 214, limit: 300, control: true))
        return r
    }

    private static func runs(_ app: AppModel, _ name: String) {
        app.settings.miniBar = name == "minibar-pill" ? .pill : name == "minibar-orb" ? .orb : .full
        app.link.demo([name == "minibar-ask" ? ask : working], online: true)
    }
}

/// Thẻ màn hình khóa vẽ ngay trong app để chụp, vì iPhone ảo trên CI không khóa màn hình được.
struct LockScreenDemo: View {
    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                card(Demo.working)
                card(Demo.ask)
                card(after(.paused, "", CommandProgress(remaining: 200, limit: 300, control: true)))
                card(after(.done, "Đã mở trang giá vàng và ghi lại bảng giá.", CommandProgress()))
                card(Demo.working, asleep: true).environment(\.colorScheme, .dark)
                HStack(spacing: 20) {
                    StillLumi(mood: .happy).padding(4).frame(width: 150, height: 150).background(.white, in: RoundedRectangle(cornerRadius: 24))
                    StillLumi(mood: .happy).padding(4).frame(width: 64, height: 64).background(.gray.opacity(0.4), in: Circle())
                }
            }
            .padding(16)
        }
        .background(Color(hex: 0x7C8BA5).ignoresSafeArea())
    }

    private func after(_ state: CommandState, _ message: String, _ p: CommandProgress) -> LiveRun {
        var r = Demo.working
        r.apply(state, message, p)
        return r
    }

    private func card(_ run: LiveRun, asleep: Bool = false) -> some View {
        RunCard(run: run.id, device: run.device, state: .init(card: run.card(), asleep: asleep))
            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 24))
    }
}
#endif
