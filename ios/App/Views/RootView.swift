import GlassCore
import SwiftUI
import WidgetKit

struct RootView: View {
    enum Sheet: String, Identifiable { case history, settings, files, sound, bug; var id: String { rawValue } }

    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @State private var sheet: Sheet?
    @State private var page = SettingsGroup.model

    init(sheet: Sheet? = nil) { _sheet = State(initialValue: sheet) }

    var body: some View {
        @Bindable var app = app
        ZStack {
            Backdrop(theme: app.wallpaper)
            VStack(spacing: 0) {
                if app.settings.oneHand { Reach { app.settings.oneHand = false } }
                TopBar(openHistory: { open(.history) }, openSettings: { page = .model; open(.settings) })
                if let run = LiveRun.front(link.runs) { MiniBar(run: run).transition(.move(edge: .top).combined(with: .opacity)) }
                PinnedNote()
                MemoBar()
                if let html = app.current.html { WebPanel(html: html) }
                if app.current.messages.isEmpty { EmptyState(openFiles: { sheet = .files }) } else { Transcript() }
                Composer(openFiles: { sheet = .files })
            }
        }
        .background { FingerSource().allowsHitTesting(false) }
        .overlay { LumiFlightLayer(light: app.settings.look.scheme(over: app.wallpaper) == .light, mood: app.lumiMood) }
        .overlay(alignment: .top) { LanMeet(ready: app.settled && LiveRun.front(link.runs) == nil).padding(.top, 52) }
        .overlay(alignment: .bottom) { LocalAskCard(ask: app.local.ask) }
        .animation(.default, value: app.local.ask.question)
        .overlay(alignment: .top) { if !link.notice.isEmpty { NoticeBanner() } }
        .sheet(item: $sheet) { s in
            switch s {
            case .history: HistoryView()
            case .settings: settings
            case .files: FilesView()
            case .sound: NavigationStack { SoundPage() }
            case .bug: NavigationStack { BugPage() }
            }
        }
        .overlayPreferenceValue(TourSpots.self) { spots in
            if app.touring {
                GeometryReader { g in
                    TourView(steps: Welcome.steps, spots: spots.mapValues { g[$0] }, size: g.size, start: Welcome.firstStep) { app.closeTour() }
                }
                .ignoresSafeArea()
            }
        }
        .overlay { if let intro = app.intro { IntroView(intro: intro) { app.closeIntro() } } }
        .overlay {
            if let calm = app.calm { CalmScreen(view: calm, light: app.settings.look.scheme(over: app.wallpaper) == .light) { app.calm = nil }.transition(.opacity) }
        }
        .animation(.default, value: app.calm)
        .overlay { opening }
        .sheet(item: $app.guide) { ShortcutGuideView(guide: $0) }
        .fullScreenCover(isPresented: $app.showAssistant) { AssistantView() }
        .onChange(of: app.showAssistant) { _, on in
            guard on else { return }
            sheet = nil
            app.skipWelcome()
        }
        .onChange(of: app.local.ask.question?.id) { _, id in
            // Câu hỏi nằm ở màn hình chính nên phải cất trang đang che.
            guard id != nil else { return }
            sheet = nil
            app.guide = nil
        }
        .onChange(of: app.showLog) {
            page = .log
            sheet = .settings
        }
        .onChange(of: app.showSound) { sheet = .sound }
        .onChange(of: app.typing) { sheet = nil }
        .animation(.default, value: app.settings.oneHand)
        .animation(.default, value: app.settings.miniNote)
        .onChange(of: app.calm) { _, now in if now != nil { sheet = nil } }
        .onChange(of: app.touring) { _, on in if on { sheet = nil } }
        .onChange(of: app.busy) { _, on in if on { app.skipWelcome() } }
        .onChange(of: link.online) { _, on in
            if on { sounds.sfx("lan_sync") }
            WidgetCenter.shared.reloadTimelines(ofKind: "pc")
        }
        #if DEBUG
        .onAppear { if let s = Demo.sheet { sheet = s } }
        .overlay { if Demo.name == "live" { LockScreenDemo() } }
        .overlay { if Demo.name == "faces" { FacesDemo() } }
        .overlay(alignment: .top) { if Demo.name == "lan" { LanMeetCard(names: ["iPhone này", "PC của Quýt"], latency: 6, from: 4) {}.padding(.top, 52) } }
        #endif
    }

    private var settings: SettingsView {
        #if DEBUG
        SettingsView(group: Demo.group ?? page)
        #else
        SettingsView(group: page)
        #endif
    }

    @ViewBuilder
    private var opening: some View {
        let light = app.settings.look.scheme(over: app.wallpaper) == .light
        switch app.opening {
        case .waiting: SplashFrame.ground(light).ignoresSafeArea()
        case .splash: SplashView(name: app.settings.userName, lan: link.splashLine, light: light) { app.closeSplash() }
        case .done: EmptyView()
        }
    }

    private func open(_ s: Sheet) {
        sounds.sfx("glass_slide")
        sheet = s
    }
}

/// Khoảng trống phía trên khi dùng một tay; chạm vào là trả về đầy màn hình.
private struct Reach: View {
    let close: () -> Void

    var body: some View {
        // Chia đôi phần còn lại với nội dung bên dưới, nên bàn phím mở ra thì khoảng này tự hẹp lại.
        Color.clear.frame(maxHeight: UIScreen.main.bounds.height / 2).contentShape(Rectangle())
            .onTapGesture(perform: close)
            .accessibilityAddTraits(.isButton).accessibilityLabel("Trả giao diện về đầy màn hình")
    }
}

/// Ghi chú người dùng nhờ ghim.
private struct PinnedNote: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        if !app.settings.miniNote.isEmpty {
            HStack(spacing: 8) {
                Image(systemName: "pin.fill").font(.caption).foregroundStyle(Color.lumiOrange)
                Text(app.settings.miniNote).font(.footnote).lineLimit(2).frame(maxWidth: .infinity, alignment: .leading)
                Button { app.settings.miniNote = "" } label: { Image(systemName: "xmark").font(.caption2.weight(.semibold)).frame(width: 32, height: 32).contentShape(Rectangle()) }
                    .buttonStyle(.plain).accessibilityLabel("Bỏ ghim")
            }
            .padding(.leading, 14).padding(.trailing, 6).padding(.vertical, 6)
            .glass(RoundedRectangle(cornerRadius: 18))
            .padding(.horizontal, 14).padding(.top, 8)
            .transition(.move(edge: .top).combined(with: .opacity))
        }
    }
}

private struct NoticeBanner: View {
    @Environment(LinkModel.self) private var link

    var body: some View {
        Text(link.notice)
            .font(.footnote).padding(.horizontal, 16).padding(.vertical, 10)
            .glass(RoundedRectangle(cornerRadius: 18))
            .padding(.horizontal, 20).padding(.top, 58)
            .onTapGesture { link.notice = "" }
            .task(id: link.notice) {
                try? await Task.sleep(for: .seconds(4))
                if !Task.isCancelled { link.notice = "" }
            }
            .transition(.opacity)
    }
}

private struct TopBar: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @Environment(\.look) private var look
    let openHistory: () -> Void
    let openSettings: () -> Void

    var body: some View {
        HStack(spacing: 2) {
            button("line.3.horizontal", "Lịch sử", openHistory)
            if !app.current.messages.isEmpty { LumiView(size: 30, light: lightBar, mood: app.lumiMood).padding(.trailing, 4) }
            modeMenu.tourSpot("mode")
            Spacer(minLength: 0)
            button("plus", "Cuộc trò chuyện mới") {
                sounds.sfx("wake_tap")
                app.start(app.current.mode)
            }
            button("gearshape", "Cài đặt", openSettings).tourSpot("settings")
        }
        .padding(.horizontal, 8).frame(height: 52)
        .foregroundStyle(look == .liquid ? app.wallpaper.ink : Color.primary)
        .background { fill.ignoresSafeArea(edges: .top) }
        .overlay(alignment: .bottom) { Rectangle().fill((look == .liquid ? app.wallpaper.ink : Color.primary).opacity(0.1)).frame(height: 1).padding(.horizontal, 18) }
    }

    private var lightBar: Bool { look == .liquid ? app.wallpaper.light : look == .light }

    private var fill: Color {
        switch look {
        case .light: return .white
        case .dark: return .black
        case .liquid: return .clear
        }
    }

    private var modeMenu: some View {
        Menu {
            ForEach(Mode.allCases) { m in
                Button {
                    sounds.sfx("blink")
                    app.start(m)
                } label: {
                    Label(m.label, systemImage: m.icon)
                    Text(m.hint)
                }
            }
        } label: {
            HStack(spacing: 6) {
                Text(app.current.mode.label).font(.callout.weight(.semibold))
                Image(systemName: "arrowtriangle.down.fill").font(.system(size: 8)).opacity(0.6)
                if app.current.mode == .device { Circle().fill(link.online ? .green : .red).frame(width: 8, height: 8) }
            }
            .padding(.horizontal, 6).frame(height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Chế độ \(app.current.mode.label)")
    }

    private func button(_ icon: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 15, weight: .regular)).opacity(0.75).frame(width: 40, height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityLabel(label)
    }
}

/// Màn hình chính: Lumi, câu chào và vài gợi ý.
private struct EmptyState: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @Environment(\.accessibilityReduceMotion) private var still
    @State private var up = false
    @State private var pokes = 0
    @State private var winking = false
    let openFiles: () -> Void

    private var device: Bool { app.current.mode == .device }

    private func poke() {
        sounds.play(Cue.poke(pokes))
        winking = true
        pokes += 1
    }

    private var greeting: String {
        if device && !link.online { return "Ghép nối máy tính để ra lệnh từ iPhone" }
        let hour = Calendar.current.component(.hour, from: Date())
        // Mỗi cuộc trò chuyện mới có một câu chào khác.
        return Greetings.pick(name: app.settings.userName, hour: hour, seed: Int(app.current.id.uuid.0))
    }

    private var suggestions: [(String, String)] {
        switch app.current.mode {
        case .chat: return [("Lên kế hoạch hôm nay", "Giúp mình lên kế hoạch cho hôm nay. Các việc cần làm: "), ("Soạn email", "Soạn giúp mình một email về việc ")]
        case .image: return [("Ảnh sản phẩm", "Ảnh chụp sản phẩm trên nền sáng: "), ("Phong cảnh", "Hồ nước trên núi lúc bình minh, sương mỏng, ánh nắng ấm")]
        case .code: return [("Landing Page", "Viết trang giới thiệu cho "), ("Tính Lãi", "Viết trang tính lãi tiết kiệm: nhập số tiền, lãi suất, kỳ hạn rồi hiện số tiền nhận được")]
        case .agent: return [("So sánh sản phẩm", "So sánh giúp mình các sản phẩm: "), ("Tìm hiểu chủ đề", "Tìm hiểu và tóm tắt giúp mình về ")]
        case .device: return []
        }
    }

    var body: some View {
        GeometryReader { g in
            ScrollView {
                VStack(spacing: 14) {
                    LumiView(size: device ? 88 : 142, light: app.wallpaper.light, mood: app.lumiMood ?? (winking ? .wink : nil), activity: app.draft, follow: true, pokes: pokes)
                        .offset(y: up ? -6 : 0)
                        .tourSpot("lumi")
                        .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { LumiFlight.shared.home = $0 }
                        .onAppear { LumiFlight.shared.enterHome() }
                        .onDisappear { LumiFlight.shared.leaveHome() }
                        .onTapGesture { poke() }
                        .accessibilityAddTraits(.isButton).accessibilityLabel("Chạm vào Lumi")
                        .task(id: pokes) {
                            guard pokes > 0 else { return }
                            try? await Task.sleep(for: .seconds(1.4))
                            if !Task.isCancelled { winking = false }
                        }
                    Text(greeting).font(.callout.weight(.medium)).multilineTextAlignment(.center).padding(.horizontal, 32)
                    if app.config.allKeys.isEmpty && !device && app.current.mode != .image { keyHint }
                    if !suggestions.isEmpty { chips }
                    if app.current.mode == .chat || app.current.mode == .agent { LocalChips() }
                    if device { DeviceShortcuts(openFiles: openFiles) }
                }
                .padding(.vertical, 24)
                .frame(maxWidth: .infinity, minHeight: device ? nil : g.size.height)
                .foregroundStyle(app.wallpaper.ink)
            }
            .scrollDismissesKeyboard(.interactively)
        }
        .onAppear {
            guard !still else { return }
            withAnimation(.easeInOut(duration: 2.4).repeatForever(autoreverses: true)) { up = true }
        }
    }

    private var keyHint: some View {
        Text("Thêm API Key trong Cài đặt để bắt đầu, hoặc ghép nối máy tính rồi lấy key từ đó.")
            .font(.footnote).opacity(0.7).multilineTextAlignment(.center).padding(.horizontal, 40)
    }

    private var chips: some View {
        HStack(spacing: 8) {
            ForEach(suggestions, id: \.0) { s in
                Button { app.draft = s.1 } label: {
                    Text(s.0).font(.caption.weight(.medium)).lineLimit(1).padding(.horizontal, 12).frame(height: 32).contentShape(Capsule())
                }
                .buttonStyle(.plain).replySurface(Capsule())
            }
        }
        .padding(.horizontal, 16)
    }
}

/// Gợi ý theo giờ và theo việc có đang nối máy tính hay không. Bấm là làm luôn, không gọi AI.
private struct LocalChips: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @Environment(\.scenePhase) private var phase
    @State private var copied: [(label: String, say: String)] = []

    var body: some View {
        TimelineView(.everyMinute) { t in
            let chips = app.local.actions?.chips(hour: Calendar.current.component(.hour, from: t.date), linked: link.online, copied: copied) ?? []
            VStack(spacing: 8) {
                ForEach(Array(stride(from: 0, to: chips.count, by: 2)), id: \.self) { row in
                    HStack(spacing: 8) {
                        ForEach(row..<min(row + 2, chips.count), id: \.self) { i in chip(chips[i].label, chips[i].say) }
                    }
                }
            }
            .task(id: t.date) { copied = await Clips.chips() }
        }
        .padding(.horizontal, 16)
        .onChange(of: phase) { _, now in if now == .active { Task { copied = await Clips.chips() } } }
        .onReceive(NotificationCenter.default.publisher(for: UIPasteboard.changedNotification)) { _ in Task { copied = await Clips.chips() } }
    }

    private func chip(_ label: String, _ say: String) -> some View {
        Button { app.run(chip: say) } label: {
            HStack(spacing: 5) {
                Image(systemName: "bolt.fill").font(.system(size: 9)).foregroundStyle(Color.lumiOrange)
                Text(label).font(.caption.weight(.medium)).lineLimit(1)
            }
            .padding(.horizontal, 12).frame(height: 32).contentShape(Capsule())
        }
        .buttonStyle(.plain).replySurface(Capsule())
        .accessibilityLabel("\(label), làm ngay không tốn token AI")
    }
}

/// Máy đang nối, quy trình có sẵn trên PC, Kĩ Năng trên Android.
private struct DeviceShortcuts: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @State private var showScanner = false
    let openFiles: () -> Void

    var body: some View {
        VStack(spacing: 14) {
            Text(link.stateText).font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
            if link.pairing == nil {
                Button { showScanner = true } label: { Label("Quét mã QR trên PC", systemImage: "qrcode.viewfinder").padding(.horizontal, 20).frame(height: 48) }
                    .buttonStyle(.plain).glass(Capsule(), interactive: true)
            } else if link.online {
                Button(action: openFiles) { Label("Gửi và nhận ảnh, video", systemImage: "photo.on.rectangle").padding(.horizontal, 20).frame(height: 46) }
                    .buttonStyle(.plain).glass(Capsule(), interactive: true)
            }
            let target = app.settings.target
            if target == "pc" {
                shortcuts("Quy trình trên máy tính", link.playbooks.map { p in (p.id, p.title, { _ = link.command("", to: "pc", playbook: p) }) })
            } else {
                shortcuts("Kĩ Năng trên \(link.name(of: target))", (link.skills[target] ?? []).map { s in (s.id, s.name, { _ = link.command("", to: target, skill: s) }) })
            }
        }
        .padding(.horizontal, 18)
        .sheet(isPresented: $showScanner) { ScannerView() }
    }

    @ViewBuilder
    private func shortcuts(_ title: String, _ items: [(id: String, name: String, run: () -> Void)]) -> some View {
        if !items.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Text(title).font(.footnote.weight(.semibold)).foregroundStyle(.secondary).padding(.bottom, 6)
                ForEach(items.prefix(60), id: \.id) { i in
                    Button(action: i.run) {
                        HStack {
                            Text(i.name).multilineTextAlignment(.leading)
                            Spacer()
                            Image(systemName: "play.fill").font(.caption).foregroundStyle(.orange)
                        }
                        .padding(.vertical, 11).contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    if i.id != items.prefix(60).last?.id { Divider() }
                }
            }
            .padding(16)
            .glass(RoundedRectangle(cornerRadius: 24))
        }
    }
}

private struct Transcript: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 14) {
                    ForEach(app.current.messages) { MessageView(message: $0) }
                    if app.busy && app.current.messages.last?.fromUser == true { ProgressView().tint(app.wallpaper.ink).frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 8) }
                    if let p = app.problems[app.current.id] { ProblemCard(id: app.current.id, pending: p) }
                    Color.clear.frame(height: 1).id("end")
                }
                .padding(.horizontal, 18).padding(.vertical, 12)
            }
            .scrollDismissesKeyboard(.interactively)
            .defaultScrollAnchor(.bottom)
            .onChange(of: app.current.messages.count) { withAnimation { proxy.scrollTo("end") } }
            .onChange(of: app.problems[app.current.id] == nil) { withAnimation { proxy.scrollTo("end") } }
        }
    }
}

struct MessageView: View {
    let message: Message
    @State private var showThinking = false
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        if message.fromUser {
            VStack(alignment: .trailing, spacing: 4) {
                ForEach(message.files ?? [], id: \.self) { Label($0, systemImage: "doc.text").font(.caption).lineLimit(1).truncationMode(.middle) }
                if message.imageCount > 0 { Label("\(message.imageCount) ảnh", systemImage: "photo").font(.caption) }
                Text(message.text).textSelection(.enabled)
            }
            .font(.subheadline)
            .padding(.horizontal, 16).padding(.vertical, 9)
            .foregroundStyle(scheme == .light ? Color(hex: 0x0F172A) : .white)
            .background(Color.lumiOrange.opacity(0.85), in: RoundedRectangle(cornerRadius: 22))
            .frame(maxWidth: .infinity, alignment: .trailing).padding(.leading, 48)
        } else {
            VStack(alignment: .leading, spacing: 10) {
                if message.commandId != nil { CommandHeader(message: message) }
                ForEach(message.parts) { PartRow(part: $0) }
                if let t = message.thinking {
                    DisclosureGroup("Suy nghĩ", isExpanded: $showThinking) {
                        Text(t).font(.footnote).foregroundStyle(.secondary).frame(maxWidth: .infinity, alignment: .leading)
                    }.font(.footnote)
                }
                if let image = message.image { PictureView(file: image) }
                if !message.text.isEmpty { MarkdownText(message.text).foregroundStyle(message.failed ? AnyShapeStyle(Color.lumiAccent) : AnyShapeStyle(.primary)) }
                if message.tier != nil { Text(message.by).font(.caption2).foregroundStyle(.secondary) }
                if !message.sources.isEmpty { Text("Nguồn: " + message.sources.joined(separator: ", ")).font(.caption).foregroundStyle(.secondary) }
            }
            .font(.subheadline)
            .padding(.horizontal, 16).padding(.vertical, 11)
            .replySurface(RoundedRectangle(cornerRadius: 22))
            // Tên và model nằm trong menu nhấn giữ, bong bóng chỉ còn câu trả lời như maket.
            .contextMenu {
                if !message.text.isEmpty { Button("Sao chép", systemImage: "doc.on.doc") { copy() } }
                if !message.by.isEmpty { Text(message.by) }
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(.trailing, 40)
        }
    }

    private func copy() {
        UIPasteboard.general.string = message.text
        sounds.sfx("copy_clip")
    }
}

private struct CommandHeader: View {
    let message: Message

    var body: some View {
        let s = message.commandState ?? .sent
        HStack(spacing: 8) {
            if s.finished {
                Image(systemName: s == .done ? "checkmark.circle.fill" : "exclamationmark.circle.fill").foregroundStyle(s == .done ? .green : .orange)
            } else {
                ProgressView().controlSize(.small)
            }
            Text(message.device).fontWeight(.semibold)
            Text(s.label).foregroundStyle(.secondary)
        }
        .font(.footnote)
    }
}

private struct PartRow: View {
    let part: Message.Part

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Group {
                switch part.state {
                case "done": Image(systemName: "checkmark.circle.fill").foregroundStyle(.green)
                case "failed": Image(systemName: "exclamationmark.circle.fill").foregroundStyle(.orange)
                default: ProgressView().controlSize(.small)
                }
            }.frame(width: 20)
            VStack(alignment: .leading, spacing: 2) {
                Text(part.title).font(.subheadline.weight(.medium))
                Text(!part.note.isEmpty ? part.note : part.by.isEmpty ? "Sub-Agent \(part.id + 1) đang làm" : part.by).font(.caption).foregroundStyle(.secondary)
            }
        }
    }
}

/// Markdown gọn: tiêu đề, gạch đầu dòng, đậm nghiêng, liên kết, khối mã.
struct MarkdownText: View {
    private struct Block: Identifiable { let id: Int; let text: String; let code: Bool }
    private let blocks: [Block]

    init(_ text: String) {
        blocks = text.components(separatedBy: "```").enumerated().compactMap { i, part in
            var t = part
            if i % 2 == 1, let nl = t.firstIndex(of: "\n") { t = String(t[t.index(after: nl)...]) }
            t = t.trimmingCharacters(in: .newlines)
            return t.isEmpty ? nil : Block(id: i, text: t, code: i % 2 == 1)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(blocks) { b in
                if b.code {
                    ScrollView(.horizontal, showsIndicators: false) { Text(b.text).font(.footnote.monospaced()).padding(12) }
                        .background(Color.primary.opacity(0.08), in: RoundedRectangle(cornerRadius: 14))
                } else {
                    Text(Self.styled(b.text)).textSelection(.enabled)
                }
            }
        }
    }

    static func styled(_ s: String) -> AttributedString {
        var out = AttributedString()
        for (i, raw) in s.components(separatedBy: "\n").enumerated() {
            var line = raw
            let heading = line.range(of: #"^#{1,6}\s+"#, options: .regularExpression)
            if let heading { line.removeSubrange(heading) }
            if let bullet = line.range(of: #"^\s*[-*]\s+"#, options: .regularExpression) { line.replaceSubrange(bullet, with: "•  ") }
            var a = (try? AttributedString(markdown: line, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace))) ?? AttributedString(line)
            if heading != nil { a.font = .headline }
            if i > 0 { out += AttributedString("\n") }
            out += a
        }
        return out
    }
}
