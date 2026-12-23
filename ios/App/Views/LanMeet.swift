import GlassCore
import SwiftUI

/// Thẻ trượt xuống khi vừa nối PC: các Lumi nhảy lại gần nhau. Chạm để đóng sớm.
/// Mỗi PC chỉ chào một lần trong mỗi lần mở app, để mạng chập chờn không làm phiền.
struct LanMeet: View {
    @Environment(LinkModel.self) private var link
    @State private var met: Set<String> = []
    @State private var open = false
    /// Chờ xong màn chào và hướng dẫn mới hiện, và nhường chỗ cho Mini-Bar khi PC đang làm việc.
    let ready: Bool

    var body: some View {
        VStack {
            if open {
                LanMeetCard(names: link.lanNames, latency: link.latency) { withAnimation { open = false } }
                    .transition(.move(edge: .top).combined(with: .opacity))
            }
        }
        .task(id: ready && link.online) {
            let pc = link.name(of: "pc")
            guard ready, link.online, met.insert(pc).inserted else {
                open = false
                return
            }
            // Chờ danh sách máy khác tới, để vẽ đúng số Lumi ngay từ đầu.
            guard (try? await Task.sleep(for: .seconds(0.6))) != nil else { return }
            withAnimation(.spring(duration: 0.45)) { open = true }
            guard (try? await Task.sleep(for: .seconds(9))) != nil else { return }
            withAnimation { open = false }
        }
    }
}

extension LinkModel {
    /// iPhone này đứng đầu, rồi tới PC và các máy khác.
    var lanNames: [String] { ["iPhone này"] + (peers.isEmpty ? [name(of: "pc")] : peers.map(\.name)) }
}

struct LanMeetCard: View {
    let names: [String]
    let latency: Int
    /// Bắt đầu từ giây thứ mấy của cảnh.
    var from = 0.0
    let close: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 22)
        LanSceneView(names: names, latency: latency, from: from)
            .glass(shape).clipShape(shape).contentShape(shape)
            .onTapGesture(perform: close)
            .padding(.horizontal, 14).padding(.vertical, 8)
            .accessibilityAddTraits(.isButton)
    }
}

/// Cảnh ghép máy, đặt được trong màn khác. Rời màn hình thì SwiftUI tự ngừng vẽ.
struct LanSceneView: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var still
    @State private var began = Date()
    let names: [String]
    let latency: Int
    /// Bắt đầu từ giây thứ mấy của cảnh.
    var from = 0.0

    var body: some View {
        let painter = LanPainter(names: names, latency: latency, light: scheme == .light)
        TimelineView(.animation(paused: still)) { tick in
            // Tắt chuyển động thì vẽ luôn cảnh cuối, các Lumi đã nối và cùng cười.
            let e = still ? 4 : from + max(0, tick.date.timeIntervalSince(began))
            Canvas { ctx, size in painter.draw(ctx, size.width, e) }
        }
        .aspectRatio(CGFloat(LanPainter.width / painter.height), contentMode: .fit)
        .accessibilityElement()
        .accessibilityLabel("Đã kết nối: " + names.joined(separator: ", "))
    }
}

/// Vẽ `LanScene`, cắt bớt phần trống quanh khung maket để chữ trên điện thoại vẫn đọc được. Cùng số đo với ui/lumi/LanMeet.kt.
private struct LanPainter {
    static let width = LanScene.width - 170

    let names: [String]
    let latency: Int
    let light: Bool

    private var many: Bool { names.count > 2 }
    /// Vòng tròn ba máy trở lên cao hơn cảnh hai máy.
    var height: Double { many ? 475 : 370 }

    func draw(_ outer: GraphicsContext, _ size: Double, _ e: Double) {
        let scene = LanScene.at(names.count, e)
        var ctx = outer
        ctx.scaleBy(x: size / Self.width, y: size / Self.width)
        ctx.translateBy(x: -85, y: many ? -50 : -80)
        let mid = LanScene.width / 2
        if scene.beam > 0.01 {
            beam(ctx, e, scene.lumis[0].x, scene.lumis[1].x, scene.beamY, scene.beam)
            let lan = latency > 0 ? "LAN · \(latency) ms" : "LAN đã nối"
            label(ctx, mid, scene.beamY - 76, scene.linked ? lan : "Đang nối LAN", strong: true)
        } else if many {
            label(ctx, mid, scene.beamY, "\(names.count) Thiết bị · LAN Đồng bộ", strong: true, 21)
        }
        // Lumi ở phía sau vẽ trước để Lumi phía trước che lên.
        for i in scene.lumis.indices.sorted(by: { scene.lumis[$0].y < scene.lumis[$1].y }) {
            let l = scene.lumis[i], shift = Double(i) * 0.7
            var one = ctx
            one.translateBy(x: l.x, y: l.y)
            one.rotate(by: .radians(l.rot))
            one.scaleBy(x: l.sx, y: l.sy)
            one.translateBy(x: -l.size / 2, y: -l.size / 2)
            LumiDrawing(time: e + shift, frame: LumiFrame(face: l.face, flow: e + shift), light: light, symbols: false).draw(in: one, size: l.size)
            label(ctx, l.x, l.labelY, names[i], strong: false)
        }
    }

    private func label(_ ctx: GraphicsContext, _ x: Double, _ y: Double, _ text: String, strong: Bool, _ size: Double? = nil) {
        let points = size ?? (strong ? 29 : 27)
        func words(_ s: String) -> GraphicsContext.ResolvedText {
            ctx.resolve(Text(verbatim: s).font(.system(size: points, weight: .semibold)).foregroundColor(Color(hex: light ? 0x0F172A : 0xF8FAFC)))
        }
        let room = CGSize(width: 4000, height: 100)
        var shown = text, drawn = words(text)
        while shown.count > 4, drawn.measure(in: room).width > (strong ? 270 : 232) {
            shown = shown.dropLast(2).trimmingCharacters(in: .whitespaces) + "…"
            drawn = words(shown)
        }
        let half = Double(drawn.measure(in: room).width) / 2 + 15, h = strong ? 23.0 : 21
        let pill = Path(roundedRect: CGRect(x: x - half, y: y - h, width: half * 2, height: h * 2), cornerRadius: h)
        ctx.fill(pill, with: .color(light ? .white.opacity(0.94) : Color(hex: 0x161B28).opacity(0.92)))
        let line: Color = strong ? .lumiOrange.opacity(0.55) : light ? Color(hex: 0x0F172A).opacity(0.14) : .white.opacity(0.2)
        ctx.stroke(pill, with: .color(line), lineWidth: 1.5)
        ctx.draw(drawn, at: CGPoint(x: x, y: y))
    }

    /// Tia nối giữa hai Lumi: dải sáng, hai sóng dữ liệu và các hạt chạy qua lại.
    private func beam(_ outer: GraphicsContext, _ t: Double, _ x1: Double, _ x2: Double, _ y: Double, _ alpha: Double) {
        var ctx = outer
        ctx.opacity *= alpha
        let orange = Color.lumiOrange, sky = Color(hex: 0x38BDF8)
        let mid = (x1 + x2) / 2, half = max(0, x2 - x1 - 172) * alpha / 2
        let a = mid - half, b = mid + half
        var bar = Path()
        bar.move(to: CGPoint(x: a, y: y))
        bar.addLine(to: CGPoint(x: b, y: y))
        let shine = Gradient(colors: [orange.opacity(0.15), sky.opacity(0.85), orange.opacity(0.15)])
        ctx.stroke(bar, with: .linearGradient(shine, startPoint: CGPoint(x: a, y: y), endPoint: CGPoint(x: b, y: y)), style: StrokeStyle(lineWidth: 6, lineCap: .round))
        for w in 0..<2 {
            var p = Path()
            for i in 0...40 {
                let f = Double(i) / 40
                let at = CGPoint(x: a + (b - a) * f, y: y + sin(f * .pi * 3 - t * 6.5 + Double(w) * .pi) * 14 * sin(.pi * f))
                if i == 0 { p.move(to: at) } else { p.addLine(to: at) }
            }
            ctx.stroke(p, with: .color((w == 0 ? orange : sky).opacity(0.85)), style: StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round))
        }
        func circle(_ x: Double, _ y: Double, _ r: Double) -> Path { Path(ellipseIn: CGRect(x: x - r, y: y - r, width: r * 2, height: r * 2)) }
        let r = (16 + sin(t * 5.2) * 4) * 2.2
        let core = Gradient(stops: [.init(color: .white.opacity(0.95), location: 0.05), .init(color: orange.opacity(0.72), location: 0.42), .init(color: sky.opacity(0), location: 1)])
        ctx.fill(circle(mid, y, r), with: .radialGradient(core, center: CGPoint(x: mid, y: y), startRadius: 0, endRadius: r))
        for k in 0..<4 {
            let p = (t * 0.85 + Double(k) * 0.25).truncatingRemainder(dividingBy: 1), back = k % 2 == 1
            ctx.fill(circle(back ? b - (b - a) * p : a + (b - a) * p, y + sin(p * 2 * .pi + Double(k)) * 9, 3.2), with: .color(back ? sky : orange))
        }
    }
}
