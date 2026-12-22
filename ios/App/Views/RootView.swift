import GlassCore
import PhotosUI
import SwiftUI

struct RootView: View {
    enum Sheet: String, Identifiable { case history, settings, files, sound; var id: String { rawValue } }

    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @State private var sheet: Sheet?

    init(sheet: Sheet? = nil) { _sheet = State(initialValue: sheet) }

    var body: some View {
        @Bindable var app = app
        ZStack {
            Backdrop(theme: app.settings.theme)
            VStack(spacing: 0) {
                TopBar(openHistory: { open(.history) }, openSettings: { open(.settings) })
                if app.current.messages.isEmpty { EmptyState(openFiles: { sheet = .files }) } else { Transcript() }
                Composer(openFiles: { sheet = .files })
            }
        }
        .overlay(alignment: .top) { if !link.notice.isEmpty { NoticeBanner() } }
        .sheet(item: $sheet) { s in
            switch s {
            case .history: HistoryView()
            case .settings: SettingsView()
            case .files: FilesView()
            case .sound: NavigationStack { SoundPage() }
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
        .fullScreenCover(isPresented: $app.showAssistant) { AssistantView() }
        .onChange(of: app.showAssistant) { _, on in
            guard on else { return }
            sheet = nil
            app.skipWelcome()
        }
        .onChange(of: app.touring) { _, on in if on { sheet = nil } }
        .onChange(of: app.busy) { _, on in if on { app.skipWelcome() } }
        .onChange(of: link.online) { _, on in if on { sounds.sfx("lan_sync") } }
        #if DEBUG
        .onAppear { if let s = Demo.sheet { sheet = s } }
        #endif
    }

    private func open(_ s: Sheet) {
        sounds.sfx("glass_slide")
        sheet = s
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
            if !app.current.messages.isEmpty { LumiView(size: 28, light: lightBar, mood: app.lumiMood).padding(.trailing, 4) }
            modeMenu.tourSpot("mode")
            Spacer(minLength: 0)
            button("plus", "Cuộc trò chuyện mới") {
                sounds.sfx("wake_tap")
                app.start(app.current.mode)
            }
            button("gearshape", "Cài đặt", openSettings).tourSpot("settings")
        }
        .padding(.horizontal, 8).frame(height: 52)
        .foregroundStyle(look == .liquid ? app.settings.theme.ink : Color.primary)
        .background { fill.ignoresSafeArea(edges: .top) }
        .overlay(alignment: .bottom) { Divider() }
    }

    private var lightBar: Bool { look == .liquid ? app.settings.theme.light : look == .light }

    private var fill: Color {
        switch look {
        case .light: return .white
        case .dark: return Color(hex: 0x0B0F17)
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
                Text(app.current.mode.label).font(.headline)
                Image(systemName: "chevron.down").font(.caption2.weight(.semibold)).opacity(0.6)
                if app.current.mode == .device { Circle().fill(link.online ? .green : .red).frame(width: 8, height: 8) }
            }
            .padding(.horizontal, 6).frame(height: 44).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Chế độ \(app.current.mode.label)")
    }

    private func button(_ icon: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 18, weight: .medium)).frame(width: 44, height: 44).contentShape(Rectangle())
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
        case .agent: return [("So sánh sản phẩm", "So sánh giúp mình các sản phẩm: "), ("Tìm hiểu chủ đề", "Tìm hiểu và tóm tắt giúp mình về ")]
        case .device: return []
        }
    }

    var body: some View {
        GeometryReader { g in
            ScrollView {
                VStack(spacing: 18) {
                    LumiView(size: device ? 88 : 120, light: app.settings.theme.light, mood: app.lumiMood ?? (winking ? .wink : nil), activity: app.draft)
                        .offset(y: up ? -6 : 0)
                        .tourSpot("lumi")
                        .onTapGesture { poke() }
                        .accessibilityAddTraits(.isButton).accessibilityLabel("Chạm vào Lumi")
                        .task(id: pokes) {
                            guard pokes > 0 else { return }
                            try? await Task.sleep(for: .seconds(1.4))
                            if !Task.isCancelled { winking = false }
                        }
                    Text(greeting).font(.title3.weight(.semibold)).multilineTextAlignment(.center).padding(.horizontal, 32)
                    if app.config.allKeys.isEmpty && !device { keyHint }
                    if !suggestions.isEmpty { chips }
                    if device { DeviceShortcuts(openFiles: openFiles) }
                }
                .padding(.vertical, 24)
                .frame(maxWidth: .infinity, minHeight: device ? nil : g.size.height)
                .foregroundStyle(app.settings.theme.ink)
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
            .font(.subheadline).opacity(0.75).multilineTextAlignment(.center).padding(.horizontal, 40)
    }

    private var chips: some View {
        HStack(spacing: 10) {
            ForEach(suggestions, id: \.0) { s in
                Button { app.draft = s.1 } label: {
                    Text(s.0).font(.footnote.weight(.medium)).lineLimit(1).padding(.horizontal, 14).frame(height: 38).contentShape(Capsule())
                }
                .buttonStyle(.plain).replySurface(Capsule())
            }
        }
        .padding(.horizontal, 16)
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
                    if app.busy && app.current.messages.last?.fromUser == true { ProgressView().tint(app.settings.theme.ink).frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 8) }
                    Color.clear.frame(height: 1).id("end")
                }
                .padding(.horizontal, 16).padding(.vertical, 12)
            }
            .scrollDismissesKeyboard(.interactively)
            .defaultScrollAnchor(.bottom)
            .onChange(of: app.current.messages.count) { withAnimation { proxy.scrollTo("end") } }
        }
    }
}

struct MessageView: View {
    let message: Message
    @State private var showThinking = false

    var body: some View {
        if message.fromUser {
            VStack(alignment: .trailing, spacing: 4) {
                if message.imageCount > 0 { Label("\(message.imageCount) ảnh", systemImage: "photo").font(.caption) }
                Text(message.text).textSelection(.enabled)
            }
            .padding(.horizontal, 16).padding(.vertical, 11)
            .foregroundStyle(.white)
            .background(Color.lumiDeep, in: RoundedRectangle(cornerRadius: 22))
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
                if !message.text.isEmpty { MarkdownText(message.text).foregroundStyle(message.failed ? AnyShapeStyle(Color.lumiAccent) : AnyShapeStyle(.primary)) }
                if !message.sources.isEmpty { Text("Nguồn: " + message.sources.joined(separator: ", ")).font(.caption).foregroundStyle(.secondary) }
                if !message.by.isEmpty { Text(message.by).font(.caption2).foregroundStyle(.secondary) }
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .replySurface(RoundedRectangle(cornerRadius: 22))
            .contextMenu { if !message.text.isEmpty { Button("Sao chép", systemImage: "doc.on.doc") { copy() } } }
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
            Text(label(s)).foregroundStyle(.secondary)
        }
        .font(.footnote)
    }

    private func label(_ s: CommandState) -> String {
        switch s {
        case .sent: return "đã gửi"
        case .queued: return "đã xếp hàng"
        case .running: return "đang làm"
        case .approval: return "chờ duyệt trên máy đó"
        case .done: return "xong"
        case .error: return "lỗi"
        case .rejected: return "không nhận lệnh"
        }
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

private struct Composer: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @State private var picks: [PhotosPickerItem] = []
    @State private var picking = false
    @FocusState private var focused: Bool
    let openFiles: () -> Void

    var body: some View {
        let device = app.current.mode == .device
        VStack(spacing: 8) {
            if device && link.targets.count > 1 { targetPicker }
            if !app.pendingImages.isEmpty { attachments }
            HStack(alignment: .bottom, spacing: 8) {
                field(device ? "Ra lệnh cho \(link.name(of: app.settings.target))…" : app.current.mode == .agent ? "Giao việc cho Lumi…" : "Hỏi Lumi…").tourSpot("input")
                if app.busy {
                    circle("stop.fill", "Dừng") {
                        app.stop()
                        sounds.stopMusic()
                        sounds.sfx("reject_cancel")
                    }
                } else {
                    circle("arrow.up", "Gửi") { focused = nothing; app.send() }.tourSpot("send")
                }
            }
        }
        .padding(.horizontal, 14).padding(.bottom, 8)
        .photosPicker(isPresented: $picking, selection: $picks, maxSelectionCount: 4, matching: .images)
        .onChange(of: picks) { _, items in
            guard !items.isEmpty else { return }
            picks = []
            Task {
                for i in items {
                    if let d = try? await i.loadTransferable(type: Data.self), let jpeg = Self.shrink(d) { app.pendingImages.append(jpeg) }
                }
                sounds.sfx("file_drop")
            }
        }
        .onChange(of: link.targets.map(\.id)) { _, ids in
            if link.online && !ids.contains(app.settings.target) { app.settings.target = "pc" }
        }
    }

    private var nothing: Bool { app.draft.trimmed.isEmpty && app.pendingImages.isEmpty }

    private func field(_ hint: String) -> some View {
        @Bindable var app = app
        return HStack(alignment: .bottom, spacing: 2) {
            if !app.current.messages.isEmpty {
                LumiView(size: 28, light: app.settings.look.scheme(over: app.settings.theme) == .light, mood: app.lumiMood, activity: app.draft)
                    .padding(.leading, 8).frame(height: 50)
            }
            plusMenu
            TextField(hint, text: $app.draft, axis: .vertical).lineLimit(1...6).focused($focused).padding(.vertical, 14)
            if nothing && !app.busy {
                Button { focused = false; app.showAssistant = true } label: {
                    Image(systemName: "mic").font(.system(size: 18, weight: .medium)).frame(width: 42, height: 50).contentShape(Rectangle())
                }
                .buttonStyle(.plain).accessibilityLabel("Nói với Lumi")
            }
        }
        .padding(.horizontal, 6)
        .glass(RoundedRectangle(cornerRadius: 25))
    }

    private func circle(_ icon: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 17, weight: .semibold)).foregroundStyle(.white).frame(width: 50, height: 50).background(Color.lumiOrange, in: Circle())
        }
        .buttonStyle(.plain).accessibilityLabel(label)
    }

    private var plusMenu: some View {
        Menu {
            if app.current.mode == .device {
                Button("Gửi ảnh, video", systemImage: "photo.on.rectangle") { openFiles() }
                Button("Gửi nội dung vừa sao chép", systemImage: "doc.on.clipboard") { link.sendClipboard() }
            } else {
                @Bindable var app = app
                Button("Đính kèm ảnh", systemImage: "photo") { picking = true }
                Toggle("Tìm kiếm trên mạng (Gemini)", systemImage: "globe", isOn: $app.settings.web)
                Toggle("Suy nghĩ kỹ", systemImage: "brain", isOn: $app.settings.think)
            }
        } label: {
            Image(systemName: "plus").font(.system(size: 18, weight: .semibold)).frame(width: 42, height: 50).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityLabel("Thêm")
    }

    private var targetPicker: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(link.targets) { p in
                    let on = p.id == app.settings.target
                    Button { app.settings.target = p.id } label: {
                        Label(p.name, systemImage: p.platform == "pc" ? "desktopcomputer" : "iphone.gen2")
                            .font(.footnote.weight(on ? .semibold : .regular)).padding(.horizontal, 14).frame(height: 36)
                            .foregroundStyle(on ? Color.lumiAccent : Color.primary)
                    }
                    .buttonStyle(.plain).glass(Capsule(), interactive: true)
                    .accessibilityAddTraits(on ? .isSelected : [])
                }
            }
        }
        .scrollClipDisabled()
    }

    private var attachments: some View {
        HStack {
            ForEach(Array(app.pendingImages.enumerated()), id: \.offset) { i, d in
                if let img = UIImage(data: d) {
                    Image(uiImage: img).resizable().scaledToFill().frame(width: 56, height: 56).clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(alignment: .topTrailing) {
                            Button { app.pendingImages.remove(at: i) } label: { Image(systemName: "xmark.circle.fill").symbolRenderingMode(.palette).foregroundStyle(.white, .black.opacity(0.6)) }
                                .accessibilityLabel("Bỏ ảnh")
                        }
                }
            }
            Spacer()
        }
    }

    /// Thu nhỏ còn tối đa 1600 điểm ảnh để gửi nhanh và không vượt giới hạn của hãng.
    private static func shrink(_ d: Data) -> Data? {
        guard let img = UIImage(data: d) else { return nil }
        let k = min(1, 1600 / max(img.size.width, img.size.height))
        let size = CGSize(width: img.size.width * k, height: img.size.height * k)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.8) { _ in img.draw(in: CGRect(origin: .zero, size: size)) }
    }
}

private struct HistoryView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var search = ""

    var body: some View {
        let list = app.conversations.filter { c in search.isEmpty || c.messages.contains { $0.text.localizedStandardContains(search) } }
        NavigationStack {
            List {
                ForEach(list) { c in
                    Button { app.open(c); dismiss() } label: {
                        HStack {
                            Image(systemName: c.mode.icon).foregroundStyle(c.mode.color).frame(width: 26)
                            VStack(alignment: .leading) {
                                Text(c.title).lineLimit(1).foregroundStyle(.primary)
                                Text(c.updated.formatted(.relative(presentation: .named).locale(Locale(identifier: "vi_VN")))).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .onDelete { $0.map { list[$0] }.forEach(app.delete) }
            }
            .overlay { if list.isEmpty { ContentUnavailableView(search.isEmpty ? "Chưa có cuộc trò chuyện nào" : "Không tìm thấy", systemImage: "clock") } }
            .searchable(text: $search, prompt: "Tìm trong lịch sử")
            .navigationTitle("Lịch sử").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Đóng") { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) { Button("Cuộc mới", systemImage: "square.and.pencil") { app.start(app.current.mode); dismiss() } }
            }
        }
    }
}
