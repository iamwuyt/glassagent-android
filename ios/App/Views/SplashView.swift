import GlassCore
import SwiftUI

/// Màn chào mỗi lần mở app từ đầu. Lần có đoạn mở đầu của Lumi thì không hiện.
struct SplashView: View {
    let name: String
    let lan: String
    let light: Bool
    let onDone: () -> Void

    @Environment(\.accessibilityReduceMotion) private var still
    @State private var began = Date()

    /// Hình cuối: khi chụp màn hình thì đứng lại lúc mọi thứ vừa hiện đủ.
    private var last: Double {
        #if DEBUG
        if Demo.name == "splash" { return SplashPose.ready }
        #endif
        return SplashPose.end
    }

    var body: some View {
        TimelineView(.animation) { frame in
            let ms = min(last, frame.date.timeIntervalSince(began) * 1000 + (still ? SplashPose.ready : 0))
            SplashFrame(ms: max(0, ms), name: name, lan: lan, light: light)
        }
        .accessibilityHidden(true)
        .task {
            let left = SplashPose.end - (still ? SplashPose.ready : 0)
            try? await Task.sleep(for: .milliseconds(left))
            if !Task.isCancelled { onDone() }
        }
    }
}

struct SplashFrame: View {
    let ms: Double
    let name: String
    /// Tình trạng nối với PC; để trống khi chưa từng ghép.
    let lan: String
    let light: Bool

    private var ink: Color { light ? Color(hex: 0x0B0F19) : Color(hex: 0xF8FAFC) }

    /// Nền trước khi Lumi hiện, trùng với màu của app để không nháy.
    static func ground(_ light: Bool) -> Color { light ? .white : Color(hex: 0x07090E) }

    var body: some View {
        let words = SplashPose.ramp(ms, SplashPose.title, SplashPose.ready)
        ZStack {
            Self.ground(light).ignoresSafeArea()
            VStack(spacing: 4) {
                Canvas { ctx, s in draw(ctx, s.width) }.frame(width: 150, height: 150)
                Text(verbatim: "GlassAgent").font(.headline).opacity(words)
                Text(verbatim: [name.trimmed.isEmpty ? "Chào bạn" : "Chào \(name.trimmed)", lan].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.footnote).monospacedDigit().multilineTextAlignment(.center).padding(.horizontal, 24).opacity(words * 0.75)
                bar.padding(.top, 14)
            }
            .foregroundStyle(ink)
        }
        .opacity(SplashPose.fade(ms))
    }

    private var bar: some View {
        let paint = LinearGradient(colors: [.lumiOrange, Color(hex: 0xFCD34D), Color(hex: 0x38BDF8)], startPoint: .leading, endPoint: .trailing)
        return Capsule().fill(Color.gray.opacity(0.18)).frame(width: 128, height: 3)
            .overlay(alignment: .leading) { Capsule().fill(paint).frame(width: 128 * SplashPose.bar(ms), height: 3) }
    }

    private func draw(_ ctx: GraphicsContext, _ size: Double) {
        let center = CGPoint(x: size / 2, y: size / 2)
        func circle(_ r: Double) -> Path { Path(ellipseIn: CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2)) }
        let bloom = SplashPose.ramp(ms, SplashPose.bloom, SplashPose.ready)
        if bloom > 0 && bloom < 1 {
            let r = size * (0.12 + 0.62 * bloom)
            let tint = Color.lumiOrange.opacity(0.34 * (1 - bloom))
            let stops: [Gradient.Stop] = [.init(color: .lumiOrange.opacity(0), location: 0.62), .init(color: tint, location: 0.82), .init(color: .lumiOrange.opacity(0), location: 1)]
            ctx.fill(circle(r), with: .radialGradient(Gradient(stops: stops), center: center, startRadius: 0, endRadius: r))
        }
        let open = SplashPose.ramp(ms, SplashPose.lumi, SplashPose.title)
        if open < 1 { ctx.fill(circle(8 * (1 + open * 1.5)), with: .color(.lumiOrange.opacity(1 - open))) }
        if open > 0 {
            var layer = ctx
            layer.opacity = open
            var frame = LumiFrame(flow: ms / 1000)
            // Mắt mở ra cùng lúc lời chào hiện.
            frame.lidY = 0.08 + 0.92 * SplashPose.ramp(ms, SplashPose.title - 60, SplashPose.ready - 40)
            LumiDrawing(time: ms / 1000, frame: frame, light: light, symbols: false).draw(in: layer, size: size)
        }
    }
}
