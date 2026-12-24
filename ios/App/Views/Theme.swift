import GlassCore
import SwiftUI

extension Locale {
    /// Giao diện luôn là tiếng Việt, nên ngày giờ cũng viết kiểu Việt dù iPhone đặt vùng khác.
    static let vi = Locale(identifier: "vi_VN")
}

/// Màu của thẻ, ô nhập và bong bóng.
enum Look: String, Codable, CaseIterable, Identifiable {
    case light, liquid, dark
    var id: String { rawValue }

    var label: String {
        switch self {
        case .light: return "Sáng"
        case .liquid: return "Kính lỏng"
        case .dark: return "Tối"
        }
    }

    /// Kính lỏng trong suốt nên chữ theo hình nền; hai màu còn lại có nền đặc riêng.
    func scheme(over wallpaper: Theme) -> ColorScheme {
        switch self {
        case .light: return .light
        case .liquid: return wallpaper.light ? .light : .dark
        case .dark: return .dark
        }
    }
}

/// Cách hình nền tự đổi.
enum WallpaperAuto: String, Codable, CaseIterable, Identifiable {
    case off, time, mode
    var id: String { rawValue }

    var label: String {
        switch self {
        case .off: return "Tự chọn"
        case .time: return "Theo giờ"
        case .mode: return "Theo chế độ"
        }
    }
}

/// Hình nền, cùng danh sách với bản PC và Android. Năm nền cuối là video; chưa tải được thì hiện dải màu tĩnh.
enum Theme: String, Codable, CaseIterable, Identifiable {
    case white, black, peach, mist, blue, amber, sunset, tea
    case lumenNight = "lumen_night"
    case obsidian, classic, terranova, consentinel, equilibrium, lumen
    var id: String { rawValue }

    var label: String {
        switch self {
        case .white: return "Trắng"
        case .black: return "Đen"
        case .peach: return "Đào"
        case .mist: return "Sương"
        case .blue: return "Chiều xanh"
        case .amber: return "Hổ phách"
        case .sunset: return "Hoàng hôn"
        case .tea: return "Trà ấm"
        case .lumenNight: return "Đêm LŪMEN"
        case .obsidian: return "Obsidian"
        case .classic: return "Mặt hồ"
        case .terranova: return "Terranova"
        case .consentinel: return "ConSentinel"
        case .equilibrium: return "Equilibrium"
        case .lumen: return "LŪMEN"
        }
    }

    var light: Bool { [.white, .peach, .mist, .terranova].contains(self) }

    /// Hình nền khi tự đổi theo giờ.
    static func of(_ slot: DaySlot) -> Theme {
        switch slot {
        case .morning: return .peach
        case .afternoon: return .blue
        case .evening: return .sunset
        case .night: return .lumenNight
        }
    }

    static func of(_ mode: Mode) -> Theme {
        switch mode {
        case .chat: return .classic
        case .image: return .consentinel
        case .code: return .equilibrium
        case .agent, .device: return .lumen
        }
    }

    var video: URL? {
        let file: String
        switch self {
        case .classic: file = "hf_20260826_124724_bc041163-d651-425f-aea3-2acc1efc2c96"
        case .terranova: file = "hf_20260816_125506_3a597378-ec85-4ebd-bd22-03b45508ac62"
        case .consentinel: file = "hf_20260912_105953_21ad8049-9088-4a00-bad3-aee6b5575a2b"
        case .equilibrium: file = "hf_20260511_230229_7c9bc431-46cf-489a-948d-e8144d8eb5d4"
        case .lumen: file = "hf_20260813_115057_94c3699b-0fd1-4124-bcf3-3626bb8c1f77"
        default: return nil
        }
        return URL(string: "https://d8j0ntlcm91z4.cloudfront.net/user_38xzZboKViGWJOttwIXH07lWA1P/\(file).mp4")
    }

    /// Màu của chữ nằm thẳng trên hình nền.
    var ink: Color { light ? Color(hex: 0x0F172A) : .white }

    struct Glow {
        let color: Color
        let x, y: Double
        /// Bán kính, tính theo khoảng cách tới góc xa nhất.
        let reach: Double

        init(_ hex: UInt32, _ opacity: Double, _ x: Double, _ y: Double, _ reach: Double) {
            color = Color(hex: hex).opacity(opacity)
            self.x = x
            self.y = y
            self.reach = reach
        }
    }

    /// Góc của dải màu theo cách tính của CSS: 0 độ hướng lên, quay theo chiều kim đồng hồ.
    var slope: (degrees: Double, colors: [UInt32]) {
        switch self {
        case .white: return (180, [0xFFFFFF, 0xFFFFFF])
        case .black: return (180, [0x000000, 0x000000])
        case .peach: return (155, [0xFFF7ED, 0xE0F2FE])
        case .mist: return (150, [0xF0F9FF, 0xFFEDD5])
        case .blue: return (160, [0x1E3A8A, 0x312E81, 0x7C2D12])
        case .amber: return (155, [0x3B82F6, 0x6366F1, 0xEA580C])
        case .sunset: return (165, [0x431407, 0x1E1B4B, 0x090D16])
        case .tea: return (160, [0x1F1218, 0x2E1509, 0x0F172A])
        case .lumenNight: return (180, [0x05070C, 0x0F172A, 0x1C1010])
        case .obsidian: return (180, [0x020307, 0x090B10])
        case .classic: return (180, [0x1B2A4A, 0x3D4D6E, 0xA67458, 0x1C283E])
        case .terranova: return (180, [0xEEF4FC, 0xF8FAFC, 0xE2EBF7])
        case .consentinel: return (180, [0x130B24, 0x24123D, 0x0E172A])
        case .equilibrium: return (180, [0x07131A, 0x0D2230, 0x09111E])
        case .lumen: return (180, [0x060A14, 0x0F172A, 0x111827])
        }
    }

    var glows: [Glow] {
        switch self {
        case .white, .black: return []
        case .peach: return [Glow(0xFED7AA, 1, 0.20, 0.20, 0.55)]
        case .mist: return [Glow(0xFDE68A, 1, 0.75, 0.22, 0.50)]
        case .blue: return [Glow(0xFB923C, 0.75, 0.18, 0.18, 0.48)]
        case .amber: return [Glow(0xFDBA74, 0.72, 0.78, 0.18, 0.46)]
        case .sunset: return [Glow(0xF97316, 0.85, 0.26, 0.24, 0.48)]
        case .tea: return [Glow(0xF43F5E, 0.52, 0.72, 0.24, 0.48)]
        case .lumenNight: return [Glow(0xF97316, 0.42, 0.50, 0.82, 0.48)]
        case .obsidian: return [Glow(0x38BDF8, 0.22, 0.80, 0.16, 0.44)]
        case .classic: return [Glow(0xF97316, 0.56, 0.68, 0.36, 0.55), Glow(0x0EA5E9, 0.34, 0.24, 0.20, 0.42)]
        case .terranova: return [Glow(0x7DB4F0, 0.56, 0.30, 0.20, 0.46), Glow(0xFDBA9C, 0.45, 0.70, 0.75, 0.50)]
        case .consentinel: return [Glow(0xEC4899, 0.48, 0.30, 0.30, 0.46), Glow(0x6366F1, 0.40, 0.75, 0.70, 0.50)]
        case .equilibrium: return [Glow(0x10B981, 0.40, 0.25, 0.30, 0.46), Glow(0x0EA5E9, 0.33, 0.80, 0.75, 0.48)]
        case .lumen: return [Glow(0x0EA5E9, 0.33, 0.30, 0.25, 0.43), Glow(0x8B5CF6, 0.36, 0.75, 0.75, 0.48)]
        }
    }
}

/// Vẽ hình nền trong khung bất kỳ, dùng cho cả nền app và ô chọn trong Cài đặt.
struct WallpaperArt: View {
    let theme: Theme

    var body: some View {
        Canvas { ctx, size in
            let all = Path(CGRect(origin: .zero, size: size))
            let (degrees, hexes) = theme.slope
            let a = degrees * .pi / 180
            let dx = sin(a), dy = -cos(a)
            let half = (abs(size.width * dx) + abs(size.height * dy)) / 2
            let cx = size.width / 2, cy = size.height / 2
            let base = Gradient(colors: hexes.map(Color.init(hex:)))
            ctx.fill(all, with: .linearGradient(
                base, startPoint: CGPoint(x: cx - dx * half, y: cy - dy * half), endPoint: CGPoint(x: cx + dx * half, y: cy + dy * half)
            ))
            for g in theme.glows {
                let at = CGPoint(x: size.width * g.x, y: size.height * g.y)
                let far = hypot(max(at.x, size.width - at.x), max(at.y, size.height - at.y))
                let fade = Gradient(colors: [g.color, g.color.opacity(0)])
                ctx.fill(all, with: .radialGradient(fade, center: at, startRadius: 0, endRadius: far * g.reach))
            }
        }
    }
}

struct Backdrop: View {
    let theme: Theme

    var body: some View {
        ZStack {
            WallpaperArt(theme: theme)
            if let url = theme.video { MovingWallpaper(url: url, light: theme.light) }
        }
        .ignoresSafeArea()
        .animation(.easeInOut(duration: 0.6), value: theme)
    }
}

private struct LookKey: EnvironmentKey { static let defaultValue = Look.light }

extension EnvironmentValues {
    var look: Look {
        get { self[LookKey.self] }
        set { self[LookKey.self] = newValue }
    }
}

/// Nền của thẻ và nút: trắng, đen đặc, hoặc kính lỏng.
private struct Surface<S: Shape>: ViewModifier {
    @Environment(\.look) private var look
    let shape: S
    let interactive: Bool

    func body(content: Content) -> some View {
        switch look {
        case .light: content.foregroundStyle(Color.primary).background { solid(.white, line: Color(hex: 0x0F172A).opacity(0.12), shadow: 0.10) }
        case .dark: content.foregroundStyle(Color.primary).background { solid(Color(hex: 0x19191B), line: .white.opacity(0.16), shadow: 0) }
        case .liquid: liquid(content.foregroundStyle(Color.primary))
        }
    }

    private func solid(_ fill: Color, line: Color, shadow: Double) -> some View {
        shape.fill(fill)
            .shadow(color: Color(hex: 0x0F172A).opacity(shadow), radius: 14, y: 6)
            .overlay(shape.stroke(line, lineWidth: 1))
    }

    /// Kính lỏng thật từ iOS 26; iOS 17 và 18 dùng lớp mờ có viền sáng.
    @ViewBuilder
    private func liquid(_ content: some View) -> some View {
        if #available(iOS 26, *) {
            content.glassEffect(.regular.interactive(interactive), in: shape)
        } else {
            let line = LinearGradient(colors: [.white.opacity(0.65), .white.opacity(0.15)], startPoint: .top, endPoint: .bottom)
            content.background(.ultraThinMaterial, in: shape).overlay(shape.stroke(line, lineWidth: 1))
        }
    }
}

/// Gom các mặt kính nằm cạnh nhau: iOS 26 trở lên vẽ chung một lượt và cho chúng hòa vào nhau, bản cũ giữ nguyên nội dung.
struct GlassGroup<Content: View>: View {
    @Environment(\.look) private var look
    var spacing: CGFloat = 8
    @ViewBuilder let content: Content

    var body: some View {
        if #available(iOS 26, *), look == .liquid { GlassEffectContainer(spacing: spacing) { content } } else { content }
    }
}

/// Nền của các danh sách: trơn một màu, còn màu Kính lỏng thì hình nền hiện mờ phía sau.
private struct GlassList: ViewModifier {
    @Environment(\.look) private var look
    @Environment(AppModel.self) private var app

    func body(content: Content) -> some View {
        content.scrollContentBackground(.hidden).background {
            Group {
                if look == .liquid { WallpaperArt(theme: app.wallpaper).overlay(.regularMaterial) } else { Color(uiColor: .systemBackground) }
            }
            .ignoresSafeArea()
        }
    }
}

/// `List` của các trang trong Cài đặt: dòng nằm thẳng trên nền, không khung, không đường kẻ.
struct SettingsList<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        List { Group { content }.plainRows() }
            .listStyle(.insetGrouped).contentMargins(.horizontal, 4, for: .scrollContent)
            .environment(\.defaultMinListRowHeight, 50)
            .glassList()
    }
}

/// Phần ít dùng trong một trang: gập sẵn, chạm để mở.
struct Fold<Content: View>: View {
    let title: String
    let value: String
    let content: Content

    init(_ title: String, value: String = "", @ViewBuilder content: () -> Content) {
        self.title = title
        self.value = value
        self.content = content()
    }

    var body: some View {
        DisclosureGroup { Group { content }.plainRows() } label: {
            HStack {
                Text(title).foregroundStyle(Color.primary)
                Spacer(minLength: 12)
                Text(value).foregroundStyle(.secondary).lineLimit(1)
            }
        }
    }
}

/// Nút chính của một trang, mỗi trang chỉ có một.
struct MainButton: View {
    let title: String
    let action: () -> Void

    var body: some View {
        Button(action: action) { Text(title).fontWeight(.semibold).frame(maxWidth: .infinity) }
            .buttonStyle(.borderedProminent).buttonBorderShape(.capsule).controlSize(.large).tint(.lumiDeep)
    }
}

/// Nút ba chấm ở cuối một dòng.
struct MoreMenu<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        Menu { content } label: { Image(systemName: "ellipsis").foregroundStyle(.secondary).frame(width: 36, height: 36).contentShape(Rectangle()) }
            .buttonStyle(.borderless).accessibilityLabel("Thêm")
    }
}

struct StatusDot: View {
    let color: Color
    var body: some View { Circle().fill(color).frame(width: 8, height: 8) }
}

/// Thanh trên của màn hình chính: viên kính nổi khi dùng Kính lỏng, liền với nền khi dùng màu Sáng hoặc Tối.
private struct BarSurface: ViewModifier {
    @Environment(\.look) private var look

    func body(content: Content) -> some View {
        switch look {
        case .liquid: content.glass(Capsule(), interactive: true).padding(.horizontal, 10).padding(.bottom, 4)
        case .light: solid(content, .white)
        case .dark: solid(content, .black)
        }
    }

    private func solid(_ content: Content, _ fill: Color) -> some View {
        content.background { fill.ignoresSafeArea(edges: .top) }
    }
}

/// Bong bóng trả lời của Lumi: xám nhạt trên màu Sáng, xám đậm trên màu Tối.
private struct ReplySurface<S: Shape>: ViewModifier {
    @Environment(\.look) private var look
    let shape: S

    func body(content: Content) -> some View {
        switch look {
        case .light: content.foregroundStyle(Color.primary).background(Color(hex: 0x0F172A).opacity(0.06), in: shape).overlay(shape.stroke(Color(hex: 0x0F172A).opacity(0.12), lineWidth: 1))
        case .dark: content.foregroundStyle(Color.primary).background(Color.white.opacity(0.10), in: shape).overlay(shape.stroke(Color.white.opacity(0.14), lineWidth: 1))
        case .liquid: content.modifier(Surface(shape: shape, interactive: false))
        }
    }
}

/// Bong bóng câu hỏi của người dùng: xám nhạt, không viền.
private struct AskSurface<S: Shape>: ViewModifier {
    @Environment(\.look) private var look
    @Environment(\.colorScheme) private var scheme
    let shape: S

    private var fill: Color {
        switch look {
        case .light: return Color(hex: 0xF1F3F6)
        case .dark: return Color(hex: 0x23272F)
        case .liquid: return .white.opacity(scheme == .light ? 0.78 : 0.32)
        }
    }

    func body(content: Content) -> some View { content.foregroundStyle(Color.primary).background(fill, in: shape) }
}

/// Phần phụ của câu trả lời: gập sẵn, mũi tên nhỏ ngay cạnh tên, chạm để mở.
struct FoldStyle: DisclosureGroupStyle {
    func makeBody(configuration: Configuration) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Button { withAnimation(.snappy) { configuration.isExpanded.toggle() } } label: {
                HStack(spacing: 5) {
                    configuration.label
                    Image(systemName: "chevron.down").font(.system(size: 9, weight: .semibold)).rotationEffect(.degrees(configuration.isExpanded ? 180 : 0))
                }
                .font(.footnote).foregroundStyle(.secondary).padding(.vertical, 4).contentShape(Rectangle())
            }
            .buttonStyle(.plain).accessibilityValue(configuration.isExpanded ? "Đang mở" : "Đang gập")
            if configuration.isExpanded { configuration.content.font(.footnote).foregroundStyle(.secondary) }
        }
    }
}

extension View {
    func askSurface<S: Shape>(_ shape: S) -> some View { modifier(AskSurface(shape: shape)) }
    func glass<S: Shape>(_ shape: S, interactive: Bool = false) -> some View { modifier(Surface(shape: shape, interactive: interactive)) }

    /// Hai mặt kính cùng `id` trong một `GlassGroup` biến hình sang nhau thay vì mờ đi rồi hiện lại.
    @ViewBuilder
    func glassMorph(_ id: String, in space: Namespace.ID) -> some View {
        if #available(iOS 26, *) { glassEffectID(id, in: space).glassEffectTransition(.matchedGeometry) } else { self }
    }

    /// Thẻ hỏi và thẻ lỗi: một mặt kính duy nhất, bên trong không có khung nào nữa.
    func askCard() -> some View {
        padding(.horizontal, 18).padding(.top, 18).padding(.bottom, 8).frame(maxWidth: .infinity, alignment: .leading).glass(RoundedRectangle(cornerRadius: 24))
    }

    func glassList() -> some View { modifier(GlassList()) }
    fileprivate func plainRows() -> some View { listRowBackground(Color.clear).listRowSeparator(.hidden).textCase(nil) }
    func barSurface() -> some View { modifier(BarSurface()) }
    func replySurface<S: Shape>(_ shape: S) -> some View { modifier(ReplySurface(shape: shape)) }
}

/// Nút chính của một thẻ: viên thuốc cam đặc, mỗi thẻ một nút.
struct MainPill: ButtonStyle {
    @Environment(\.isEnabled) private var enabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.body.weight(.semibold)).foregroundStyle(.white).lineLimit(1).minimumScaleFactor(0.85)
            .padding(.horizontal, 12).frame(maxWidth: .infinity).frame(height: 48)
            .background(Color.lumiDeep, in: Capsule()).contentShape(Capsule())
            .opacity(enabled ? (configuration.isPressed ? 0.8 : 1) : 0.4)
    }
}

/// Nút phụ đi cùng `MainPill`: chỉ có chữ, không khung.
struct QuietPill: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.subheadline.weight(.medium)).foregroundStyle(.secondary).lineLimit(2).minimumScaleFactor(0.85).multilineTextAlignment(.center)
            .padding(.horizontal, 8).frame(maxWidth: .infinity).frame(minHeight: 44).contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.5 : 1)
    }
}

struct RoundButton: View {
    let icon: String
    let label: String
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 17, weight: .medium)).frame(width: 46, height: 46).contentShape(Circle())
        }
        .buttonStyle(.plain)
        .glass(Circle(), interactive: true)
        .accessibilityLabel(label)
    }
}
