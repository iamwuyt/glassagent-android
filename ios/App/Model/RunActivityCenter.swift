import ActivityKit
import Foundation
import GlassCore

/// Đưa lệnh đang chạy ra màn hình khóa. Mỗi lệnh một thẻ; người dùng tắt Hoạt động trực tiếp thì thôi.
@MainActor
final class RunActivityCenter {
    private var live: [String: Activity<RunAttributes>] = [:]
    private var last: [String: RunAttributes.ContentState] = [:]
    /// Các lần sửa thẻ phải tới đúng thứ tự.
    private var tail: Task<Void, Never>?

    /// Mở app lại: nhận các thẻ còn đúng việc, gỡ các thẻ cũ.
    func adopt(_ runs: [LiveRun]) {
        for a in Activity<RunAttributes>.activities {
            if runs.contains(where: { $0.id == a.attributes.run }) { live[a.attributes.run] = a } else { end(a) }
        }
    }

    func show(_ run: LiveRun, online: Bool, asleep: Bool = false) {
        let state = RunAttributes.ContentState(card: run.card(online: online), asleep: asleep)
        guard last[run.id] != state else { return }
        last[run.id] = state
        // Hết giờ cho phép mà không có tin thì thẻ tự ghi là đã cũ.
        let content = ActivityContent(state: state, staleDate: state.card.endsAt?.addingTimeInterval(5) ?? Date().addingTimeInterval(1800))
        if run.state.finished {
            guard let a = live.removeValue(forKey: run.id) else { return }
            last[run.id] = nil
            queue { await a.end(content, dismissalPolicy: .after(Date().addingTimeInterval(600))) }
        } else if let a = live[run.id] {
            queue { await a.update(content) }
        } else {
            // Siri gọi app ở nền thì iOS không cho tạo thẻ mới.
            live[run.id] = try? Activity.request(attributes: RunAttributes(run: run.id, device: run.device), content: content)
        }
    }

    func remove(_ id: String) {
        last[id] = nil
        if let a = live.removeValue(forKey: id) { end(a) }
    }

    /// Chờ các lần sửa thẻ gửi xong, gọi trước khi app bị ngủ.
    func flush() async { await tail?.value }

    private func end(_ a: Activity<RunAttributes>) { queue { await a.end(nil, dismissalPolicy: .immediate) } }

    private func queue(_ work: @escaping () async -> Void) {
        let before = tail
        tail = Task {
            await before?.value
            await work()
        }
    }
}
