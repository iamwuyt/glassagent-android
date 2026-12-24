import GlassCore
import SwiftUI

/// Trung tâm Hướng dẫn: 8 chuyên mục, mục nào cũng có nút đi tắt tới đúng trang Cài đặt.
struct GuideList: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        SettingsList {
            Section { ForEach(Welcome.guide) { NavigationLink($0.title, value: $0.id) } }
            Section { Button("Xem lại hướng dẫn từng bước") { app.replayTour() } }
        }
    }
}

struct GuidePage: View {
    @Environment(AppModel.self) private var app
    let section: LumiScript.Section

    var body: some View {
        SettingsList {
            Section {
                HStack(spacing: 14) {
                    LumiView(size: 64, light: app.settings.look.scheme(over: app.wallpaper) == .light, mood: section.mood)
                    Text(section.lead).foregroundStyle(.secondary)
                }
            }
            ForEach(section.blocks, id: \.title) { b in
                Section(b.title) {
                    if !b.text.isEmpty { Text(b.text) }
                    ForEach(b.rows, id: \.key) { line($0, step: b.steps) }
                    ForEach(b.say, id: \.self) { Text("“\($0)”") }
                }
            }
            Section { ForEach(section.links, id: \.to) { l in NavigationLink(l.label, value: SettingsPage(rawValue: l.to)) } }
        }
        .navigationTitle(section.title).navigationBarTitleDisplayMode(.large)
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
