import SwiftUI

/// Khung trợ lý giọng nói: mở là nghe, làm xong đọc kết quả.
struct AssistantView: View {
    @Environment(AppModel.self) private var app
    @Environment(AssistantModel.self) private var assistant
    @Environment(LinkModel.self) private var link
    @Environment(\.accessibilityReduceMotion) private var still
    @State private var typed = ""

    private var status: String {
        switch assistant.phase {
        case .idle: return "Chạm vào vòng tròn để nói"
        case .listening: return "Đang nghe…"
        case .thinking: return "Đang nghĩ…"
        case .working: return "Đang chờ máy kia"
        case .answer, .problem: return "Chạm để nói tiếp"
        }
    }

    var body: some View {
        ZStack {
            Backdrop(theme: .lumen)
            VStack(spacing: 18) {
                HStack {
                    Label(link.online ? link.name(of: "pc") : "Chưa nối máy tính", systemImage: "desktopcomputer").font(.footnote).foregroundStyle(.secondary)
                    Spacer()
                    RoundButton(icon: "xmark", label: "Đóng") { app.showAssistant = false }
                }
                Spacer(minLength: 0)
                if !assistant.heard.isEmpty { Text(assistant.heard).font(.title3).foregroundStyle(.secondary).multilineTextAlignment(.center) }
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
        }
        .preferredColorScheme(.dark)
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

    private var orb: some View {
        let busy = assistant.phase == .thinking || assistant.phase == .working
        return Button {
            if assistant.phase == .listening { assistant.finishListening() } else if !busy { assistant.listen() }
        } label: {
            TimelineView(.animation(paused: still)) { t in
                ZStack {
                    ForEach(0..<3) { i in
                        ring(i, time: t.date.timeIntervalSinceReferenceDate, speed: busy ? 140 : 40)
                    }
                    Image(systemName: busy ? "ellipsis" : assistant.phase == .listening ? "waveform" : "mic.fill").font(.system(size: 34, weight: .medium)).foregroundStyle(.white)
                }
            }
            .frame(width: 118, height: 118).contentShape(Circle())
        }
        .buttonStyle(.plain).padding(28).animation(.easeOut(duration: 0.12), value: assistant.level)
        .accessibilityLabel(status)
    }

    private func ring(_ i: Int, time: Double, speed: Double) -> some View {
        let n = CGFloat(i)
        let level = CGFloat(assistant.level)
        let turn = Angle.degrees(time * speed + Double(i) * 60)
        let colors: [Color] = [.cyan, .purple, .orange, .pink, .cyan]
        return Circle()
            .stroke(AngularGradient(colors: colors, center: .center, angle: turn), lineWidth: 3 - n * 0.8)
            .scaleEffect(1 + n * 0.13 + level * (n + 1) * 0.12)
            .opacity(1 - Double(i) * 0.28)
    }
}
