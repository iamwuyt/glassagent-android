import AppIntents
import GlassCore
import SwiftUI
import WidgetKit

/// Kiểu nền của widget. Apple chỉ cho đổi ngay trên widget: chạm giữ, chọn Sửa widget.
enum WidgetGlass: String, AppEnum {
    case auto, light, glass, dark

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Kiểu kính"
    static let caseDisplayRepresentations: [WidgetGlass: DisplayRepresentation] = [.auto: "Theo iPhone", .light: "Sáng", .glass: "Kính lỏng", .dark: "Tối"]
}

struct WidgetLook: WidgetConfigurationIntent {
    static let title: LocalizedStringResource = "Kiểu kính"
    static let description = IntentDescription("Chọn nền của widget.")

    @Parameter(title: "Kiểu kính", default: .auto)
    var glass: WidgetGlass
}

/// Việc nhanh mở thẳng trong app.
private enum Jump: String {
    case talk = "assistant", type, pc, clip
    var url: URL { URL(string: "glassagent://\(rawValue)")! }
}

// MARK: Lumi

struct LumiEntry: TimelineEntry {
    let date: Date
    var glass = WidgetGlass.auto
    var seed = 0

    var greeting: String { Greetings.pick(name: "", hour: Calendar.current.component(.hour, from: date), seed: seed) }
}

struct LumiTimeline: AppIntentTimelineProvider {
    /// Giờ bắt đầu của từng buổi, lúc câu chào phải đổi.
    private static let turns = [5, 12, 18, 22]

    func placeholder(in context: Context) -> LumiEntry { LumiEntry(date: .now) }
    func snapshot(for look: WidgetLook, in context: Context) async -> LumiEntry { LumiEntry(date: .now, glass: look.glass) }

    func timeline(for look: WidgetLook, in context: Context) async -> Timeline<LumiEntry> {
        let now = Date(), seed = Int.random(in: 0..<840)
        let next = Self.turns.compactMap { Calendar.current.nextDate(after: now, matching: DateComponents(hour: $0, minute: 0), matchingPolicy: .nextTime) }.sorted()
        return Timeline(entries: ([now] + next).enumerated().map { i, at in LumiEntry(date: at, glass: look.glass, seed: seed + i) }, policy: .atEnd)
    }
}

/// Lumi trên màn hình chính hoặc màn hình khóa: chạm là mở app và nghe ngay. Cỡ vừa có thêm câu chào theo buổi.
struct LumiWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "lumi", intent: WidgetLook.self, provider: LumiTimeline()) { LumiFace(entry: $0) }
            .configurationDisplayName("Lumi")
            .description("Chạm để nói với Lumi.")
            .supportedFamilies([.systemSmall, .systemMedium, .accessoryCircular])
            .contentMarginsDisabled()
    }
}

private struct LumiFace: View {
    @Environment(\.widgetFamily) private var family
    let entry: LumiEntry

    var body: some View {
        Group {
            if family == .systemMedium {
                HStack(spacing: 12) {
                    StillLumi(mood: .happy)
                    Text(entry.greeting).font(.subheadline.weight(.medium)).lineLimit(4).minimumScaleFactor(0.8).frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(14)
            } else {
                StillLumi(mood: .happy).padding(4)
            }
        }
        .widgetGlass(entry.glass)
        .widgetURL(Jump.talk.url)
        .accessibilityLabel("Nói với Lumi")
    }
}

// MARK: Nói nhanh

/// Nói hoặc gõ cho Lumi mà không phải tìm app.
struct TalkWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "talk", intent: WidgetLook.self, provider: LumiTimeline()) { TalkFace(entry: $0) }
            .configurationDisplayName("Nói với Lumi")
            .description("Mở nhanh để nói hoặc nhập lệnh.")
            .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular])
    }
}

private struct TalkFace: View {
    @Environment(\.widgetFamily) private var family
    let entry: LumiEntry

    var body: some View {
        content
            .widgetGlass(entry.glass)
            .widgetURL(Jump.talk.url)
    }

    @ViewBuilder
    private var content: some View {
        switch family {
        case .systemMedium:
            HStack(spacing: 14) {
                StillLumi(mood: .voice).frame(width: 92)
                VStack(spacing: 8) {
                    QuickLink(jump: .talk, title: "Nói", icon: "mic.fill", main: true)
                    QuickLink(jump: .type, title: "Nhập lệnh", icon: "keyboard")
                }
            }
        case .accessoryRectangular:
            HStack(spacing: 6) {
                Image(systemName: "mic.fill")
                Text("Nói với Lumi").font(.headline).lineLimit(1)
            }
        default:
            VStack(spacing: 6) {
                StillLumi(mood: .voice)
                Label("Nói với Lumi", systemImage: "mic.fill").font(.footnote.weight(.semibold)).foregroundStyle(Color.lumiAccent).lineLimit(1)
            }
        }
    }
}

// MARK: Máy tính

struct PcEntry: TimelineEntry {
    let date: Date
    var glass = WidgetGlass.auto
    /// Có máy tính chạy GlassAgent trong cùng mạng; nil khi chưa hỏi.
    var near: Bool?
}

/// Widget không đọc được dữ liệu của app, nên tự hỏi trong mạng LAN xem có máy tính nào đang chạy GlassAgent.
struct PcTimeline: AppIntentTimelineProvider {
    private static let port = 3778, wait = 1.5, again = 1800.0

    func placeholder(in context: Context) -> PcEntry { PcEntry(date: .now) }

    func snapshot(for look: WidgetLook, in context: Context) async -> PcEntry {
        context.isPreview ? PcEntry(date: .now, glass: look.glass, near: true) : await entry(look)
    }

    func timeline(for look: WidgetLook, in context: Context) async -> Timeline<PcEntry> {
        Timeline(entries: [await entry(look)], policy: .after(.now + Self.again))
    }

    private func entry(_ look: WidgetLook) async -> PcEntry {
        let near = await !Discovery.search(known: [], udpPort: Self.port, seconds: Self.wait).isEmpty
        return PcEntry(date: .now, glass: look.glass, near: near)
    }
}

/// Bấm để hỏi lại mạng; widget tự vẽ lại sau khi chạy xong.
struct LookForPcIntent: AppIntent {
    static let title: LocalizedStringResource = "Tìm lại máy tính"
    static let isDiscoverable = false

    func perform() async throws -> some IntentResult { .result() }
}

/// Máy tính có đang trong mạng hay không, gửi clipboard và ra lệnh nhanh.
struct PcRemoteWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "pc", intent: WidgetLook.self, provider: PcTimeline()) { PcFace(entry: $0) }
            .configurationDisplayName("Máy tính")
            .description("Xem máy tính có cùng mạng không, gửi clipboard và ra lệnh nhanh.")
            .supportedFamilies([.systemSmall, .systemMedium])
    }
}

private struct PcFace: View {
    @Environment(\.widgetFamily) private var family
    let entry: PcEntry

    private var state: String {
        switch entry.near {
        case true?: return "Đang trong mạng LAN"
        case false?: return "Chưa thấy trong mạng"
        case nil: return "Đang tìm trong mạng"
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 8) {
                Image(systemName: "desktopcomputer").font(.title3)
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 5) {
                        Text("Máy tính").font(.subheadline.weight(.semibold))
                        Circle().fill(entry.near == true ? Color.green : Color.secondary).frame(width: 7, height: 7)
                    }
                    Text(state).font(.caption2).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.8)
                    Text("Lúc \(entry.date, style: .time)").font(.caption2).foregroundStyle(.secondary).lineLimit(1)
                }
                Spacer(minLength: 0)
                if family == .systemMedium {
                    Button(intent: LookForPcIntent()) { Image(systemName: "arrow.clockwise").font(.footnote.weight(.semibold)).padding(4) }
                        .buttonStyle(.plain).accessibilityLabel("Tìm lại máy tính")
                }
            }
            Spacer(minLength: 0)
            if family == .systemMedium {
                HStack(spacing: 8) {
                    QuickLink(jump: .clip, title: "Gửi clipboard", icon: "doc.on.clipboard")
                    QuickLink(jump: .pc, title: "Ra lệnh", icon: "bolt.fill", main: true)
                }
            } else {
                Label("Ra lệnh", systemImage: "bolt.fill").font(.footnote.weight(.semibold)).foregroundStyle(Color.lumiAccent)
            }
        }
        .widgetGlass(entry.glass)
        .widgetURL(Jump.pc.url)
    }
}

// MARK: Dùng chung

private struct QuickLink: View {
    let jump: Jump
    let title: String
    let icon: String
    var main = false

    var body: some View {
        Link(destination: jump.url) {
            Label(title, systemImage: icon).font(.footnote.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.8)
                .frame(maxWidth: .infinity, minHeight: 40)
                .foregroundStyle(main ? Color.white : Color.primary)
                .background(main ? Color.lumiDeep : Color.primary.opacity(0.08), in: Capsule())
        }
    }
}

private extension View {
    func widgetGlass(_ glass: WidgetGlass) -> some View { modifier(WidgetSurface(glass: glass)) }
}

private struct WidgetSurface: ViewModifier {
    @Environment(\.colorScheme) private var scheme
    let glass: WidgetGlass

    private var light: Bool { glass == .light || (glass != .dark && scheme == .light) }

    func body(content: Content) -> some View {
        content
            .environment(\.colorScheme, light ? .light : .dark)
            .containerBackground(for: .widget) {
                if glass == .glass { frost } else { light ? Color.white : Color(hex: 0x0B0F17) }
            }
    }

    /// Widget không nhìn thấu được hình nền điện thoại, nên kính lỏng ở đây là lớp sương có vệt sáng.
    private var frost: some View {
        ZStack {
            LinearGradient(colors: light ? [Color(hex: 0xF8FBFF), Color(hex: 0xDCEBFA), Color(hex: 0xFFEDDD)] : [Color(hex: 0x1C2636), Color(hex: 0x0E1622), Color(hex: 0x2A1A12)], startPoint: .topLeading, endPoint: .bottomTrailing)
            RadialGradient(colors: [.white.opacity(light ? 0.9 : 0.22), .clear], center: .topLeading, startRadius: 0, endRadius: 170)
            ContainerRelativeShape().strokeBorder(LinearGradient(colors: [.white.opacity(light ? 0.95 : 0.4), .white.opacity(0.08)], startPoint: .top, endPoint: .bottom), lineWidth: 1.5)
        }
    }
}
