import GlassCore
import PhotosUI
import SwiftUI

struct RootView: View {
    enum Sheet: String, Identifiable { case history, settings, files; var id: String { rawValue } }

    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @State private var sheet: Sheet?

    init(sheet: Sheet? = nil) { _sheet = State(initialValue: sheet) }

    var body: some View {
        @Bindable var app = app
        ZStack {
            Backdrop(theme: app.settings.theme)
            VStack(spacing: 0) {
                TopBar(openHistory: { sheet = .history }, openSettings: { sheet = .settings })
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
            }
        }
        .fullScreenCover(isPresented: $app.showAssistant) { AssistantView() }
        .onChange(of: app.showAssistant) { _, on in if on { sheet = nil } }
        #if DEBUG
        .onAppear { if let s = Demo.sheet { sheet = s } }
        #endif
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
    let openHistory: () -> Void
    let openSettings: () -> Void

    var body: some View {
        HStack {
            RoundButton(icon: "line.3.horizontal", label: "Lịch sử", action: openHistory)
            Spacer()
            Menu {
                ForEach(Mode.allCases) { m in
                    Button { app.start(m) } label: {
                        Label(m.label, systemImage: m.icon)
                        Text(m.hint)
                    }
                }
            } label: {
                HStack(spacing: 8) {
                    Circle().fill(app.current.mode == .device && !link.online ? .red : app.current.mode.color).frame(width: 9, height: 9)
                    Text(app.current.mode.label).fontWeight(.semibold)
                    Image(systemName: "chevron.down").font(.caption2.weight(.semibold)).opacity(0.7)
                }
                .padding(.horizontal, 18).frame(height: 44).contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .glass(Capsule(), interactive: true)
            .accessibilityLabel("Chế độ \(app.current.mode.label)")
            Spacer()
            RoundButton(icon: "gearshape", label: "Cài đặt", action: openSettings)
        }
        .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 8)
    }
}

private struct EmptyState: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    let openFiles: () -> Void

    private var greeting: String {
        let name = app.settings.userName.trimmed
        let hour = Calendar.current.component(.hour, from: Date())
        let part = hour < 11 ? "Sáng nay" : hour < 14 ? "Trưa nay" : hour < 18 ? "Chiều nay" : "Tối nay"
        switch app.current.mode {
        case .chat: return "\(part) \(name) muốn ưu tiên việc gì trước?"
        case .agent: return "Giao một việc lớn, Agent sẽ chia ra làm"
        case .device: return link.online ? "\(name) muốn máy nào làm gì?" : "Ghép nối máy tính để ra lệnh từ iPhone"
        }
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 22) {
                Text(greeting).font(.title.weight(.semibold)).multilineTextAlignment(.center).padding(.horizontal, 28)
                if app.config.allKeys.isEmpty && app.current.mode != .device {
                    Text("Thêm API Key trong Cài đặt để bắt đầu, hoặc ghép nối máy tính rồi lấy key từ đó.")
                        .font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center).padding(.horizontal, 40)
                }
                if app.current.mode == .device { DeviceShortcuts(openFiles: openFiles) }
            }
            .padding(.top, app.current.mode == .device ? 40 : 170)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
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
                    if app.busy && app.current.messages.last?.fromUser == true { ProgressView().frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 8) }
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
                if message.imageCount > 0 { Label("\(message.imageCount) ảnh", systemImage: "photo").font(.caption).foregroundStyle(.secondary) }
                Text(message.text).textSelection(.enabled)
            }
            .padding(.horizontal, 16).padding(.vertical, 11)
            .glass(RoundedRectangle(cornerRadius: 22))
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
                if !message.text.isEmpty { MarkdownText(message.text).foregroundStyle(message.failed ? AnyShapeStyle(.orange) : AnyShapeStyle(.primary)) }
                if !message.sources.isEmpty { Text("Nguồn: " + message.sources.joined(separator: ", ")).font(.caption).foregroundStyle(.secondary) }
                if !message.by.isEmpty { Text(message.by).font(.caption2).foregroundStyle(.secondary) }
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
            .glass(RoundedRectangle(cornerRadius: 22))
            .contextMenu { if !message.text.isEmpty { Button("Sao chép", systemImage: "doc.on.doc") { UIPasteboard.general.string = message.text } } }
        }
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
                        .background(.black.opacity(0.22), in: RoundedRectangle(cornerRadius: 14))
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
        @Bindable var app = app
        let device = app.current.mode == .device
        VStack(spacing: 8) {
            if device && link.targets.count > 1 { targetPicker }
            if !app.pendingImages.isEmpty { attachments }
            HStack(alignment: .bottom, spacing: 4) {
                plusMenu
                TextField(device ? "Ra lệnh cho \(link.name(of: app.settings.target))…" : "Hỏi hoặc giao việc…", text: $app.draft, axis: .vertical)
                    .lineLimit(1...6).focused($focused).padding(.vertical, 13)
                if app.busy {
                    circle("stop.fill", "Dừng") { app.stop() }
                } else if app.draft.trimmed.isEmpty && app.pendingImages.isEmpty {
                    circle("mic.fill", "Trợ lý giọng nói") { focused = false; app.showAssistant = true }
                } else {
                    circle("arrow.up", "Gửi") { focused = false; app.send() }
                }
            }
            .padding(.horizontal, 6)
            .glass(RoundedRectangle(cornerRadius: 27))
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
            }
        }
        .onChange(of: link.targets.map(\.id)) { _, ids in
            if link.online && !ids.contains(app.settings.target) { app.settings.target = "pc" }
        }
    }

    private func circle(_ icon: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 17, weight: .semibold)).foregroundStyle(.white).frame(width: 40, height: 40).background(.orange.gradient, in: Circle())
        }
        .buttonStyle(.plain).padding(.vertical, 5).accessibilityLabel(label)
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
                            .foregroundStyle(on ? .orange : .primary)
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
