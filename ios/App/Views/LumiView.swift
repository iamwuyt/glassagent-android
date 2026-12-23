import GlassCore
import SwiftUI

/// Lumi trong app. `mood` để trống thì Lumi tự đổi nét mặt khi rảnh.
struct LumiView: View {
    let size: CGFloat
    /// Hình nền phía sau là nền sáng.
    let light: Bool
    var mood: LumiMood?
    /// Giá trị này đổi thì Lumi thức dậy, ví dụ chữ người dùng đang gõ.
    var activity = ""

    @Environment(\.accessibilityReduceMotion) private var still
    @State private var brain = LumiBrain(start: Date().timeIntervalSinceReferenceDate)

    private var small: Bool { size < 48 }

    var body: some View {
        // Lumi nhỏ trên đầu trang và trong ô nhập chỉ cần 30 hình mỗi giây.
        TimelineView(.animation(minimumInterval: small ? 1.0 / 30 : nil, paused: still)) { frame in
            picture(at: frame.date)
        }
        .frame(width: size, height: size)
        .onChange(of: activity) { brain.wake(Date().timeIntervalSinceReferenceDate) }
        .accessibilityHidden(true)
    }

    private func picture(at date: Date) -> some View {
        let now = date.timeIntervalSinceReferenceDate
        if !still { brain.step(now, forced: mood) }
        let face = still ? mood ?? .happy : brain.shown
        let drawing = LumiDrawing(
            time: now.truncatingRemainder(dividingBy: 3600), mood: face, light: light,
            speed: face.speed(hour: Calendar.current.component(.hour, from: date)),
            blink: still ? 0 : brain.blink, symbols: !small
        )
        return Canvas { ctx, s in drawing.draw(in: ctx, size: s.width) }
    }
}

/// Vẽ Lumi: vòng kính nhiều lớp và đôi mắt. Mọi số đo theo khung thiết kế 260 đơn vị.
/// Cùng công thức với desktop/src/lumi/drawLumi.js và ui/lumi/LumiRenderer.kt; sửa một nơi thì sửa cả ba.
struct LumiDrawing {
    let time: Double
    let mood: LumiMood
    let light: Bool
    let speed: Double
    let blink: Double
    let symbols: Bool
    /// Dáng trong đoạn mở đầu; bình thường thì đứng yên.
    var pose = IntroPose()
    /// Hướng nhìn, mỗi chiều từ -1 đến 1.
    var gaze = CGPoint.zero

    private struct Ribbon {
        let phase, offset, width: Double
        let from, to: Color
    }

    private static let segments = 104
    private static let baseRadius = 88.0
    private var glow: Double { mood == .agentTimer ? 1.15 : 1 }

    func draw(in ctx: GraphicsContext, size: Double) {
        drawRing(ctx, size)
        if pose.eyes > 0.02 { drawFace(ctx, size) }
    }

    // MARK: Vòng

    private func drawRing(_ ctx: GraphicsContext, _ size: Double) {
        let tone = mood.tone, frozen = tone == .frozen
        let c = size / 2, sc = size / 260
        let r = Self.baseRadius * sc
        let spd = frozen ? 0 : speed
        let wob = (frozen ? 1.2 : pose.wobble) * sc
        let thick = 1.04 * sc
        drawPulse(ctx, center: c, radius: r, scale: sc)
        drawHalo(ctx, center: c, radius: r, scale: sc)
        let whole = pose.arc >= 0.999
        let last = whole ? Self.segments - 1 : max(3, Int((Double(Self.segments) * pose.arc).rounded()))
        func pen(_ width: Double) -> StrokeStyle { StrokeStyle(lineWidth: width * thick, lineCap: .round, lineJoin: .round) }

        func wave(_ phase: Double, _ offset: Double, _ k: Double) -> Path {
            var p = Path()
            for i in 0...last {
                let a = Double(i) * 2 * .pi / Double(Self.segments) - .pi / 2
                let w1 = sin(a * 3 + time * 1.45 * spd + phase)
                let w2 = cos(a * 5 - time * 1.1 * spd + phase * 1.7) * 0.55
                let w3 = sin(a * 7 + time * 0.8 * spd) * 0.24
                let rr = r + offset * sc + (w1 + w2 + w3) * wob * k
                let at = CGPoint(x: c + cos(a) * rr, y: c + sin(a) * rr)
                if i == 0 { p.move(to: at) } else { p.addLine(to: at) }
            }
            if whole { p.closeSubpath() }
            return p
        }

        let body: Color = light ? rgba(203, 213, 225, 0.72) : frozen ? rgba(186, 230, 253, 0.32) : rgba(220, 232, 255, 0.18)
        ctx.stroke(wave(0, 0, 1), with: .color(body), style: pen(22))

        var layer = ctx
        if !light { layer.blendMode = .screen }
        for (i, b) in Self.ribbons(tone).enumerated() {
            let g = time * 0.45 * spd + Double(i) * 1.1
            let gx = cos(g) * r, gy = sin(g) * r
            let paint = GraphicsContext.Shading.linearGradient(
                Gradient(colors: [b.from, b.to]), startPoint: CGPoint(x: c + gx, y: c + gy), endPoint: CGPoint(x: c - gx, y: c - gy)
            )
            layer.stroke(wave(b.phase, b.offset, 1.04), with: paint, style: pen(b.width))
        }
        ctx.stroke(wave(-0.4, 8, 1), with: .color(.white.opacity(0.82)), style: pen(3))
        if pose.sparkles { drawSparkles(ctx, center: c, radius: r, scale: sc) }
    }

    /// Quầng sáng loang ra ngoài vòng, mềm và không có viền cứng.
    private func drawPulse(_ ctx: GraphicsContext, center c: Double, radius r: Double, scale sc: Double) {
        let k = pose.pulse
        guard k > 0.001, k < 0.999 else { return }
        let fade = sin(k * .pi) * (1 - k * 0.45)
        let wave = r * (0.94 + k * 0.48), band = 18 * sc
        let outer = wave + band
        let stops: [Gradient.Stop] = [
            .init(color: rgba(249, 115, 22, 0), location: 0), .init(color: rgba(249, 115, 22, 0.16 * fade), location: 0.5),
            .init(color: rgba(56, 189, 248, 0.10 * fade), location: 0.75), .init(color: rgba(56, 189, 248, 0), location: 1),
        ]
        let area = Path(ellipseIn: CGRect(x: c - outer, y: c - outer, width: outer * 2, height: outer * 2))
        ctx.fill(area, with: .radialGradient(Gradient(stops: stops), center: CGPoint(x: c, y: c), startRadius: max(1, wave - band), endRadius: outer))
    }

    private func drawSparkles(_ ctx: GraphicsContext, center c: Double, radius r: Double, scale sc: Double) {
        for i in 0..<5 {
            let k = Double(i)
            let a = time * 1.4 + k * 2 * .pi / 5
            let far = r + (20 + sin(time * 3 + k) * 7) * sc
            let dot = (2.6 + sin(time * 5 + k) * 1.1) * sc
            let box = CGRect(x: c + cos(a) * far - dot, y: c + sin(a) * far - dot, width: dot * 2, height: dot * 2)
            ctx.fill(Path(ellipseIn: box), with: .color(i % 2 == 1 ? rgba(125, 211, 252, 0.85) : rgba(251, 146, 60, 0.85)))
        }
    }

    private func drawHalo(_ ctx: GraphicsContext, center c: Double, radius r: Double, scale sc: Double) {
        let color: Color
        switch mood.tone {
        case .prism: color = light ? rgba(56, 189, 248, 0.22 * glow) : rgba(139, 92, 246, 0.28 * glow)
        case .amber: color = rgba(249, 115, 22, 0.40 * glow)
        case .crimson: color = rgba(244, 63, 94, 0.44 * glow)
        case .frozen: color = rgba(125, 211, 252, 0.30 * glow)
        }
        let outer = r + 28 * sc, inner = r - 14 * sc
        let clear = color.opacity(0)
        let stops: [Gradient.Stop] = [.init(color: clear, location: 0), .init(color: color, location: 0.55), .init(color: clear, location: 1)]
        let area = Path(ellipseIn: CGRect(x: c - outer, y: c - outer, width: outer * 2, height: outer * 2))
        let center = CGPoint(x: c, y: c)
        ctx.fill(area, with: .radialGradient(Gradient(stops: stops), center: center, startRadius: inner, endRadius: outer))
    }

    // MARK: Mắt

    private var ink: Color {
        if mood.tone == .frozen { return Color(hex: light ? 0x0284C7 : 0xBAE6FD) }
        return light ? Color(hex: 0x0B0F19) : .white
    }

    private var shadow: Color {
        switch mood.tone {
        case .crimson: return rgba(244, 63, 94, 0.85)
        case .amber: return rgba(249, 115, 22, 0.68)
        default: return light ? rgba(15, 23, 42, 0.18) : rgba(56, 189, 248, 0.48)
        }
    }

    private func drawFace(_ outer: GraphicsContext, _ size: Double) {
        let s = size / 260
        let sy = max(0.08, (1 - blink * 0.92) * (sin(time * 1.5) > 0.968 ? 0.16 : 1))
        let sx = 1 + blink * 0.14
        var ctx = outer
        ctx.opacity = pose.eyes
        ctx.translateBy(x: size / 2 + gaze.x * 14 * s, y: size / 2 + (sin(time * 2.2) * 2.8 + gaze.y * 10) * s)
        ctx.scaleBy(x: s, y: s)
        if mood == .curious { ctx.rotate(by: .radians(gaze.x * 0.1)) }
        let plain = ctx
        ctx.addFilter(.shadow(color: shadow, radius: light ? 4 : 10 * glow))

        switch mood {
        case .redLock: crosses(ctx)
        case .done, .smile: arcs(ctx, y: 4, r: 9, up: true)
        case .cute:
            arcs(ctx, y: 4, r: 9, up: true)
            for x in [-32.0, 32] { ctx.fill(Path(ellipseIn: CGRect(x: x - 5, y: 5, width: 10, height: 10)), with: .color(rgba(251, 146, 60, 0.72))) }
        case .zen: arcs(ctx, y: -1, r: 8.5, up: false)
        case .sleepy:
            let y = 2 + sin(time * 1.4) * 2
            pill(ctx, -24, y, 14, 8)
            pill(ctx, 10, y, 14, 8)
        case .sleep:
            arcs(ctx, y: 2, r: 8.5, up: false)
            if symbols { snore(ctx) }
        case .ask:
            pill(ctx, -24, -12 * sy, 13, 24 * sy)
            pill(ctx, 11, -8 * sy, 13, 16 * sy)
            if symbols { question(ctx, plain) }
        case .think:
            let x = sin(time * 2.1) * 6
            pill(ctx, -24 + x, -10 * sy, 12, 18 * sy)
            pill(ctx, 12 + x, -15 * sy, 12, 23 * sy)
        case .wink:
            pill(ctx, -24, -11 * sy, 13, 22 * sy)
            arc(ctx, x: 17, y: 2, r: 9, up: true)
        case .voice:
            for i in -1...1 {
                let h = 14 + abs(sin(time * 6.5 + Double(i) * 1.2)) * 20
                pill(ctx, Double(i) * 18 - 4.5, -h / 2, 9, h)
            }
        case .infinite: infinity(ctx)
        case .freeze:
            pill(ctx, -22, -7, 12, 14)
            pill(ctx, 10, -7, 12, 14)
        case .pause:
            pill(ctx, -23, -22, 14, 44)
            pill(ctx, 9, -22, 14, 44)
        case .resume: arrow(ctx)
        case .happy, .blinkCalm, .lookLeft, .curious, .agentTimer:
            let x = mood == .lookLeft ? -7.0 : 0
            let h = (mood == .curious ? 27 : 24) * sy
            pill(ctx, -24 + x, -h / 2, 13 * sx, h)
            pill(ctx, 11 + x, -h / 2, 13 * sx, h)
        }
    }

    private func pill(_ ctx: GraphicsContext, _ x: Double, _ y: Double, _ w: Double, _ h: Double) {
        ctx.fill(Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: min(w, h) / 2), with: .color(ink))
    }

    private func arcs(_ ctx: GraphicsContext, y: Double, r: Double, up: Bool) {
        arc(ctx, x: -17, y: y, r: r, up: up)
        arc(ctx, x: 17, y: y, r: r, up: up)
    }

    private func arc(_ ctx: GraphicsContext, x: Double, y: Double, r: Double, up: Bool) {
        let from = up ? 207.0 : 27
        var p = Path()
        p.addArc(center: CGPoint(x: x, y: y), radius: r, startAngle: .degrees(from), endAngle: .degrees(from + 126), clockwise: false)
        ctx.stroke(p, with: .color(ink), style: StrokeStyle(lineWidth: 4.6, lineCap: .round))
    }

    private func crosses(_ ctx: GraphicsContext) {
        var p = Path()
        for x in [-20.0, 20] {
            p.move(to: CGPoint(x: x - 9, y: -9))
            p.addLine(to: CGPoint(x: x + 9, y: 9))
            p.move(to: CGPoint(x: x + 9, y: -9))
            p.addLine(to: CGPoint(x: x - 9, y: 9))
        }
        ctx.stroke(p, with: .color(light ? Color(hex: 0xE11D48) : ink), style: StrokeStyle(lineWidth: 6.2, lineCap: .round))
    }

    private func snore(_ ctx: GraphicsContext) {
        let z = sin(time * 2.2) * 3
        let color = Color(hex: light ? 0x0284C7 : 0x38BDF8)
        ctx.draw(Text(verbatim: "z").font(.system(size: 18, weight: .bold)).foregroundColor(color), at: CGPoint(x: 69, y: -72 + z))
        ctx.draw(Text(verbatim: "Z").font(.system(size: 13, weight: .bold)).foregroundColor(color), at: CGPoint(x: 82, y: -85 - z))
    }

    private func question(_ ctx: GraphicsContext, _ plain: GraphicsContext) {
        let y = -84 + sin(time * 3.4) * 3.5
        let badge = Path(ellipseIn: CGRect(x: 64, y: y - 20, width: 40, height: 40))
        ctx.fill(badge, with: .color(Color(hex: light ? 0xFFF7ED : 0x1C1917)))
        ctx.stroke(badge, with: .color(.lumiOrange), lineWidth: 3.2)
        plain.draw(Text(verbatim: "?").font(.system(size: 23, weight: .bold)).foregroundColor(.lumiOrange), at: CGPoint(x: 84, y: y))
    }

    private func arrow(_ ctx: GraphicsContext) {
        let x = 4 + sin(time * 5) * 2.5
        var p = Path()
        p.move(to: CGPoint(x: x - 18, y: -21))
        p.addLine(to: CGPoint(x: x + 22, y: 0))
        p.addLine(to: CGPoint(x: x - 18, y: 21))
        p.closeSubpath()
        ctx.fill(p, with: .color(ink))
        ctx.stroke(p, with: .color(ink), style: StrokeStyle(lineWidth: 7.5, lineJoin: .round))
    }

    private func infinity(_ ctx: GraphicsContext) {
        func at(_ u: Double) -> CGPoint {
            let d = 1 + sin(u) * sin(u)
            return CGPoint(x: 44 * cos(u) / d, y: 22 * sin(u) * cos(u) / d)
        }
        var p = Path()
        p.move(to: at(0))
        for i in 1..<96 { p.addLine(to: at(Double(i) * 2 * .pi / 96)) }
        p.closeSubpath()
        let hexes: [UInt32] = light ? [0x0284C7, 0xEA580C, 0x7C3AED] : [0x38BDF8, 0xFB923C, 0xE879F9]
        let paint = GraphicsContext.Shading.linearGradient(
            Gradient(colors: hexes.map(Color.init(hex:))), startPoint: CGPoint(x: -44, y: -22), endPoint: CGPoint(x: 44, y: 22)
        )
        ctx.stroke(p, with: paint, style: StrokeStyle(lineWidth: 7.5, lineJoin: .round))
        let dot = at((time * 2.1).truncatingRemainder(dividingBy: 2 * .pi))
        ctx.fill(Path(ellipseIn: CGRect(x: dot.x - 4.4, y: dot.y - 4.4, width: 8.8, height: 8.8)), with: .color(.white))
    }

    // MARK: Màu

    private static func ribbons(_ tone: LumiTone) -> [Ribbon] {
        switch tone {
        case .prism:
            return [
                Ribbon(phase: 0, offset: -4.5, width: 9.5, from: rgba(56, 189, 248, 0.86), to: rgba(244, 114, 182, 0.78)),
                Ribbon(phase: 1.5, offset: 3.5, width: 8.5, from: rgba(167, 139, 250, 0.80), to: rgba(251, 146, 60, 0.76)),
                Ribbon(phase: 3, offset: 0, width: 6.5, from: rgba(255, 255, 255, 0.94), to: rgba(253, 224, 71, 0.60)),
            ]
        case .amber:
            return [
                Ribbon(phase: 0, offset: -4, width: 9, from: rgba(249, 115, 22, 0.92), to: rgba(251, 191, 36, 0.84)),
                Ribbon(phase: 1.5, offset: 4, width: 8, from: rgba(255, 255, 255, 0.90), to: rgba(251, 146, 60, 0.82)),
            ]
        case .crimson:
            return [
                Ribbon(phase: 0, offset: -4, width: 9.5, from: rgba(244, 63, 94, 0.94), to: rgba(251, 113, 133, 0.85)),
                Ribbon(phase: 1.5, offset: 4, width: 8, from: rgba(255, 228, 230, 0.90), to: rgba(225, 29, 72, 0.86)),
            ]
        case .frozen:
            return [Ribbon(phase: 0, offset: -4, width: 8, from: rgba(224, 242, 254, 0.88), to: rgba(125, 211, 252, 0.75))]
        }
    }
}

private func rgba(_ r: Double, _ g: Double, _ b: Double, _ a: Double) -> Color {
    Color(.sRGB, red: r / 255, green: g / 255, blue: b / 255, opacity: min(1, a))
}
