import GlassCore
import PhotosUI
import SwiftUI

/// Ô nhập, nút gửi và các tùy chọn của từng chế độ.
struct Composer: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @State private var picks: [PhotosPickerItem] = []
    @State private var picking = false
    @State private var choosing = false
    @Environment(\.accessibilityReduceMotion) private var still
    @FocusState private var focused: Bool
    let openFiles: () -> Void

    var body: some View {
        let device = app.current.mode == .device
        VStack(spacing: 8) {
            if device && (link.senses.micOn || link.senses.cameraOn) { SensesCard() }
            if device && link.targets.count > 1 { targetPicker }
            if app.current.mode == .image { imageOptions }
            if app.talk.active { talkHint } else if nothing && link.online { lanRow }
            if !app.pendingImages.isEmpty { attachments }
            if !app.pendingFiles.isEmpty { files }
            HStack(alignment: .bottom, spacing: 8) {
                field.tourSpot("input")
                if app.busy {
                    circle("stop.fill", "Dừng") {
                        app.stop()
                        sounds.sfx("reject_cancel")
                    }
                } else {
                    SendButton { focused = nothing; app.send() }.tourSpot("send")
                }
            }
        }
        .padding(.horizontal, 18).padding(.bottom, 8)
        .photosPicker(isPresented: $picking, selection: $picks, maxSelectionCount: app.current.mode == .image ? 1 : 4, matching: .images)
        .onChange(of: picks) { _, items in
            guard !items.isEmpty else { return }
            picks = []
            Task {
                if app.current.mode == .image { app.pendingImages = [] } // chỉ dùng một ảnh tham chiếu
                for i in items {
                    if let d = try? await i.loadTransferable(type: Data.self), let jpeg = AttachReader.shrink(d) { app.pendingImages.append(jpeg) }
                }
                sounds.sfx("file_drop")
            }
        }
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.item], allowsMultipleSelection: true) { found in
            if let urls = try? found.get() { app.attach(urls) }
        }
        .onChange(of: link.targets.map(\.id)) { _, ids in
            if link.online && !ids.contains(app.settings.target) { app.settings.target = "pc" }
        }
    }

    /// Cùng một lời mời ở mọi chế độ như maket; riêng Máy tính ghi rõ tên máy sẽ nhận lệnh.
    private var hint: String { app.current.mode == .device ? "Ra lệnh cho \(link.name(of: app.settings.target))..." : "Hỏi Lumi..." }

    /// Cách nói và độ trễ tới máy tính, nằm trên ô nhập để viên thuốc chỉ còn chữ.
    private var lanRow: some View {
        HStack(spacing: 5) {
            Text("Nhấn giữ ↑ để nói, vuốt lên để khóa").foregroundStyle(app.wallpaper.ink.opacity(0.7)).lineLimit(1)
            Spacer(minLength: 6)
            Circle().fill(Color(hex: 0x10B981)).frame(width: 7, height: 7)
            Text(verbatim: link.latency > 0 ? "LAN \(link.latency) ms" : "LAN").fontWeight(.semibold).monospacedDigit()
                .foregroundStyle(app.wallpaper.light ? Color(hex: 0x047857) : Color(hex: 0x6EE7B7)).fixedSize()
        }
        .font(.caption).padding(.horizontal, 12)
        .accessibilityElement(children: .combine)
    }

    private var nothing: Bool { app.draft.trimmed.isEmpty && app.pendingImages.isEmpty && app.pendingFiles.isEmpty }

    private var field: some View {
        @Bindable var app = app
        return HStack(alignment: .bottom, spacing: 2) {
            if !app.current.messages.isEmpty {
                LumiView(size: 36, light: app.settings.look.scheme(over: app.wallpaper) == .light, mood: app.lumiMood, activity: app.draft)
                    .onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { LumiFlight.shared.seat = $0 }
                    .opacity(LumiFlight.shared.from == nil ? 1 : 0)
                    .onAppear { if !still { LumiFlight.shared.depart() } }
                    .padding(.leading, 4).frame(height: 54)
            }
            plusMenu
            TextField("", text: $app.draft, prompt: Text(hint).foregroundStyle(Color(hex: 0x94A3B8)), axis: .vertical)
                .font(.subheadline).lineLimit(1...6).focused($focused).padding(.vertical, 17).padding(.leading, 4)
                .accessibilityLabel(hint)
        }
        .padding(.leading, 6).padding(.trailing, 16)
        .glass(RoundedRectangle(cornerRadius: 27))
    }

    private func circle(_ icon: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 15, weight: .bold)).foregroundStyle(.white).frame(width: 42, height: 42).background(Color.lumiOrange, in: Circle())
                .frame(width: 42, height: 54).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityLabel(label)
    }

    private var plusMenu: some View {
        Menu {
            @Bindable var app = app
            Button("Trò chuyện bằng giọng nói", systemImage: "mic") {
                focused = false
                app.showAssistant = true
            }
            switch app.current.mode {
            case .device:
                Button("Gửi ảnh, video", systemImage: "photo.on.rectangle") { openFiles() }
                Button("Gửi nội dung vừa sao chép", systemImage: "doc.on.clipboard") { link.sendClipboard() }
                Toggle("Micro cho PC", systemImage: "mic", isOn: Binding(get: { link.senses.micOn }, set: { link.senses.setMic($0) })).disabled(!link.online)
                Toggle("Máy ảnh cho PC", systemImage: "camera", isOn: Binding(get: { link.senses.cameraOn }, set: { link.senses.setCamera($0) })).disabled(!link.online)
            case .image:
                Button("Ảnh tham chiếu (cần key Gemini)", systemImage: "photo") { picking = true }
            case .chat, .agent, .code:
                Button("Đính kèm ảnh", systemImage: "photo") { picking = true }
                Button("Đính kèm tệp", systemImage: "doc") { choosing = true }
                Toggle("Tìm kiếm trên mạng (Gemini)", systemImage: "globe", isOn: $app.settings.web)
                Toggle("Suy nghĩ kỹ", systemImage: "brain", isOn: Binding(get: { app.settings.think }, set: { on in
                    if on { sounds.sfx("ambient_zen_bg") }
                    app.settings.think = on
                }))
            }
        } label: {
            Image(systemName: "plus").font(.system(size: 14, weight: .medium)).frame(width: 30, height: 30)
                .background(Color.primary.opacity(0.06), in: Circle()).frame(width: 40, height: 54).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityLabel("Thêm")
    }

    private var talkHint: some View {
        HStack(spacing: 10) {
            Text(app.talk.hint).font(.footnote.weight(.medium))
            if app.talk.phase == .locked { Button("Hủy") { app.talk.cancel() }.font(.footnote.weight(.semibold)).tint(.lumiAccent) }
        }
        .padding(.horizontal, 16).frame(height: 36).glass(Capsule())
        .transition(.opacity)
    }

    /// Khung hình và phong cách của ảnh sắp vẽ.
    private var imageOptions: some View {
        @Bindable var app = app
        let ratio = ImageMaker.ratios.first { $0.0 == app.settings.imageRatio } ?? ImageMaker.ratios[0]
        return HStack(spacing: 8) {
            option("\(ratio.1) \(ratio.0)", "aspectratio", "Khung hình") {
                Picker("Khung hình", selection: $app.settings.imageRatio) { ForEach(ImageMaker.ratios, id: \.0) { Text("\($0.1) \($0.0)").tag($0.0) } }
            }
            option(app.settings.imageStyle, "paintbrush", "Phong cách") {
                Picker("Phong cách", selection: $app.settings.imageStyle) { ForEach(ImageMaker.styles, id: \.self) { Text($0).tag($0) } }
            }
            Spacer(minLength: 0)
        }
    }

    private func option<Choices: View>(_ text: String, _ icon: String, _ name: String, @ViewBuilder _ choices: () -> Choices) -> some View {
        Menu(content: choices) {
            Label(text, systemImage: icon).font(.footnote.weight(.medium)).padding(.horizontal, 14).frame(height: 36).contentShape(Capsule())
        }
        .buttonStyle(.plain).glass(Capsule(), interactive: true)
        .accessibilityLabel("\(name): \(text)")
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

    /// Tài liệu đã đọc xong, chờ gửi.
    private var files: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(app.pendingFiles) { f in
                    HStack(spacing: 8) {
                        Image(systemName: "doc.text")
                        Text(f.text.isEmpty ? "\(f.name), \(f.images.count) trang đầu" : f.name).lineLimit(1).truncationMode(.middle).frame(maxWidth: 220)
                        Button { app.pendingFiles.removeAll { $0.id == f.id } } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary) }
                            .buttonStyle(.plain).accessibilityLabel("Bỏ \(f.name)")
                    }
                    .font(.footnote.weight(.medium)).fixedSize().padding(.horizontal, 14).frame(height: 36).glass(Capsule())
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
}

/// Chạm để gửi, giữ để nói. Đang nói mà vuốt lên thì khóa lại, chạm lần nữa để gửi.
private struct SendButton: View {
    @Environment(AppModel.self) private var app
    /// Đoạn ngón tay đã vuốt lên; nil khi không chạm. iOS tự trả về nil cả khi thao tác bị ngắt giữa chừng.
    @GestureState private var lift: Double?
    @State private var touch = Touch.tap
    let send: () -> Void

    /// Lần chạm này để làm gì: gửi chữ, giữ để nói, hay gửi lời đang nói lúc đã khóa.
    private enum Touch { case tap, talk, unlock }

    private static let holdAfter = 0.35
    private static let lockAt = 56.0

    var body: some View {
        let talk = app.talk
        Image(systemName: talk.active ? "waveform" : "arrow.up")
            .font(.system(size: 16, weight: .bold)).foregroundStyle(.white)
            .frame(width: 42, height: 42).background(Color.lumiOrange, in: Circle())
            .scaleEffect(talk.active ? 1.14 : lift == nil ? 1 : 0.94)
            .animation(.spring(duration: 0.25), value: talk.active)
            .overlay(alignment: .top) {
                if talk.phase == .held { Image(systemName: "lock").font(.footnote.weight(.semibold)).foregroundStyle(Color.lumiAccent).offset(y: -30 - min(18, (lift ?? 0) / 3)) }
            }
            .frame(width: 42, height: 54).contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0, coordinateSpace: .global)
                    .updating($lift) { v, lift, _ in lift = max(0, -v.translation.height) }
                    .onEnded { v in
                        switch touch {
                        case .tap: if !talk.active, hypot(v.translation.width, v.translation.height) < 30 { send() }
                        case .talk: break
                        case .unlock: talk.release()
                        }
                    }
            )
            .onChange(of: lift == nil) { _, idle in if !idle { touch = talk.phase == .locked ? .unlock : .tap } }
            .task(id: lift == nil) {
                guard lift != nil else {
                    if talk.phase == .held { talk.release() }
                    return
                }
                guard (try? await Task.sleep(for: .seconds(Self.holdAfter))) != nil, touch == .tap, !talk.active else { return }
                touch = .talk
                talk.begin()
            }
            .onChange(of: lift) { _, now in if let now, now > Self.lockAt { talk.lock() } }
            .accessibilityElement().accessibilityAddTraits(.isButton)
            .accessibilityLabel(talk.active ? "Gửi lời vừa nói" : "Gửi").accessibilityHint("Giữ để nói")
            .accessibilityAction { if talk.active { talk.release() } else { send() } }
    }
}

/// Micro hoặc máy ảnh đang phục vụ PC. Luôn hiện khi đang bật, để người dùng biết và tắt được ngay.
private struct SensesCard: View {
    @Environment(LinkModel.self) private var link

    var body: some View {
        let s = link.senses
        HStack(spacing: 12) {
            if s.cameraOn { CameraPreview(session: s.session).frame(width: 48, height: 64).clipShape(RoundedRectangle(cornerRadius: 12)).accessibilityHidden(true) }
            VStack(alignment: .leading, spacing: 3) {
                Text(s.micOn && s.cameraOn ? "PC đang dùng micro và máy ảnh" : s.micOn ? "PC đang dùng micro" : "PC đang dùng máy ảnh").font(.footnote.weight(.semibold))
                Text(s.micOn ? (s.hearing.isEmpty ? "Mỗi câu bạn nói thành một lệnh cho PC." : s.hearing) : "PC thấy hình này, mỗi giây vài khung.").font(.caption).foregroundStyle(.secondary).lineLimit(2)
            }
            Spacer(minLength: 4)
            Button("Tắt") { s.stopAll() }.font(.footnote.weight(.semibold)).tint(.lumiAccent)
        }
        .padding(12)
        .glass(RoundedRectangle(cornerRadius: 22))
    }
}
