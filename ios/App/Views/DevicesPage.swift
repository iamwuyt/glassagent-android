import GlassCore
import SwiftUI

extension LinkModel {
    /// Xanh là đang nối, cam là đang thử lại, xám là đã ngắt, đỏ là cần người dùng xử lý.
    var dot: Color {
        switch state {
        case .online: return .green
        case .connecting, .retrying: return .lumiOrange
        case .stopped: return .red
        case .off: return Color.secondary.opacity(0.4)
        }
    }
}

/// Cài đặt, trang Thiết bị: các máy đang nối, ghép máy mới và những thứ dùng chung.
struct DevicesPage: View {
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
        SettingsList {
            Section {
                if link.pairing == nil && !link.online { empty } else { pc }
                ForEach(link.phones) { p in
                    HStack(spacing: 10) {
                        StatusDot(color: .green)
                        Text(p.name)
                        Spacer(minLength: 12)
                        if p.caps.isEmpty { Text("Cần cập nhật app").foregroundStyle(.secondary) }
                    }
                }
                if link.online {
                    LanSceneView(names: link.lanNames, latency: link.latency)
                    if !link.secure { Text("Kết nối chưa mã hóa. Hãy cập nhật GlassAgent trên PC.").font(.footnote).foregroundStyle(.red) }
                } else if link.pairing != nil, link.state == .off {
                    MainButton(title: "Kết nối lại") { link.reconnect() }
                } else {
                    MainButton(title: "Quét mã QR") { scanning = true }
                }
            }
            if !link.online {
                if let apart { ApartSection(apart: apart) }
                Section { Fold("Nhập mã PIN") { PinRows() } }
            }
            if link.online || !link.clipboard.isEmpty {
                Section("Bộ nhớ tạm") {
                    if !link.clipboard.isEmpty {
                        Text(link.clipboard).foregroundStyle(.secondary).lineLimit(2)
                        Button("Sao chép vào iPhone") { UIPasteboard.general.string = link.clipboard }
                    }
                    if link.online { Button("Gửi nội dung vừa sao chép") { link.sendClipboard() } }
                }
            }
            Section {
                let owners = link.peers.filter { $0.caps.contains("keys") }
                if !owners.isEmpty {
                    Fold("Lấy API Key từ máy khác") {
                        ForEach(owners) { p in Button("Lấy key từ \(p.name)") { link.fetchKeys(from: p.id) }.disabled(link.askingKeys) }
                        if !link.keyNote.isEmpty { Text(link.keyNote).font(.footnote).foregroundStyle(.secondary) }
                    }
                }
                Fold("Tùy chọn đồng bộ") {
                    Toggle("Nhận lệnh từ máy khác", isOn: $app.settings.acceptCommands)
                    Toggle("Nhận ảnh, video", isOn: $app.settings.receiveFiles)
                    Toggle("Tự nhận nội dung sao chép từ PC", isOn: $app.settings.takeClipboard)
                    Toggle("Cho máy khác lấy key của iPhone", isOn: $app.settings.shareKeys)
                }
            }
        }
        .task(id: link.online) { await watchNetwork() }
        .sheet(isPresented: $scanning) { ScannerView() }
    }

    private var empty: some View {
        VStack(spacing: 18) {
            LumiView(size: 116, light: app.settings.look.scheme(over: app.wallpaper) == .light)
            Text("Chưa nối máy nào").font(.title3.weight(.medium))
        }
        .frame(maxWidth: .infinity).padding(.vertical, 40)
    }

    private var pc: some View {
        HStack(spacing: 10) {
            StatusDot(color: link.dot)
            VStack(alignment: .leading, spacing: 2) {
                Text(link.name(of: "pc"))
                if !link.online { Text(link.stateText).font(.footnote).foregroundStyle(.secondary) }
            }
            Spacer(minLength: 12)
            if link.online && link.latency > 0 { Text("LAN \(link.latency) ms").foregroundStyle(.secondary) }
            MoreMenu {
                if link.state != .off { Button("Ngắt kết nối", systemImage: "xmark") { link.disconnect() } }
                Button("Quét mã QR khác", systemImage: "qrcode.viewfinder") { scanning = true }
                Button("Quên máy tính này", systemImage: "trash", role: .destructive) { link.forget() }
            }
        }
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
                    Text("Nối iPhone vào cùng Wi-Fi với PC, không dùng 5G hay Wi-Fi khách.").font(.footnote).foregroundStyle(.secondary)
                }
            }
            LabeledContent(link.name(of: "pc"), value: apart.pc)
            LabeledContent("iPhone này", value: apart.phone.isEmpty ? "Đang dùng 5G di động" : apart.phone)
            Button("Đã chuyển cùng Wi-Fi · Quét lại") { link.reconnect() }
        }
    }
}

/// Ghép với PC bằng địa chỉ và mã PIN khi không quét được QR.
private struct PinRows: View {
    @Environment(LinkModel.self) private var link
    @State private var host = ""
    @State private var pin = ""
    @State private var note = ""
    @State private var busy = false

    var body: some View {
        let at = PinPairing.address(host)
        Group {
            TextField("Địa chỉ, ví dụ 192.168.1.42", text: $host).keyboardType(.numbersAndPunctuation).autocorrectionDisabled().textInputAutocapitalization(.never)
            TextField("Mã PIN 6 số", text: $pin).keyboardType(.numberPad)
                .onChange(of: pin) { _, v in pin = String(v.filter(\.isNumber).prefix(6)) }
            Button(busy ? "Đang kết nối…" : "Kết nối bằng mã PIN") { if let at { connect(at.host, at.port) } }
                .disabled(at == nil || pin.count != 6 || busy)
            if let why = problem(at?.host) { Text(why).font(.footnote).foregroundStyle(.secondary) }
        }
    }

    private func problem(_ host: String?) -> String? {
        if !note.isEmpty { return note }
        return host.flatMap { PinPairing.otherNetwork($0) }.map { "iPhone đang ở mạng \($0), khác mạng của PC. Hãy nối cả hai vào cùng một Wi-Fi." }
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
