import AppIntents
import GlassCore
import SwiftUI

/// Lumi đứng yên, dùng ở nơi iOS không cho chuyển động (màn hình khóa, widget).
struct StillLumi: View {
    let mood: LumiMood
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let drawing = LumiDrawing(time: 0.4, frame: LumiFrame(mood: mood, flow: 0.4), light: scheme == .light)
        Canvas { ctx, s in drawing.draw(in: ctx, size: min(s.width, s.height)) }
            .aspectRatio(1, contentMode: .fit)
            .accessibilityHidden(true)
    }
}

/// Đồng hồ: tự chạy khi máy kia đang làm, đứng yên khi chờ.
struct RunClock: View {
    let card: LiveRun.Card

    var body: some View {
        if let from = card.startsAt, let to = card.endsAt {
            Text(timerInterval: from...to, countsDown: true).monospacedDigit().multilineTextAlignment(.trailing)
        } else {
            Text(card.leftText).monospacedDigit()
        }
    }
}

/// Thanh thời gian: phần đã dùng trong số phút cho phép.
struct RunBar: View {
    let card: LiveRun.Card

    var body: some View {
        if let from = card.startsAt, let to = card.endsAt {
            ProgressView(timerInterval: from...to, countsDown: false) { EmptyView() } currentValueLabel: { EmptyView() }
                .progressViewStyle(.linear).tint(.lumiOrange).labelsHidden()
        }
    }
}

/// Thẻ trên màn hình khóa.
struct RunCard: View {
    let run: String
    let device: String
    let state: RunAttributes.ContentState
    /// Quá giờ mà không có tin mới.
    var stale = false

    private var card: LiveRun.Card { state.card }
    private var finished: Bool { card.phase == .done || card.phase == .failed }
    private var old: Bool { !finished && (state.asleep || stale) }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                StillLumi(mood: card.mood).frame(width: 46, height: 46)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(alignment: .firstTextBaseline) {
                        Text(card.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                        Spacer(minLength: 8)
                        RunClock(card: card).font(.subheadline.weight(.semibold)).foregroundStyle(Color.lumiAccent).frame(maxWidth: 72, alignment: .trailing)
                    }
                    Text(card.line).font(.footnote).foregroundStyle(.secondary).lineLimit(finished || card.phase == .asking ? 3 : 1)
                }
            }
            if !finished { RunBar(card: card) }
            HStack(spacing: 8) {
                Text(footnote).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                Spacer(minLength: 4)
                RunButtons(run: run, card: card)
            }
        }
        .padding(14)
    }

    private var footnote: String {
        if old { return "Chạm để xem mới nhất" }
        return [device, card.stepText].filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

/// Nút trên màn hình khóa. Dừng hẳn thì phải mở app, để không bấm nhầm trong túi.
struct RunButtons: View {
    let run: String
    let card: LiveRun.Card

    var body: some View {
        if !card.ask.isEmpty {
            button("Từ chối", .deny, main: false)
            Button(intent: RunAllowIntent(run, ask: card.ask)) { label("Cho phép", main: true) }.buttonStyle(.plain)
        } else if card.control, card.phase == .working {
            button("Tạm dừng", .pause, main: false)
        } else if card.control, card.held {
            button("Tiếp tục", .resume, main: true)
        }
    }

    private func button(_ title: String, _ action: RunAction, main: Bool) -> some View {
        Button(intent: RunControlIntent(run, action, ask: card.ask)) { label(title, main: main) }.buttonStyle(.plain)
    }

    private func label(_ title: String, main: Bool) -> some View {
        Text(title).font(.footnote.weight(.semibold)).padding(.horizontal, 14).frame(height: 32)
            .foregroundStyle(main ? Color.white : Color.primary)
            .background(main ? AnyShapeStyle(Color.lumiAllow) : AnyShapeStyle(Color.primary.opacity(0.1)), in: Capsule())
    }
}
