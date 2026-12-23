import SwiftUI

/// Danh sách phiên làm việc: lọc theo chế độ, trạng thái từng phiên, ghim, xóa có hoàn tác.
struct HistoryView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var search = ""
    @State private var mode: Mode?

    var body: some View {
        let list = app.listed(search, mode)
        let total = app.conversations.count - (app.trash == nil ? 0 : 1)
        NavigationStack {
            List {
                Section {
                    ForEach(list) { c in
                        Button { app.open(c); dismiss() } label: { ConversationRow(conversation: c, status: app.status(c)) }
                            .listRowBackground(c.id == app.current.id ? Color.lumiOrange.opacity(0.14) : nil)
                            .swipeActions(edge: .trailing) { Button("Xóa", systemImage: "trash", role: .destructive) { app.delete(c) } }
                            .swipeActions(edge: .leading) {
                                Button(c.pinned == true ? "Bỏ ghim" : "Ghim", systemImage: c.pinned == true ? "pin.slash" : "pin") { app.togglePin(c) }.tint(.lumiOrange)
                            }
                    }
                } header: { filters.textCase(nil).listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 10, trailing: 0)) }
            }
            .overlay {
                if list.isEmpty { ContentUnavailableView(search.isEmpty && mode == nil ? "Chưa có phiên nào" : "Không tìm thấy phiên phù hợp", systemImage: "clock") }
            }
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 0) {
                    if let t = app.trash { undo(t) }
                    NavigationLink { BugPage() } label: { Label("Báo lỗi hoặc góp ý", systemImage: "ladybug").frame(maxWidth: .infinity).frame(height: 48).contentShape(Rectangle()) }
                        .font(.subheadline.weight(.medium)).background(.bar)
                }
            }
            .animation(.default, value: app.trash?.id)
            .searchable(text: $search, prompt: "Tìm tên phiên hoặc nội dung")
            .navigationTitle("Phiên làm việc (\(total))").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) { Button("Đóng") { dismiss() } }
                ToolbarItem(placement: .topBarTrailing) { Button("Phiên mới", systemImage: "square.and.pencil") { app.start(app.current.mode); dismiss() } }
            }
        }
    }

    private var filters: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                pill("Tất cả", nil)
                ForEach(Mode.allCases) { pill($0.label, $0) }
            }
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
        .padding(.horizontal, 16).padding(.bottom, 8)
        .transition(.move(edge: .bottom).combined(with: .opacity))
    }
}

private struct ConversationRow: View {
    let conversation: Conversation
    let status: AppModel.Status?

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack {
                Text(conversation.mode.label.uppercased() + (conversation.pinned == true ? " · ĐÃ GHIM" : ""))
                    .font(.caption2.weight(.bold)).foregroundStyle(Color.lumiAccent)
                Spacer()
                Text(conversation.updated.formatted(.relative(presentation: .named).locale(.vi))).font(.caption2).foregroundStyle(Color.secondary)
            }
            Text(conversation.title).font(.subheadline.weight(.semibold)).lineLimit(1).foregroundStyle(Color.primary)
            if let status {
                HStack(spacing: 6) {
                    if status.tone == .ask { Circle().fill(Color.lumiOrange).frame(width: 7, height: 7) }
                    Text(status.text).font(.caption).foregroundStyle(color(status.tone)).lineLimit(1)
                }
            }
        }
        .padding(.vertical, 2).contentShape(Rectangle())
    }

    private func color(_ t: AppModel.Status.Tone) -> Color {
        switch t {
        case .ask: return .lumiAccent
        case .live: return .blue
        case .bad: return .red
        case .done: return .green
        }
    }
}
