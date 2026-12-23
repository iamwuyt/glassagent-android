import GlassCore
import SwiftUI

/// Dáng của Mini-Bar trong app.
enum MiniBarMode: String, Codable, CaseIterable, Identifiable {
    case full, pill, orb
    var id: String { rawValue }

    var label: String {
        switch self {
        case .full: return "Đầy đủ"
        case .pill: return "Viên thuốc"
        case .orb: return "Chỉ vòng Lumi"
        }
    }

    var next: MiniBarMode {
        switch self {
        case .full: return .pill
        case .pill: return .orb
        case .orb: return .full
        }
    }
}

/// Lệnh đang chạy trên PC hoặc Android: tiến độ, tạm dừng, dừng và duyệt nhanh. Chạm Lumi để đổi dáng.
struct MiniBar: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @Environment(\.accessibilityReduceMotion) private var still
    @Namespace private var glass
    let run: LiveRun

    private var card: LiveRun.Card { run.card(online: link.online) }

    /// Có việc cần hỏi thì luôn mở thẻ ra.
    private var mode: MiniBarMode { card.phase == .asking ? .full : app.settings.miniBar }

    var body: some View {
        GlassGroup {
            switch mode {
            case .full: full
            case .pill: pill
            case .orb: ring(64).frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
        .padding(.horizontal, 14).padding(.top, 8)
        .animation(still ? nil : .spring(duration: 0.35), value: mode)
        .task(id: card.endsAt) { await countDown() }
    }

    private var light: Bool { app.settings.look.scheme(over: app.wallpaper) == .light }

    /// Năm giây cuối có tiếng tích tắc nhẹ.
    private func countDown() async {
        guard let end = card.endsAt else { return }
        for left in stride(from: 5.0, through: 1, by: -1) {
            let wait = end.timeIntervalSinceNow - left
            guard wait > -0.5 else { continue }
            if wait > 0, (try? await Task.sleep(for: .seconds(wait))) == nil { return }
            sounds.sfx("timer_tick")
        }
    }

    private func ring(_ size: CGFloat) -> some View {
        Button {
            let next = mode.next
            sounds.sfx(next == .full ? "wake_tap" : "sleep_fade")
            app.settings.miniBar = next
        } label: {
            LumiView(size: size, light: light, mood: card.mood).contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(card.title). Đổi dáng Mini-Bar")
    }

    private var pill: some View {
        HStack(spacing: 8) {
            ring(34)
            Text(card.title).font(.footnote.weight(.semibold)).lineLimit(1)
            clock
        }
        .padding(.leading, 6).padding(.trailing, 16).frame(height: 46)
        .glass(Capsule()).glassMorph("bar", in: glass)
        .frame(maxWidth: .infinity)
    }

    @ViewBuilder
    private var clock: some View {
        if card.startsAt != nil || card.left != nil {
            RunClock(card: card).font(.footnote.weight(.semibold)).foregroundStyle(Color.lumiAccent).fixedSize()
        }
    }

    private var full: some View {
        HStack(alignment: .top, spacing: 12) {
            ring(76)
            VStack(alignment: .leading, spacing: 5) {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(card.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                    Spacer(minLength: 4)
                    clock
                }
                Text([run.device, card.stepText].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                Text(card.line).font(.footnote).lineLimit(card.phase == .asking ? 4 : 2).frame(maxWidth: .infinity, alignment: .leading)
                if card.phase != .asking { Wave(active: card.phase == .working).frame(height: 14) }
                buttons
            }
        }
        .padding(12)
        .glass(RoundedRectangle(cornerRadius: 24)).glassMorph("bar", in: glass)
    }

    private var buttons: some View {
        HStack(spacing: 8) {
            if !card.ask.isEmpty {
                button("Cho phép", .allow, main: true)
                button("Từ chối", .deny)
            } else if card.control {
                if card.held { button("Tiếp tục", .resume, main: true) } else if card.phase == .working { button("Tạm dừng", .pause) }
                button("Dừng", .stop)
            } else {
                // Android và PC bản cũ không điều khiển từ xa được, chỉ ẩn thẻ này đi.
                small("Ẩn", main: false) { link.hide(run.id) }
            }
            if run.pending { ProgressView().controlSize(.small) }
        }
        .disabled(run.pending)
        .padding(.top, 3)
    }

    private func button(_ title: String, _ action: RunAction, main: Bool = false) -> some View {
        small(title, main: main, deny: action == .deny) { link.control(run.id, action) }
    }

    private func small(_ title: String, main: Bool, deny: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(.footnote.weight(.semibold)).lineLimit(1).padding(.horizontal, 14).frame(height: 36)
                .foregroundStyle(main ? Color.white : deny ? (light ? Color(hex: 0x991B1B) : Color(hex: 0xFECACA)) : Color.primary)
                .background(main ? AnyShapeStyle(Color.lumiAllow) : deny ? AnyShapeStyle(Color(hex: 0xEF4444).opacity(0.16)) : AnyShapeStyle(Color.primary.opacity(0.08)), in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
    }
}

/// Đường sóng dưới thẻ: gợn khi đang chạy, gần như phẳng khi dừng.
private struct Wave: View {
    let active: Bool
    @Environment(\.accessibilityReduceMotion) private var still

    private static let colors = Gradient(stops: [
        .init(color: Color(hex: 0x38BDF8).opacity(0), location: 0), .init(color: Color(hex: 0x0EA5E9), location: 0.2),
        .init(color: .lumiOrange, location: 0.55), .init(color: Color(hex: 0xFB923C).opacity(0), location: 1),
    ])

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30, paused: still)) { frame in
            let t = still ? 0 : frame.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3600)
            Canvas { ctx, size in draw(ctx, size, t) }
        }
        .accessibilityHidden(true)
    }

    private func draw(_ ctx: GraphicsContext, _ size: CGSize, _ t: Double) {
        let width = Double(size.width), mid = Double(size.height) / 2
        let amp = mid * (active ? 0.48 : 0.12)
        var p = Path()
        for x in stride(from: 0.0, through: width, by: 3) {
            let u = x / width
            let wave = sin(u * 13 - t * 2.4) + sin(u * 7 + t * 1.1) * 0.4
            let at = CGPoint(x: x, y: mid + sin(u * .pi) * wave * amp)
            if x == 0 { p.move(to: at) } else { p.addLine(to: at) }
        }
        let paint = GraphicsContext.Shading.linearGradient(Self.colors, startPoint: .zero, endPoint: CGPoint(x: width, y: 0))
        ctx.stroke(p, with: paint, style: StrokeStyle(lineWidth: 1.6, lineCap: .round, lineJoin: .round))
    }
}
