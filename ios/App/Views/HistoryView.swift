import GlassCore
import SwiftUI

/// Danh sách phiên: mỗi dòng là tên và thời gian, chấm màu là trạng thái. Vuốt để ghim hoặc xóa, xóa có hoàn tác.
struct HistoryView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var search = ""
    @State private var mode: Mode?
    @FocusState private var finding: Bool
    let openSettings: () -> Void

    private var searching: Bool { finding || !search.isEmpty || mode != nil }

    var body: some View {
        let list = app.listed(search, mode)
        NavigationStack {
            List { ForEach(list) { row($0) } }
                .listStyle(.plain)
                .glassList()
                .overlay {
                    if list.isEmpty { Text(searching ? "Không tìm thấy" : "Chưa có phiên nào").foregroundStyle(.secondary) }
                }
                .safeAreaInset(edge: .bottom) { bottom }
                .animation(.default, value: app.trash?.id)
                .animation(.default, value: searching)
                .navigationTitle("Phiên").navigationBarTitleDisplayMode(.large)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) { Button("Quay lại", systemImage: "chevron.left") { dismiss() }.tint(.primary) }
                    ToolbarItem(placement: .topBarTrailing) { Button("Cuộc trò chuyện mới", systemImage: "square.and.pencil") { app.start(app.current.mode); dismiss() }.tint(.primary) }
                }
        }
    }

    private func row(_ c: Conversation) -> some View {
        Button { app.open(c); dismiss() } label: { ConversationRow(conversation: c, status: app.status(c), current: c.id == app.current.id) }
            .listRowBackground(Color.clear).listRowSeparator(.hidden)
            .swipeActions(edge: .trailing) { Button("Xóa", systemImage: "trash", role: .destructive) { app.delete(c) } }
            .swipeActions(edge: .leading) {
                Button(c.pinned == true ? "Bỏ ghim" : "Ghim", systemImage: c.pinned == true ? "pin.slash" : "pin") { app.togglePin(c) }.tint(.lumiOrange)
            }
    }

    private var bottom: some View {
        VStack(spacing: 8) {
            if let t = app.trash { undo(t) }
            if searching { filters }
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(.secondary).accessibilityHidden(true)
                TextField("Tìm", text: $search, prompt: Text("Tìm").foregroundStyle(Color(uiColor: .secondaryLabel))).focused($finding).submitLabel(.search).frame(height: 48)
                Button(action: openSettings) { Image(systemName: "gearshape").font(.system(size: 18)).frame(width: 44, height: 48).contentShape(Rectangle()) }
                    .buttonStyle(.plain).accessibilityLabel("Cài đặt")
            }
            .padding(.leading, 20).padding(.trailing, 8)
        }
        .padding(.top, 6).background(.bar)
    }

    /// Lọc theo chế độ, chỉ hiện lúc đang tìm.
    private var filters: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                pill("Tất cả", nil)
                ForEach(Mode.allCases) { pill($0.label, $0) }
            }
            .padding(.horizontal, 16)
        }
    }

    private func pill(_ text: String, _ value: Mode?) -> some View {
        let on = mode == value
        return Button { mode = value } label: {
            Text(text).font(.footnote.weight(.semibold)).padding(.horizontal, 14).frame(height: 34)
                .foregroundStyle(on ? Color.white : Color.primary)
                .background(on ? Color.lumiDeep : Color.primary.opacity(0.07), in: Capsule())
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }

    private func undo(_ c: Conversation) -> some View {
        HStack {
            Text("Đã xóa “\(c.title)”").lineLimit(1)
            Spacer()
            Button("Hoàn tác") { app.undoDelete() }.fontWeight(.bold).foregroundStyle(Color(hex: 0xFDBA74))
        }
        .font(.subheadline).foregroundStyle(.white).padding(.horizontal, 16).frame(height: 50)
        .background(Color(hex: 0x0F172A), in: RoundedRectangle(cornerRadius: 16))
        .padding(.horizontal, 16)
        .transition(.move(edge: .bottom).combined(with: .opacity))
    }
}

private struct ConversationRow: View {
    let conversation: Conversation
    let status: AppModel.Status?
    let current: Bool

    var body: some View {
        HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text(conversation.title).fontWeight(current ? .semibold : .regular).lineLimit(1)
                if let status, status.needsWords { Text(status.text).font(.footnote).foregroundStyle(status.tone == .bad ? Color.red : Color.lumiAccent).lineLimit(1) }
            }
            Spacer(minLength: 8)
            if conversation.pinned == true { Image(systemName: "pin.fill").font(.caption2).foregroundStyle(.secondary).accessibilityLabel("Đã ghim") }
            Text(ShortTime.ago(conversation.updated)).font(.subheadline).foregroundStyle(.secondary)
            if let status { Circle().fill(color(status.tone)).frame(width: 8, height: 8).accessibilityLabel(status.text) }
        }
        .foregroundStyle(Color.primary)
        .padding(.vertical, 6).contentShape(Rectangle())
    }

    private func color(_ t: AppModel.Status.Tone) -> Color {
        switch t {
        case .ask, .live, .pause: return .lumiOrange
        case .bad: return .red
        case .done: return .green
        }
    }
}
