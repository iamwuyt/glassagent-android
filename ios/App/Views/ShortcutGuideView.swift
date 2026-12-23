import GlassCore
import SwiftUI

/// Hướng dẫn tạo phím tắt cho việc Apple không cho app tự làm. Mỗi phím tắt chỉ cần tạo một lần.
struct ShortcutGuideView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var stuck = false
    let guide: ShortcutGuide

    var body: some View {
        NavigationStack {
            List {
                Section {
                    LabeledContent("Tên phím tắt", value: guide.shortcut.name)
                    Button("Sao chép tên và mở Phím tắt", systemImage: "plus.square.on.square") {
                        UIPasteboard.general.string = guide.shortcut.name
                        sounds.sfx("copy_clip")
                        Task { stuck = await !UIApplication.shared.open(AppleShortcut.create) }
                    }
                } header: {
                    Text(guide.failed ? "Phím tắt chạy chưa được" : "Tạo một lần")
                } footer: {
                    Text(stuck ? "Không mở được ứng dụng Phím tắt. Bạn cài lại ứng dụng này từ App Store nhé." : guide.failed
                        ? "Phím tắt này chưa có, bị đổi tên hoặc thiếu một bước. Bạn xem lại ba bước bên dưới."
                        : "Apple chỉ cho làm việc này qua ứng dụng Phím tắt. Tạo xong thì lần sau bạn nói là chạy ngay, không tốn token.")
                }
                Section("Ba bước") {
                    ForEach(Array(guide.shortcut.steps.enumerated()), id: \.offset) { i, s in
                        Label(s, systemImage: "\(i + 1).circle").font(.subheadline)
                    }
                }
                Section {
                    Button("Đã tạo xong, chạy thử") {
                        if !app.settings.shortcuts.contains(guide.shortcut.name) { app.settings.shortcuts.append(guide.shortcut.name) }
                        dismiss()
                        Task { _ = await app.local.start(guide.shortcut, input: guide.input) }
                    }
                }
            }
            .navigationTitle("Thêm phím tắt").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Đóng") { dismiss() } } }
        }
        .presentationDetents([.medium, .large])
    }
}
