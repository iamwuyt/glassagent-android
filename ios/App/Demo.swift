#if DEBUG
import GlassCore
import SwiftUI

/// Dữ liệu mẫu để CI chụp ảnh từng màn hình: mở app với tham số "-demo <tên>". Không có trong bản phát hành.
@MainActor
enum Demo {
    static let name = UserDefaults.standard.string(forKey: "demo")
    /// Trang Cài đặt cần chụp: "settings" là danh sách, "settings-<tên trang>" là một trang, "guide-<mục>" là một chuyên mục hướng dẫn.
    static var path: NavigationPath? {
        guard let name else { return nil }
        if name == "settings" { return NavigationPath() }
        if name == "settings-empty" { return NavigationPath([SettingsPage.link]) }
        if name == "glass" { return NavigationPath([SettingsPage.look]) }
        if name.hasPrefix("guide-") {
            var p = NavigationPath([SettingsPage.guide])
            p.append(String(name.dropFirst(6)))
            return p
        }
        let page = name.hasPrefix("settings-") ? String(name.dropFirst(9)) : name
        return ["habits", "guide"].contains(name) || page != name ? SettingsPage(rawValue: page).map { NavigationPath([$0]) } : nil
    }
    static var sheet: RootView.Sheet? { path != nil ? .settings : name == "files" ? .files : name == "history" ? .history : name == "sound" ? .sound : name?.hasPrefix("bug") == true ? .bug : nil }

    private static let ready = URL.temporaryDirectory.appending(path: "demo-ready")

    static func pageShown() {
        if name == "code" { try? Data().write(to: ready) }
    }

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
        case "attach":
            c.messages = [Message(fromUser: true, text: "Tóm tắt giúp tôi tệp này", files: ["bang-gia.xlsx"]), Message(fromUser: false, text: "Bảng giá có 12 mặt hàng. Bút bi rẻ nhất, **5.000 đồng**, còn máy in đắt nhất, **4.200.000 đồng**.")]
            app.pendingFiles = [Attached(name: "bao-cao-tuan.docx", text: "Doanh thu tăng 12%"), Attached(name: "hop-dong-scan.pdf", images: [Data(), Data(), Data()])]
        case "device":
            c.mode = .device
            c.messages = [
                Message(fromUser: true, text: "Mở Chrome tìm giá vàng hôm nay"),
                Message(fromUser: false, text: "Đã mở trang giá vàng và ghi lại bảng giá.", commandId: "a", commandState: .done, device: "PC của Quýt"),
                Message(fromUser: true, text: "Tắt máy sau 30 phút"),
                Message(fromUser: false, text: "", commandId: "b", commandState: .running, device: "PC của Quýt"),
            ]
        case "device-empty": c.mode = .device
        case "local":
            c.messages = [
                Message(fromUser: true, text: "200 + 10% bằng bao nhiêu"),
                Message(fromUser: false, text: "200 + 10% = 220", by: LocalActions.label, device: "iPhone này", at: Date(), tier: "green"),
                Message(fromUser: true, text: "hẹn giờ 25 phút"),
                Message(fromUser: false, text: "Đã hẹn 25 phút.", by: LocalActions.label, device: "iPhone này", at: Date(), tier: "green"),
            ]
        case "shortcut": app.guide = AppleShortcut.all.first.map { ShortcutGuide(shortcut: $0, input: "") }
        case "minibar", "minibar-ask", "minibar-red", "minibar-pill", "minibar-orb": runs(app, name)
        case "assistant": app.showAssistant = true
        case "image-empty": c.mode = .image
        case "suggest": Task { try? await Task.sleep(for: .seconds(1)); app.typing += 1 }
        case "image":
            c.mode = .image
            c.messages = [
                Message(fromUser: true, text: "Hồ nước trên núi lúc bình minh, sương mỏng"),
                Message(fromUser: false, text: "", by: "pollinations-flux (miễn phí) · 1:1 · Điện ảnh", image: picture()),
            ]
        case "code":
            c.mode = .code
            c.html = page
            c.messages = [
                Message(fromUser: true, text: "Viết trang giới thiệu cho quán cà phê Sương Sớm"),
                Message(fromUser: false, text: "Đã viết xong trang, xem ở khung phía trên.", by: "Gemini · gemini-4-hydrogen"),
            ]
        case "bug", "bug-done": bug(app, done: name == "bug-done")
        case "ask":
            app.local.memo.demo()
            app.local.ask.demo(.init(text: "Khóa màn hình PC của Quýt ngay bây giờ. Mở lại phải nhập mật khẩu hoặc mã PIN của máy tính."))
        case "confirm":
            c.messages = [Message(fromUser: true, text: "hẹn giờ")]
            if let g = app.local.actions?.guess("hẹn giờ") {
                app.local.ask.demo(.init(text: g.question(), others: g.others.map { LocalGuess.label($0) }))
            }
        case "habits":
            if let actions = app.local.actions {
                app.habits = PersonalHabits()
                app.habits.learn("khóa máy tính", nil, actions)
                if let g = actions.guess("hẹn giờ") { app.habits.learn("hẹn giờ", g.others[0], actions) }
                if let m = actions.match("tat wifi") { for _ in 0..<6 { app.habits.learn("tat wifi", m, actions) } }
            }
        case "calm-clock": app.calm = .clock
        case "calm-breathe": app.calm = .breathe
        case "lan": app.link.demo([], online: true, latency: 6)
        case "settings", "settings-link":
            app.link.demo([], online: true, latency: 6, peers: [
                Peer(id: "pc", name: "PC của Quýt", platform: "pc", caps: ["agent", "files", "keys"], secure: true),
                Peer(id: "a", name: "Galaxy của Quýt", platform: "android", caps: ["agent", "files"], secure: true),
            ])
            app.demo(keys: ["gemini": ["mau-gemini-0001"], "groq": ["mau-groq-0002"]])
        case "settings-keys": app.demo(keys: ["gemini": ["mau-gemini-0001", "mau-gemini-0003"], "groq": ["mau-groq-0002"]])
        case "settings-mcp":
            app.mcp.demo([
                McpServer(name: "Notion", onPc: false, state: "on", tools: ["search", "create_page"].map { McpTool(server: "Notion", name: $0, description: "", args: [], tier: McpSafety.tier(of: ["name": $0])) }),
                McpServer(name: "GitHub", onPc: true, state: "idle", tools: ["list_issues"].map { McpTool(server: "GitHub", name: $0, description: "", args: [], tier: McpSafety.green) }),
            ])
        case "ask-tool": app.local.ask.demo(.init(text: "Dùng công cụ create_page của Notion\ntitle: Họp thứ sáu"))
        case "video": app.settings.wallpaperAuto = .off
        case "talk": app.draft = "Mở Chrome trên máy tính tìm giá vàng"; app.talk.demo()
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
        app.settings.look = name == "dark" || name == "minibar-red" ? .dark : name == "liquid" || name == "glass" || name == "video" ? .liquid : .light
        app.settings.theme = name == "dark" || name == "minibar-red" ? .black : name == "liquid" || name == "glass" ? .sunset : name == "video" ? .classic : .white
        app.settings.wallpaperAuto = .off
        // Báo cho screenshots.sh biết app đã chạy, vì máy CI có lúc mất cả phút để mở app.
        try? FileManager.default.removeItem(at: ready)
        // Khung web báo riêng khi trang đã hiện, xem pageShown().
        if name != "code" {
            Task {
                try? await Task.sleep(for: .seconds(2))
                try? Data().write(to: ready)
            }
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

    static var locked: LiveRun {
        var r = working
        r.apply(.paused, "Trang này hỏi mật khẩu. Lumi không làm việc này, bạn tự nhập rồi bấm Tiếp tục.", CommandProgress(remaining: 200, limit: 300, control: true, guarded: "red"))
        return r
    }

    private static func bug(_ app: AppModel, done: Bool) {
        var s = BugBox.State()
        var d = BugModel.Draft(text: "Bấm Gửi ở màn hình Chat thì app đứng khoảng 5 giây rồi mới trả lời.")
        if done {
            s.repo = "ban/glassagent-gop-y"
            s.waiting = [BugReport(idea: false, text: "Mini-Bar che mất nút gửi", version: "1.0", device: "iPhone")]
            s.waiting[0].error = "Chưa ra được GitHub. Mình giữ lại và tự gửi khi có mạng."
            s.sent = [.init(id: "1", title: "Thêm hẹn giờ theo ngày trong tuần", url: "https://github.com/")]
        } else if let art = ImageRenderer(content: WallpaperArt(theme: .sunset).frame(width: 128, height: 128)).uiImage?.jpegData(compressionQuality: 0.8) {
            d.images = [art]
        }
        app.bugs.demo(s, d)
    }

    /// Ảnh mẫu vẽ tại chỗ, để chụp mà không cần mạng.
    private static func picture() -> String? {
        let r = ImageRenderer(content: WallpaperArt(theme: .classic).frame(width: 512, height: 512))
        return r.uiImage?.pngData().flatMap(Pictures.save)
    }

    private static let page = """
    <!doctype html><html lang="vi"><meta name="viewport" content="width=device-width"><style>
    body{margin:0;font-family:-apple-system;background:#fff7ed;color:#431407}header{padding:36px 22px;background:linear-gradient(135deg,#fdba74,#fef3c7)}
    h1{margin:0 0 8px;font-size:30px}p{line-height:1.5}a{display:inline-block;background:#d4470c;color:#fff;padding:12px 20px;border-radius:99px;text-decoration:none}main{padding:22px}
    </style><header><h1>Cà phê Sương Sớm</h1><p>Rang mộc mỗi sáng, mở cửa từ 6 giờ.</p><a href="#menu">Xem thực đơn</a></header><main id="menu"><h2>Hôm nay có gì</h2><p>Bạc xỉu, cà phê muối, bánh mì nướng.</p></main></html>
    """

    private static func runs(_ app: AppModel, _ name: String) {
        app.settings.miniBar = name == "minibar-pill" ? .pill : name == "minibar-orb" ? .orb : .full
        app.link.demo([name == "minibar-ask" ? ask : name == "minibar-red" ? locked : working], online: true)
    }
}

/// Thẻ màn hình khóa vẽ ngay trong app để chụp, vì iPhone ảo trên CI không khóa màn hình được.
struct LockScreenDemo: View {
    var body: some View {
        ScrollView {
            VStack(spacing: 14) {
                card(Demo.working)
                card(Demo.ask)
                card(Demo.locked)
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

/// Mọi nét mặt của Lumi trên một màn hình, để so với bản PC và Android.
struct FacesDemo: View {
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 6), count: 5)

    var body: some View {
        ScrollView {
            LanMeetCard(names: ["iPhone này", "PC của Quýt", "Galaxy S24"], latency: 6, from: 4) {}
            LazyVGrid(columns: columns, spacing: 6) {
                ForEach(0..<LumiFaces.count, id: \.self) { still(LumiFrame(face: $0, flow: 0.4)) }
                ForEach([LumiMood.ask, .voice, .redLock, .freeze, .sleep, .curious, .agentTimer, .pause, .infinite], id: \.self) { still(LumiFrame(mood: $0, flow: 0.4)) }
                still(done)
            }
            .padding(8)
        }
        .background(Color.white.ignoresSafeArea())
    }

    private var done: LumiFrame {
        var f = LumiFrame(mood: .done, flow: 0.4)
        f.age = 1.2
        return f
    }

    private func still(_ f: LumiFrame) -> some View {
        Canvas { ctx, s in LumiDrawing(time: 0.4, frame: f, light: true).draw(in: ctx, size: s.width) }.aspectRatio(1, contentMode: .fit)
    }
}
#endif
