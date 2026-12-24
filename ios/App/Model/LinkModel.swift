import GlassCore
import Network
import Observation
import Photos
import PhotosUI
import SwiftUI
import UIKit

/// Một tệp đang hoặc đã chuyển.
struct Transfer: Identifiable, Equatable {
    enum State: Equatable { case waiting, running, relaying, done, failed(String), canceled }
    let id: String
    let sending: Bool
    var name: String
    var size: Int64 = 0
    var moved: Int64 = 0
    var peer: String
    var state = State.waiting

    var active: Bool { [.waiting, .running, .relaying].contains(state) }
}

/// Bản sao tạm của ảnh, video người dùng chọn; giữ nguyên byte gốc.
struct PickedFile: Transferable {
    let url: URL
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .movie, shouldAttemptToOpenInPlace: false) { try copy($0) }
        FileRepresentation(importedContentType: .image, shouldAttemptToOpenInPlace: false) { try copy($0) }
    }

    private static func copy(_ f: ReceivedTransferredFile) throws -> PickedFile {
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let to = dir.appending(path: f.file.lastPathComponent)
        try FileManager.default.copyItem(at: f.file, to: to)
        return PickedFile(url: to)
    }

    func delete() { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
}

/// Kết nối với PC và các máy khác: trạng thái, ra lệnh, đồng bộ key, chuyển tệp.
@MainActor
@Observable
final class LinkModel {
    static let maxFiles = 500

    private(set) var state = LinkState.off
    private(set) var pairing: Pairing?
    private(set) var latency = 0
    private(set) var peers: [Peer] = []
    private(set) var playbooks: [Playbook] = []
    private(set) var skills: [String: [RemoteSkill]] = [:]
    private(set) var clipboard = ""
    private(set) var transfers: [Transfer] = []
    private(set) var keyNote = ""
    /// Lệnh máy khác đang làm cho iPhone, cho Mini-Bar và màn hình khóa.
    private(set) var runs: [LiveRun] = []
    var notice = ""

    /// Dòng cuối của màn chào; để trống khi chưa từng ghép với PC.
    var splashLine: String {
        guard let pairing else { return "" }
        guard online else { return "Đang nối lại với \(pairing.pcName)" }
        return latency > 0 ? "Đã nối \(pairing.pcName), LAN \(latency) ms" : "Đã nối \(pairing.pcName)"
    }

    /// Micro và máy ảnh của iPhone cho PC dùng.
    @ObservationIgnored private(set) lazy var senses = PcSenses(link: self)

    @ObservationIgnored private unowned let app: AppModel
    @ObservationIgnored private var link: PcLink!
    @ObservationIgnored private var keyAsked: String?
    @ObservationIgnored private var jobs: [String: Task<Void, Never>] = [:]
    @ObservationIgnored private var sendTail: Task<Void, Never>?
    @ObservationIgnored private var receiveTail: Task<Void, Never>?
    @ObservationIgnored private let monitor = NWPathMonitor()
    @ObservationIgnored private var background = UIBackgroundTaskIdentifier.invalid
    @ObservationIgnored private let lockScreen = RunActivityCenter()
    @ObservationIgnored private var sendingFrame = false
    /// Lệnh tại máy đang chờ PC trả lời, không hiện trong cuộc trò chuyện.
    @ObservationIgnored private var asks: [String: Asked] = [:]

    private struct Asked {
        /// Người dùng đã cho phép đúng việc này trên iPhone.
        let allowed: Bool
        let done: (Bool, String, String) -> Void
    }

    init(app: AppModel) {
        self.app = app
        let device = DeviceInfo(
            key: app.settings.deviceKey, name: UIDevice.current.name, osVersion: UIDevice.current.systemVersion,
            caps: ["agent", "files", "keys", "clipboard", "local"]
        )
        // Sự kiện phải được xử lý đúng thứ tự đến.
        let (stream, input) = AsyncStream.makeStream(of: LinkEvent.self)
        link = PcLink(device: device) { input.yield($0) }
        Task { [weak self] in for await e in stream { self?.handle(e) } }
        monitor.pathUpdateHandler = { [link] p in
            if p.status == .satisfied { Task { await link!.wake() } }
        }
        monitor.start(queue: .global())
        pairing = Keychain.load("pairing", as: Pairing.self)
        // PC chỉ giữ kết quả 30 phút, lệnh cũ hơn thì không còn gì để chờ.
        runs = (Disk.load("runs", as: [LiveRun].self) ?? []).filter { Date().timeIntervalSince($0.started) < 3600 }
        lockScreen.adopt(runs)
        RunControl.perform = { [weak self] run, action, ask in await self?.controlFromLockScreen(run, action, ask) }
        if let pairing { connect(pairing) }
    }

    // MARK: Kết nối

    var online: Bool { state.isOnline }
    var secure: Bool { if case .online(_, let s) = state { return s } else { return false } }

    var stateText: String {
        switch state {
        case .off: return pairing == nil ? "Chưa ghép nối" : "Đã ngắt"
        case .connecting: return "Đang kết nối \(pairing?.pcName ?? "PC")…"
        case .online: return "Đã nối \(pairing?.pcName ?? "PC")" + (latency > 0 ? " · \(latency) ms" : "")
        case .retrying(let m): return m + " Đang tự thử lại."
        case .stopped(let m): return m
        }
    }

    /// Mọi máy ra lệnh được, PC đứng đầu. PC bản cũ không gửi danh sách thì tự thêm PC.
    var targets: [Peer] {
        let able = peers.filter { $0.caps.contains("agent") }
        if able.contains(where: { $0.id == "pc" }) || !online { return able }
        return [Peer(id: "pc", name: pairing?.pcName ?? "PC", platform: "pc", caps: ["agent", "files"], secure: secure)] + able
    }

    /// Các điện thoại khác đang nối qua PC.
    var phones: [Peer] { peers.filter { $0.id != "pc" } }

    func name(of id: String) -> String { peers.first { $0.id == id }?.name ?? (id == "pc" ? pairing?.pcName ?? "PC" : "máy khác") }

    /// Số byte mỗi giây truyền được tới PC; nil nếu PC không trả lời.
    func speed() async -> Double? { await link.speed() }

    @discardableResult
    func pair(_ text: String) -> Bool {
        guard let p = Pairing.parse(text) else { return false }
        connect(p)
        return true
    }

    func pair(_ p: Pairing) { connect(p) }

    private func connect(_ p: Pairing) {
        pairing = p
        Keychain.save("pairing", p)
        Task { await link.connect(p) }
    }

    func reconnect() { if let pairing { connect(pairing) } }
    func disconnect() { Task { await link.disconnect() } }

    func forget() {
        disconnect()
        pairing = nil
        Keychain.save("pairing", Pairing?.none)
    }

    func wake() {
        endBackground()
        runs.forEach { lockScreen.show($0, online: online) }
        Task { await link.wake() }
    }

    private func endBackground() {
        guard background != .invalid else { return }
        UIApplication.shared.endBackgroundTask(background)
        background = .invalid
    }

    /// iOS chỉ cho chạy nền thêm vài chục giây: đủ để xong nốt tệp nhỏ, câu trả lời đang chờ hoặc nhận kết quả lệnh ngắn.
    func enterBackground() {
        senses.stopAll()
        guard online || !app.busyIds.isEmpty, background == .invalid else { return }
        background = UIApplication.shared.beginBackgroundTask { [weak self] in
            guard let self else { return }
            for run in self.runs { self.lockScreen.show(run, online: true, asleep: true) }
            Task {
                await self.lockScreen.flush()
                self.endBackground()
            }
        }
    }

    /// Chờ có kết nối, dùng khi Siri hoặc Phím tắt mở app ở nền.
    func waitOnline(seconds: Double) async -> Bool {
        let end = Date().addingTimeInterval(seconds)
        while !online && Date() < end && pairing != nil { try? await Task.sleep(for: .milliseconds(200)) }
        return online
    }

    private func handle(_ e: LinkEvent) {
        switch e {
        case .state(let s):
            state = s
            if !s.isOnline {
                peers = []
                playbooks = []
                skills = [:]
                latency = 0
                if keyAsked != nil { keyNote = "Mất kết nối giữa chừng."; keyAsked = nil }
                for i in runs.indices { runs[i].pending = false }
                senses.stopAll()
                Task { await app.mcp.hub.pcGone() }
            }
        case .pairing(let p):
            pairing = p
            Keychain.save("pairing", p)
        case .latency(let ms): latency = ms
        case .message(let m): handle(m)
        }
    }

    private func handle(_ m: BridgeMessage) {
        switch m {
        case .peers(let list):
            peers = list
            Task { await app.mcp.hub.askPc() }
            for p in list where p.caps.contains("skills") && skills[p.id] == nil { Task { await link.send("skill_list_request", to: p.id) } }
        case .playbooks(let list): playbooks = list
        case .skills(let from, let list): skills[from] = list
        case .skillRequest(let from): Task { await link.send("skill_list", to: from, ["skills": [Any]()]) }
        case .status(let id, let state, let message, let progress): update(id, state, message, progress)
        case .routeError("cmd_control", let id, let message):
            // Chỉ nút vừa bấm không có tác dụng, lệnh vẫn chạy.
            if let i = runs.firstIndex(where: { $0.id == id }) { runs[i].pending = false }
            notice = message
        case .routeError(let type, let id, let message):
            if !id.isEmpty { update(id, .rejected, message) } else if type.hasPrefix("key_sync") { keyAsked = nil; keyNote = message } else { notice = message }
        case .clipboard(let text, _):
            clipboard = text
            // iOS chỉ cho ghi bộ nhớ tạm khi app đang mở.
            if app.settings.takeClipboard, UIApplication.shared.applicationState == .active { UIPasteboard.general.string = text }
        case .command(let id, let prompt, let from, let name, let local): runCommand(id, prompt, from, name, local: local)
        case .keyRequest(let from): answerKeys(from)
        case .keys(let from, let list, let refused, let bug):
            // Chỉ nhận khi chính iPhone vừa hỏi máy đó.
            guard keyAsked == from else { return }
            keyAsked = nil
            if let refused { keyNote = refused; return }
            let plan = KeySync.plan(list, existing: app.keys)
            plan.add.forEach { app.addKey($0.key, provider: $0.provider) }
            keyNote = plan.summary + (bug.map { app.bugs.adopt($0) } == true ? " Đã nối luôn kho góp ý." : "")
        case .filePush(let f): receive(f)
        case .fileCancel(let id): cancel(id, tellPC: false)
        case .fileStatus(let id, let to, let state, let message):
            edit(id) { $0.state = state == "done" ? .done : state == "canceled" ? .canceled : .failed("\(to): \(message)") }
        case .mcpList(let list): Task { await app.mcp.hub.pcList(list) }
        case .mcpResult(let r): Task { await app.mcp.hub.pcResult(r) }
        case .ping, .pong, .ignored: break
        }
    }

    // MARK: Ra lệnh

    /// Gửi lệnh và ghi vào cuộc trò chuyện "Máy tính". Trả về mã lệnh.
    @discardableResult
    func command(_ prompt: String, to id: String, playbook: Playbook? = nil, skill: RemoteSkill? = nil) -> String {
        if app.current.mode != .device { app.start(.device) }
        let cmd = "ios-" + UUID().uuidString
        let shown = playbook?.title ?? skill?.name ?? prompt
        let device = name(of: id)
        app.edit(app.current.id) {
            $0.messages.append(Message(fromUser: true, text: shown))
            $0.messages.append(Message(fromUser: false, text: "", commandId: cmd, commandState: .sent, device: device, at: Date()))
        }
        runs.append(LiveRun(id: cmd, prompt: shown, device: device))
        saveRuns()
        if let run = runs.last { lockScreen.show(run, online: online) }
        sounds.sfx("step")
        Notifier.ask()
        Task {
            var payload: JSONObject = ["cmdId": cmd]
            if let playbook { payload["playbookId"] = playbook.id } else if let skill { payload["skillId"] = skill.id } else { payload["prompt"] = prompt }
            let ok: Bool
            if await link.modern {
                ok = await link.send("agent_dispatch", to: id, payload)
            } else {
                // PC bản cũ: chạy được nhưng không báo kết quả về.
                let text = playbook.map { "[Chạy quy trình đã lưu: \($0.title)]" } ?? prompt
                ok = await link.send("remote_voice_cmd", ["transcript": text, "target": "agent"])
                if ok { update(cmd, .done, "Đã gửi cho \(device). Bản GlassAgent trên PC chưa báo được kết quả về, hãy cập nhật PC.") }
            }
            if !ok { update(cmd, .rejected, "Chưa kết nối với \(device).") }
        }
        return cmd
    }

    /// Nhờ PC chạy một câu trong bộ lệnh tại máy của nó rồi chờ kết quả. PC không bao giờ chuyển câu này cho AI.
    /// `allowed`: iPhone đã hỏi người dùng nên trả lời luôn câu hỏi của PC cho đúng lệnh này. `image` là ảnh PC gửi kèm.
    func askPC(_ phrase: String, allowed: Bool = false) async -> (ok: Bool, text: String, image: String) {
        guard peers.contains(where: { $0.id == "pc" && $0.caps.contains("local") }) else { return (false, "Máy tính đang dùng bản cũ, hãy cập nhật GlassAgent trên máy tính.", "") }
        let id = "ios-" + UUID().uuidString
        return await withCheckedContinuation { c in
            asks[id] = Asked(allowed: allowed) { [weak self] ok, text, image in
                self?.asks[id] = nil
                c.resume(returning: (ok, text, image))
            }
            Task {
                guard await link.send("agent_dispatch", to: "pc", ["cmdId": id, "prompt": phrase, "local": true]) else {
                    asks[id]?.done(false, "Không gửi được, máy tính vừa mất kết nối.", "")
                    return
                }
                try? await Task.sleep(for: .seconds(20))
                asks[id]?.done(false, "Máy tính chưa trả lời. Bạn xem trên máy tính có câu hỏi nào đang chờ không nhé.", "")
            }
        }
    }

    /// Nhờ các máy khác chạy một câu tại máy của chúng, không chờ kết quả. Trả về số máy đã nhận.
    func tell(_ phrase: String, to list: [Peer]? = nil) async -> Int {
        var n = 0
        for p in list ?? peers where p.caps.contains("local") {
            if await link.send("agent_dispatch", to: p.id, ["cmdId": "ios-" + UUID().uuidString, "prompt": phrase, "local": true]) { n += 1 }
        }
        return n
    }

    private func update(_ id: String, _ state: CommandState, _ message: String, _ progress: CommandProgress = CommandProgress()) {
        if let asked = asks[id] {
            if state.finished { asked.done(state == .done, state == .done ? message : "Máy tính chưa làm được. \(message)".trimmed, progress.image) }
            else if state == .approval, asked.allowed, !progress.ask.isEmpty {
                asks[id] = Asked(allowed: false, done: asked.done) // chỉ trả lời thay đúng một câu hỏi
                Task { _ = await send(id, .allow, progress.ask) }
            }
            return
        }
        track(id, state, message, progress)
        var changed = false
        app.editMessage(command: id) { m in
            // PC có thể gửi lại trạng thái cũ sau khi nối lại.
            guard m.commandState?.finished != true else { return }
            changed = m.commandState != state
            m.commandState = state
            m.text = state.finished && message.isEmpty ? (state == .done ? "Đã làm xong." : "Không làm được.") : message
            m.failed = state == .error || state == .rejected
        }
        if changed {
            // Tầng Đỏ có tiếng riêng để biết đây là việc phải tự làm.
            sounds.play(runs.first { $0.id == id }?.guarded == "red" ? Cue.sfx("red_siren_calm") : Cue.command(state))
            announce(id, state)
            app.assistant.commandChanged(id, state, message)
            if state == .done { app.celebrate() }
        }
    }

    /// Báo ra màn hình khóa khi lệnh xong hoặc cần người dùng, chỉ khi app đang ẩn.
    private func announce(_ id: String, _ state: CommandState) {
        guard app.settings.notify, let run = runs.first(where: { $0.id == id }), state.finished || state == .approval || run.guarded != nil else { return }
        let c = run.card()
        let owner = app.conversations.first { $0.messages.contains { $0.commandId == id } }
        // Cùng một lệnh thì tin mới thay tin cũ.
        Notifier.post(c.title, c.line, open: owner?.id, id: id)
    }

    /// Một khung hình máy ảnh cho PC. Mạng chậm thì bỏ bớt khung thay vì dồn lại.
    func sendFrame(_ jpeg: Data) {
        guard online, !sendingFrame else { return }
        sendingFrame = true
        Task {
            await link.send("remote_camera_frame", ["jpegBase64": jpeg.base64EncodedString()])
            sendingFrame = false
        }
    }

    // MARK: Lệnh đang chạy

    private func track(_ id: String, _ state: CommandState, _ message: String, _ progress: CommandProgress) {
        guard let i = runs.firstIndex(where: { $0.id == id }), !runs[i].state.finished else { return }
        runs[i].apply(state, message, progress)
        lockScreen.show(runs[i], online: true)
        saveRuns()
        guard state.finished else { return }
        // Để thẻ "Đã xong việc" lại vài giây rồi mới cất.
        Task {
            try? await Task.sleep(for: .seconds(4))
            runs.removeAll { $0.id == id }
        }
    }

    private func saveRuns() { Disk.save("runs", runs.filter { !$0.state.finished }) }

    /// Cất Mini-Bar của một lệnh, lệnh vẫn chạy và kết quả vẫn vào cuộc trò chuyện.
    func hide(_ id: String) {
        runs.removeAll { $0.id == id }
        lockScreen.remove(id)
        saveRuns()
    }

    func control(_ id: String, _ action: RunAction) {
        guard let run = runs.first(where: { $0.id == id }), !run.pending else { return }
        guard action == .allow, app.settings.faceID else { return perform(id, action, run.ask) }
        sounds.sfx("shield_pulse")
        Task {
            // Hỏi đúng chủ máy trước khi cho phép; câu hỏi đã đổi trong lúc chờ thì thôi.
            guard await Owner.confirm("Xác nhận để cho phép việc này trên \(run.device)."), runs.first(where: { $0.id == id })?.ask == run.ask else { return }
            perform(id, action, run.ask)
        }
    }

    private func perform(_ id: String, _ action: RunAction, _ ask: String) {
        guard let i = runs.firstIndex(where: { $0.id == id }), !runs[i].pending else { return }
        runs[i].pending = true
        sounds.sfx(action == .allow ? "approve_ok" : action == .resume ? "resume" : action == .pause ? "blink" : "reject_cancel")
        Task {
            if !(await send(id, action, ask)) { notice = "Chưa gửi được, đang nối lại với PC." }
            // PC im lặng thì mở lại nút để bấm tiếp.
            try? await Task.sleep(for: .seconds(5))
            if let i = runs.firstIndex(where: { $0.id == id }) { runs[i].pending = false }
        }
    }

    private func send(_ id: String, _ action: RunAction, _ ask: String) async -> Bool {
        await link.send("cmd_control", to: "pc", ["cmdId": id, "action": action.rawValue, "ask": ask])
    }

    /// iOS đánh thức app ở nền để chạy nút này nên phải nối lại trước.
    private func controlFromLockScreen(_ id: String, _ action: RunAction, _ ask: String) async {
        let before = runs.first { $0.id == id }?.state
        for attempt in 0..<2 {
            if attempt == 1, let pairing {
                // Kết nối trông như còn sống nhưng đã chết lúc app ngủ.
                await link.connect(pairing)
                try? await Task.sleep(for: .milliseconds(300))
            }
            await link.wake()
            guard await waitOnline(seconds: 8), await send(id, action, ask) else { continue }
            // Chờ PC trả lời để thẻ trên màn hình khóa đổi theo.
            for _ in 0..<20 {
                try? await Task.sleep(for: .milliseconds(200))
                if runs.first(where: { $0.id == id })?.state != before { return await lockScreen.flush() }
            }
        }
    }

    #if DEBUG
    func demo(_ list: [LiveRun], online: Bool, latency: Int = 0, peers: [Peer] = []) {
        runs = list
        self.latency = latency
        self.peers = peers
        if online { state = .online(host: "192.168.1.42", secure: true) }
    }
    #endif

    /// Chờ lệnh có kết quả; nil nếu quá thời gian.
    func result(of cmd: String, seconds: Double) async -> Message? {
        let end = Date().addingTimeInterval(seconds)
        while Date() < end {
            if let m = app.current.messages.first(where: { $0.commandId == cmd }), m.commandState?.finished == true { return m }
            try? await Task.sleep(for: .milliseconds(200))
        }
        return nil
    }

    private func runCommand(_ id: String, _ prompt: String, _ from: String?, _ name: String, local: Bool) {
        func reply(_ s: CommandState, _ text: String) {
            guard !id.isEmpty else { return }
            Task { await link.send("cmd_status", to: from, ["cmdId": id, "state": s.rawValue, "message": String(text.prefix(4000))]) }
        }
        guard app.settings.acceptCommands else { return reply(.rejected, "iPhone đang tắt nhận lệnh từ máy khác.") }
        guard !prompt.isEmpty else { return reply(.rejected, "Lệnh trống.") }
        if local {
            // Việc nhờ máy khác thì không nhận từ xa, nếu không hai máy sẽ gọi qua gọi lại. Máy ra lệnh đã hỏi lại người dùng rồi nên không hỏi nữa.
            guard let m = app.local.actions?.match(prompt), !m.lan || m.op == "here" else { return reply(.rejected, "Máy này không có lệnh đó trong bộ lệnh tại máy.") }
            notice = "\(name): \(m.name)"
            Task {
                let r = await app.local.run(m)
                reply(r.ok ? .done : .error, r.text)
            }
            return
        }
        reply(.running, "")
        notice = "\(name) ra lệnh: \(prompt)"
        Task {
            let r = await app.assistant.perform(prompt, allowRemote: false) { reply(.approval, $0.text) }
            reply(r.ok ? .done : .error, r.text)
        }
    }

    /// Gói MCP cho PC; false nếu PC chưa nối hoặc là bản chưa có MCP.
    func sendMcp(_ type: String, _ payload: JSONObject) async -> Bool {
        guard peers.contains(where: { $0.id == "pc" && $0.caps.contains("mcp") }) else { return false }
        return await link.send(type, to: "pc", payload)
    }

    /// Dừng mọi lệnh iPhone đã giao. Có thể được gọi lúc iOS vừa đánh thức app nên chờ nối lại trước. False nếu chưa gửi được.
    func stopRuns() async -> Bool {
        let live = runs.filter { !$0.state.finished }
        if live.isEmpty { return true }
        await link.wake()
        guard await waitOnline(seconds: 8) else { return false }
        var ok = true
        for r in live { ok = await send(r.id, .stop, r.ask) && ok }
        return ok
    }

    // MARK: Clipboard và key

    func sendClipboard() {
        guard let text = UIPasteboard.general.string, !text.isEmpty else { notice = "Bộ nhớ tạm đang trống."; return }
        Task {
            let ok = await share(clipboard: String(text.prefix(100_000)))
            notice = ok ? "Đã gửi nội dung vừa sao chép sang các máy khác." : "Chưa kết nối với PC."
        }
    }

    /// `to` để trống là gửi cho mọi máy.
    func share(clipboard text: String, to: String? = nil) async -> Bool {
        await link.send("clipboard_sync", to: to, ["text": text, "timestamp": Int(Date().timeIntervalSince1970 * 1000), "source": "ios"])
    }

    var askingKeys: Bool { keyAsked != nil }

    func fetchKeys(from id: String) {
        guard secure else { keyNote = "Kết nối này chưa mã hóa nên không chuyển key. Hãy cập nhật GlassAgent trên PC rồi nối lại."; return }
        keyAsked = id
        keyNote = "Đang lấy key từ \(name(of: id))…"
        Task {
            await link.send("key_sync_request", to: id, ["from": "ios"])
            try? await Task.sleep(for: .seconds(15))
            if keyAsked == id { keyAsked = nil; keyNote = "\(name(of: id)) không trả lời. Hãy cập nhật app trên máy đó." }
        }
    }

    private func answerKeys(_ from: String?) {
        let payload: JSONObject = secure && app.settings.shareKeys ? KeySync.payload(app.keys, bug: app.bugs.account)
            : ["source": "ios", "refused": true, "message": secure ? "iPhone đang tắt chia sẻ API key." : "Kết nối của iPhone chưa mã hóa."]
        Task { await link.send("key_sync", to: from, payload) }
        if secure && app.settings.shareKeys { notice = "\(from.map(name(of:)) ?? "PC") vừa lấy API key từ iPhone." }
    }

    // MARK: Ảnh, video

    private func edit(_ id: String, _ change: (inout Transfer) -> Void) {
        if let i = transfers.firstIndex(where: { $0.id == id }) { change(&transfers[i]) }
        Awake.set(.files, transfers.contains(where: \.active))
    }

    private func add(_ t: Transfer) {
        transfers.insert(t, at: 0)
        while transfers.count > 600, let i = transfers.lastIndex(where: { !$0.active }) { transfers.remove(at: i) }
    }

    func clearFinished() { transfers.removeAll { !$0.active } }

    func cancel(_ id: String, tellPC: Bool = true) {
        jobs.removeValue(forKey: id)?.cancel()
        guard transfers.first(where: { $0.id == id })?.active == true else { return }
        edit(id) { $0.state = .canceled }
        if tellPC { Task { await fileLink()?.status(id, "canceled") } }
    }

    func cancelAll() { transfers.filter(\.active).forEach { cancel($0.id) } }

    private func fileLink() async -> FileLink? {
        guard let base = await link.baseURL, let p = await link.pairing else { return nil }
        return FileLink(base: base, token: p.token, deviceId: await link.deviceId, fingerprint: p.secure ? p.fp : nil)
    }

    /// Mỗi chiều chạy lần lượt từng tệp; hai chiều chạy song song.
    private func enqueue(_ id: String, after tail: Task<Void, Never>?, _ work: @escaping @MainActor () async throws -> Void) -> Task<Void, Never> {
        let t = Task {
            await tail?.value
            guard !Task.isCancelled else { return }
            edit(id) { $0.state = .running }
            do {
                try await work()
            } catch {
                if !Task.isCancelled { edit(id) { $0.state = .failed(friendly(error)) } }
            }
            jobs[id] = nil
        }
        jobs[id] = t
        return t
    }

    func send(_ items: [PhotosPickerItem], to target: String) {
        for item in items.prefix(Self.maxFiles) {
            send(to: target) {
                guard let file = try await item.loadTransferable(type: PickedFile.self) else { throw ApiError(code: 0, detail: "Không đọc được tệp này.") }
                return file
            }
        }
    }

    func send(_ file: PickedFile, to target: String) { send(to: target) { file } }

    private func send(to target: String, _ load: @escaping () async throws -> PickedFile) {
        let id = UUID().uuidString
        add(Transfer(id: id, sending: true, name: "Đang đọc…", peer: name(of: target)))
        sendTail = enqueue(id, after: sendTail) { [self] in
            let file = try await load()
            defer { file.delete() }
            let size = Int64((try? file.url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
            edit(id) { $0.name = file.url.lastPathComponent; $0.size = size }
            guard let http = await fileLink() else { throw ApiError(code: 0, detail: "Chưa kết nối với PC.") }
            try await http.upload(file.url, id: id, name: file.url.lastPathComponent, to: [target], progress: progress(id))
            // Gửi sang máy khác thì PC báo lại khi máy đó nhận xong.
            edit(id) { t in
                t.moved = size
                if t.state == .running { t.state = target == "pc" ? .done : .relaying }
            }
        }
    }

    private func progress(_ id: String) -> FileLink.Progress {
        let gate = Throttle()
        return { n in if gate.pass() { Task { @MainActor in self.edit(id) { $0.moved = max($0.moved, n) } } } }
    }

    private func receive(_ f: FilePush) {
        guard !transfers.contains(where: { $0.id == f.id }) else { return }
        guard app.settings.receiveFiles else {
            Task { await fileLink()?.status(f.id, "error", message: "iPhone đang tắt nhận ảnh, video.") }
            return
        }
        add(Transfer(id: f.id, sending: false, name: f.name, size: f.size, peer: f.from))
        Task { await fileLink()?.status(f.id, "waiting") }
        receiveTail = enqueue(f.id, after: receiveTail) { [self] in
            // Tên thư mục là id do PC đặt nên chỉ giữ ký tự an toàn.
            let dir = URL.temporaryDirectory.appending(path: "nhan-" + f.id.filter { $0.isLetter || $0.isNumber || $0 == "-" || $0 == "_" })
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            defer { try? FileManager.default.removeItem(at: dir) }
            let name = f.name.components(separatedBy: CharacterSet(charactersIn: "/\\:")).last ?? "tep"
            let file = dir.appending(path: name.isEmpty || name.hasPrefix(".") ? "tep" + name : name)
            do {
                guard let http = await fileLink() else { throw ApiError(code: 0, detail: "Mất kết nối với PC.") }
                try await http.download(id: f.id, size: f.size, to: file, progress: progress(f.id))
                try await save(file, video: f.mime.hasPrefix("video/"))
                await http.status(f.id, "done")
                edit(f.id) { $0.moved = f.size; $0.state = .done }
            } catch {
                if !Task.isCancelled { await fileLink()?.status(f.id, "error", message: friendly(error)) }
                throw error
            }
        }
    }

    /// Lưu vào thư viện Ảnh. Thư viện không nhận định dạng (mkv, avi…) hoặc chưa cấp quyền thì lưu vào ứng dụng Tệp.
    private func save(_ file: URL, video: Bool) async throws {
        if await PHPhotoLibrary.requestAuthorization(for: .addOnly) == .authorized {
            do {
                try await PHPhotoLibrary.shared().performChanges {
                    _ = video ? PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: file)
                        : PHAssetChangeRequest.creationRequestForAssetFromImage(atFileURL: file)
                }
                return
            } catch {}
        }
        let base = file.deletingPathExtension().lastPathComponent, ext = file.pathExtension
        var to = URL.documentsDirectory.appending(path: file.lastPathComponent)
        var n = 1
        while FileManager.default.fileExists(atPath: to.path) {
            to = URL.documentsDirectory.appending(path: "\(base) (\(n)).\(ext)")
            n += 1
        }
        try FileManager.default.moveItem(at: file, to: to)
        notice = "Đã lưu \(to.lastPathComponent) vào ứng dụng Tệp, mục GlassAgent."
    }
}

/// Chỉ cập nhật tiến độ vài lần mỗi giây.
private final class Throttle: @unchecked Sendable {
    private let lock = NSLock()
    private var last = Date.distantPast
    func pass() -> Bool {
        lock.withLock {
            guard Date().timeIntervalSince(last) > 0.25 else { return false }
            last = Date()
            return true
        }
    }
}
