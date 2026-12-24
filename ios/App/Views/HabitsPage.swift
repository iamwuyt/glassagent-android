import GlassCore
import SwiftUI

/// Các câu Lumi đã học từ thẻ hỏi lại: xem, xóa từng câu (hoàn tác được) hoặc xóa hết.
struct HabitsPage: View {
    @Environment(AppModel.self) private var app
    @State private var gone: (habit: Habit, place: Int)?
    @State private var sure = false

    var body: some View {
        let items = app.habits.items
        SettingsList {
            Section {
                ForEach(items) { line($0) }
                if items.isEmpty { Text("Chưa có câu nào. Khi Lumi hỏi lại và bạn chọn một lệnh, câu đó sẽ hiện ở đây.").foregroundStyle(.secondary) }
                if let gone {
                    HStack {
                        Text("Đã xóa “\(gone.habit.said)”.").font(.subheadline)
                        Spacer(minLength: 8)
                        Button("Hoàn tác") {
                            app.habits.restore(gone.habit, at: gone.place)
                            self.gone = nil
                        }
                        .fontWeight(.semibold)
                    }
                }
            } footer: { Text("Lumi nhớ cách bạn chọn trên thẻ hỏi lại, lần sau nói đúng câu đó thì làm luôn. Danh sách chỉ nằm trong máy này. Việc Tầng Cam vẫn luôn hỏi.") }
            if !items.isEmpty { Section { Button("Xóa tất cả thói quen", role: .destructive) { sure = true } } }
        }
        .navigationTitle("Thói quen câu lệnh").navigationBarTitleDisplayMode(.inline)
        .alert("Xóa cả \(items.count) câu?", isPresented: $sure) {
            Button("Xóa hết", role: .destructive) {
                app.habits.clear()
                gone = nil
            }
            Button("Giữ lại", role: .cancel) {}
        } message: { Text("Việc này không hoàn tác được.") }
    }

    private func line(_ h: Habit) -> some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("“\(h.said)”").fontWeight(.medium)
                Text(app.habits.name(h, app.local.actions)).font(.subheadline).foregroundStyle(.secondary)
            }
            Spacer(minLength: 8)
            Text("\(h.count) lần").font(.footnote).foregroundStyle(.secondary)
            Button { remove(h) } label: { Image(systemName: "trash").foregroundStyle(Color.lumiAccent).frame(width: 44, height: 44).contentShape(Rectangle()) }
                .buttonStyle(.plain).accessibilityLabel("Xóa thói quen \(h.said)")
        }
    }

    private func remove(_ h: Habit) {
        guard let place = app.habits.items.firstIndex(of: h) else { return }
        gone = (h, place)
        app.habits.forget(h.said)
    }
}
