import GlassCore
import SwiftUI

/// Trung tâm Hướng dẫn: 6 chuyên mục, mục nào cũng có nút đi tắt tới đúng trang Cài đặt.
struct GuideView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @State private var path: [String] = GuideView.start
    /// Nhận tên trang mà nút đi tắt trỏ tới, là một `SettingsPage` hoặc một `SettingsGroup`.
    let open: (String) -> Void

    /// Chuyên mục mở sẵn; chỉ khác rỗng lúc CI chụp ảnh.
    private static var start: [String] {
        #if DEBUG
        if let name = Demo.name, name.hasPrefix("guide-") { return [String(name.dropFirst(6))] }
        #endif
        return []
    }

    var body: some View {
        NavigationStack(path: $path) {
            SettingsList {
                Section {
                    ForEach(Array(Welcome.guide.enumerated()), id: \.element.id) { i, s in
                        NavigationLink(value: s.id) {
                            HStack(spacing: 14) {
                                Text("\(i + 1)").font(.headline).foregroundStyle(Color.lumiAccent).frame(width: 18)
                                Text(s.title).fontWeight(.medium)
                            }
                            .padding(.vertical, 6)
                        }
                    }
                }
                Section { Button { app.replayTour() } label: { Label("Chạy lại hướng dẫn tương tác từng bước", systemImage: "arrow.counterclockwise") } }
            }
            .navigationTitle("Trung tâm Hướng dẫn").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Đóng") { dismiss() } } }
            .navigationDestination(for: String.self) { id in
                if let s = Welcome.guide.first(where: { $0.id == id }) { GuidePage(section: s, open: open) }
            }
        }
    }
}

private struct GuidePage: View {
    @Environment(AppModel.self) private var app
    let section: LumiScript.Section
    let open: (String) -> Void

    var body: some View {
        SettingsList {
            Section {
                HStack(spacing: 14) {
                    LumiView(size: 64, light: app.settings.look.scheme(over: app.wallpaper) == .light, mood: section.mood)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(section.title).font(.headline)
                        Text(section.lead).font(.subheadline).foregroundStyle(.secondary)
                    }
                }
                .padding(.vertical, 4)
            }
            ForEach(section.blocks, id: \.title) { b in
                Section(b.title) {
                    if !b.text.isEmpty { Text(b.text) }
                    ForEach(b.rows, id: \.key) { line($0, step: b.steps) }
                    ForEach(b.say, id: \.self) { Text("“\($0)”") }
                }
            }
            Section("Đi tắt") {
                ForEach(section.links, id: \.to) { l in
                    Button { open(l.to) } label: { Label(l.label, systemImage: "arrow.up.right") }
                }
            }
        }
        .navigationTitle("").navigationBarTitleDisplayMode(.inline)
    }

    private func line(_ r: LumiScript.Section.Row, step: Bool) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            if step { Text(r.key + ".").fontWeight(.semibold).foregroundStyle(Color.lumiAccent) }
            if !r.tone.isEmpty { Circle().fill(Self.dot(r.tone)).frame(width: 10, height: 10) }
            VStack(alignment: .leading, spacing: 2) {
                if !step { Text(r.key).fontWeight(.medium) }
                Text(r.text).font(step ? .body : .subheadline).foregroundStyle(step ? Color.primary : Color.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private static func dot(_ tone: String) -> AnyShapeStyle {
        switch tone {
        case "amber": return AnyShapeStyle(Color(hex: 0xF59E0B))
        case "crimson", "red": return AnyShapeStyle(Color(hex: 0xEF4444))
        case "frozen": return AnyShapeStyle(Color(hex: 0x7DD3FC))
        case "green": return AnyShapeStyle(Color(hex: 0x10B981))
        case "orange": return AnyShapeStyle(Color.lumiOrange)
        default: return AnyShapeStyle(AngularGradient(colors: [0x38BDF8, 0xA78BFA, 0xF472B6, 0xFB923C, 0x38BDF8].map { Color(hex: $0) }, center: .center))
        }
    }
}
