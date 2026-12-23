import GlassCore
import SwiftUI

/// Màn hình mở đầu cùng Lumi. Luôn nền trắng, bỏ qua được bất cứ lúc nào.
struct IntroView: View {
    let intro: LumiScript.Intro
    let onDone: () -> Void

    /// Xem hết đoạn mở đầu thì tự vào app sau chừng này giây, không bắt bấm nút.
    private static let linger = 1.6
    private static let stings = ["minimal": "intro_zen", "dynamic": "intro_pulse", "cute": "intro_cute", "cinematic": "intro_cine"]
    private static let ink = Color(hex: 0x0F172A)
    private static let soft = Color(hex: 0x475569)

    @State private var began = Date()
    @State private var beat = 0
    @State private var ended = false
    @State private var awake = false
    @State private var eyes = Eyes()

    private var ready: Bool { ended || awake }

    var body: some View {
        GeometryReader { g in
            ZStack {
                Color.white.ignoresSafeArea()
                if intro.sheen == true { sheen(g.size) }
                VStack(spacing: 0) {
                    top
                    Spacer()
                    lumi
                    words
                    Spacer()
                    bottom.frame(height: 96)
                }
            }
            .contentShape(Rectangle())
            .simultaneousGesture(DragGesture(minimumDistance: 0).onChanged { look(at: $0.location, in: g.size) })
        }
        .environment(\.colorScheme, .light)
        .accessibilityAddTraits(.isModal)
        .task { await play() }
        .task(id: awake) {
            guard awake else { return }
            try? await Task.sleep(for: .seconds(Self.linger))
            if !Task.isCancelled { leave() }
        }
    }

    private func play() async {
        began = Date()
        sounds.track(intro.track)
        // Đang tắt nhạc thì vẫn có một tiếng mở màn ngắn hợp với từng đoạn.
        if AppModel.shared.settings.musicVolume <= 0 { sounds.sfx(Self.stings[intro.id] ?? "intro_zen") }
        for (i, b) in intro.beats.enumerated() {
            guard await wait(until: b.at) else { return }
            withAnimation(.easeOut(duration: 0.42)) { beat = i }
            sounds.sfx(b.sfx)
        }
        guard await wait(until: intro.sec) else { return }
        withAnimation(.easeOut(duration: 0.3)) { ended = true }
        guard await wait(until: intro.sec + Self.linger) else { return }
        leave()
    }

    /// Trả về false khi màn hình mở đầu đã đóng.
    private func wait(until second: Double) async -> Bool {
        let left = second - Date().timeIntervalSince(began)
        if left > 0 { try? await Task.sleep(for: .seconds(left)) }
        return !Task.isCancelled
    }

    private func leave() {
        sounds.stopMusic()
        onDone()
    }

    private func look(at p: CGPoint, in size: CGSize) {
        let reach = size.width * 0.6
        eyes.target = CGPoint(x: min(1, max(-1, (p.x - size.width / 2) / reach)), y: min(1, max(-1, (p.y - size.height * 0.42) / reach)))
    }

    private func poke() {
        if intro.id == "interactive" && !awake {
            withAnimation(.easeOut(duration: 0.42)) { awake = true }
            sounds.sfx("wake_tap")
        } else {
            sounds.sfx("blink")
        }
    }

    // MARK: Từng phần

    private var top: some View {
        HStack {
            Text(verbatim: "GlassAgent").font(.footnote.weight(.medium)).foregroundStyle(Self.soft)
            Spacer()
            Button(action: leave) {
                Text("Bỏ qua").font(.footnote.weight(.semibold)).foregroundStyle(Color(hex: 0x334155))
                    .padding(.horizontal, 16).frame(height: 36).background(Self.ink.opacity(0.07), in: Capsule())
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 18).padding(.top, 8)
    }

    private var lumi: some View {
        TimelineView(.animation) { frame in picture(at: frame.date) }
            .frame(width: 200, height: 200)
            .contentShape(Circle())
            .onTapGesture { poke() }
            .accessibilityElement().accessibilityAddTraits(.isButton).accessibilityLabel("Chạm vào Lumi")
    }

    private func picture(at date: Date) -> some View {
        var pose = IntroPose.at(intro.id, min(intro.sec, max(0, date.timeIntervalSince(began))))
        eyes.step()
        let gaze = pose.follow ? eyes.now : CGPoint(x: pose.gaze, y: 0)
        if awake { pose.sparkles = true }
        let time = date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3600)
        var look = LumiFrame(mood: awake ? .smile : intro.beats[beat].mood, flow: time * pose.speed)
        look.gazeX = gaze.x
        look.gazeY = gaze.y
        let drawing = LumiDrawing(time: time, frame: look, light: true, pose: pose)
        return Canvas { ctx, s in drawing.draw(in: ctx, size: s.width) }
            .rotationEffect(.radians(pose.tilt))
            .scaleEffect(x: pose.scaleX, y: pose.scaleY)
            .offset(y: pose.y / 260 * 200)
    }

    private var words: some View {
        VStack(spacing: 8) {
            Text(awake ? "Lumi đã sẵn sàng!" : intro.beats[beat].title).font(.title2.weight(.semibold)).foregroundStyle(Self.ink)
            Text(awake ? "Chào mừng bạn đến với không gian làm việc GlassAgent." : intro.beats[beat].sub).font(.subheadline).foregroundStyle(Self.soft)
        }
        .multilineTextAlignment(.center)
        .id(awake ? -1 : beat)
        .transition(.opacity)
        .padding(.horizontal, 28).padding(.top, 20)
        .frame(minHeight: 110, alignment: .top)
    }

    @ViewBuilder
    private var bottom: some View {
        if ready {
            Button(action: leave) {
                Text(intro.button).font(.body.weight(.semibold)).foregroundStyle(.white)
                    .padding(.horizontal, 28).frame(height: 50).background(Color.lumiDeep, in: Capsule())
            }
            .buttonStyle(.plain)
        } else {
            TimelineView(.animation) { frame in
                Capsule().fill(Self.ink.opacity(0.1)).overlay(alignment: .leading) {
                    Capsule().fill(Color.lumiOrange).frame(width: 168 * min(1, max(0, frame.date.timeIntervalSince(began) / intro.sec)))
                }
            }
            .frame(width: 168, height: 4)
            .accessibilityHidden(true)
        }
    }

    /// Dải sáng cam rất nhạt lướt ngang màn hình trong đoạn Điện ảnh.
    private func sheen(_ size: CGSize) -> some View {
        TimelineView(.animation) { frame in
            let k = max(0, frame.date.timeIntervalSince(began)).truncatingRemainder(dividingBy: 2.6) / 2.6
            let fade = k < 0.35 ? k / 0.35 : 1 - (k - 0.35) / 0.65
            let w = size.width * 0.42
            LinearGradient(colors: [.clear, Color(hex: 0xFB923C).opacity(0.14), .clear], startPoint: .leading, endPoint: .trailing)
                .frame(width: w, height: size.height * 1.6)
                .rotationEffect(.degrees(12))
                .position(x: -w + k * (size.width + 2 * w), y: size.height / 2)
                .opacity(fade)
        }
        .allowsHitTesting(false).accessibilityHidden(true)
    }

    /// Mắt đuổi theo ngón tay một cách êm.
    private final class Eyes {
        var target = CGPoint.zero
        private(set) var now = CGPoint.zero

        func step() {
            now.x += (target.x - now.x) * 0.14
            now.y += (target.y - now.y) * 0.14
        }
    }
}

// MARK: Hướng dẫn

struct TourSpots: PreferenceKey {
    static let defaultValue: [String: Anchor<CGRect>] = [:]
    static func reduce(value: inout [String: Anchor<CGRect>], nextValue: () -> [String: Anchor<CGRect>]) { value.merge(nextValue()) { a, _ in a } }
}

extension View {
    /// Đánh dấu một nút để hướng dẫn khoanh sáng, tên trùng với `target` trong lumi/tour.json.
    func tourSpot(_ name: String) -> some View { transformAnchorPreference(key: TourSpots.self, value: .bounds) { $0[name] = $1 } }
}

/// Hướng dẫn 8 bước: Lumi chỉ vào từng nút thật trên màn hình.
struct TourView: View {
    let steps: [LumiScript.Step]
    /// Vị trí các nút trong khung hình này.
    let spots: [String: CGRect]
    let size: CGSize
    let onDone: () -> Void

    @Environment(\.colorScheme) private var scheme
    @State private var at = 0

    init(steps: [LumiScript.Step], spots: [String: CGRect], size: CGSize, start: Int = 0, onDone: @escaping () -> Void) {
        self.steps = steps
        self.spots = spots
        self.size = size
        self.onDone = onDone
        _at = State(initialValue: start)
    }

    private var step: LumiScript.Step { steps[at] }
    private var last: Bool { at == steps.count - 1 }
    private var spot: CGRect? { step.target.flatMap { spots[$0] }?.insetBy(dx: -6, dy: -6) }

    var body: some View {
        ZStack(alignment: alignment) {
            Hole(rect: spot).fill((scheme == .light ? Color.white : Color(hex: 0x05080E)).opacity(0.66), style: FillStyle(eoFill: true))
            if let s = spot {
                RoundedRectangle(cornerRadius: 26).stroke(Color(hex: 0xFB923C), lineWidth: 2)
                    .frame(width: s.width, height: s.height).position(x: s.midX, y: s.midY)
            }
            card.padding(.horizontal, 14).padding(edge, gap)
        }
        .frame(width: size.width, height: size.height)
        .contentShape(Rectangle())
        .onTapGesture {}
        .accessibilityAddTraits(.isModal)
        .onAppear { sounds.track("guide") }
        .onChange(of: at, initial: true) { sounds.sfx(step.sfx) }
    }

    // Nút ở nửa trên thì thẻ nằm dưới, nút ở nửa dưới thì thẻ nằm trên, để không che nút đang giới thiệu.
    private var low: Bool { spot.map { $0.midY < size.height / 2 } ?? false }
    private var alignment: Alignment { spot == nil ? .center : low ? .top : .bottom }
    private var edge: Edge.Set { low ? .top : .bottom }
    private var gap: CGFloat { spot.map { low ? $0.maxY + 14 : size.height - $0.minY + 14 } ?? 0 }

    private func finish(_ completed: Bool) {
        sounds.stopMusic()
        if completed { sounds.track("sunset") } else { sounds.sfx("reject_cancel") }
        onDone()
    }

    private func move(_ by: Int) { withAnimation(.easeInOut(duration: 0.35)) { at += by } }

    /// Lumi đứng cạnh thẻ như maket, không nằm trong thẻ.
    private var card: some View {
        HStack(spacing: 8) {
            LumiView(size: 78, light: scheme == .light, mood: step.mood)
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .firstTextBaseline) {
                    Text(verbatim: "\(at + 1). \(step.title)").font(.subheadline.weight(.semibold)).foregroundStyle(Color.lumiAccent)
                    Spacer(minLength: 6)
                    Text(verbatim: "\(at + 1)/\(steps.count)").font(.caption2.monospaced()).foregroundStyle(.secondary)
                }
                Text(step.body).font(.footnote).lineSpacing(3)
                Rectangle().fill(Color.primary.opacity(0.1)).frame(height: 1)
                Text(verbatim: "Mẹo: \(step.tip)").font(.caption).foregroundStyle(.secondary)
                ProgressView(value: Double(at + 1), total: Double(steps.count)).tint(Color.lumiOrange).accessibilityHidden(true)
                HStack(spacing: 6) {
                    Button { finish(false) } label: { Text("Bỏ qua").font(.caption.weight(.semibold)).foregroundStyle(.secondary).frame(height: 38).contentShape(Rectangle()) }.buttonStyle(.plain)
                    Spacer(minLength: 0)
                    button("Quay lại") { move(-1) }.disabled(at == 0).opacity(at == 0 ? 0.4 : 1)
                    button(last ? "Hoàn tất" : "Tiếp theo", main: true) { if last { finish(true) } else { move(1) } }
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 16).padding(.vertical, 14)
            .background(scheme == .light ? Color.white : Color(hex: 0x151B27), in: RoundedRectangle(cornerRadius: 24))
            .overlay { RoundedRectangle(cornerRadius: 24).stroke(Color(hex: 0xFB923C).opacity(0.75)) }
            .shadow(color: Color(hex: 0x0F172A).opacity(0.16), radius: 18, y: 10)
        }
        .frame(maxWidth: 520)
    }

    private func button(_ title: String, main: Bool = false, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(.caption.weight(.semibold)).foregroundStyle(main ? Color.white : Color.primary).lineLimit(1).fixedSize()
                .padding(.horizontal, 12).frame(height: 38)
                .background(main ? Color.lumiDeep : Color.primary.opacity(0.07), in: Capsule())
        }
        .buttonStyle(.plain)
    }

    /// Lớp mờ có một lỗ ở nút đang giới thiệu.
    private struct Hole: Shape {
        let rect: CGRect?

        func path(in frame: CGRect) -> Path {
            var p = Path(frame)
            if let rect { p.addRoundedRect(in: rect, cornerSize: CGSize(width: 18, height: 18)) }
            return p
        }
    }
}
