import GlassCore
import Observation
import SwiftUI

enum Mode: String, Codable, CaseIterable, Identifiable {
    case chat, agent, device
    var id: String { rawValue }

    var label: String { ["chat": "Chat", "agent": "Agent", "device": "Máy tính"][rawValue]! }
    var hint: String {
        ["chat": "Trò chuyện, tìm kiếm, đọc ảnh", "agent": "Điều phối chia việc cho Sub-Agent", "device": "Ra lệnh cho PC hoặc Android"][rawValue]!
    }
    var icon: String { ["chat": "bubble.left", "agent": "point.3.connected.trianglepath.dotted", "device": "desktopcomputer"][rawValue]! }
    var color: Color { [Mode.chat: .orange, .agent: .cyan, .device: .green][self]! }
}

struct Message: Codable, Identifiable, Equatable {
    struct Part: Codable, Equatable, Identifiable {
        let id: Int
        let title: String
        var by = ""
        var state = "running"
        var note = ""
    }

    var id = UUID()
    var fromUser: Bool
    var text: String
    var thinking: String?
    var sources: [String] = []
    /// Hãng, model và vai của key đã trả lời.
    var by = ""
    var failed = false
    var imageCount = 0
    var parts: [Part] = []
    /// Lệnh gửi sang máy khác.
    var commandId: String?
    var commandState: CommandState?
    var device = ""
}

struct Conversation: Codable, Identifiable, Equatable {
    var id = UUID()
    var mode: Mode
    var updated = Date()
    var messages: [Message] = []

    var title: String { messages.first { $0.fromUser }.map { String($0.text.prefix(60)) } ?? "Cuộc trò chuyện mới" }
}

struct Settings: Codable, Equatable {
    var userName = "Quýt"
    var theme = Theme.white
    /// Màu giao diện. Bản trước Lumi chưa có mục này.
    var look = Look.light
    var chatModel = "gemini-4-hydrogen"
    var agentModel = "gemini-4-hydrogen"
    var web = false
    var think = false
    var roleMode = false
    var coordinator = ""
    var autoRotate = true
    var coordinatorRpm = 0
    var reserveRpm = 0
    var slots = Array(repeating: SubAgentSlot(), count: KeyConfig.slotCount)
    var speakReplies = false
    var soundOn = true
    var soundTimbre = "glass"
    /// Âm lượng hiệu ứng và nhạc theo tác vụ, 0...100.
    var soundVolume = 75.0
    var musicVolume = 62.0
    var introOnOpen = true
    var tourDone = false
    var lastIntro = ""
    var acceptCommands = true
    var shareKeys = true
    var receiveFiles = true
    var target = "pc"
    var deviceKey = UUID().uuidString
}

@MainActor
@Observable
final class AppModel {
    static let shared = AppModel()

    var settings: Settings { didSet { if settings != oldValue { Disk.save("settings", settings); pushConfig() } } }
    private(set) var keys: [String: [String]]
    private(set) var health: [String: KeyHealth] = [:]
    /// Model trò chuyện mà key của từng hãng gọi được (sau khi kiểm tra key).
    private(set) var liveModels: [String: [String]]
    var conversations: [Conversation] { didSet { saveSoon() } }
    var current: Conversation
    var draft = ""
    /// Ảnh JPEG chờ gửi kèm.
    var pendingImages: [Data] = []
    private(set) var busy = false
    /// Lumi cười 3 giây sau khi làm xong việc.
    private(set) var justDone = false
    var showAssistant = false
    /// Đoạn mở đầu đang chiếu; nil khi không chiếu.
    private(set) var intro: LumiScript.Intro?
    private(set) var touring = false

    @ObservationIgnored let gateway = LlmGateway()
    @ObservationIgnored private(set) lazy var link = LinkModel(app: self)
    @ObservationIgnored private(set) lazy var assistant = AssistantModel(app: self)
    @ObservationIgnored private var job: Task<Void, Never>?
    @ObservationIgnored private var saving: Task<Void, Never>?
    @ObservationIgnored private var cheer: Task<Void, Never>?
    @ObservationIgnored private var focus: Task<Void, Never>?

    private init() {
        var loaded = Disk.load("settings", over: Settings())
        if !Disk.has("settings", key: "look") {
            // Lần đầu lên giao diện Lumi: nền trắng, không tự đọc câu trả lời. Sau đó giữ đúng lựa chọn của người dùng.
            loaded.theme = .white
            loaded.speakReplies = false
        }
        settings = loaded
        keys = Keychain.load("keys", as: [String: [String]].self) ?? [:]
        liveModels = Disk.load("models", as: [String: [String]].self) ?? [:]
        let saved = Disk.load("conversations", as: [Conversation].self) ?? []
        conversations = saved
        current = Conversation(mode: .chat)
        Disk.save("settings", settings) // giữ deviceKey cố định từ lần mở đầu tiên
        pushConfig()
        Task { [gateway] in
            await gateway.observeHealth { h in Task { @MainActor in AppModel.shared.health = h } }
        }
    }

    // MARK: Mở đầu và hướng dẫn

    /// Gọi đúng một lần khi app được mở mới hoàn toàn.
    func welcome() {
        #if DEBUG
        if let demo = Demo.name {
            if demo == "intro" { intro = Welcome.intros.first { $0.id == "cinematic" } }
            touring = demo.hasPrefix("tour")
            return
        }
        #endif
        if settings.introOnOpen, !UIAccessibility.isReduceMotionEnabled, let next = LumiScript.pick(Welcome.intros, last: settings.lastIntro) {
            settings.lastIntro = next.id
            intro = next
        } else {
            sounds.sfx("boot")
            touring = !settings.tourDone && !Welcome.steps.isEmpty
        }
    }

    func closeIntro() {
        #if DEBUG
        if Demo.name == "intro" { return } // đứng lại ở hình cuối để kịp chụp
        #endif
        intro = nil
        touring = !settings.tourDone && !Welcome.steps.isEmpty
    }

    func closeTour() {
        touring = false
        settings.tourDone = true
    }

    func replayTour() {
        start(current.mode == .device ? .chat : current.mode)
        touring = !Welcome.steps.isEmpty
    }

    /// Có việc chạy hoặc mở trợ lý thì nhường chỗ ngay.
    func skipWelcome() {
        guard intro != nil || touring else { return }
        sounds.stopMusic()
        intro = nil
        touring = false
    }

    // MARK: Key API

    var config: KeyConfig {
        KeyConfig(
            keys: keys, roleMode: settings.roleMode, coordinatorRef: settings.coordinator, autoRotate: settings.autoRotate,
            coordinatorRpm: settings.coordinatorRpm, reserveRpm: settings.reserveRpm, subAgents: settings.slots
        )
    }

    private func pushConfig() {
        let c = config
        Task { [gateway] in await gateway.update(config: c) }
    }

    private func saveKeys() {
        Keychain.save("keys", keys)
        // Chế độ Key API cần một key Điều phối còn tồn tại.
        if !config.allKeys.contains(where: { $0.ref == settings.coordinator }) { settings.coordinator = config.allKeys.first?.ref ?? "" }
        pushConfig()
    }

    /// Trả về false khi key rỗng hoặc đã có.
    @discardableResult
    func addKey(_ raw: String, provider: String) -> Bool {
        let k = Providers.clean(key: raw)
        guard !k.isEmpty, !(keys[provider] ?? []).contains(k) else { return false }
        keys[provider, default: []].append(k)
        saveKeys()
        return true
    }

    func removeKey(_ key: KeyRef) {
        keys[key.provider]?.removeAll { $0 == key.key }
        saveKeys()
    }

    func testKey(_ key: KeyRef) async -> KeyTestResult {
        let r = await gateway.test(key)
        if r.ok {
            liveModels[key.provider] = r.models
            Disk.save("models", liveModels)
        }
        return r
    }

    func models(_ provider: String) -> [String] {
        let builtIn = Providers.models(provider).map(\.id)
        guard let live = liveModels[provider], !live.isEmpty else { return builtIn }
        return builtIn.filter(live.contains) + live.filter { !builtIn.contains($0) }
    }

    // MARK: Cuộc trò chuyện

    private func saveSoon() {
        saving?.cancel()
        saving = Task { [weak self] in
            try? await Task.sleep(for: .seconds(1))
            if !Task.isCancelled { self?.saveNow() }
        }
    }

    func saveNow() { Disk.save("conversations", conversations) }

    func start(_ mode: Mode) {
        stop()
        current = Conversation(mode: mode)
        pendingImages = []
    }

    func open(_ c: Conversation) {
        stop()
        current = c
    }

    func delete(_ c: Conversation) {
        conversations.removeAll { $0.id == c.id }
        if current.id == c.id { current = Conversation(mode: c.mode) }
    }

    /// Sửa một cuộc trò chuyện, dù người dùng đã chuyển sang cuộc khác.
    func edit(_ id: UUID, _ change: (inout Conversation) -> Void) {
        var c = current.id == id ? current : conversations.first { $0.id == id }
        guard c != nil else { return }
        change(&c!)
        c!.updated = Date()
        if current.id == id { current = c! }
        conversations.removeAll { $0.id == id }
        conversations.insert(c!, at: 0)
        if conversations.count > 200 { conversations.removeLast(conversations.count - 200) }
    }

    func editMessage(command id: String, _ change: (inout Message) -> Void) {
        let owner = ([current] + conversations).first { $0.messages.contains { $0.commandId == id } }
        guard let owner else { return }
        edit(owner.id) { c in
            if let i = c.messages.firstIndex(where: { $0.commandId == id }) { change(&c.messages[i]) }
        }
    }

    func stop() {
        job?.cancel()
        job = nil
        focus?.cancel()
        busy = false
    }

    static let chatSystem = "Bạn là Lumi, trợ lý AI của app GlassAgent, trả lời bằng tiếng Việt, ngắn gọn, rõ ràng, thân thiện. Không dùng emoji."

    static func turns(_ messages: [Message]) -> [ChatTurn] {
        messages.filter { !$0.failed && !$0.text.isEmpty }.suffix(12).map { ChatTurn($0.fromUser ? .user : .assistant, $0.text) }
    }

    func send() {
        let text = draft.trimmed
        guard !busy, !(text.isEmpty && pendingImages.isEmpty) else { return }
        draft = ""
        if current.mode == .device {
            link.command(text, to: settings.target)
            return
        }
        let id = current.id, mode = current.mode, images = pendingImages
        pendingImages = []
        let question = text.isEmpty ? "Mô tả giúp tôi ảnh này" : text
        var turns = Self.turns(current.messages)
        turns.append(ChatTurn(.user, question, images: images.map { $0.base64EncodedString() }))
        edit(id) { $0.messages.append(Message(fromUser: true, text: question, imageCount: images.count)) }
        let s = settings
        busy = true
        let began = Date()
        sounds.sfx("step")
        if mode == .agent {
            sounds.track("cyber")
        } else {
            // Nghĩ lâu thì có một đoạn nhạc tập trung.
            focus = Task {
                try? await Task.sleep(for: .seconds(6))
                if !Task.isCancelled { sounds.track("focus") }
            }
        }
        let answerId = UUID()
        job = Task {
            var answer = Message(id: answerId, fromUser: false, text: "")
            do {
                let r: Reply
                if mode == .agent {
                    r = try await Orchestrator(gateway: gateway).run(preferred: s.agentModel, turns: turns, web: s.web, think: s.think) { tasks in
                        Task { @MainActor in self.showParts(tasks, in: id, message: answerId) }
                    }
                } else {
                    r = try await gateway.complete(preferred: s.chatModel, ChatRequest(turns: turns, system: Self.chatSystem, web: s.web, think: s.think))
                }
                answer.text = r.text
                answer.thinking = r.thinking
                answer.sources = r.sources
                answer.by = [Providers.label(r.provider), r.model, r.role == KeyRouter.plain ? "" : r.role].filter { !$0.isEmpty }.joined(separator: " · ")
            } catch is CancellationError {
                answer.text = "Đã dừng."
                answer.failed = true
            } catch {
                answer.text = friendly(error)
                answer.failed = true
            }
            edit(id) { c in
                if let i = c.messages.firstIndex(where: { $0.id == answerId }) {
                    answer.parts = c.messages[i].parts
                    c.messages[i] = answer
                } else {
                    c.messages.append(answer)
                }
            }
            if !Task.isCancelled {
                busy = false
                focus?.cancel()
                sounds.stopMusic()
                if answer.failed { sounds.sfx("confused_tilt") } else { sounds.play(Cue.finished(after: mode == .agent ? Date().timeIntervalSince(began) : 0)) }
                if !answer.failed { celebrate() }
            }
        }
    }

    func celebrate() {
        cheer?.cancel()
        justDone = true
        cheer = Task { [weak self] in
            try? await Task.sleep(for: .seconds(3))
            if !Task.isCancelled { self?.justDone = false }
        }
    }

    /// Nét mặt của Lumi theo việc đang làm; nil khi rảnh.
    var lumiMood: LumiMood? {
        if busy { return .think }
        if let s = current.messages.last?.commandState, !s.finished, link.online { return s == .approval ? .ask : .think }
        return justDone ? .done : nil
    }

    private func showParts(_ tasks: [SubTask], in id: UUID, message: UUID) {
        let parts = tasks.map { t in
            var p = Message.Part(id: t.id, title: t.title, by: t.by)
            switch t.state {
            case .running: p.state = "running"
            case .done: p.state = "done"
            case .failed(let m): p.state = "failed"; p.note = m
            }
            return p
        }
        edit(id) { c in
            if let i = c.messages.firstIndex(where: { $0.id == message }) {
                c.messages[i].parts = parts
            } else {
                c.messages.append(Message(id: message, fromUser: false, text: "", parts: parts))
            }
        }
    }
}
