import GlassCore
import SwiftUI

/// Gợi ý một hàng trên ô nhập, chỉ hiện khi vừa chạm ô nhập của một phiên trống. Câu không có tia chớp chỉ được điền sẵn để sửa.
struct Suggestions: View {
    @Environment(AppModel.self) private var app

    private var suggestions: [(String, String)] {
        switch app.current.mode {
        case .chat: return [("Lên kế hoạch hôm nay", "Giúp mình lên kế hoạch cho hôm nay. Các việc cần làm: "), ("Soạn email", "Soạn giúp mình một email về việc ")]
        case .image: return [("Ảnh sản phẩm", "Ảnh chụp sản phẩm trên nền sáng: "), ("Phong cảnh", "Hồ nước trên núi lúc bình minh, sương mỏng, ánh nắng ấm")]
        case .code: return [("Landing Page", "Viết trang giới thiệu cho "), ("Tính lãi", "Viết trang tính lãi tiết kiệm: nhập số tiền, lãi suất, kỳ hạn rồi hiện số tiền nhận được")]
        case .agent: return [("So sánh sản phẩm", "So sánh giúp mình các sản phẩm: "), ("Tìm hiểu chủ đề", "Tìm hiểu và tóm tắt giúp mình về ")]
        case .device: return []
        }
    }

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(suggestions, id: \.0) { s in SuggestChip(label: s.0) { app.draft = s.1 } }
                if app.current.mode == .chat || app.current.mode == .agent { LocalChips() }
            }
        }
        .scrollClipDisabled()
    }
}

private struct SuggestChip: View {
    let label: String
    var bolt = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 5) {
                if bolt { Image(systemName: "bolt.fill").font(.system(size: 9)).foregroundStyle(Color.lumiOrange) }
                Text(label).font(.footnote.weight(.medium)).lineLimit(1)
            }
            .padding(.horizontal, 13).frame(height: 34).contentShape(Capsule())
        }
        .buttonStyle(.plain).askSurface(Capsule())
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
            HStack(spacing: 8) {
                ForEach(chips.indices, id: \.self) { i in chip(chips[i].label, chips[i].say) }
            }
            .task(id: t.date) { copied = await Clips.chips() }
        }
        .onChange(of: phase) { _, now in if now == .active { Task { copied = await Clips.chips() } } }
        .onReceive(NotificationCenter.default.publisher(for: UIPasteboard.changedNotification)) { _ in Task { copied = await Clips.chips() } }
    }

    private func chip(_ label: String, _ say: String) -> some View {
        SuggestChip(label: label, bolt: true) { app.run(chip: say) }
            .accessibilityLabel("\(label), làm ngay không tốn token AI")
    }
}
