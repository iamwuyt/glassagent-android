import ActivityKit
import AVFoundation
import Contacts
import EventKit
import GlassCore
import Photos
import Speech
import SwiftUI
import UserNotifications

/// Các trang trong Cài đặt, tên và thứ tự giống bản PC và Android. Nút đi tắt trong Hướng dẫn gọi trang theo tên này.
enum SettingsPage: String, Hashable {
    case model, keys, roles
    case link, access, safety, assistant
    case look, wallpaper, greetings, sound, skills, mcp, habits, log
    case guide, bugs, update

    var title: String {
        switch self {
        case .model: return "Model"
        case .keys: return "API Key"
        case .roles: return "Chế độ Key API"
        case .link: return "Thiết bị"
        case .access: return "Quyền"
        case .safety: return "An toàn"
        case .assistant: return "Siri và Phím tắt"
        case .look: return "Giao diện"
        case .wallpaper: return "Hình nền"
        case .greetings: return "Câu chào"
        case .sound: return "Âm thanh"
        case .skills: return "Kĩ Năng"
        case .mcp: return "Cổng kết nối MCP"
        case .habits: return "Lumi đã học"
        case .log: return "Nhật ký"
        case .guide: return "Hướng dẫn"
        case .bugs: return "Báo lỗi"
        case .update: return "Cập nhật"
        }
    }
}

/// Cài đặt: một danh sách, mỗi dòng mở một trang.
struct SettingsView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var path: NavigationPath

    /// `path` là các trang mở sẵn, để trống thì bắt đầu ở danh sách.
    init(path: NavigationPath = NavigationPath()) { _path = State(initialValue: path) }

    var body: some View {
        NavigationStack(path: $path) {
            PageList()
                .navigationTitle("Cài đặt").navigationBarTitleDisplayMode(.large)
                .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Quay lại", systemImage: "chevron.left") { dismiss() }.tint(.primary) } }
                .navigationDestination(for: SettingsPage.self) { p in
                    page(p).navigationTitle(p.title).navigationBarTitleDisplayMode(.large)
                }
                .navigationDestination(for: String.self) { id in
                    if let s = Welcome.guide.first(where: { $0.id == id }) { GuidePage(section: s) }
                }
        }
    }

    @ViewBuilder
    private func page(_ p: SettingsPage) -> some View {
        switch p {
        case .model: ModelsPage()
        case .keys: KeysPage()
        case .roles: RolesPage()
        case .link: DevicesPage()
        case .access: AccessPage()
        case .safety: SafetyPage()
        case .assistant: AssistantPage()
        case .look: LookPage()
        case .wallpaper: WallpaperPage()
        case .greetings: GreetingsPage()
        case .sound: SoundPage()
        case .skills: SkillsPage { dismiss() }
        case .mcp: McpPage()
        case .habits: HabitsPage()
        case .log: LogPage()
        case .guide: GuideList()
        case .bugs: BugPage()
        case .update: UpdatePage()
        }
    }
}

/// Một dòng dẫn tới một trang: tên bên trái, giá trị đang dùng bên phải, chấm màu khi có trạng thái.
private struct PageRow: View {
    let page: SettingsPage
    var value = ""
    var dot: Color?

    var body: some View {
        NavigationLink(value: page) {
            HStack(spacing: 10) {
                if let dot { StatusDot(color: dot) }
                Text(page.title)
                Spacer(minLength: 12)
                Text(value).foregroundStyle(.secondary).lineLimit(1).truncationMode(.middle)
            }
        }
    }
}

private struct PageList: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @Environment(\.scenePhase) private var phase
    @State private var missing = 0

    var body: some View {
        let keys = app.config.allKeys.count
        let tools = app.mcp.servers.reduce(0) { $0 + $1.tools.count }
        let skills = link.playbooks.count + link.skills.values.reduce(0) { $0 + $1.count }
        SettingsList {
            Section {
                PageRow(page: .model, value: Providers.modelLabel(app.settings.chatModel))
                PageRow(page: .keys, value: keys == 0 ? "Chưa có" : "\(keys)")
            }
            Section {
                PageRow(page: .link, value: link.online ? link.name(of: "pc") : "", dot: link.pairing == nil && !link.online ? nil : link.dot)
                PageRow(page: .access, value: missing == 0 ? "" : "Thiếu \(missing)")
                PageRow(page: .safety)
                PageRow(page: .assistant)
            }
            Section {
                PageRow(page: .look, value: app.settings.look.label)
                PageRow(page: .skills, value: skills == 0 ? "" : "\(skills)")
                PageRow(page: .mcp, value: tools == 0 ? "" : "\(tools) công cụ")
                PageRow(page: .habits)
                PageRow(page: .log)
            }
            Section {
                PageRow(page: .guide)
                PageRow(page: .bugs, value: app.bugs.state.waiting.isEmpty ? "" : "\(app.bugs.state.waiting.count) chờ gửi")
                PageRow(page: .update)
            }
        }
        .listSectionSpacing(16)
        .task(id: phase) { missing = await Right.read().filter { $0.state == .off }.count }
    }
}

/// Quy trình trên PC và Kĩ Năng trên Android; bấm là máy đó chạy ngay.
private struct SkillsPage: View {
    @Environment(LinkModel.self) private var link
    let close: () -> Void

    var body: some View {
        let phones = link.peers.filter { !(link.skills[$0.id] ?? []).isEmpty }
        let learned = link.playbooks.filter(\.learned), flows = link.playbooks.filter { !$0.learned }
        SettingsList {
            if !learned.isEmpty { Section("Kĩ Năng máy tính") { ForEach(learned) { p in item(p.title) { link.command("", to: "pc", playbook: p) } } } }
            if !flows.isEmpty { Section("Quy trình máy tính") { ForEach(flows) { p in item(p.title) { link.command("", to: "pc", playbook: p) } } } }
            ForEach(phones) { p in
                Section(p.name) {
                    ForEach(link.skills[p.id] ?? []) { s in item(s.name) { link.command("", to: p.id, skill: s) } }
                }
            }
            if !link.online { Section { NavigationLink("Nối máy tính để dùng Kĩ Năng", value: SettingsPage.link) } }
        }
        .overlay { if link.online && link.playbooks.isEmpty && phones.isEmpty { Text("Chưa có Kĩ Năng nào").foregroundStyle(.secondary) } }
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

private struct LookPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        SettingsList {
            Section {
                Picker("Màu giao diện", selection: $app.settings.look) { ForEach(Look.allCases) { Text($0.label).tag($0) } }
                    .pickerStyle(.segmented).labelsHidden()
                PageRow(page: .wallpaper, value: app.settings.wallpaperAuto == .off ? app.wallpaper.label : app.settings.wallpaperAuto.label)
                PageRow(page: .sound, value: app.settings.soundOn ? "Bật" : "Tắt")
                Picker("Mini-Bar", selection: $app.settings.miniBar) { ForEach(MiniBarMode.allCases) { Text($0.label).tag($0) } }
            }
            Section("Lumi") {
                LabeledContent("Gọi bạn là") { TextField("Tên của bạn", text: $app.settings.userName).multilineTextAlignment(.trailing) }
                Picker("Màu mắt", selection: $app.settings.lumiEyes) { ForEach(LumiEyes.allCases) { Text($0.label).tag($0) } }
                PageRow(page: .greetings)
                Toggle("Chào khi mở app", isOn: $app.settings.introOnOpen)
                Toggle("Mắt nhìn theo ngón tay", isOn: $app.settings.lumiGaze)
                Toggle("Chuyển động thưa khi pin yếu", isOn: $app.settings.lumiEase)
            }
            Section("Thao tác") {
                Toggle("Dùng một tay", isOn: $app.settings.oneHand)
                Toggle("Rung thật nhẹ", isOn: $app.settings.softTouch)
            }
        }
        .onChange(of: app.settings.look) { _, look in
            sounds.sfx("theme_switch")
            if look == .dark { sounds.track("night") }
        }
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
    }
}

/// Các lệnh iPhone đã gửi sang máy khác và kết quả. Chạm một dòng để xem câu trả lời.
private struct LogPage: View {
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
    @State private var opened: String?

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
        SettingsList {
            Section {
                Picker("Lọc", selection: $filter) { ForEach(Filter.allCases) { Text($0.rawValue).tag($0) } }
                    .pickerStyle(.segmented).labelsHidden()
            }
            Section { ForEach(list) { line($0) } }
        }
        .overlay { if list.isEmpty { Text("Chưa có lệnh nào").foregroundStyle(.secondary) } }
    }

    private func line(_ e: Entry) -> some View {
        let open = opened == e.id
        return Button { withAnimation(.snappy) { opened = open ? nil : e.id } } label: {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                StatusDot(color: tint(e.state)).alignmentGuide(.firstTextBaseline) { $0[.bottom] + 3 }
                VStack(alignment: .leading, spacing: 3) {
                    Text(e.prompt).foregroundStyle(Color.primary).lineLimit(open ? nil : 1)
                    Text([e.answer.device, e.state.label, open ? tier(e.answer) : ""].filter { !$0.isEmpty }.joined(separator: " · ")).font(.footnote).foregroundStyle(.secondary)
                    if open && e.state.finished && !e.answer.text.isEmpty { Text(e.answer.text).font(.subheadline).foregroundStyle(.secondary).padding(.top, 2) }
                }
                Spacer(minLength: 8)
                Text(e.at.formatted(.dateTime.day().month(.twoDigits).hour().minute().locale(.vi))).font(.footnote).foregroundStyle(.secondary)
            }
            .multilineTextAlignment(.leading).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }

    private func tier(_ m: Message) -> String { m.tier.map { $0 == "orange" ? "Tầng Cam" : "Tầng Xanh" } ?? "" }

    private func tint(_ s: CommandState) -> Color {
        switch s {
        case .done: return .green
        case .error, .rejected: return .red
        default: return .lumiOrange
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

/// Quyền app đang có. Chưa hỏi thì iPhone tự hỏi khi cần dùng lần đầu.
private struct AccessPage: View {
    @Environment(\.scenePhase) private var phase
    @Environment(\.openURL) private var openURL
    @State private var rights: [Right] = []

    var body: some View {
        SettingsList {
            Section { ForEach(rights) { line($0) } }
            Section {
                MainButton(title: "Mở Cài đặt iPhone") { if let u = URL(string: UIApplication.openSettingsURLString) { openURL(u) } }
            }
        }
        .task(id: phase) { rights = await Right.read() }
    }

    private func line(_ r: Right) -> some View {
        HStack(spacing: 10) {
            StatusDot(color: r.state == .on ? .green : r.state == .off ? .red : Color.secondary.opacity(0.4))
            Text(r.name)
            Spacer(minLength: 12)
            if r.state != .on { Text(r.state == .off ? "Đang tắt" : "Chưa hỏi").foregroundStyle(.secondary) }
        }
        .accessibilityElement(children: .combine).accessibilityValue(r.state == .on ? "Đã cho phép" : "")
    }
}

/// Một quyền iPhone mà GlassAgent dùng tới.
struct Right: Identifiable {
    enum State { case on, off, unasked }
    let name: String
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
            Right(name: "Micro", state: mic == .granted ? .on : mic == .denied ? .off : .unasked),
            Right(name: "Nhận giọng nói", state: speech == .authorized ? .on : speech == .notDetermined ? .unasked : .off),
            Right(name: "Máy ảnh", state: camera == .authorized ? .on : camera == .notDetermined ? .unasked : .off),
            Right(name: "Thêm ảnh", state: photos == .authorized ? .on : photos == .notDetermined ? .unasked : .off),
            Right(name: "Lời nhắc", state: reminders == .fullAccess ? .on : reminders == .notDetermined ? .unasked : .off),
            Right(name: "Lịch", state: calendar == .fullAccess || calendar == .writeOnly ? .on : calendar == .notDetermined ? .unasked : .off),
            Right(name: "Danh bạ", state: contacts == .notDetermined ? .unasked : [.denied, .restricted].contains(contacts) ? .off : .on),
            Right(name: "Thông báo", state: notes == .authorized || notes == .provisional ? .on : notes == .notDetermined ? .unasked : .off),
            Right(name: "Hoạt động trực tiếp", state: ActivityAuthorizationInfo().areActivitiesEnabled ? .on : .off),
        ]
    }
}

private struct WallpaperPage: View {
    @Environment(AppModel.self) private var app
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 12), count: 3)

    var body: some View {
        @Bindable var app = app
        ScrollView {
            Picker("Tự đổi hình nền", selection: $app.settings.wallpaperAuto) { ForEach(WallpaperAuto.allCases) { Text($0.label).tag($0) } }
                .pickerStyle(.segmented).labelsHidden().padding(.horizontal, 24).padding(.top, 12)
            LazyVGrid(columns: columns, spacing: 16) { ForEach(Theme.allCases) { tile($0) } }.padding(.horizontal, 24).padding(.vertical, 16)
        }
        .onChange(of: app.settings.wallpaperAuto) { sounds.sfx("theme_switch") }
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

private struct KeysPage: View {
    @Environment(AppModel.self) private var app
    @State private var provider = "gemini"
    @State private var text = ""
    @State private var note = ""
    @State private var testing: Set<String> = []

    var body: some View {
        SettingsList {
            Section {
                ForEach(Providers.all, id: \.self) { p in
                    ForEach((app.keys[p] ?? []).map { KeyRef(provider: p, key: $0) }, id: \.self) { line($0) }
                }
            }
            Section("Thêm key") {
                Picker("Hãng", selection: $provider) { ForEach(Providers.all, id: \.self) { Text(Providers.label($0)).tag($0) } }
                TextField("Dán key, mỗi dòng một key", text: $text, axis: .vertical)
                    .lineLimit(1...5).autocorrectionDisabled().textInputAutocapitalization(.never).privacySensitive()
                if !note.isEmpty { Text(note).font(.footnote).foregroundStyle(.secondary) }
                MainButton(title: "Thêm key", action: add).disabled(text.trimmed.isEmpty)
                if let u = URL(string: Providers.keyPage(provider)) { Link("Lấy key \(Providers.label(provider))", destination: u).foregroundStyle(Color.lumiAccent) }
            }
            Section { PageRow(page: .roles, value: app.settings.roleMode ? "Bật" : "Tắt") }
        }
        .scrollDismissesKeyboard(.interactively)
    }

    private func line(_ k: KeyRef) -> some View {
        let h = app.health[k.id]
        return HStack(spacing: 10) {
            StatusDot(color: dot(h))
            VStack(alignment: .leading, spacing: 2) {
                Text(Providers.label(k.provider))
                if let h, h.status != .ok || h.cooldownUntil > Date().timeIntervalSince1970 { Text(h.label()).font(.footnote).foregroundStyle(.secondary) }
            }
            Spacer(minLength: 12)
            Text(k.masked).font(.subheadline.monospaced()).foregroundStyle(.secondary).lineLimit(1)
            if testing.contains(k.id) {
                ProgressView().frame(width: 36, height: 36)
            } else {
                MoreMenu {
                    Button("Kiểm tra", systemImage: "checkmark.circle") { test(k) }
                    Button("Xóa", systemImage: "trash", role: .destructive) { app.removeKey(k) }
                }
            }
        }
    }

    private func dot(_ h: KeyHealth?) -> Color {
        guard let h, h.status != .unknown else { return Color.secondary.opacity(0.4) }
        if h.status == .invalid || h.status == .noCredit { return .red }
        return h.status == .ok && h.cooldownUntil <= Date().timeIntervalSince1970 ? .green : .lumiOrange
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

private struct ModelsPage: View {
    @Environment(AppModel.self) private var app
    @State private var onlyFree = false

    var body: some View {
        @Bindable var app = app
        SettingsList {
            Section {
                picker("Chat, Code Web", $app.settings.chatModel)
                picker("Agent", $app.settings.agentModel)
                Picker("Tạo ảnh", selection: $app.settings.imageModel) { ForEach(ImageMaker.models, id: \.self) { Text(ImageMaker.label($0)).tag($0) } }
                    .pickerStyle(.navigationLink)
            }
            Section { Toggle("Chỉ hiện model miễn phí", isOn: $onlyFree) }
        }
    }

    private func picker(_ title: String, _ value: Binding<String>) -> some View {
        Picker(title, selection: value) {
            ForEach(Providers.all, id: \.self) { p in
                let list = options(p, value.wrappedValue)
                if !list.isEmpty { Section(Providers.label(p)) { ForEach(list, id: \.self) { Text(Providers.modelLabel($0)).tag($0) } } }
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
private struct RolesPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        let all = app.config.allKeys
        SettingsList {
            Section {
                Toggle("Chế độ Key API", isOn: $app.settings.roleMode).disabled(all.isEmpty)
                Toggle("Tự xoay key", isOn: $app.settings.autoRotate)
            }
            if app.settings.roleMode {
                let assigned = app.config.assign()
                Section {
                    Picker("Điều phối", selection: $app.settings.coordinator) { ForEach(all, id: \.ref) { Text(name($0)).tag($0.ref) } }
                    ForEach(0..<KeyConfig.slotCount, id: \.self) { i in
                        Fold("Sub-Agent \(i + 1)", value: assigned.filled.first { $0.index == i }.map { Providers.label($0.key.provider) } ?? "Trống") { slot(i, all) }
                    }
                }
                Section {
                    Fold("Số lần gọi mỗi phút") {
                        RpmField(title: "Điều phối", value: $app.settings.coordinatorRpm)
                        ForEach(0..<KeyConfig.slotCount, id: \.self) { RpmField(title: "Sub-Agent \($0 + 1)", value: $app.settings.slots[$0].rpm) }
                        if !assigned.reserves.isEmpty { RpmField(title: "\(assigned.reserves.count) key dự phòng", value: $app.settings.reserveRpm) }
                    }
                }
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .onChange(of: app.settings.roleMode) { if app.config.coordinator == nil { app.settings.coordinator = all.first?.ref ?? "" } }
    }

    @ViewBuilder
    private func slot(_ i: Int, _ all: [KeyRef]) -> some View {
        @Bindable var app = app
        Picker("Key", selection: $app.settings.slots[i].key) {
            Text("Tự động").tag("")
            ForEach(all.filter { $0.ref != app.settings.coordinator }, id: \.ref) { Text(name($0)).tag($0.ref) }
        }
        .onChange(of: app.settings.slots[i].key) { app.settings.slots[i].model = "" }
        if let k = all.first(where: { $0.ref == app.settings.slots[i].key }) {
            Picker("Model", selection: $app.settings.slots[i].model) {
                Text("Mặc định").tag("")
                ForEach(app.models(k.provider).filter { !ModelQuota.isAuto($0) }, id: \.self) { Text($0).tag($0) }
            }
        }
    }

    private func name(_ k: KeyRef) -> String { Providers.label(k.provider) + " " + k.masked }
}

private struct RpmField: View {
    let title: String
    @Binding var value: Int

    var body: some View {
        LabeledContent(title) {
            TextField("Không giới hạn", text: Binding(
                get: { value == 0 ? "" : "\(value)" },
                set: { value = min(Int($0.filter(\.isNumber)) ?? 0, KeyConfig.maxRpm) }
            )).keyboardType(.numberPad).multilineTextAlignment(.trailing)
        }
    }
}

/// Hỏi Face ID và báo việc xong.
private struct SafetyPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        SettingsList {
            Toggle("Hỏi Face ID trước khi cho phép", isOn: Binding(get: { app.settings.faceID }, set: { on in
                guard !on else {
                    app.settings.faceID = true
                    return
                }
                // Tắt lớp bảo vệ thì cũng phải đúng là chủ máy.
                Task { if await Owner.confirm("Xác nhận để tắt việc hỏi Face ID.") { app.settings.faceID = false } }
            }))
            Toggle("Khóa GlassAgent khi mở app", isOn: Binding(get: { app.settings.appLock }, set: { on in
                if on {
                    if Owner.ready { app.settings.appLock = true } else { app.link.notice = "iPhone này chưa đặt mật mã nên chưa khóa được." }
                    return
                }
                Task { if await Owner.confirm("Bỏ khóa GlassAgent") { app.settings.appLock = false } }
            }))
            Toggle("Báo khi xong việc hoặc cần duyệt", isOn: $app.settings.notify)
        }
        .onChange(of: app.settings.notify) { _, on in if on { Notifier.ask() } }
    }
}

private struct AssistantPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        SettingsList {
            Section {
                Toggle("Đọc câu trả lời thành tiếng", isOn: $app.settings.speakReplies)
                Picker("Hỏi lại lệnh nhanh", selection: $app.settings.localConfirm) { ForEach(LocalGuess.Mode.allCases) { Text($0.label).tag($0) } }
            }
            Section {
                Fold("Gọi bằng Siri") {
                    Text("“Hey Siri, gọi GlassAgent”: mở trợ lý và nghe ngay.")
                    Text("“Hey Siri, hỏi GlassAgent”: hỏi hoặc nhờ việc, Siri đọc kết quả.")
                    Text("“Hey Siri, bảo máy tính bằng GlassAgent”: ra lệnh cho máy tính.")
                }
                NavigationLink("Gọi Lumi nhanh", value: "call")
                Fold("Câu nói mẫu") {
                    Text("Trên máy tính mở Chrome tìm giá vàng hôm nay")
                    Text("Nhắc tôi uống thuốc lúc 9 giờ tối")
                    Text("Thêm lịch họp thứ sáu lúc 2 giờ chiều")
                    Text("Chỉ đường tới hồ Gươm")
                }
            }
        }
    }
}

private struct UpdatePage: View {
    @Environment(\.openURL) private var openURL

    var body: some View {
        SettingsList {
            LabeledContent("Phiên bản", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion").map { "1.0 (\($0))" } ?? "")
            MainButton(title: "Tải bản mới nhất") {
                if let u = URL(string: "https://github.com/iamwuyt/glassagent-android/releases/tag/latest-ios") { openURL(u) }
            }
        }
    }
}
