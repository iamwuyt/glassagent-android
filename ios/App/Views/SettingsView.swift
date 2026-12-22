import GlassCore
import SwiftUI

struct SettingsView: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        @Bindable var app = app
        NavigationStack {
            List {
                Section {
                    NavigationLink { KeysPage() } label: { row("API Key", "key", "\(app.config.allKeys.count) key") }
                    NavigationLink { RolesPage() } label: { row("Chế độ Key API", "point.3.connected.trianglepath.dotted", app.settings.roleMode ? "Bật" : "Tắt") }
                    NavigationLink { ModelsPage() } label: { row("Model", "cpu", app.settings.chatModel) }
                }
                Section {
                    NavigationLink { LinkPage() } label: { row("Kết nối", "desktopcomputer.and.arrow.down", link.online ? "Đã nối" : "Chưa nối") }
                    NavigationLink { AssistantPage() } label: { row("Trợ lý và Siri", "waveform", "") }
                }
                Section("Giao diện") {
                    TextField("Tên của bạn", text: $app.settings.userName)
                    Picker("Màu giao diện", selection: $app.settings.look) { ForEach(Look.allCases) { Text($0.label).tag($0) } }
                    NavigationLink { WallpaperPage() } label: { row("Hình nền", "photo", app.settings.theme.label) }
                    NavigationLink { SoundPage() } label: { row("Âm thanh", "speaker.wave.2", app.settings.soundOn ? "Bật" : "Tắt") }
                    Toggle("Lumi chào khi mở app", isOn: $app.settings.introOnOpen)
                    Button("Xem lại hướng dẫn 8 bước") { app.replayTour() }
                }
                Section {
                    LabeledContent("Phiên bản", value: Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion").map { "1.0 (\($0))" } ?? "")
                    Link("Tải bản mới nhất", destination: URL(string: "https://github.com/iamwuyt/glassagent-android/releases/tag/latest-ios")!)
                }
            }
            .navigationTitle("Cài đặt").navigationBarTitleDisplayMode(.inline)
            .onChange(of: app.settings.look) { _, look in
                sounds.sfx("theme_switch")
                if look == .dark { sounds.track("night") }
            }
            .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Đóng") { dismiss() } } }
        }
    }

    private func row(_ title: String, _ icon: String, _ value: String) -> some View {
        LabeledContent { Text(value).lineLimit(1) } label: { Label(title, systemImage: icon) }
    }
}

struct WallpaperPage: View {
    @Environment(AppModel.self) private var app
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 12), count: 3)

    var body: some View {
        ScrollView {
            LazyVGrid(columns: columns, spacing: 16) { ForEach(Theme.allCases) { tile($0) } }.padding(16)
        }
        .navigationTitle("Hình nền").navigationBarTitleDisplayMode(.inline)
    }

    private func tile(_ t: Theme) -> some View {
        let on = app.settings.theme == t
        let shape = RoundedRectangle(cornerRadius: 16)
        return Button {
            app.settings.theme = t
            sounds.sfx("theme_switch")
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
        List {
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

    var body: some View {
        @Bindable var app = app
        List {
            Section("Chat và trợ lý giọng nói") { picker($app.settings.chatModel) }
            Section("Agent") { picker($app.settings.agentModel) }
        }
        .navigationTitle("Model").navigationBarTitleDisplayMode(.inline)
    }

    private func picker(_ value: Binding<String>) -> some View {
        Picker("Model", selection: value) {
            ForEach(Providers.all, id: \.self) { p in
                Section(Providers.label(p)) { ForEach(options(p, value.wrappedValue), id: \.self) { Text($0).tag($0) } }
            }
        }
        .pickerStyle(.navigationLink)
    }

    private func options(_ p: String, _ selected: String) -> [String] {
        let list = app.models(p)
        return Providers.providerOf(selected) == p && !list.contains(selected) ? [selected] + list : list
    }
}

/// Một key Điều phối, 5 ô Sub-Agent, giới hạn số lần gọi mỗi phút.
struct RolesPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        let all = app.config.allKeys
        List {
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

struct LinkPage: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @State private var scanning = false

    var body: some View {
        @Bindable var app = app
        List {
            Section {
                Label(link.stateText, systemImage: link.online ? "checkmark.circle.fill" : "circle.dashed").foregroundStyle(link.online ? .green : .secondary)
                if link.online { Label(link.secure ? "Đã mã hóa" : "Chưa mã hóa, hãy cập nhật GlassAgent trên PC", systemImage: link.secure ? "lock.fill" : "lock.open") }
                Button("Quét mã QR trên PC", systemImage: "qrcode.viewfinder") { scanning = true }
                if link.pairing != nil {
                    if link.state == .off { Button("Kết nối lại", systemImage: "arrow.clockwise") { link.reconnect() } } else { Button("Ngắt kết nối", systemImage: "xmark") { link.disconnect() } }
                    Button("Quên máy tính này", systemImage: "trash", role: .destructive) { link.forget() }
                }
            } footer: { Text("iPhone và máy tính cần cùng mạng Wi-Fi. Android cũng nối vào cùng máy tính thì cả ba máy ra lệnh được cho nhau.") }
            if !link.online { PinSection() }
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
                if !link.clipboard.isEmpty {
                    Text(link.clipboard).lineLimit(4)
                    Button("Sao chép vào iPhone", systemImage: "doc.on.doc") { UIPasteboard.general.string = link.clipboard }
                }
            } header: { Text("Bộ nhớ tạm") } footer: { Text("Nội dung sao chép trên PC hiện ở đây.") }
        }
        .navigationTitle("Kết nối").navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $scanning) { ScannerView() }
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

struct AssistantPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        List {
            Section { Toggle("Đọc câu trả lời thành tiếng", isOn: $app.settings.speakReplies) }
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
}
