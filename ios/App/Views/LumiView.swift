import GlassCore
import SwiftUI

/// Lumi trong app. `mood` để trống thì Lumi tự đi theo các chuỗi 30 nét mặt.
struct LumiView: View {
    let size: CGFloat
    /// Hình nền phía sau là nền sáng.
    let light: Bool
    var mood: LumiMood?
    /// Giá trị này đổi thì Lumi thức dậy, ví dụ chữ người dùng đang gõ.
    var activity = ""
    /// Mắt nhìn theo ngón tay và lên tiếng nhẹ khi ngủ, chỉ dùng cho Lumi lớn.
    var follow = false
    /// Số lần được chạm vào; mỗi lần chạm Lumi nảy lên một cái.
    var pokes = 0
    /// Tắt thì chỉ còn vòng, dùng cho nút gửi.
    var face = true

    @Environment(\.accessibilityReduceMotion) private var still
    @State private var life = Life()

    private var small: Bool { size < 48 }
    private var saving: Bool { ProcessInfo.processInfo.isLowPowerModeEnabled || (AppModel.shared.settings.lumiEase && PowerWatch.shared.low) }
    private var finger: CGPoint? { follow && AppModel.shared.settings.lumiGaze ? Finger.at : nil }

    var body: some View {
        // Lumi nhỏ trên đầu trang và trong ô nhập chỉ cần 30 hình mỗi giây, lúc tiết kiệm pin là 24.
        TimelineView(.animation(minimumInterval: saving ? 1.0 / 24 : small ? 1.0 / 30 : nil, paused: still)) { tick in
            picture(at: tick.date)
        }
        .frame(width: size, height: size)
        .onGeometryChange(for: CGPoint.self) { g in
            let box = g.frame(in: .global)
            return CGPoint(x: box.midX, y: box.midY)
        } action: { life.center = $0 }
        .onChange(of: activity) { life.motion.wake(Date().timeIntervalSinceReferenceDate) }
        .onChange(of: pokes) { life.motion.kick() }
        .onChange(of: LumiAsk.shared.count) { life.motion.jump(Date().timeIntervalSinceReferenceDate, rest: LumiAsk.shared.rest) }
        .accessibilityHidden(true)
    }

    private func picture(at date: Date) -> some View {
        let now = date.timeIntervalSinceReferenceDate
        if !still { life.step(now, mood: mood, finger: finger, radius: size / 2, talks: follow) }
        let drawing = LumiDrawing(
            time: now.truncatingRemainder(dividingBy: 3600), frame: still ? LumiFrame(mood: mood ?? .happy) : life.motion.frame,
            light: light, symbols: !small, face: face
        )
        return Canvas { ctx, s in drawing.draw(in: ctx, size: s.width) }
    }

    @MainActor
    private final class Life {
        let motion = LumiMotion(start: Date().timeIntervalSinceReferenceDate)
        var center: CGPoint?
        private var gaze = CGPoint.zero
        private var near = false

        func step(_ now: Double, mood: LumiMood?, finger: CGPoint?, radius: Double, talks: Bool) {
            var to = CGPoint.zero
            if let finger, let center { to = CGPoint(x: finger.x - center.x, y: finger.y - center.y) }
            let far = hypot(to.x, to.y), close = far > 0 && far <= 150
            gaze.x += (min(1, max(-1, to.x / 90)) - gaze.x) * 0.14
            gaze.y += (min(1, max(-1, to.y / 90)) - gaze.y) * 0.14
            motion.look(gaze.x, gaze.y)
            // Chạm thẳng vào Lumi đã có tiếng riêng; chỉ báo khi ngón tay đang rê thì lại gần.
            if close, !near, far > radius { say("gaze_lock") }
            near = close
            let awake = !motion.asleep
            motion.step(now, forced: mood, near: close, hour: Calendar.current.component(.hour, from: Date()))
            if talks, awake, motion.asleep { say("yawn_idle") }
        }

        private func say(_ id: String) { Task { sounds.sfx(id) } }
    }
}
