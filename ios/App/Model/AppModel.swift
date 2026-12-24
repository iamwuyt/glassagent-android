import GlassCore
import Observation
import SwiftUI

enum Mode: String, Codable, CaseIterable, Identifiable {
    case chat, image, agent, code, device
    var id: String { rawValue }

    var label: String {
        switch self {
        case .chat: return "Chat"
        case .image: return "Tạo ảnh"
        case .agent: return "Agent"
        case .code: return "Code Web"
        case .device: return "Máy tính"
        }
    }

    var hint: String {
        switch self {
        case .chat: return "Trò chuyện, tìm kiếm, đọc ảnh và tệp"
        case .image: return "Vẽ ảnh từ lời mô tả"
        case .agent: return "Điều phối chia việc cho Sub-Agent"
        case .code: return "Viết trang web và xem thử ngay"
        case .device: return "Ra lệnh cho PC hoặc Android"
        }
    }

    var icon: String {
        switch self {
        case .chat: return "bubble.left"
        case .image: return "photo.artframe"
        case .agent: return "point.3.connected.trianglepath.dotted"
        case .code: return "chevron.left.forwardslash.chevron.right"
        case .device: return "desktopcomputer"
        }
    }

    var color: Color {
        switch self {
        case .chat: return .orange
        case .image: return .pink
        case .agent: return .cyan
        case .code: return .indigo
        case .device: return .green
        }
    }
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
    /// Tên và chữ của các tệp gửi kèm. Để trống được vì các cuộc đã lưu từ bản cũ không có.
    var files: [String]?
    var fileText: String?
    var parts: [Part] = []
    /// Lệnh gửi sang máy khác.
    var commandId: String?
    var commandState: CommandState?
    var device = ""
    /// Lúc gửi lệnh; các lệnh đã lưu từ bản cũ không có.
    var at: Date?
    /// Tên tệp ảnh Lumi đã vẽ, nằm trong `Pictures`.
    var image: String?
    /// Tầng an toàn của việc làm ngay trên iPhone ("green", "orange"), để hiện trong Nhật ký.
    var tier: String?
}

struct Conversation: Codable, Identifiable, Equatable {
    var id = UUID()
    var mode: Mode
    var updated = Date()
    var messages: [Message] = []
    /// Để trống được vì các cuộc đã lưu từ bản cũ không có mục này.
    var pinned: Bool?
    /// Trang web đang viết trong chế độ Code Web.
    var html: String?

    var title: String { messages.first { $0.fromUser }.map { String($0.text.prefix(60)) } ?? "Cuộc trò chuyện mới" }
}

/// Lỗi nguồn AI đang chờ người dùng xử lý và cách hỏi lại câu đang dở.
struct PendingProblem {
    let problem: AiProblem
    /// Lúc tự thử lại khi mất mạng.
    var autoAt: Date?
    let retry: @MainActor () -> Void
}

/// Một câu hỏi đủ thông tin để hỏi lại khi lỗi.
private struct Question {
    let mode: Mode
    var turns: [ChatTurn]
    /// Chỉ dùng khi tạo ảnh.
    var prompt = ""
    var ratio = ""
    var style = ""
    var reference: Data?
}

struct Settings: Codable, Equatable {
    var userName = "Quýt"
    var theme = Theme.white
    var wallpaperAuto = WallpaperAuto.off
    var lumiEyes = LumiEyes.auto
    /// Màu giao diện. Bản trước Lumi chưa có mục này.
    var look = Look.light
    var chatModel = "gemini-auto"
    var agentModel = "gemini-auto"
    /// Bản trước 24/12/2026 tự đặt gemini-4-hydrogen và chưa có mục này.
    var autoModels = true
    var imageModel = ImageMaker.models[0]
    var imageRatio = ImageMaker.ratios[0].0
    var imageStyle = ImageMaker.styles[0]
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
    var miniBar = MiniBarMode.full
    var tourDone = false
    /// Số lần đã hiện lời nhắc giữ ↑ để nói.
    var holdHints = 0
    var lastIntro = ""
    var acceptCommands = true
    /// Chữ vừa sao chép trên máy khác vào thẳng bộ nhớ tạm của iPhone.
    var takeClipboard = true
    var shareKeys = true
    var receiveFiles = true
    /// Báo khi việc xong hoặc cần duyệt trong lúc app đang ẩn.
    var notify = true
    /// Hỏi Face ID trước khi cho phép một việc trên PC.
    var faceID = true
    var target = "pc"
    var deviceKey = UUID().uuidString
    /// Địa chỉ và số ưu tiên dùng cho lệnh tại máy, chỉ nằm trên iPhone này.
    var homeAddress = ""
    var workAddress = ""
    var favoritePhone = ""
    /// Ứng dụng mở khi nói "bắt đầu ngày mới".
    var workApp = ""
    /// Ghi chú đang ghim dưới Mini-Bar.
    var miniNote = ""
    /// Kéo giao diện xuống nửa dưới màn hình.
    var oneHand = false
    /// Rung thật nhẹ.
    var softTouch = false
    /// Mắt Lumi nhìn theo ngón tay.
    var lumiGaze = true
    /// Lumi chuyển động thưa hơn khi pin yếu.
    var lumiEase = false
    /// Hỏi Face ID mỗi lần mở app.
    var appLock = false
    /// Lúc nào thì Lumi hỏi lại trước khi chạy lệnh nhanh.
    var localConfirm = LocalGuess.Mode.auto
    /// Tên các phím tắt người dùng đã tạo xong.
    var shortcuts: [String] = []
}

@MainActor
@Observable
final class AppModel {
    static let shared = AppModel()

    var settings: Settings {
        didSet {
            guard settings != oldValue else { return }
            LumiDrawing.eyes = settings.lumiEyes
            Disk.save("settings", settings)
            pushConfig()
        }
    }
    /// Các câu Lumi đã học từ thẻ hỏi lại, chỉ nằm trong máy này.
    var habits: PersonalHabits { didSet { if habits != oldValue { Disk.save("habits", habits) } } }
    private(set) var keys: [String: [String]]
    private(set) var health: [String: KeyHealth] = [:]
    /// Model trò chuyện mà key của từng hãng gọi được (sau khi kiểm tra key).
    private(set) var liveModels: [String: [String]]
    var conversations: [Conversation] { didSet { saveSoon() } }
    var current: Conversation
    var draft = ""
    /// Ảnh JPEG chờ gửi kèm.
    var pendingImages: [Data] = []
    /// Tài liệu đã đọc xong, chờ gửi kèm.
    var pendingFiles: [Attached] = []
    /// Các cuộc đang chờ AI trả lời; nhiều cuộc chạy cùng lúc được.
    private(set) var busyIds: Set<UUID> = []
    /// Cuộc đang mở có đang chờ AI trả lời không.
    var busy: Bool { busyIds.contains(current.id) }
    private(set) var problems: [UUID: PendingProblem] = [:]
    /// Cuộc vừa xong mà chưa mở xem.
    private(set) var unseen: Set<UUID> = []
    /// Cuộc vừa bấm xóa, còn hoàn tác được trong 5 giây.
    private(set) var trash: Conversation?
    /// Lumi cười và tỏa sóng cam một lúc sau khi làm xong việc.
    private(set) var justDone = false
    var showAssistant = false
    /// Hướng dẫn tạo phím tắt đang mở.
    var guide: ShortcutGuide?
    /// Đồng hồ, nhịp thở hoặc bài tập đang che màn hình.
    var calm: CalmView?
    /// Tăng lên một là mở trang Nhật ký.
    var showLog = 0
    /// Tăng lên một là mở trang Âm thanh.
    var showSound = 0
    /// Tăng lên một là đặt con trỏ vào ô nhập.
    var typing = 0
    /// Phiên tạm: không bao giờ ghi xuống máy.
    @ObservationIgnored private var tempId: UUID?
    /// Khung giờ hiện tại, cho hình nền tự đổi.
    private(set) var slot = DaySlot(hour: Calendar.current.component(.hour, from: Date()))
    /// Đoạn mở đầu đang chiếu; nil khi không chiếu.
    private(set) var intro: LumiScript.Intro?
    private(set) var touring = false
    /// Lời nhắc "Giữ ↑ để nói": hiện ở ba lần mở app đầu tiên, hoặc tới khi đã nói thử một lần.
    private(set) var holdHint = false
    private static let holdHintOpens = 3
    /// Màn chào lúc mở app.
    enum Opening { case waiting, splash, done }
    private(set) var opening = Opening.waiting

    @ObservationIgnored let gateway = LlmGateway()
    @ObservationIgnored private(set) lazy var link = LinkModel(app: self)
    @ObservationIgnored private(set) lazy var assistant = AssistantModel(app: self)
    @ObservationIgnored private(set) lazy var local = LocalRunner(app: self)
    @ObservationIgnored private(set) lazy var bugs = BugModel(app: self)
    @ObservationIgnored private(set) lazy var talk = TalkModel(app: self)
    @ObservationIgnored private(set) lazy var mcp = McpModel(app: self)
    @ObservationIgnored private var jobs: [UUID: Task<Void, Never>] = [:]
    @ObservationIgnored private var retries: [UUID: Task<Void, Never>] = [:]
    @ObservationIgnored private var emptying: Task<Void, Never>?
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
        if !Disk.has("settings", key: "autoModels") {
            if loaded.chatModel == "gemini-4-hydrogen" { loaded.chatModel = "gemini-auto" }
            if loaded.agentModel == "gemini-4-hydrogen" { loaded.agentModel = "gemini-auto" }
        }
        settings = loaded
        habits = Disk.load("habits", as: PersonalHabits.self) ?? PersonalHabits()
        keys = Keychain.load("keys", as: [String: [String]].self) ?? [:]
        liveModels = Disk.load("models", as: [String: [String]].self) ?? [:]
        let saved = Disk.load("conversations", as: [Conversation].self) ?? []
        conversations = saved
        current = Conversation(mode: .chat)
        if !saved.isEmpty { Pictures.sweep(keep: Set(saved.flatMap { $0.messages.compactMap(\.image) })) }
        holdHint = settings.holdHints < Self.holdHintOpens
        if holdHint { settings.holdHints += 1 }
        Disk.save("settings", settings) // giữ deviceKey cố định từ lần mở đầu tiên
        LumiDrawing.eyes = settings.lumiEyes
        let used = Disk.load("quota", as: Data.self), free = liveModels["openrouter"] ?? []
        Task { [gateway] in
            await gateway.remember(used, liveFree: free) { d in Task { @MainActor in Disk.save("quota", d) } }
        }
        pushConfig()
        Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(60))
                self?.lookAtClock()
            }
        }
        Task { [gateway] in
            await gateway.observeHealth { h in Task { @MainActor in AppModel.shared.health = h } }
        }
    }

    // MARK: Hình nền

    /// Hình nền đang hiện: do người dùng chọn, hoặc tự đổi theo giờ, theo chế độ.
    var wallpaper: Theme {
        switch settings.wallpaperAuto {
        case .off: return settings.theme
        case .time: return Theme.of(slot)
        case .mode: return Theme.of(current.mode)
        }
    }

    func pickWallpaper(_ t: Theme) {
        settings.wallpaperAuto = .off
        settings.theme = t
    }

    func lookAtClock() {
        let now = DaySlot(hour: Calendar.current.component(.hour, from: Date()))
        if now != slot { slot = now }
    }

    // MARK: Mở đầu và hướng dẫn

    /// Gọi đúng một lần khi app được mở mới hoàn toàn.
    func welcome() {
        #if DEBUG
        if let demo = Demo.name {
            if demo == "intro" { intro = Welcome.intros.first { $0.id == "cinematic" } }
            opening = demo == "splash" ? .splash : .done
            touring = demo.hasPrefix("tour")
            return
        }
        #endif
        if settings.introOnOpen, !UIAccessibility.isReduceMotionEnabled, let next = LumiScript.pick(Welcome.intros, last: settings.lastIntro) {
            settings.lastIntro = next.id
            intro = next
            opening = .done
        } else {
            sounds.sfx("boot")
            opening = .splash
        }
    }

    func holdHintDone() {
        holdHint = false
        settings.holdHints = Self.holdHintOpens
    }

    /// Nền trơn cùng tông với màu giao diện: câu trả lời đặt thẳng lên nền, không cần khung để đọc được chữ.
    var plainBackdrop: Bool {
        switch settings.look {
        case .light: return wallpaper == .white
        case .dark: return wallpaper == .black
        case .liquid: return false
        }
    }

    func closeSplash() {
        #if DEBUG
        if Demo.name == "splash" { return } // đứng lại để kịp chụp
        #endif
        guard opening == .splash else { return }
        opening = .done
        touring = !settings.tourDone && !Welcome.steps.isEmpty
    }

    func closeIntro() {
        #if DEBUG
        if Demo.name == "intro" { return } // đứng lại ở hình cuối để kịp chụp
        #endif
        intro = nil
        touring = !settings.tourDone && !Welcome.steps.isEmpty
    }

    /// Màn chào, mở đầu và hướng dẫn đều đã xong.
    var settled: Bool { opening == .done && intro == nil && !touring }

    func closeTour() {
        touring = false
        settings.tourDone = true
    }

    /// Chiếu lại đoạn Lumi chào lúc mở app.
    func replayIntro() {
        touring = false
        intro = LumiScript.pick(Welcome.intros, last: settings.lastIntro)
        settings.lastIntro = intro?.id ?? ""
    }

    func replayTour() {
        start(current.mode == .device ? .chat : current.mode)
        touring = !Welcome.steps.isEmpty
    }

    /// Có việc chạy hoặc mở trợ lý thì nhường chỗ ngay.
    func skipWelcome() {
        opening = .done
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
        return builtIn.filter { ModelQuota.isAuto($0) || live.contains($0) } + live.filter { !builtIn.contains($0) }
    }

    // MARK: Cuộc trò chuyện

    private func saveSoon() {
        saving?.cancel()
        saving = Task { [weak self] in
            try? await Task.sleep(for: .seconds(1))
            if !Task.isCancelled { self?.saveNow() }
        }
    }

    /// Cuộc vừa xóa không được ghi lại, để app bị đóng ngay lúc đó thì nó cũng không quay về.
    func saveNow() { Disk.save("conversations", conversations.filter { $0.id != trash?.id && $0.id != tempId }) }

    /// Mở phiên tạm. Đang có sẵn một phiên thì phiên đó bị xóa trước.
    func startTemp() {
        dropTemp()
        start(.chat)
        tempId = current.id
    }

    /// Trả về false khi không có phiên tạm nào.
    @discardableResult
    func dropTemp() -> Bool {
        guard let id = tempId else { return false }
        tempId = nil
        erase(id)
        if current.id == id { start(.chat) }
        return true
    }

    /// Xóa hẳn một cuộc cùng ảnh của nó.
    private func erase(_ id: UUID) {
        clearProblem(id)
        unseen.remove(id)
        halt(id)
        Pictures.delete(conversations.filter { $0.id == id }.flatMap { $0.messages.compactMap(\.image) })
        conversations.removeAll { $0.id == id }
    }

    /// Xóa nhật ký chạy nhưng giữ lời đã nói. Trả về số lệnh đã xóa.
    func forgetLog() -> Int {
        func clean(_ c: inout Conversation) -> Int {
            var n = 0
            for i in c.messages.indices {
                let m = c.messages[i]
                guard m.tier != nil || m.commandState?.finished == true else { continue }
                n += 1
                c.messages[i].tier = nil
                c.messages[i].commandState = nil
                c.messages[i].commandId = nil
                c.messages[i].device = ""
            }
            return n
        }
        var all = conversations, n = 0
        for i in all.indices { n += clean(&all[i]) }
        conversations = all
        if let c = all.first(where: { $0.id == current.id }) { current = c }
        return n
    }

    /// Số lệnh đang có trong nhật ký.
    var logCount: Int { conversations.reduce(0) { $0 + $1.messages.filter { $0.tier != nil || $0.commandState?.finished == true }.count } }

    /// Việc nhanh bấm từ widget hoặc phím tắt.
    func open(link url: URL) {
        switch url.host() {
        case "assistant": showAssistant = true
        case "type":
            skipWelcome()
            showAssistant = false
            typing += 1
        case "pc":
            skipWelcome()
            showAssistant = false
            settings.target = "pc"
            start(.device)
        case "clip":
            sendClipboardToPc()
        case "shortcut": local.finished(url)
        default: break
        }
    }

    func sendClipboardToPc() {
        skipWelcome()
        Task {
            // App vừa mở thì chờ nối lại rồi mới gửi.
            _ = await link.waitOnline(seconds: 8)
            run(chip: "gửi clipboard sang máy tính")
        }
    }

    /// Việc gọi từ Trung tâm điều khiển, màn hình khóa, Phím tắt giọng nói. Trả về câu để Siri đọc.
    func quick(_ job: QuickCall.Job) async -> String {
        guard job == .stop else {
            skipWelcome()
            assistant.forPc = job == .pc
            // Khung trợ lý mở ra là tự nghe; đang mở sẵn thì nghe lại từ đầu.
            if showAssistant { assistant.listen() } else { showAssistant = true }
            return ""
        }
        let here = !busyIds.isEmpty || showAssistant, away = link.runs.contains { !$0.state.finished }
        busyIds.forEach(halt)
        showAssistant = false
        let sent = await link.stopRuns()
        sounds.sfx("reject_cancel")
        if away { return sent ? "Đã dừng." : "Chưa kết nối được với máy tính nên chưa dừng được việc ở đó." }
        return here ? "Đã dừng." : "Lumi đang rảnh, không có việc nào để dừng."
    }

    func start(_ mode: Mode) {
        current = Conversation(mode: mode)
        pendingImages = []
        pendingFiles = []
    }

    func open(_ c: Conversation) {
        // Lấy bản mới nhất, vì câu trả lời có thể vừa về trong lúc danh sách đang mở.
        current = conversations.first { $0.id == c.id } ?? c
        unseen.remove(c.id)
    }

    func togglePin(_ c: Conversation) {
        let on = c.pinned != true
        if current.id == c.id { current.pinned = on }
        if let i = conversations.firstIndex(where: { $0.id == c.id }) { conversations[i].pinned = on }
    }

    /// Danh sách để hiển thị: đang chờ người dùng lên đầu, rồi tới ghim, rồi mới nhất.
    func listed(_ search: String, _ mode: Mode?) -> [Conversation] {
        func rank(_ c: Conversation) -> Int { status(c)?.tone == .ask ? 2 : c.pinned == true ? 1 : 0 }
        return conversations
            .filter { c in c.id != trash?.id && (mode == nil || c.mode == mode) }
            .filter { c in search.isEmpty || c.messages.contains { $0.text.localizedStandardContains(search) } }
            .sorted { rank($0) != rank($1) ? rank($0) > rank($1) : $0.updated > $1.updated }
    }

    struct Status: Equatable {
        enum Tone { case ask, live, pause, bad, done }
        let text: String
        let tone: Tone

        /// Việc cần người dùng để mắt thì ghi thành chữ, còn lại chỉ hiện chấm màu.
        var needsWords: Bool { tone == .ask || tone == .bad || tone == .pause }
    }

    func status(_ c: Conversation) -> Status? {
        if busyIds.contains(c.id) { return Status(text: [.chat, .device].contains(c.mode) ? "Đang trả lời" : "Đang làm", tone: .live) }
        if let p = problems[c.id] { return Status(text: p.problem.title, tone: .bad) }
        if let m = c.messages.last, let s = m.commandState, !s.finished, link.online {
            if s == .approval { return Status(text: "Cần bạn duyệt", tone: .ask) }
            return s == .paused ? Status(text: "Đang tạm dừng", tone: .pause) : Status(text: "\(m.device) đang làm", tone: .live)
        }
        return unseen.contains(c.id) ? Status(text: "Đã xong, chưa xem", tone: .done) : nil
    }

    /// Xóa có hoàn tác: ẩn ngay, 5 giây sau mới xóa hẳn.
    func delete(_ c: Conversation) {
        emptyTrash()
        trash = c
        saveSoon()
        if current.id == c.id { current = Conversation(mode: c.mode) }
        emptying = Task { [weak self] in
            try? await Task.sleep(for: .seconds(5))
            if !Task.isCancelled { self?.emptyTrash() }
        }
    }

    func undoDelete() {
        emptying?.cancel()
        trash = nil
        saveSoon()
    }

    private func emptyTrash() {
        guard let c = trash else { return }
        undoDelete()
        erase(c.id)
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
        if conversations.count > 200 {
            Pictures.delete(conversations[200...].flatMap { $0.messages.compactMap(\.image) })
            conversations.removeLast(conversations.count - 200)
        }
    }

    func editMessage(command id: String, _ change: (inout Message) -> Void) {
        let owner = ([current] + conversations).first { $0.messages.contains { $0.commandId == id } }
        guard let owner else { return }
        edit(owner.id) { c in
            if let i = c.messages.firstIndex(where: { $0.commandId == id }) { change(&c.messages[i]) }
        }
    }

    /// Người dùng bấm Dừng ở cuộc đang mở.
    func stop() { halt(current.id) }

    private func halt(_ id: UUID) {
        jobs.removeValue(forKey: id)?.cancel()
        guard busyIds.remove(id) != nil else { return }
        quiet()
    }

    /// Không còn cuộc nào đang chạy thì tắt nhạc.
    private func quiet() {
        guard busyIds.isEmpty else { return }
        focus?.cancel()
        sounds.stopMusic()
    }

    // MARK: Lỗi nguồn AI

    private func clearProblem(_ id: UUID) {
        retries.removeValue(forKey: id)?.cancel()
        problems[id] = nil
    }

    func retry(_ id: UUID) {
        let again = problems[id]?.retry
        clearProblem(id)
        again?()
    }

    /// Để sau: cất thẻ lỗi, ghi lại một dòng để cuộc trò chuyện không bị cụt.
    func dismissProblem(_ id: UUID) {
        guard let p = problems[id] else { return }
        clearProblem(id)
        edit(id) { $0.messages.append(Message(fromUser: false, text: p.problem.title + ". Bạn gửi lại tin nhắn khi sẵn sàng.", failed: true)) }
    }

    #if DEBUG
    /// Đặt sẵn trạng thái để chụp ảnh kiểm tra.
    func demo(problem: PendingProblem? = nil, busy: Set<UUID> = [], unseen: Set<UUID> = [], trash: Conversation? = nil) {
        problems = problem.map { [current.id: $0] } ?? [:]
        busyIds = busy
        self.unseen = unseen
        self.trash = trash
    }

    func demo(keys: [String: [String]]) { self.keys = keys }
    #endif

    static var chatSystem: String { ContextPacker.chatSystem() }

    static func turns(_ messages: [Message]) -> [ChatTurn] {
        messages.filter { !$0.failed && !$0.text.isEmpty }.suffix(40).map { ChatTurn($0.fromUser ? .user : .assistant, $0.text + ($0.fileText ?? "")) }
    }

    /// Đọc các tệp vừa chọn. Tệp là ảnh thì vào chung với ảnh đính kèm.
    func attach(_ urls: [URL]) {
        Task {
            for url in urls {
                do { add(try await AttachReader.read(url)) } catch {
                    sounds.sfx("confused_tilt")
                    link.notice = error.localizedDescription
                }
            }
        }
    }

    private func add(_ f: Attached) {
        if f.text.isEmpty, f.images.count == 1, !f.name.lowercased().hasSuffix(".pdf") { pendingImages += f.images } else { pendingFiles.append(f) }
        sounds.sfx("file_drop")
    }

    /// Ảnh hoặc tệp từ nút Chia sẻ hay Phím tắt: mở cuộc trò chuyện mới, chờ người dùng gõ câu hỏi.
    func receive(shared url: URL) {
        skipWelcome()
        showAssistant = false
        if current.mode != .chat || !current.messages.isEmpty { start(.chat) }
        attach([url])
    }

    func receive(shared name: String, _ data: Data) throws {
        let f = try AttachReader.read(name, data)
        skipWelcome()
        showAssistant = false
        if current.mode != .chat || !current.messages.isEmpty { start(.chat) }
        add(f)
    }

    func send() {
        let text = draft.trimmed
        guard !busy, !(text.isEmpty && pendingImages.isEmpty && pendingFiles.isEmpty) else { return }
        draft = ""
        if current.mode == .device {
            link.command(text, to: settings.target)
            return
        }
        let id = current.id, mode = current.mode, images = pendingImages, files = mode == .image ? [] : pendingFiles
        pendingImages = []
        pendingFiles = []
        let blank = mode == .image ? "Vẽ lại ảnh này đẹp hơn" : files.isEmpty ? "Mô tả giúp tôi ảnh này" : "Tóm tắt giúp tôi tệp này"
        let fileText = files.filter { !$0.text.isEmpty }.map { DocText.block($0.name, $0.text) }.joined()
        let question = text.isEmpty ? blank : text
        var turns = Self.turns(current.messages)
        turns.append(ChatTurn(.user, question + fileText, images: (images + files.flatMap(\.images)).map { $0.base64EncodedString() }))
        var q = Question(mode: mode, turns: turns)
        if mode == .image {
            q.prompt = question
            q.ratio = settings.imageRatio
            q.style = settings.imageStyle
            q.reference = images.first
        }
        var asked = Message(fromUser: true, text: question, imageCount: images.count)
        if !files.isEmpty {
            asked.files = files.map(\.name)
            asked.fileText = fileText
        }
        edit(id) { $0.messages.append(asked) }
        clearProblem(id)
        let toAi: @MainActor () -> Void = { [self] in
            if mode == .agent { Notifier.ask() }
            ask(id, q, answerId: UUID(), attempt: 0)
        }
        if mode == .chat || mode == .agent, images.isEmpty, files.isEmpty, let g = VoiceRouter.instant(question, local.actions, near: local.guesses, habits: habits) {
            quick(g, question, in: id, toAi)
            return
        }
        toAi()
    }

    /// Các lệnh gần đây, mới nhất trước, để xuất ra tệp. Không gồm nội dung trò chuyện với AI.
    var logLines: [[String: String]] {
        let day = ISO8601DateFormatter()
        let all = conversations.flatMap { c in
            c.messages.indices.compactMap { i -> (Date, [String: String])? in
                let m = c.messages[i], at = m.at ?? c.updated
                guard m.tier != nil || m.commandState != nil else { return nil }
                let state = m.commandState?.rawValue ?? (m.failed ? "error" : "done")
                return (at, ["at": day.string(from: at), "device": m.device, "say": i > 0 ? c.messages[i - 1].text : "", "reply": m.text, "state": state, "tier": m.tier ?? ""])
            }
        }
        return all.sorted { $0.0 > $1.0 }.prefix(200).map(\.1)
    }

    /// Lumi hỏi lại nếu câu dễ nhầm, rồi làm ngay trên iPhone hoặc nhờ AI.
    private func quick(_ g: LocalGuess, _ said: String, in id: UUID, _ toAi: @escaping @MainActor () -> Void) {
        Task {
            switch await local.decide(g, said, learns: id != tempId) {
            case .run(let m): await runLocal(m, in: id)
            case .stop(let r): add(r, g.best, in: id)
            case .ai: toAi()
            }
        }
    }

    /// Làm ngay trên iPhone, không gọi AI.
    private func runLocal(_ m: LocalMatch, in id: UUID) async {
        let r = await local.run(m)
        add(r, m, in: id)
        sounds.sfx(r.ok ? "done" : "confused_tilt")
        if r.ok, id == current.id { celebrate() }
    }

    private func add(_ r: LocalRunner.Reply, _ m: LocalMatch, in id: UUID) {
        edit(id) { $0.messages.append(Message(fromUser: false, text: r.text, by: LocalActions.label, failed: !r.ok, device: "iPhone này", at: Date(), image: r.image, tier: m.tier)) }
    }

    /// Bấm một gợi ý: làm ngay, chỉ gọi AI khi người dùng chọn "Để AI xử lý" trên thẻ hỏi lại.
    func run(chip say: String) {
        guard !busy else { return }
        edit(current.id) { $0.messages.append(Message(fromUser: true, text: say)) }
        clearProblem(current.id)
        let id = current.id
        let q = Question(mode: current.mode, turns: Self.turns(current.messages))
        let toAi: @MainActor () -> Void = { [self] in ask(id, q, answerId: UUID(), attempt: 0) }
        // nil: người dùng đã chọn để AI lo câu này.
        if let g = VoiceRouter.instant(say, local.actions, habits: habits) { quick(g, say, in: id, toAi) } else { toAi() }
    }

    /// Khung trợ lý đang che thì đóng lại trước, iPhone không mở hai lớp cùng lúc được.
    func show(guide g: ShortcutGuide) {
        guard showAssistant else {
            guide = g
            return
        }
        showAssistant = false
        Task {
            try? await Task.sleep(for: .seconds(0.7))
            guide = g
        }
    }

    /// Hỏi AI cho một cuộc trò chuyện. Lỗi nguồn AI thì giữ nguyên câu hỏi để hỏi lại, mất mạng thì tự thử lại vài lần.
    private func ask(_ id: UUID, _ q: Question, answerId: UUID, attempt: Int) {
        let mode = q.mode
        busyIds.insert(id)
        let began = Date()
        sounds.sfx("step")
        if mode == .agent { sounds.track("cyber") }
        focus?.cancel()
        focus = Task {
            // Việc dài: sau đoạn nhạc mở màn, một tiếng ngân nhẹ báo Lumi vẫn đang làm. Nghĩ lâu thì có đoạn nhạc tập trung.
            guard (try? await Task.sleep(for: .seconds(mode == .agent ? 50 : 2.5))) != nil else { return }
            sounds.sfx(mode == .agent ? "agent_cruise" : "thinking_loop")
            guard mode != .agent, (try? await Task.sleep(for: .seconds(3.5))) != nil else { return }
            sounds.track("focus")
        }
        jobs[id] = Task {
            var answer = Message(id: answerId, fromUser: false, text: "")
            var trouble: Error?
            do {
                answer = try await (mode == .image ? draw(q, answerId) : reply(q, id, answerId))
            } catch is CancellationError {
                answer.text = "Đã dừng."
                answer.failed = true
            } catch {
                trouble = error
            }
            if let trouble, !Task.isCancelled {
                fail(id, q, answerId: answerId, attempt: attempt, trouble)
            } else {
                edit(id) { c in
                    if let i = c.messages.firstIndex(where: { $0.id == answerId }) {
                        answer.parts = c.messages[i].parts
                        c.messages[i] = answer
                    } else {
                        c.messages.append(answer)
                    }
                }
            }
            guard !Task.isCancelled else { return }
            jobs[id] = nil
            busyIds.remove(id)
            if id != current.id { unseen.insert(id) }
            quiet()
            if trouble != nil {
                sounds.sfx("confused_tilt")
            } else if attempt > 0 {
                sounds.sfx("sigh_relief") // vừa có mạng lại sau mấy lần thử
            } else {
                sounds.play(Cue.finished(after: mode == .agent ? Date().timeIntervalSince(began) : 0))
            }
            if trouble == nil, id == current.id { celebrate() }
            if settings.notify, let c = conversations.first(where: { $0.id == id }) {
                let title = trouble != nil ? "Lumi chưa trả lời được" : mode == .image ? "Lumi đã vẽ xong" : "Lumi đã trả lời"
                Notifier.post(title, trouble == nil && !answer.text.isEmpty ? answer.text : c.title, open: id)
            }
        }
    }

    /// Trò chuyện, Agent và Code Web.
    private func reply(_ q: Question, _ id: UUID, _ answerId: UUID) async throws -> Message {
        let s = settings
        let r: Reply
        switch q.mode {
        case .agent:
            r = try await Orchestrator(gateway: gateway).run(preferred: s.agentModel, turns: q.turns, web: s.web, think: s.think) { tasks in
                Task { @MainActor in self.showParts(tasks, in: id, message: answerId) }
            }
        case .code:
            // Câu trả lời đã lưu không còn mã trang, nên đưa trang đang có vào để AI sửa tiếp.
            let page = (current.id == id ? current : conversations.first { $0.id == id })?.html
            let system = WebPage.system + (page.map { "\n\nTrang hiện tại, hãy sửa trên trang này:\n```html\n\($0)\n```" } ?? "")
            r = try await gateway.complete(preferred: s.chatModel, ChatRequest(turns: q.turns, system: system, web: s.web, think: s.think, kind: .deep))
        default:
            let kind = ModelQuota.chatKind(q.turns.filter { $0.role == .user }.map(\.text), think: s.think)
            r = try await McpTalk.answer(Self.chatSystem, q.turns, tools: await mcp.hub.tools, run: { [self] call in
                try await McpTalk.run(call, on: mcp.hub) { await self.allowTool($0, in: id) }
            }, ask: { [gateway] system, turns in
                try await gateway.complete(preferred: s.chatModel, ChatRequest(turns: turns, system: system, web: s.web, think: s.think, fit: true, kind: kind))
            })
        }
        var answer = Message(id: answerId, fromUser: false, text: r.text)
        answer.thinking = r.thinking
        answer.sources = r.sources
        answer.by = [Providers.label(r.provider), r.model, r.role == KeyRouter.plain ? "" : r.role].filter { !$0.isEmpty }.joined(separator: " · ")
        if q.mode == .code {
            let (html, text) = WebPage.split(r.text)
            answer.text = text.isEmpty ? "Đã viết xong trang, xem ở khung phía trên." : text
            if let html, !Task.isCancelled { edit(id) { $0.html = html } }
        }
        return answer
    }

    /// Công cụ MCP Tầng Cam: hỏi trên thẻ, app đang ẩn thì báo ra màn hình khóa.
    private func allowTool(_ what: String, in id: UUID) async -> Bool {
        if settings.notify { Notifier.post("Lumi cần bạn duyệt", what, open: id) }
        return await local.ask.allowed(.init(text: what))
    }

    private func draw(_ q: Question, _ answerId: UUID) async throws -> Message {
        let made = try await gateway.image(selected: settings.imageModel, prompt: q.prompt, ratio: q.ratio, style: q.style, reference: q.reference)
        try Task.checkCancellation()
        guard let file = Pictures.save(made.data) else { throw ApiError(code: 0, detail: "Ảnh nhận về bị hỏng hoặc iPhone đã hết chỗ.") }
        var answer = Message(id: answerId, fromUser: false, text: made.fellBack ? "Nguồn đã chọn không dùng được nên Lumi vẽ bằng nguồn khác." : "")
        if q.reference != nil, !ImageMaker.isGemini(made.source) { answer.text = "Chỉ Gemini đọc được ảnh kèm theo. Lần này Lumi vẽ theo lời mô tả." }
        answer.image = file
        answer.by = [ImageMaker.label(made.source), q.ratio, q.style].joined(separator: " · ")
        return answer
    }

    private func fail(_ id: UUID, _ q: Question, answerId: UUID, attempt: Int, _ error: Error) {
        let problem = AiProblem.of(error)
        let waits = AiProblem.networkRetry
        // Cuộc đã bị xóa thì không có gì để thử lại.
        guard current.id == id || conversations.contains(where: { $0.id == id }) else { return }
        let wait = problem.kind == .network && attempt < waits.count ? waits[attempt] : nil
        problems[id] = PendingProblem(problem: problem, autoAt: wait.map { Date().addingTimeInterval($0) }) { [weak self] in
            self?.ask(id, q, answerId: answerId, attempt: 0)
        }
        guard let wait else { return }
        retries[id] = Task { [weak self] in
            try? await Task.sleep(for: .seconds(wait))
            guard !Task.isCancelled, let self else { return }
            problems[id] = nil
            retries[id] = nil
            ask(id, q, answerId: answerId, attempt: attempt + 1)
        }
    }

    func celebrate() {
        cheer?.cancel()
        justDone = true
        cheer = Task { [weak self] in
            try? await Task.sleep(for: .seconds(6))
            if !Task.isCancelled { self?.justDone = false }
        }
    }

    /// Nét mặt của Lumi theo việc đang làm; nil khi rảnh.
    var lumiMood: LumiMood? {
        if talk.active { return .voice }
        if busy { return .think }
        // Lệnh đang chạy ở máy khác: cùng nét với Mini-Bar.
        if let m = current.messages.last, m.commandState?.finished == false, link.online {
            return link.runs.first { $0.id == m.commandId }?.card().mood ?? .think
        }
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
