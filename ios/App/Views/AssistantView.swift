import GlassCore
import SwiftUI

/// Khung trợ lý giọng nói: mở là nghe, làm xong đọc kết quả.
struct AssistantView: View {
    @Environment(AppModel.self) private var app
    @Environment(AssistantModel.self) private var assistant
    @Environment(LinkModel.self) private var link
    @State private var typed = ""

    private var status: String {
        switch assistant.phase {
        case .idle: return "Chạm vào Lumi để nói"
        case .listening: return assistant.forPc ? "Đang nghe lệnh cho máy tính…" : "Đang nghe…"
        case .thinking: return "Đang nghĩ…"
        case .working: return "Đang chờ máy kia"
        case .ask: return "Chạm vào Lumi để trả lời: đúng rồi, hủy, hoặc hỏi AI"
        case .answer, .problem: return "Chạm vào Lumi để nói tiếp"
        }
    }

    var body: some View {
        ZStack {
            Backdrop(theme: app.wallpaper)
            VStack(spacing: 18) {
                HStack {
                    Label(link.online ? link.name(of: "pc") : "Chưa nối máy tính", systemImage: "desktopcomputer").font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    RoundButton(icon: "xmark", label: "Đóng") { app.showAssistant = false }
                }
                Spacer(minLength: 0)
                if !assistant.heard.isEmpty { Text(assistant.heard).font(.title3).foregroundStyle(.secondary).multilineTextAlignment(.center) }
                if let picture = assistant.picture { PictureView(file: picture).frame(maxHeight: 260) }
                if !assistant.reply.isEmpty {
                    ScrollView { MarkdownText(assistant.reply).font(.title3.weight(.medium)).frame(maxWidth: .infinity, alignment: .leading) }
                        .frame(maxHeight: 280).fixedSize(horizontal: false, vertical: true)
                }
                if assistant.needsPermission {
                    Button("Mở Cài đặt iPhone") { if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) } }.buttonStyle(.borderedProminent)
                }
                Spacer(minLength: 0)
                orb
                Text(status).font(.subheadline).foregroundStyle(.secondary)
                HStack {
                    TextField("Hoặc gõ yêu cầu…", text: $typed).submitLabel(.send).onSubmit(sendTyped)
                    if !typed.trimmed.isEmpty { Button("Gửi", systemImage: "arrow.up.circle.fill", action: sendTyped).labelStyle(.iconOnly).font(.title2) }
                }
                .padding(.horizontal, 18).frame(height: 50).glass(Capsule())
            }
            .padding(20)
            .foregroundStyle(app.wallpaper.ink)
        }
        .overlay(alignment: .top) { MemoBar().padding(.top, 48) }
        .overlay(alignment: .bottom) { LocalAskCard(ask: app.local.ask) }
        .animation(.default, value: app.local.ask.question)
        .onAppear { if !Self.demo { assistant.listen() } }
        .onDisappear { assistant.close() }
    }

    private static var demo: Bool {
        #if DEBUG
        return Demo.name != nil
        #else
        return false
        #endif
    }

    private func sendTyped() {
        let t = typed.trimmed
        guard !t.isEmpty else { return }
        typed = ""
        assistant.finishTyping(t)
    }

    private var mood: LumiMood? {
        switch assistant.phase {
        case .listening: return .voice
        case .thinking, .working: return .think
        case .problem, .ask: return .ask
        case .idle, .answer: return nil
        }
    }

    private var orb: some View {
        let busy = assistant.phase == .thinking || assistant.phase == .working
        return Button {
            if assistant.phase == .listening { assistant.finishListening() } else if !busy { assistant.listen() }
        } label: {
            LumiView(size: 170, light: app.wallpaper.light, mood: mood)
                .scaleEffect(1 + CGFloat(assistant.level) * 0.14)
                .contentShape(Circle())
        }
        .buttonStyle(.plain).padding(8).animation(.easeOut(duration: 0.12), value: assistant.level)
        .accessibilityLabel(status)
    }
}
