import GlassCore
import SwiftUI

/// Vẽ Lumi: vòng kính nhiều lớp và đôi mắt. Mọi số đo theo khung thiết kế 260 đơn vị.
/// Cùng công thức với desktop/src/lumi/drawLumi.js và ui/lumi/LumiRenderer.kt; sửa một nơi thì sửa cả ba.
struct LumiDrawing {
    /// Màu mắt người dùng chọn. Widget chạy ở tiến trình riêng nên luôn dùng màu tự động.
    static var eyes = LumiEyes.auto

    let time: Double
    let frame: LumiFrame
    let light: Bool
    var symbols = true
    /// Tắt thì chỉ vẽ vòng, dùng cho nút gửi.
    var face = true
    /// Dáng trong đoạn mở đầu; bình thường thì đứng yên.
    var pose = IntroPose()

    private var mood: LumiMood { frame.mood }

    private struct Ribbon {
        let phase, offset, width: Double
        let from, to: Color
    }

    private static let segments = 104
    private static let baseRadius = 88.0
    private var glow: Double { mood == .agentTimer ? 1.15 : 1 }

    func draw(in ctx: GraphicsContext, size: Double) {
        var ring = ctx
        let k = frame.squash * 0.85
        ring.translateBy(x: size / 2, y: size / 2)
        ring.scaleBy(x: 1 - k, y: 1 + k)
        ring.translateBy(x: -size / 2, y: -size / 2)
        if mood == .done { drawDoneWaves(ring, size) }
        drawRing(ring, size)
        if face, pose.eyes > 0.02 { drawFace(ctx, size) }
    }

    // MARK: Vòng

    /// Xong việc: sóng cam lan ba lượt rồi thôi, để không nhấp nháy mãi.
    private func drawDoneWaves(_ ctx: GraphicsContext, _ size: Double) {
        guard frame.age < 6 else { return }
        let s = size / 260, calm = min(1, (6 - frame.age) / 1.2)
        for i in 0..<3 {
            let at = frame.age / 2 - Double(i) * 0.33
            guard at >= 0 else { continue }
            let k = at.truncatingRemainder(dividingBy: 1), r = (52 + k * 76) * s
            let ring = Path(ellipseIn: CGRect(x: size / 2 - r, y: size / 2 - r, width: r * 2, height: r * 2))
            ctx.stroke(ring, with: .color(rgba(251, 146, 60, (1 - k) * 0.78 * calm)), lineWidth: (3.4 * (1 - k) + 1.1) * s)
        }
    }

    private func drawRing(_ ctx: GraphicsContext, _ size: Double) {
        let tone = mood.tone, frozen = tone == .frozen
        let c = size / 2, sc = size / 260
        let r = Self.baseRadius * sc
        let flow = frozen ? 0 : frame.flow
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
                let w1 = sin(a * 3 + flow * 1.45 + phase)
                let w2 = cos(a * 5 - flow * 1.1 + phase * 1.7) * 0.55
                let w3 = sin(a * 7 + flow * 0.8) * 0.24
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
            let g = flow * 0.45 + Double(i) * 1.1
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

    /// Mắt màu đen, do người dùng chọn hoặc vì nền sáng.
    private var dark: Bool { mood.tone != .frozen && (Self.eyes == .black || Self.eyes == .auto && light) }

    private var ink: Color {
        if mood.tone == .frozen { return Color(hex: light ? 0x0284C7 : 0xBAE6FD) }
        return dark ? Color(hex: 0x0B0F19) : .white
    }

    private var shadow: Color {
        switch mood.tone {
        case .crimson: return rgba(244, 63, 94, 0.85)
        case .amber: return rgba(249, 115, 22, 0.68)
        case .frozen where light: return rgba(15, 23, 42, 0.18)
        default: return dark ? rgba(15, 23, 42, 0.18) : rgba(56, 189, 248, 0.48)
        }
    }

    private func drawFace(_ outer: GraphicsContext, _ size: Double) {
        let s = size / 260, curious = mood == .curious
        // Mắt tự chớp giữa hai lần đổi nét.
        let sy = sin(time * 1.5) > 0.968 ? 0.16 : 1
        var ctx = outer
        ctx.opacity *= pose.eyes
        ctx.translateBy(x: size / 2 + frame.gazeX * (curious ? 18 : 14) * s, y: size / 2 + (sin(time * 2.2) * 2.8 + frame.gazeY * (curious ? 14 : 10)) * s)
        ctx.scaleBy(x: s, y: s)
        let glowing = GraphicsContext.Filter.shadow(color: shadow, radius: dark ? 4 : 10 * glow)
        // Ký hiệu ngoài vòng (dấu ?, chữ z) vẽ trước khi bóp mắt, để không giật theo nhịp chớp.
        if symbols { drawOuterSymbol(ctx, glowing) }
        ctx.translateBy(x: frame.lookX, y: frame.lookY)
        ctx.rotate(by: .radians(frame.tilt + (curious ? frame.gazeX * 0.14 : 0)))
        let k = frame.squash * 0.7
        ctx.scaleBy(x: frame.lidX * (1 - k), y: max(0.06, frame.lidY * (1 + k)))
        ctx.addFilter(glowing)

        if let face = frame.face {
            ctx.rotate(by: .radians(LumiFaces.sway(face, time)))
            for item in LumiFaces.items(face, time, open: sy, sym: symbols ? frame.symbol : 0) { draw(item, ctx) }
            return
        }
        switch mood {
        case .redLock:
            let beat = 1 + sin(time * 5.2) * 0.08
            ctx.scaleBy(x: beat, y: beat)
            crosses(ctx)
        case .done, .smile: arcs(ctx, y: 4, r: 9, up: true)
        case .cute:
            arcs(ctx, y: 4, r: 9, up: true)
            for x in [-32.0, 32] { dot(ctx, x, 10, 5, rgba(251, 146, 60, 0.72)) }
        case .zen: arcs(ctx, y: -1, r: 8.5, up: false)
        case .sleepy:
            let y = 2 + sin(time * 1.4) * 2
            pill(ctx, -24, y, 14, 8)
            pill(ctx, 10, y, 14, 8)
        case .sleep: arcs(ctx, y: 2, r: 8.5, up: false)
        case .ask:
            pill(ctx, -24, -12 * sy, 13, 24 * sy)
            pill(ctx, 11, -8 * sy, 13, 16 * sy)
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
        case .curious:
            pill(ctx, -25, -13 * sy, 14, 26 * sy)
            pill(ctx, 11, -11 * sy, 13, 22 * sy)
            if sy == 1 {
                let spark = Color(hex: light ? 0x38BDF8 : 0xFB923C)
                dot(ctx, -18 + frame.gazeX * 2.2, -5 + frame.gazeY * 1.7, 2.4, spark)
                dot(ctx, 17.5 + frame.gazeX * 2.2, -4 + frame.gazeY * 1.7, 2.1, spark)
            }
        case .happy, .blinkCalm, .lookLeft, .agentTimer:
            let x = mood == .lookLeft ? -7.0 : 0
            pill(ctx, -24 + x, -12 * sy, 13, 24 * sy)
            pill(ctx, 11 + x, -12 * sy, 13, 24 * sy)
        }
    }

    /// Một hình trong 30 nét mặt.
    private func draw(_ item: LumiFaces.Item, _ outer: GraphicsContext) {
        guard item.alpha > 0.01 else { return }
        var ctx = outer
        ctx.opacity *= item.alpha
        let n = item.n
        let color: Color = item.ink == .ink ? ink : Color(hex: item.ink == .orange ? 0xFB923C : 0x38BDF8)
        func points(from start: Int) -> Path {
            var p = Path()
            for i in stride(from: start, to: n.count - 1, by: 2) {
                let at = CGPoint(x: n[i], y: n[i + 1])
                if i == start { p.move(to: at) } else { p.addLine(to: at) }
            }
            return p
        }
        switch item.kind {
        case .pill: pill(ctx, n[0], n[1], n[2], n[3])
        case .dot: dot(ctx, n[0], n[1], n[2], color)
        case .arc:
            var p = Path()
            p.addArc(center: CGPoint(x: n[0], y: n[1]), radius: n[2], startAngle: .radians(n[3]), endAngle: .radians(n[4]), clockwise: false)
            ctx.stroke(p, with: .color(color), style: StrokeStyle(lineWidth: n[5], lineCap: .round))
        case .line: ctx.stroke(points(from: 1), with: .color(color), style: StrokeStyle(lineWidth: n[0], lineCap: .round, lineJoin: .round))
        case .poly:
            var p = points(from: 0)
            p.closeSubpath()
            ctx.fill(p, with: .color(color))
        case .text: letter(ctx, item.text, n[2], color, at: CGPoint(x: n[0], y: n[1]))
        }
    }

    /// Chữ đặt theo chân chữ bên trái, giống canvas trên PC và Android.
    private func letter(_ ctx: GraphicsContext, _ s: String, _ size: Double, _ color: Color, at p: CGPoint) {
        let t = ctx.resolve(Text(verbatim: s).font(.system(size: size, weight: .bold)).foregroundColor(color))
        ctx.draw(t, at: CGPoint(x: p.x, y: p.y - t.firstBaseline(in: CGSize(width: 100, height: 100))), anchor: .topLeading)
    }

    private func drawOuterSymbol(_ outer: GraphicsContext, _ glowing: GraphicsContext.Filter) {
        guard mood == .sleep || mood == .ask, frame.symbol > 0.01 else { return }
        let lift = (1 - frame.symbol) * 8
        var plain = outer
        plain.opacity *= frame.symbol
        var ctx = plain
        ctx.addFilter(glowing)
        if mood == .sleep {
            let z = sin(time * 2.2) * 3
            let color = Color(hex: light ? 0x0284C7 : 0x38BDF8)
            letter(ctx, "z", 18, color, at: CGPoint(x: 64, y: -66 + z + lift))
            letter(ctx, "Z", 13, color, at: CGPoint(x: 78, y: -80 - z + lift))
        } else {
            let y = -84 + sin(time * 3.4) * 3.5 + lift
            let badge = Path(ellipseIn: CGRect(x: 64, y: y - 20, width: 40, height: 40))
            ctx.fill(badge, with: .color(Color(hex: light ? 0xFFF7ED : 0x1C1917)))
            ctx.stroke(badge, with: .color(.lumiOrange), lineWidth: 3.2)
            plain.draw(Text(verbatim: "?").font(.system(size: 23, weight: .bold)).foregroundColor(.lumiOrange), at: CGPoint(x: 84, y: y))
        }
    }

    private func dot(_ ctx: GraphicsContext, _ x: Double, _ y: Double, _ r: Double, _ color: Color) {
        ctx.fill(Path(ellipseIn: CGRect(x: x - r, y: y - r, width: r * 2, height: r * 2)), with: .color(color))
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
