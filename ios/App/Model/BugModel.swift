import GlassCore
import Observation
import PhotosUI
import SwiftUI

/// Báo lỗi và góp ý ngay trong app, đẩy thẳng lên kho góp ý riêng tư trên GitHub.
@MainActor
@Observable
final class BugModel {
    struct Draft: Equatable {
        var idea = false
        var text = ""
        /// Ảnh JPEG đã thu nhỏ, không còn vị trí chụp.
        var images: [Data] = []
        var withLog = false
    }

    struct Note: Equatable {
        let text: String
        var ok = false
    }

    private static let maxImageBytes = 20 * 1024 * 1024

    /// Bản đang viết dở. Nằm ngoài màn hình để không mất khi người dùng rời đi chụp ảnh lỗi.
    var draft = Draft()
    private(set) var state = BugBox.State()
    private(set) var account: BugAccount?

    @ObservationIgnored private unowned let app: AppModel
    @ObservationIgnored private let box: BugBox
    @ObservationIgnored private var retry: Task<Void, Never>?

    init(app: AppModel) {
        self.app = app
        let saved = Keychain.load("bug", as: BugAccount.self)
        box = BugBox(root: URL.applicationSupportDirectory.appending(path: "bao-loi"), account: saved)
        account = saved
        Task { await refresh() }
    }

    private func refresh() async {
        #if DEBUG
        if Demo.name != nil { return } // giữ dữ liệu mẫu để chụp
        #endif
        state = await box.state()
    }

    // MARK: Kho

    /// Kiểm tra mã và kho rồi mới lưu. Báo lỗi đang chờ được gửi luôn.
    func connect(token: String, repo: String) async throws {
        keep(try await box.connect(token: token, repo: repo))
        await flush()
    }

    func disconnect() {
        keep(nil)
        Task {
            await box.use(nil)
            await refresh()
        }
    }

    /// Nhận từ máy khác khi iPhone chưa có. Không bao giờ thay kho đang dùng.
    func adopt(_ given: BugAccount) -> Bool {
        guard account == nil else { return false }
        keep(given)
        Task {
            await box.use(given)
            await flush()
        }
        return true
    }

    private func keep(_ a: BugAccount?) {
        account = a
        Keychain.save("bug", a)
    }

    // MARK: Viết

    /// Trả về câu nhắc nếu có ảnh không thêm được.
    func add(_ items: [PhotosPickerItem]) async -> Note? {
        var bad = 0
        for i in items {
            guard draft.images.count < BugReport.maxImages else { return Note(text: "Mỗi lần gửi tối đa \(BugReport.maxImages) ảnh.") }
            let raw = try? await i.loadTransferable(type: Data.self)
            let small = await Task.detached { raw.flatMap { $0.count > Self.maxImageBytes ? nil : Shots.jpeg($0, edge: 2200) } }.value
            if let small { draft.images.append(small) } else { bad += 1 }
        }
        return bad > 0 ? Note(text: "Có \(bad) ảnh không thêm được vì bị hỏng hoặc nặng hơn 20 MB.") : nil
    }

    /// Cất bản đang viết thành một báo lỗi rồi gửi ngay.
    func send() async -> Note {
        let d = draft
        let report = BugReport(idea: d.idea, text: d.text, version: Self.version, device: Self.device, log: d.withLog ? log?.text ?? "" : "")
        do {
            let id = try await box.keep(report, images: d.images)
            draft = Draft(idea: d.idea)
            await flush()
            guard let left = state.waiting.first(where: { $0.id == id }) else { return Note(text: "Đã gửi. Khi nào muốn sửa, bạn nhắn Claude xử lý phần góp ý nhé.", ok: true) }
            return Note(text: "Đã cất trên máy, chưa gửi được. " + (left.error.isEmpty ? "Nối kho góp ý ở bên dưới là mình gửi ngay." : left.error))
        } catch { return Note(text: (error as? BugError)?.text ?? friendly(error)) }
    }

    func discard(_ id: String) {
        Task {
            await box.discard(id)
            await refresh()
        }
    }

    /// Việc gần nhất trong cuộc trò chuyện đang mở: lệnh máy tính, việc tại máy hoặc Agent.
    var log: (label: String, text: String)? {
        let all = app.current.messages
        guard let i = all.lastIndex(where: { !$0.fromUser && ($0.commandId != nil || $0.tier != nil || !$0.parts.isEmpty) }) else { return nil }
        let m = all[i], asked = all[..<i].last { $0.fromUser }?.text ?? ""
        var lines = ["Yêu cầu: \(asked)", "Chế độ: \(app.current.mode.label)"]
        if !m.device.isEmpty { lines.append("Máy làm: \(m.device)") }
        if let at = m.at { lines.append("Lúc: \(at.formatted(.iso8601))") }
        lines.append("Kết quả: " + (m.commandState?.label ?? (m.failed ? "Chưa làm được" : "Đã xong")))
        if !m.by.isEmpty { lines.append("Nguồn: \(m.by)") }
        lines += m.parts.map { "\($0.id + 1). \($0.title) (\($0.state))" + ($0.note.isEmpty ? "" : ": \($0.note)") }
        if !m.text.isEmpty { lines.append(m.text) }
        return (BugReport.title(asked), lines.joined(separator: "\n"))
    }

    private static var version: String { "1.0 (\(Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "?"))" }

    private static var device: String {
        var info = utsname()
        uname(&info)
        let model = withUnsafeBytes(of: &info.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
        return "\(model), iOS \(UIDevice.current.systemVersion)"
    }

    // MARK: Gửi

    /// Gửi mọi báo lỗi đang chờ. Kẹt vì mạng thì tự gửi lại sau ba phút.
    func flush() async {
        // Người dùng hay gửi xong là thoát app, nên xin iOS cho gửi nốt.
        var background = UIBackgroundTaskIdentifier.invalid
        background = UIApplication.shared.beginBackgroundTask { UIApplication.shared.endBackgroundTask(background) }
        let stuck = await box.flush()
        await refresh()
        UIApplication.shared.endBackgroundTask(background)
        retry?.cancel()
        guard stuck else { return }
        retry = Task { [weak self] in
            guard (try? await Task.sleep(for: .seconds(180))) != nil else { return }
            await self?.flushAgain()
        }
    }

    private func flushAgain() async {
        retry = nil // lượt này đang chạy trong chính nó, đừng tự hủy
        await flush()
    }

    /// Mở lại app thì gửi nốt phần còn chờ.
    func flushSoon() {
        Task {
            await refresh()
            if account != nil, !state.waiting.isEmpty { await flush() }
        }
    }

    #if DEBUG
    func demo(_ s: BugBox.State, _ d: Draft) {
        state = s
        draft = d
        account = s.repo.isEmpty ? nil : BugAccount(token: "demo", repo: s.repo)
    }
    #endif
}
