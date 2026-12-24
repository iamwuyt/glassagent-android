import Observation
import SwiftUI

/// Giữ nút gửi để nói: thả tay là gửi, vuốt lên thì khóa để nói rảnh tay.
@MainActor
@Observable
final class TalkModel {
    enum Phase { case off, held, locked, closing }

    private(set) var phase = Phase.off

    @ObservationIgnored private unowned let app: AppModel
    @ObservationIgnored private let listener = Listener()
    /// Chữ đã gõ trước khi nói, lời nói được nối vào sau.
    @ObservationIgnored private var typed = ""

    init(app: AppModel) { self.app = app }

    var active: Bool { phase != .off }

    var hint: String {
        switch phase {
        case .off: return ""
        case .held: return "Đang nghe, thả tay để gửi, vuốt lên để khóa"
        case .locked: return "Đang nghe, chạm ↑ để gửi"
        case .closing: return "Đang viết nốt mấy chữ cuối…"
        }
    }

    func begin() {
        guard phase == .off else { return }
        phase = .held
        app.holdHintDone()
        typed = app.draft.trimmed
        // Micro chỉ phục vụ được một nơi.
        app.link.senses.setMic(false)
        sounds.stopMusic()
        sounds.sfx("voice")
        Task {
            do {
                try await listener.start(hold: true, partial: { [weak self] in self?.show($0) }, level: { _ in }, done: { [weak self] in self?.finish($0) })
            } catch is CancellationError {
                // Đã thả tay trong lúc iPhone đang hỏi quyền.
            } catch {
                listener.stop()
                phase = .off
                app.link.notice = (error as? Listener.Problem ?? .unavailable).text
            }
        }
    }

    func lock() {
        guard phase == .held else { return }
        phase = .locked
        sounds.sfx("blink")
        UIImpactFeedbackGenerator(style: app.settings.softTouch ? .soft : .medium).impactOccurred()
    }

    func release() {
        guard phase == .held || phase == .locked else { return }
        phase = listener.release() ? .closing : .off
    }

    /// Bỏ phần vừa nói, giữ chữ đã gõ trước đó.
    func cancel() {
        guard active else { return }
        listener.stop()
        phase = .off
        app.draft = typed
    }

    #if DEBUG
    func demo() { phase = .locked }
    #endif

    private func show(_ said: String) { app.draft = [typed, said].filter { !$0.isEmpty }.joined(separator: " ") }

    private func finish(_ said: String) {
        phase = .off
        sounds.sfx("voice_stop")
        guard !said.isEmpty else {
            app.draft = typed
            app.link.notice = "Lumi chưa nghe thấy gì. Giữ nút gửi rồi nói lại nhé."
            return
        }
        show(said)
        app.send()
    }
}
