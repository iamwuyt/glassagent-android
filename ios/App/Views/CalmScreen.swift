import GlassCore
import SwiftUI

/// Màn hình yên tĩnh che kín app: đồng hồ, nhịp thở, bài tập hoặc giãn cơ. Cùng số đo với CalmScreen trong Calm.kt.
struct CalmScreen: View {
    let view: CalmView
    let light: Bool
    let close: () -> Void

    private var ink: Color { light ? Color(hex: 0x0F172A) : Color(hex: 0xF8FAFC) }

    var body: some View {
        ZStack(alignment: .topTrailing) {
            (light ? Color.white : Color(hex: 0x05070C)).ignoresSafeArea()
            Group {
                switch view {
                case .clock: face
                case .breathe: Paced(unit: "Vòng", total: Calm.breathRounds, ink: ink, at: Calm.breath(at:), close: close)
                case let .workout(work, rest, rounds):
                    Paced(unit: "Hiệp", total: rounds, ink: ink, at: { Calm.workout(at: $0, work: work, rest: rest, rounds: rounds) }, close: close)
                case let .stretch(moves, sec):
                    Paced(unit: "Động tác", total: moves.count, ink: ink, at: { Calm.stretch(at: $0, moves: moves, each: sec) }, close: close)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            Button(action: close) { Image(systemName: "xmark").font(.system(size: 17, weight: .regular)).foregroundStyle(ink.opacity(0.6)).frame(width: 48, height: 48).contentShape(Rectangle()) }
                .buttonStyle(.plain).accessibilityLabel("Đóng").padding(12)
        }
        .contentShape(Rectangle())
        .onTapGesture { if view == .clock { close() } }
        .statusBarHidden()
        .onAppear { Awake.set(.calm, true) }
        .onDisappear { Awake.set(.calm, false) }
    }

    private var face: some View {
        TimelineView(.periodic(from: Date(timeIntervalSinceReferenceDate: Date().timeIntervalSinceReferenceDate.rounded(.down)), by: 1)) { t in
            let c = Calendar.local.dateComponents([.year, .month, .day, .hour, .minute, .second], from: t.date)
            VStack(spacing: 4) {
                HStack(alignment: .lastTextBaseline, spacing: 6) {
                    Text(String(format: "%02d:%02d", c.hour!, c.minute!)).font(.system(size: 92, weight: .light)).tracking(-2.8)
                    Text(String(format: "%02d", c.second!)).font(.system(size: 22)).foregroundStyle(Color.lumiAccent)
                }
                .monospacedDigit()
                Text("\(LocalClock.weekday(t.date, .local)), \(c.day!)/\(c.month!)/\(String(c.year!))").font(.system(size: 16)).opacity(0.68)
            }
            .foregroundStyle(ink)
            .accessibilityElement(children: .combine)
        }
    }
}

/// Vòng tròn theo nhịp. Bật Giảm chuyển động thì vòng đứng yên, chỉ còn chữ và số đếm.
private struct Paced: View {
    let unit: String
    let total: Int
    let ink: Color
    let at: (Double) -> CalmStep?
    let close: () -> Void

    @Environment(\.accessibilityReduceMotion) private var still
    @State private var from = Date()

    /// Phần chỉ đổi vài lần mỗi hiệp, để biết lúc phát tiếng.
    private struct Beat: Equatable {
        let label: String
        let round: Int
        let kind: CalmStep.Kind
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: still ? 0.25 : 1.0 / 60)) { t in
            let step = at(max(0, t.date.timeIntervalSince(from)))
            face(step ?? CalmStep(label: "", left: 0, round: total, fill: 0, kind: .breath))
                .onChange(of: step.map { Beat(label: $0.label, round: $0.round, kind: $0.kind) }) { _, now in
                    guard let now else {
                        sounds.sfx("done")
                        close()
                        return
                    }
                    if now.kind == .work { sounds.sfx("resume") } else if now.kind == .rest { sounds.sfx("pause") }
                }
        }
    }

    private func face(_ s: CalmStep) -> some View {
        let tint = s.kind == .work ? Color.lumiOrange : Color(hex: 0x0EA5E9)
        return VStack(spacing: 0) {
            ZStack {
                if s.kind == .breath {
                    let side = 280 * (0.42 + 0.56 * (still ? 0.6 : s.fill))
                    Circle().fill(tint.opacity(0.16)).overlay { Circle().stroke(tint, lineWidth: 2) }.frame(width: side, height: side)
                } else {
                    Circle().stroke(tint.opacity(0.16), lineWidth: 9).padding(4.5)
                    Circle().trim(from: 0, to: s.fill).stroke(tint, style: StrokeStyle(lineWidth: 9, lineCap: .round)).rotationEffect(.degrees(-90)).padding(4.5)
                }
                Text("\(s.left)").font(.system(size: 76, weight: .light)).monospacedDigit()
            }
            .frame(width: 280, height: 280)
            Text(s.label).font(.system(size: 27, weight: .medium)).padding(.top, 30).padding(.bottom, 5)
            Text("\(unit) \(s.round) trên \(total)").font(.system(size: 14)).opacity(0.68)
        }
        .foregroundStyle(ink)
        .accessibilityElement(children: .combine)
    }
}
