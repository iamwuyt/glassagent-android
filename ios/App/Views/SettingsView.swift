import ActivityKit
import AVFoundation
import Contacts
import EventKit
import GlassCore
import Photos
import Speech
import SwiftUI
import UserNotifications

/// Sáu mục Cài đặt, cùng thứ tự với bản PC và Android.
enum SettingsGroup: String, CaseIterable, Identifiable {
    case model, skills, link, look, log, access
    var id: String { rawValue }

    var label: String {
        switch self {
        case .model: return "Model AI"
        case .skills: return "Kĩ Năng"
        case .link: return "Kết nối PC LAN"
        case .look: return "Giao diện"
        case .log: return "Nhật ký"
        case .access: return "Quyền hệ thống"
        }
    }

    var icon: String {
        switch self {
        case .model: return "cpu"
        case .skills: return "square.stack.3d.up"
        case .link: return "desktopcomputer.and.arrow.down"
        case .look: return "paintpalette"
        case .log: return "list.bullet.rectangle"
        case .access: return "checkmark.shield"
        }
    }
}

/// Trang con mở thẳng được từ Trung tâm Hướng dẫn.
enum SettingsPage: String, Hashable {
    case sound, assistant, habits, keys, bugs

    var group: SettingsGroup {
        switch self {
        case .sound: return .look
        case .keys: return .model
        case .assistant, .habits, .bugs: return .access
        }
    }
}

struct SettingsView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var still
    @Namespace private var glass
    @State private var group: SettingsGroup
    @State private var page: SettingsPage?
    @State private var guiding = false
    /// Nút đi tắt vừa bấm trong hướng dẫn, chờ hướng dẫn đóng xong mới mở trang.
    @State private var next: String?

    init(group: SettingsGroup = .model) { _group = State(initialValue: group) }

    var body: some View {
        NavigationStack {
            List {
                Section { tabs.listRowInsets(EdgeInsets()).listRowBackground(Color.clear) }
                Group {
                    switch group {
                    case .model: ModelSections()
                    case .skills: SkillSections { dismiss() }
                    case .link: LinkSections()
                    case .look: LookSections()
                    case .log: LogSections()
                    case .access: AccessSections { guiding = true }
                    }
                }
                .glassRows()
            }
            .glassList()
            .navigationTitle("Cài đặt").navigationBarTitleDisplayMode(.inline)
            .onChange(of: app.settings.look) { _, look in
                sounds.sfx("theme_switch")
                if look == .dark { sounds.track("night") }
            }
            .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Đóng") { dismiss() } } }
            .navigationDestination(item: $page) { p in
                switch p {
                case .sound: SoundPage()
                case .assistant: AssistantPage()
                case .habits: HabitsPage()
                case .keys: KeysPage()
                case .bugs: BugPage()
                }
            }
        }
        .sheet(isPresented: $guiding, onDismiss: follow) {
            GuideView { to in
                next = to
                guiding = false
            }
        }
        #if DEBUG
        .onAppear {
            guiding = Demo.name?.hasPrefix("guide") == true
            if Demo.name == "habits" { page = .habits }
        }
        #endif
    }

    /// Mở trang mà nút đi tắt trong hướng dẫn trỏ tới.
    private func follow() {
        guard let to = next else { return }
        next = nil
        let p = SettingsPage(rawValue: to)
        if let g = p?.group ?? SettingsGroup(rawValue: to) { group = g }
        page = p
    }

    private var tabs: some View {
        GlassGroup {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) {
                ForEach(SettingsGroup.allCases) { tab($0) }
            }
        }
    }

    private func tab(_ g: SettingsGroup) -> some View {
        let on = g == group
        let shape = RoundedRectangle(cornerRadius: 16)
        return Button {
            guard !on else { return }
            sounds.sfx("blink")
            withAnimation(still ? nil : .spring(duration: 0.35)) { group = g }
        } label: {
            VStack(spacing: 6) {
                Image(systemName: g.icon).font(.system(size: 18, weight: .medium)).frame(height: 22)
                Text(g.label).font(.caption.weight(on ? .semibold : .medium)).lineLimit(1).minimumScaleFactor(0.8)
            }
            .foregroundStyle(on ? Color.lumiAccent : Color.primary)
            .padding(.horizontal, 4).frame(maxWidth: .infinity).frame(height: 66)
            .chosenGlass(on, shape, in: glass)
            .contentShape(shape)
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

private func row(_ title: String, _ icon: String, _ value: String) -> some View {
    LabeledContent { Text(value).lineLimit(1) } label: { Label(title, systemImage: icon) }
}

private struct ModelSections: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        Section {
            NavigationLink { KeysPage() } label: { row("API Key", "key", "\(app.config.allKeys.count) key") }
            NavigationLink { RolesPage() } label: { row("Chế độ Key API", "point.3.connected.trianglepath.dotted", app.settings.roleMode ? "Bật" : "Tắt") }
            NavigationLink { ModelsPage() } label: { row("Model", "cpu", app.settings.chatModel) }
        }
    }
}

/// Quy trình trên PC và Kĩ Năng trên Android; bấm là máy đó chạy ngay.
private struct SkillSections: View {
    @Environment(LinkModel.self) private var link
    let close: () -> Void

    var body: some View {
        let phones = link.peers.filter { !(link.skills[$0.id] ?? []).isEmpty }
        if !link.playbooks.isEmpty {
            Section("Quy trình trên máy tính") {
                ForEach(link.playbooks) { p in item(p.title) { link.command("", to: "pc", playbook: p) } }
            }
        }
        ForEach(phones) { p in
            Section("Kĩ Năng trên \(p.name)") {
                ForEach(link.skills[p.id] ?? []) { s in item(s.name) { link.command("", to: p.id, skill: s) } }
            }
        }
        if link.playbooks.isEmpty && phones.isEmpty {
            Section {
                Text(link.online ? "Các máy đang nối chưa có Kĩ Năng nào." : "Nối với máy tính để thấy và chạy các Kĩ Năng đã lưu.").foregroundStyle(.secondary)
            } footer: { Text("iPhone không tự bấm trong app khác, nên Kĩ Năng được tạo và chạy trên PC hoặc Android.") }
        }
    }

    private func item(_ name: String, _ run: @escaping () -> Void) -> some View {
        Button {
            run()
            close()
        } label: {
            HStack {
                Text(name).foregroundStyle(Color.primary).multilineTextAlignment(.leading)
                Spacer()
                Image(systemName: "play.fill").font(.caption).foregroundStyle(Color.lumiAccent)
            }
        }
        .accessibilityHint("Chạy trên máy đó")
    }
}

private struct LookSections: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        Section {
            TextField("Tên của bạn", text: $app.settings.userName)
            Picker("Màu giao diện", selection: $app.settings.look) { ForEach(Look.allCases) { Text($0.label).tag($0) } }
            NavigationLink { WallpaperPage() } label: { row("Hình nền", "photo", app.settings.wallpaperAuto == .off ? app.wallpaper.label : app.settings.wallpaperAuto.label) }
            Picker("Màu mắt Lumi", selection: $app.settings.lumiEyes) { ForEach(LumiEyes.allCases) { Text($0.label).tag($0) } }
            NavigationLink { GreetingsPage() } label: { row("Câu chào", "text.bubble", "\(DaySlot.allCases.flatMap(Greetings.list).count) câu") }
            NavigationLink { SoundPage() } label: { row("Âm thanh", "speaker.wave.2", app.settings.soundOn ? "Bật" : "Tắt") }
        }
        Section {
            Picker("Mini-Bar", selection: $app.settings.miniBar) { ForEach(MiniBarMode.allCases) { Text($0.label).tag($0) } }
        } footer: { Text("Hiện khi PC hoặc Android đang làm việc cho iPhone. Chạm vào Lumi trên Mini-Bar cũng đổi được dáng.") }
        Section {
            Toggle("Lumi chào khi mở app", isOn: $app.settings.introOnOpen)
            Toggle("Mắt Lumi nhìn theo ngón tay", isOn: $app.settings.lumiGaze)
            Toggle("Lumi chuyển động thưa khi pin yếu", isOn: $app.settings.lumiEase)
            Button("Xem lại hướng dẫn 8 bước") { app.replayTour() }
        }
        Section {
            Toggle("Dùng một tay", isOn: $app.settings.oneHand)
            Toggle("Rung thật nhẹ", isOn: $app.settings.softTouch)
        } footer: { Text("Dùng một tay kéo giao diện xuống nửa dưới màn hình. Chạm vào khoảng trống phía trên để trả lại.") }
    }
}

/// Xem trước mọi câu chào theo khung giờ, với tên của người dùng.
private struct GreetingsPage: View {
    @Environment(AppModel.self) private var app

    private static let hours: [DaySlot: String] = [.morning: "Sáng, 5 đến 11 giờ", .afternoon: "Chiều, 12 đến 17 giờ", .evening: "Tối, 18 đến 21 giờ", .night: "Đêm, 22 đến 4 giờ"]

    var body: some View {
        SettingsList {
            ForEach(DaySlot.allCases, id: \.self) { slot in
                Section(Self.hours[slot] ?? "") {
                    ForEach(Greetings.list(slot), id: \.self) { Text(Greetings.fill($0, name: app.settings.userName)).font(.subheadline) }
                }
            }
        }
        .navigationTitle("Câu chào").navigationBarTitleDisplayMode(.inline)
    }
}

/// Các lệnh iPhone đã gửi sang máy khác và kết quả.
private struct LogSections: View {
    private enum Filter: String, CaseIterable, Identifiable {
        case all = "Tất cả", live = "Đang làm", done = "Xong", bad = "Lỗi"
        var id: String { rawValue }

        func keeps(_ s: CommandState) -> Bool {
            switch self {
            case .all: return true
            case .live: return !s.finished
            case .done: return s == .done
            case .bad: return s == .error || s == .rejected
            }
        }
    }

    private struct Entry: Identifiable {
        let id: String
        let prompt: String
        let answer: Message
        let state: CommandState
        let at: Date
    }

    @Environment(AppModel.self) private var app
    @State private var filter = Filter.all

    private var entries: [Entry] {
        let all = app.conversations.filter { $0.id != app.trash?.id }.flatMap { c in
            c.messages.indices.compactMap { i -> Entry? in
                let m = c.messages[i]
                if m.tier != nil { return Entry(id: m.id.uuidString, prompt: i > 0 ? c.messages[i - 1].text : "", answer: m, state: m.failed ? .error : .done, at: m.at ?? c.updated) }
                guard let id = m.commandId, let s = m.commandState else { return nil }
                return Entry(id: id, prompt: i > 0 ? c.messages[i - 1].text : "", answer: m, state: s, at: m.at ?? c.updated)
            }
        }
        return Array(all.filter { filter.keeps($0.state) }.sorted { $0.at > $1.at }.prefix(200))
    }

    var body: some View {
        let list = entries
        Section {
            Picker("Lọc", selection: $filter) { ForEach(Filter.allCases) { Text($0.rawValue).tag($0) } }
                .pickerStyle(.segmented).labelsHidden().listRowBackground(Color.clear).listRowInsets(EdgeInsets())
        }
        Section {
            ForEach(list) { line($0) }
            if list.isEmpty { Text("Chưa có lệnh nào.").foregroundStyle(.secondary) }
        } footer: { Text("Nhật ký từng bước nằm trên máy đã làm việc đó.") }
    }

    private func line(_ e: Entry) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline) {
                Text(e.prompt).font(.subheadline.weight(.medium)).lineLimit(2)
                Spacer(minLength: 8)
                Text(e.at.formatted(.dateTime.day().month(.twoDigits).hour().minute().locale(.vi))).font(.caption).foregroundStyle(.secondary)
            }
            Text([e.answer.device, e.state.label, tier(e.answer)].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption.weight(.medium)).foregroundStyle(tint(e.state))
            if e.state.finished && !e.answer.text.isEmpty { Text(e.answer.text).font(.footnote).foregroundStyle(.secondary).lineLimit(3) }
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
    }

    private func tier(_ m: Message) -> String { m.tier.map { ($0 == "orange" ? "Tầng Cam" : "Tầng Xanh") + " · " + LocalActions.label } ?? "" }

    private func tint(_ s: CommandState) -> Color {
        switch s {
        case .done: return .green
        case .error, .rejected, .approval: return .lumiAccent
        default: return .secondary
        }
    }
}

extension CommandState {
    var label: String {
        switch self {
        case .sent: return "đã gửi"
        case .queued: return "đã xếp hàng"
        case .running: return "đang làm"
        case .approval: return "chờ duyệt"
        case .paused: return "tạm dừng"
        case .done: return "xong"
        case .error: return "lỗi"
        case .rejected: return "không nhận lệnh"
        }
    }
}

/// Quyền app đang có, trợ lý Siri và phiên bản.
private struct AccessSections: View {
    let openGuide: () -> Void
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var phase
    @Environment(\.openURL) private var openURL
    @State private var rights: [Right] = []

    var body: some View {
        Section("Hướng dẫn") {
            Button(action: openGuide) { Label("Hướng dẫn sử dụng chi tiết", systemImage: "book") }
            Button { app.replayTour() } label: { Label("Chạy lại hướng dẫn tương tác từng bước", systemImage: "arrow.counterclockwise") }
        }
        Section {
            ForEach(rights) { line($0) }
            Button("Mở Cài đặt iPhone để đổi quyền") {
                if let u = URL(string: UIApplication.openSettingsURLString) { openURL(u) }
            }
        } header: { Text("Quyền") } footer: { Text("Quyền chưa hỏi thì iPhone sẽ hỏi khi cần dùng lần đầu.") }
        .task { rights = await Right.read() }
        .onChange(of: phase) { _, now in if now == .active { Task { rights = await Right.read() } } }
        SafetySection()
        Section { NavigationLink { AssistantPage() } label: { row("Trợ lý và Siri", "waveform", "") } }
        Section { NavigationLink { BugPage() } label: { row("Báo lỗi hoặc góp ý", "ladybug", app.bugs.state.waiting.isEmpty ? "" : "\(app.bugs.state.waiting.count) đang chờ") } }
        Section {
            LabeledContent("Phiên bản", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion").map { "1.0 (\($0))" } ?? "")
            Link("Tải bản mới nhất", destination: URL(string: "https://github.com/iamwuyt/glassagent-android/releases/tag/latest-ios")!)
        }
    }

    private func line(_ r: Right) -> some View {
        LabeledContent {
            Text(r.state == .on ? "Đã cho phép" : r.state == .off ? "Đang tắt" : "Chưa hỏi").foregroundStyle(r.state == .on ? Color.green : r.state == .off ? Color.lumiAccent : Color.secondary)
        } label: {
            Label {
                VStack(alignment: .leading, spacing: 1) {
                    Text(r.name)
                    Text(r.use).font(.caption).foregroundStyle(.secondary)
                }
            } icon: { Image(systemName: r.icon) }
        }
    }
}

/// Một quyền iPhone mà GlassAgent dùng tới.
struct Right: Identifiable {
    enum State { case on, off, unasked }
    let name: String
    let icon: String
    let use: String
    let state: State
    var id: String { name }

    @MainActor
    static func read() async -> [Right] {
        let notes = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        let mic = AVAudioApplication.shared.recordPermission
        let speech = SFSpeechRecognizer.authorizationStatus()
        let camera = AVCaptureDevice.authorizationStatus(for: .video)
        let photos = PHPhotoLibrary.authorizationStatus(for: .addOnly)
        let reminders = EKEventStore.authorizationStatus(for: .reminder)
        let calendar = EKEventStore.authorizationStatus(for: .event)
        let contacts = CNContactStore.authorizationStatus(for: .contacts)
        return [
            Right(name: "Micro", icon: "mic", use: "Nghe bạn nói với Lumi hoặc ra lệnh cho PC", state: mic == .granted ? .on : mic == .denied ? .off : .unasked),
            Right(name: "Nhận giọng nói", icon: "waveform", use: "Đổi lời nói thành chữ", state: speech == .authorized ? .on : speech == .notDetermined ? .unasked : .off),
            Right(name: "Máy ảnh", icon: "camera", use: "Quét mã QR, cho PC xem hình khi bạn bật", state: camera == .authorized ? .on : camera == .notDetermined ? .unasked : .off),
            Right(name: "Thêm ảnh", icon: "photo", use: "Lưu ảnh, video nhận từ máy khác", state: photos == .authorized ? .on : photos == .notDetermined ? .unasked : .off),
            Right(name: "Lời nhắc", icon: "checklist", use: "Tạo lời nhắc khi bạn nhờ", state: reminders == .fullAccess ? .on : reminders == .notDetermined ? .unasked : .off),
            Right(name: "Lịch", icon: "calendar", use: "Thêm và xem sự kiện khi bạn nhờ", state: calendar == .fullAccess || calendar == .writeOnly ? .on : calendar == .notDetermined ? .unasked : .off),
            Right(name: "Danh bạ", icon: "person.crop.circle", use: "Tìm số để gọi hoặc nhắn khi bạn nhờ", state: contacts == .notDetermined ? .unasked : [.denied, .restricted].contains(contacts) ? .off : .on),
            Right(name: "Thông báo", icon: "bell", use: "Báo việc xong hoặc cần duyệt", state: notes == .authorized || notes == .provisional ? .on : notes == .notDetermined ? .unasked : .off),
            Right(name: "Hoạt động trực tiếp", icon: "lock.iphone", use: "Tiến độ trên màn hình khóa", state: ActivityAuthorizationInfo().areActivitiesEnabled ? .on : .off),
        ]
    }
}

struct WallpaperPage: View {
    @Environment(AppModel.self) private var app
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 12), count: 3)

    var body: some View {
        @Bindable var app = app
        ScrollView {
            VStack(alignment: .leading, spacing: 8) {
                Text("Tự đổi hình nền").font(.subheadline.weight(.medium))
                Picker("Tự đổi hình nền", selection: $app.settings.wallpaperAuto) { ForEach(WallpaperAuto.allCases) { Text($0.label).tag($0) } }
                    .pickerStyle(.segmented).labelsHidden()
                Text(note).font(.footnote).foregroundStyle(.secondary)
            }
            .padding(.horizontal, 16).padding(.top, 12)
            LazyVGrid(columns: columns, spacing: 16) { ForEach(Theme.allCases) { tile($0) } }.padding(16)
        }
        .onChange(of: app.settings.wallpaperAuto) { sounds.sfx("theme_switch") }
        .navigationTitle("Hình nền").navigationBarTitleDisplayMode(.inline)
    }

    private var note: String {
        switch app.settings.wallpaperAuto {
        case .off: return "Năm nền cuối là hình động, tự đứng yên khi iPhone tiết kiệm pin."
        case .time: return "Sáng Đào, chiều Chiều xanh, tối Hoàng hôn, khuya Đêm LŪMEN."
        case .mode: return "Mỗi chế độ một nền: Chat, Tạo ảnh, Agent, Code Web, Máy tính."
        }
    }

    private func tile(_ t: Theme) -> some View {
        let on = app.wallpaper == t
        let shape = RoundedRectangle(cornerRadius: 16)
        return Button {
            // Đang tự đổi thì công tắc ở trên đã có tiếng.
            if app.settings.wallpaperAuto == .off { sounds.sfx("theme_switch") }
            app.pickWallpaper(t)
        } label: {
            VStack(spacing: 6) {
                WallpaperArt(theme: t).frame(height: 128).clipShape(shape)
                    .overlay(shape.strokeBorder(on ? Color.lumiOrange : Color.primary.opacity(0.14), lineWidth: on ? 3 : 1))
                Text(t.label).font(.footnote.weight(on ? .semibold : .regular))
            }
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}

struct KeysPage: View {
    @Environment(AppModel.self) private var app
    @State private var provider = "gemini"
    @State private var text = ""
    @State private var note = ""
    @State private var testing: Set<String> = []

    var body: some View {
        SettingsList {
            Section {
                Picker("Hãng", selection: $provider) { ForEach(Providers.all, id: \.self) { Text(Providers.label($0)).tag($0) } }
                TextField("Dán một hoặc nhiều key, mỗi dòng một key", text: $text, axis: .vertical)
                    .lineLimit(1...5).autocorrectionDisabled().textInputAutocapitalization(.never).privacySensitive()
                Button("Thêm key", action: add).disabled(text.trimmed.isEmpty)
                if let u = URL(string: Providers.keyPage(provider)) { Link("Lấy key \(Providers.label(provider))", destination: u) }
            } footer: { Text(note.isEmpty ? "Key được cất trong Keychain của iPhone, chỉ gửi thẳng tới hãng tương ứng." : note) }
            ForEach(Providers.all.filter { !(app.keys[$0] ?? []).isEmpty }, id: \.self) { p in
                Section(Providers.label(p)) {
                    ForEach((app.keys[p] ?? []).map { KeyRef(provider: p, key: $0) }, id: \.self) { k in
                        HStack {
                            VStack(alignment: .leading) {
                                Text(k.masked).monospaced()
                                Text(app.health[k.id]?.label() ?? "Chưa kiểm tra").font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if testing.contains(k.id) { ProgressView() } else { Button("Kiểm tra") { test(k) }.buttonStyle(.bordered).controlSize(.small) }
                        }
                        .swipeActions { Button("Xóa", role: .destructive) { app.removeKey(k) } }
                    }
                }
            }
        }
        .navigationTitle("API Key").navigationBarTitleDisplayMode(.inline)
    }

    private func add() {
        let lines = text.split(whereSeparator: { $0.isNewline || $0 == "," }).map { Providers.clean(key: String($0)) }.filter { !$0.isEmpty }
        var added: [KeyRef] = [], moved = 0
        for k in lines {
            // Dán nhầm hãng thì xếp vào đúng hãng theo tiền tố key.
            let p = Providers.guess(key: k) ?? provider
            if app.addKey(k, provider: p) { added.append(KeyRef(provider: p, key: k)); if p != provider { moved += 1 } }
        }
        note = "Đã thêm \(added.count) key" + (added.count < lines.count ? ", bỏ qua \(lines.count - added.count) key trùng" : "") + (moved > 0 ? ". \(moved) key được xếp vào đúng hãng." : ".")
        text = ""
        added.forEach(test)
    }

    private func test(_ k: KeyRef) {
        testing.insert(k.id)
        Task {
            let r = await app.testKey(k)
            testing.remove(k.id)
            note = "\(Providers.label(k.provider)) \(k.masked): \(r.message)"
        }
    }
}

struct ModelsPage: View {
    @Environment(AppModel.self) private var app
    @State private var onlyFree = false

    var body: some View {
        @Bindable var app = app
        SettingsList {
            Section { Toggle("Chỉ hiện model miễn phí", isOn: $onlyFree) } footer: { Text("Model đang dùng luôn hiện, kể cả khi có phí. DeepSeek và Claude không có model miễn phí.") }
            Section("Chat, Code Web và trợ lý giọng nói") { picker($app.settings.chatModel) }
            Section("Agent") { picker($app.settings.agentModel) }
            Section {
                Picker("Nguồn", selection: $app.settings.imageModel) { ForEach(ImageMaker.models, id: \.self) { Text(ImageMaker.label($0)).tag($0) } }
            } header: { Text("Tạo ảnh") } footer: { Text("Nguồn này lỗi thì Lumi tự thử nguồn khác. Lời mô tả ảnh được gửi tới nguồn đang dùng.") }
        }
        .navigationTitle("Model").navigationBarTitleDisplayMode(.inline)
    }

    private func picker(_ value: Binding<String>) -> some View {
        Picker("Model", selection: value) {
            ForEach(Providers.all, id: \.self) { p in
                let list = options(p, value.wrappedValue)
                if !list.isEmpty { Section(Providers.label(p)) { ForEach(list, id: \.self) { Text($0).tag($0) } } }
            }
        }
        .pickerStyle(.navigationLink)
    }

    private func options(_ p: String, _ selected: String) -> [String] {
        let list = app.models(p).filter { !onlyFree || Providers.isFree($0) }
        return Providers.providerOf(selected) == p && !list.contains(selected) ? [selected] + list : list
    }
}

/// Một key Điều phối, 5 ô Sub-Agent, giới hạn số lần gọi mỗi phút.
struct RolesPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        let all = app.config.allKeys
        SettingsList {
            Section {
                Toggle("Chế độ Key API", isOn: $app.settings.roleMode).disabled(all.isEmpty)
                Toggle("Tự xoay key khi lỗi hoặc hết hạn mức", isOn: $app.settings.autoRotate)
            } footer: { Text("Key Điều phối làm mọi việc. Sub-Agent chỉ được gọi khi Agent chia việc, hoặc khi key Điều phối hết hạn mức.") }
            if app.settings.roleMode {
                Section("Điều phối") {
                    Picker("Key", selection: $app.settings.coordinator) { ForEach(all, id: \.ref) { Text(name($0)).tag($0.ref) } }
                    RpmField(value: $app.settings.coordinatorRpm)
                }
                let assigned = app.config.assign()
                ForEach(0..<KeyConfig.slotCount, id: \.self) { i in
                    Section("Sub-Agent \(i + 1)") {
                        Picker("Key", selection: $app.settings.slots[i].key) {
                            Text("Tự động").tag("")
                            ForEach(all.filter { $0.ref != app.settings.coordinator }, id: \.ref) { Text(name($0)).tag($0.ref) }
                        }
                        .onChange(of: app.settings.slots[i].key) { app.settings.slots[i].model = "" }
                        if let k = all.first(where: { $0.ref == app.settings.slots[i].key }) {
                            Picker("Model", selection: $app.settings.slots[i].model) {
                                Text("Mặc định").tag("")
                                ForEach(app.models(k.provider), id: \.self) { Text($0).tag($0) }
                            }
                        } else {
                            LabeledContent("Đang dùng", value: assigned.filled.first { $0.index == i }.map { name($0.key) } ?? "Chưa có key trống")
                        }
                        RpmField(value: $app.settings.slots[i].rpm)
                    }
                }
                if !assigned.reserves.isEmpty {
                    Section { RpmField(value: $app.settings.reserveRpm) } header: { Text("Dự phòng: \(assigned.reserves.count) key") } footer: { Text("Các key ngoài 5 ô, chỉ dùng khi các key trên đều lỗi hoặc hết lượt.") }
                }
            }
        }
        .navigationTitle("Chế độ Key API").navigationBarTitleDisplayMode(.inline)
        .scrollDismissesKeyboard(.interactively)
        .onChange(of: app.settings.roleMode) { if app.config.coordinator == nil { app.settings.coordinator = all.first?.ref ?? "" } }
    }

    private func name(_ k: KeyRef) -> String { Providers.label(k.provider) + " " + k.masked }
}

private struct RpmField: View {
    @Binding var value: Int

    var body: some View {
        LabeledContent("Số lần gọi mỗi phút") {
            TextField("Không giới hạn", text: Binding(
                get: { value == 0 ? "" : "\(value)" },
                set: { value = min(Int($0.filter(\.isNumber)) ?? 0, KeyConfig.maxRpm) }
            )).keyboardType(.numberPad).multilineTextAlignment(.trailing)
        }
    }
}

private struct LinkSections: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @State private var scanning = false
    @State private var apart: PinPairing.Apart?

    /// Xem lại mạng mỗi 3 giây, để iPhone vừa vào đúng Wi-Fi là thẻ báo tự ẩn.
    private func watchNetwork() async {
        while !Task.isCancelled, !link.online {
            apart = link.pairing.flatMap { PinPairing.apart($0.hosts) }
            try? await Task.sleep(for: .seconds(3))
        }
    }

    var body: some View {
        @Bindable var app = app
        Section {
            Label(link.stateText, systemImage: link.online ? "checkmark.circle.fill" : "circle.dashed").foregroundStyle(link.online ? .green : .secondary)
                .task(id: link.online) { await watchNetwork() }
            if link.online { Label(link.secure ? "Đã mã hóa" : "Chưa mã hóa, hãy cập nhật GlassAgent trên PC", systemImage: link.secure ? "lock.fill" : "lock.open") }
            Button("Quét mã QR trên PC", systemImage: "qrcode.viewfinder") { scanning = true }.sheet(isPresented: $scanning) { ScannerView() }
            if link.pairing != nil {
                if link.state == .off { Button("Kết nối lại", systemImage: "arrow.clockwise") { link.reconnect() } } else { Button("Ngắt kết nối", systemImage: "xmark") { link.disconnect() } }
                Button("Quên máy tính này", systemImage: "trash", role: .destructive) { link.forget() }
            }
            if link.online { LanSceneView(names: link.lanNames, latency: link.latency).listRowInsets(EdgeInsets()) }
        } footer: { Text("iPhone và máy tính cần cùng mạng Wi-Fi. Android cũng nối vào cùng máy tính thì cả ba máy ra lệnh được cho nhau.") }
        if !link.online {
            if let apart { ApartSection(apart: apart) }
            PinSection()
        }
        if !link.peers.isEmpty {
            Section("Các máy đang nối") {
                ForEach(link.peers) { p in
                    LabeledContent { Text(p.caps.isEmpty ? "Cần cập nhật app" : p.platform == "pc" ? "PC" : p.platform == "ios" ? "iPhone" : "Android") } label: {
                        Label(p.name, systemImage: p.platform == "pc" ? "desktopcomputer" : "iphone.gen2")
                    }
                }
            }
        }
        Section {
            ForEach(link.peers.filter { $0.caps.contains("keys") }) { p in
                Button("Lấy key từ \(p.name)", systemImage: "key") { link.fetchKeys(from: p.id) }.disabled(link.askingKeys)
            }
            Toggle("Cho máy khác lấy key của iPhone", isOn: $app.settings.shareKeys)
        } header: { Text("API Key") } footer: { Text(link.keyNote.isEmpty ? "Chỉ thêm key chưa có, key đã có giữ nguyên." : link.keyNote) }
        Section("Cho phép") {
            Toggle("Nhận lệnh từ máy khác", isOn: $app.settings.acceptCommands)
            Toggle("Nhận ảnh, video", isOn: $app.settings.receiveFiles)
        }
        Section {
            Button("Gửi nội dung vừa sao chép", systemImage: "doc.on.clipboard") { link.sendClipboard() }.disabled(!link.online)
            Toggle("Tự nhận từ PC khi app đang mở", isOn: $app.settings.takeClipboard)
            if !link.clipboard.isEmpty {
                Text(link.clipboard).lineLimit(4)
                Button("Sao chép vào iPhone", systemImage: "doc.on.doc") { UIPasteboard.general.string = link.clipboard }
            }
        } header: { Text("Bộ nhớ tạm") } footer: { Text("Nội dung sao chép trên PC hiện ở đây. Bật tự nhận thì dán được ngay ở app khác.") }
    }
}

/// PC và iPhone ở hai dải mạng khác nhau: chỉ cách nối lại cùng một Wi-Fi.
private struct ApartSection: View {
    @Environment(LinkModel.self) private var link
    @Environment(\.colorScheme) private var scheme
    let apart: PinPairing.Apart

    var body: some View {
        Section {
            HStack(spacing: 12) {
                LumiView(size: 56, light: scheme == .light, mood: .ask)
                VStack(alignment: .leading, spacing: 3) {
                    Text("PC và Điện thoại đang ở hai dải mạng khác nhau").font(.subheadline.bold())
                    Text("Hai máy không truyền trực tiếp qua LAN được.").font(.footnote).foregroundStyle(.secondary)
                }
            }
            LabeledContent(link.name(of: "pc"), value: apart.pc)
            LabeledContent("iPhone này", value: apart.phone.isEmpty ? "Đang dùng 5G di động" : apart.phone)
            Button("Đã chuyển cùng Wi-Fi · Quét lại", systemImage: "arrow.clockwise") { link.reconnect() }
        } footer: { Text("Cách sửa: nối iPhone vào cùng Wi-Fi với PC, không dùng 5G hay Wi-Fi khách.") }
    }
}

/// Ghép với PC bằng địa chỉ và mã PIN khi không quét được QR.
private struct PinSection: View {
    @Environment(LinkModel.self) private var link
    @State private var host = ""
    @State private var pin = ""
    @State private var note = ""
    @State private var busy = false

    var body: some View {
        let at = PinPairing.address(host)
        Section {
            TextField("Địa chỉ, ví dụ 192.168.1.42", text: $host).keyboardType(.numbersAndPunctuation).autocorrectionDisabled().textInputAutocapitalization(.never)
            TextField("Mã PIN 6 số", text: $pin).keyboardType(.numberPad)
                .onChange(of: pin) { _, v in pin = String(v.filter(\.isNumber).prefix(6)) }
            Button(busy ? "Đang kết nối…" : "Kết nối bằng mã PIN", systemImage: "number") { if let at { connect(at.host, at.port) } }
                .disabled(at == nil || pin.count != 6 || busy)
        } header: { Text("Nhập địa chỉ và mã PIN") } footer: { Text(footer(at?.host)) }
    }

    private func footer(_ host: String?) -> String {
        if !note.isEmpty { return note }
        if let host, let mine = PinPairing.otherNetwork(host) { return "iPhone đang ở mạng \(mine), khác mạng của PC. Hãy nối cả hai vào cùng một Wi-Fi." }
        return "Khi không quét được QR: trên PC mở Kết nối điện thoại, bấm “Tạo mã PIN để nhập tay” rồi nhập hai dòng PC hiện ra."
    }

    private func connect(_ host: String, _ port: Int) {
        busy = true
        note = ""
        Task {
            do {
                link.pair(try await PinPairing.redeem(host: host, port: port, pin: pin, deviceName: UIDevice.current.name))
            } catch {
                note = (error as? PinError)?.message ?? friendly(error)
            }
            busy = false
        }
    }
}

/// Hỏi Face ID và báo việc xong.
private struct SafetySection: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        Section {
            Toggle("Hỏi Face ID trước khi cho phép", systemImage: "faceid", isOn: Binding(get: { app.settings.faceID }, set: { on in
                guard !on else {
                    app.settings.faceID = true
                    return
                }
                // Tắt lớp bảo vệ thì cũng phải đúng là chủ máy.
                Task { if await Owner.confirm("Xác nhận để tắt việc hỏi Face ID.") { app.settings.faceID = false } }
            }))
            Toggle("Khóa GlassAgent khi mở app", systemImage: "lock", isOn: Binding(get: { app.settings.appLock }, set: { on in
                if on {
                    if Owner.ready { app.settings.appLock = true } else { app.link.notice = "iPhone này chưa đặt mật mã nên chưa khóa được." }
                    return
                }
                Task { if await Owner.confirm("Bỏ khóa GlassAgent") { app.settings.appLock = false } }
            }))
            Toggle("Báo khi xong việc hoặc cần duyệt", systemImage: "bell", isOn: $app.settings.notify)
        } footer: { Text("Áp dụng cho các việc iPhone giao sang PC. Bấm Cho phép trên màn hình khóa thì iPhone luôn bắt mở khóa trước. iOS cho app ngủ sau vài chục giây, nên việc rất dài có thể chỉ báo khi bạn mở lại app.") }
        .onChange(of: app.settings.notify) { _, on in if on { Notifier.ask() } }
    }
}

struct AssistantPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        SettingsList {
            Section { Toggle("Đọc câu trả lời thành tiếng", isOn: $app.settings.speakReplies) }
            Section {
                ForEach(LocalGuess.Mode.allCases) { confirm($0) }
            } header: { Text("Lumi xác nhận trước khi chạy lệnh nhanh") } footer: { Text("Khi đang nói với trợ lý, bạn trả lời bằng lời cũng được: “đúng rồi”, “hủy” hoặc “hỏi AI”.") }
            Section {
                NavigationLink { HabitsPage() } label: { row("Thói quen câu lệnh Lumi đã học", "brain", app.habits.items.isEmpty ? "" : "\(app.habits.items.count) câu") }
            }
            Section("Gọi bằng Siri") {
                Text("“Hey Siri, gọi GlassAgent”: mở trợ lý và nghe ngay.")
                Text("“Hey Siri, hỏi GlassAgent”: hỏi hoặc nhờ việc, Siri đọc kết quả.")
                Text("“Hey Siri, bảo máy tính bằng GlassAgent”: ra lệnh cho máy tính.")
            }
            Section("Nút Tác vụ") { Text("Mở Cài đặt iPhone, chọn Nút Tác vụ, vuốt tới Phím tắt, chọn “Mở trợ lý” của GlassAgent.") }
            Section("Chạm vào mặt sau") { Text("Trong ứng dụng Phím tắt, tạo phím tắt có “Mở trợ lý GlassAgent”. Sau đó mở Cài đặt iPhone, Trợ năng, Cảm ứng, Chạm vào mặt sau rồi chọn phím tắt đó.") }
            Section("Ví dụ") {
                Text("Trên máy tính mở Chrome tìm giá vàng hôm nay")
                Text("Nhắc tôi uống thuốc lúc 9 giờ tối")
                Text("Thêm lịch họp thứ sáu lúc 2 giờ chiều")
                Text("Chỉ đường tới hồ Gươm")
            }
        }
        .navigationTitle("Trợ lý và Siri").navigationBarTitleDisplayMode(.inline)
    }

    private func confirm(_ mode: LocalGuess.Mode) -> some View {
        let on = app.settings.localConfirm == mode
        return Button { app.settings.localConfirm = mode } label: {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Image(systemName: on ? "largecircle.fill.circle" : "circle").foregroundStyle(on ? Color.lumiAccent : Color.secondary)
                VStack(alignment: .leading, spacing: 2) {
                    Text(mode.label).fontWeight(on ? .semibold : .regular).foregroundStyle(Color.primary)
                    Text(mode.hint).font(.caption).foregroundStyle(.secondary)
                }
            }
            .multilineTextAlignment(.leading).frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
        }
        .buttonStyle(.plain).accessibilityAddTraits(on ? .isSelected : [])
    }
}
