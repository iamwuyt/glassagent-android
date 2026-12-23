import GlassCore
import UIKit
import UniformTypeIdentifiers

/// Đoạn chữ vừa copy trên iPhone. Nội dung chỉ được đọc khi có lệnh; iPhone tự hỏi người dùng mỗi lần đọc.
@MainActor
enum Clips {
    private static let board = UIPasteboard.general
    /// Lần đổi gần nhất do chính GlassAgent ghi.
    private static var mine = -1

    static func read() -> String? { board.string.flatMap { $0.trimmed.isEmpty ? nil : $0 } }

    static func write(_ text: String) {
        board.string = text
        mine = board.changeCount
    }

    static var blank: Bool { !board.hasStrings && !board.hasURLs && !board.hasImages }

    /// Mật khẩu: không theo Handoff sang máy khác và tự biến mất sau 10 phút.
    static func writeSecret(_ text: String) {
        board.setItems([[UTType.utf8PlainText.identifier: text]], options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(600)])
        mine = board.changeCount
    }

    static var items: [[String: Any]] {
        get { board.items }
        set {
            board.items = newValue
            mine = board.changeCount
        }
    }

    /// Gợi ý cho đoạn vừa copy trong hai phút. Chỉ hỏi iPhone đó có phải link không, không đọc nội dung.
    static func chips() async -> [(label: String, say: String)] {
        let count = board.changeCount, saved = UserDefaults.standard
        if saved.object(forKey: "clipCount") as? Int != count {
            saved.set(count, forKey: "clipCount")
            saved.set(Date().timeIntervalSince1970, forKey: "clipSeen")
        }
        guard count != mine, Date().timeIntervalSince1970 - saved.double(forKey: "clipSeen") < 120, board.hasStrings || board.hasURLs else { return [] }
        let want: Set<UIPasteboard.DetectionPattern> = [.probableWebURL]
        let link: Bool = await withCheckedContinuation { c in
            board.detectPatterns(for: want) { r in c.resume(returning: (try? r.get())?.isEmpty == false) }
        }
        return link ? LocalActions.copiedLink : LocalActions.copiedText
    }
}

/// Các tác vụ của Đợt 5: đoạn vừa copy, trang web, ảnh và ghi âm, việc nhiều máy, chuỗi việc.
extension LocalRunner {
    static let noClip = "Clipboard chưa có chữ nào, hoặc bạn chưa cho GlassAgent dán. Bạn copy đoạn cần làm rồi ra lệnh lại nhé."
    private static let noLink = "Đoạn vừa copy không có link nào."
    static let offline = "Chưa kết nối với máy tính. Mở Cài đặt, mục Kết nối PC LAN để quét mã QR nhé."
    private static let daily = [("Gmail", "https://mail.google.com"), ("Drive", "https://drive.google.com"), ("YouTube", "https://www.youtube.com"), ("Maps", "https://www.google.com/maps")]
    private static let looks = ["light": "chuyển giao diện sáng", "liquid": "chuyển giao diện kính lỏng", "dark": "chuyển giao diện tối"]
    private static let maxQR = 1200

    /// nil: không thuộc nhóm này.
    func extra(_ m: LocalMatch) async -> Reply? {
        switch m.id {
        case "31", "32", "33", "34", "35", "36", "37", "38": return clip(m)
        case "51":
            return Reply(text: "iPhone chỉ cho mở từng trang một. Bạn chạm vào trang cần mở:\n" + Self.daily.map { "- [\($0.0)](\($0.1))" }.joined(separator: "\n"))
        case "59":
            guard active else { return .fail(Self.wake) }
            guard let url = m.args["url"] ?? Clips.read().flatMap({ LocalText.links($0).first }) else { return .fail(Self.noLink) }
            // Không bao giờ mở tệp hay lệnh lạ từ clipboard.
            guard let u = URL(string: url), ["http", "https"].contains(u.scheme?.lowercased() ?? "") else { return .fail("Link này iPhone không mở được.") }
            return await open([url], "Đã mở \(url)", "Không mở được link này.")
        case "66": return await toPDF(m)
        case "68": return await record(m)
        case "69": return await scan(m)
        case "71": return await sendClipboard(m)
        case "72":
            guard active else { return .fail(Self.wake) }
            guard let url = Clips.read().flatMap({ LocalText.links($0).first }) else {
                return .fail(Self.noLink + " Bạn bấm Chia sẻ, Sao chép trong Safari rồi ra lệnh lại nhé.")
            }
            return await onPC("mở \(url)", "Đã mở \(url) trên máy tính.")
        case "73": return await sendPhoto()
        case "74": return sense(m, "micro", app.link.senses.micOn) { [app] in app.link.senses.setMic($0) }
        case "75": return sense(m, "webcam", app.link.senses.cameraOn) { [app] in app.link.senses.setCamera($0) }
        case "76":
            guard app.link.online else { return .fail(Self.offline) }
            let pc = "\(app.link.name(of: "pc")): " + (app.link.latency > 0 ? "\(app.link.latency) ms" : "chưa trả lời")
            return Reply(text: "Độ trễ trong mạng nhà:\n" + ([pc] + app.link.phones.map { "\($0.name): đang nối qua máy tính" }).joined(separator: "\n"))
        case "77": return await find(m)
        case "78":
            let here = await step("04", m.op)()
            let n = await app.link.tell(m.op == "on" ? "bật không làm phiền" : "tắt không làm phiền")
            return Reply(text: here.text + Self.also(n), ok: here.ok || n > 0)
        case "79":
            guard app.link.online else { return .fail(Self.offline) }
            guard active else { return .fail(Self.wake) }
            sounds.sfx("ask")
            let what = "Khóa màn hình \(app.link.name(of: "pc")) ngay bây giờ. Mở lại phải nhập mật khẩu hoặc mã PIN của máy tính."
            guard await ask.allowed(.init(text: what)) else { return .fail("Bạn không cho phép nên mình chưa làm gì cả.") }
            return await onPC("khóa màn hình", "Đã khóa máy tính.")
        case "80":
            let before = app.settings.look
            let here = await step("08", m.op)()
            let n = await app.link.tell(Self.looks[m.op] ?? "")
            if n > 0 {
                undo.push(m.name) { [app] in
                    app.settings.look = before
                    _ = await app.link.tell(Self.looks[before.rawValue] ?? "")
                }
            }
            return Reply(text: here.text + Self.also(n), ok: here.ok)
        case "91", "92", "93", "94", "96", "97": return await macro(m)
        default: return nil
        }
    }

    // MARK: Đoạn vừa copy

    private func clip(_ m: LocalMatch) -> Reply {
        guard active else { return .fail(Self.wake) }
        guard let old = Clips.read() else { return .fail(Self.noClip) }
        func put(_ new: String) {
            let items = Clips.items
            Clips.write(new)
            undo.push(m.name) { Clips.items = items }
        }
        func swap(_ new: String, _ done: String, _ same: String) -> Reply {
            guard new != old else { return Reply(text: same) }
            put(new)
            return Reply(text: done + "\n" + LocalText.short(new))
        }
        switch m.id {
        case "31":
            // Ghi lại dạng chữ thuần làm mất phông, màu và nền kể cả khi chữ không đổi.
            put(LocalText.plain(old))
            return Reply(text: "Đã bỏ định dạng, bạn dán là ra chữ thuần.")
        case "32":
            let name = ["upper": "CHỮ HOA", "lower": "chữ thường"][m.op] ?? "Hoa Chữ Cái Đầu"
            return swap(LocalText.recase(old, m.op), "Đã đổi sang \(name), sẵn sàng để dán:", "Đoạn vừa copy đã là \(name) rồi.")
        case "33": return swap(LocalText.tidy(old), "Đã xóa dòng trống và khoảng trắng thừa, sẵn sàng để dán:", "Đoạn vừa copy đã gọn rồi.")
        case "34":
            let c = LocalText.count(old)
            return Reply(text: "Đoạn vừa copy có \(c.words) từ, \(c.chars) ký tự (\(c.solid) nếu không tính khoảng trắng) và \(c.lines) dòng.")
        case "35": return swap(LocalText.ampersand(old), "Đã đổi & thành và, sẵn sàng để dán:", "Đoạn vừa copy không có dấu & nào.")
        case "36":
            guard !LocalText.links(old).isEmpty else { return .fail(Self.noLink) }
            return swap(LocalText.cleanLinks(old), "Đã bỏ mã theo dõi, sẵn sàng để dán:", "Link này không có mã theo dõi nào.")
        case "37":
            let text = old.trimmed
            guard text.count <= Self.maxQR else { return .fail("Đoạn vừa copy dài quá, mã QR chỉ chứa gọn được khoảng \(Self.maxQR) ký tự.") }
            guard let png = Self.qr(text), let file = Pictures.save(png) else { return .fail("Không tạo được mã QR cho đoạn này.") }
            return Reply(text: "Mã QR của: \(LocalText.short(text))", image: file)
        default:
            let to = Kept.url(Kept.name("Ghi chú", "txt"))
            guard (try? Data(old.utf8).write(to: to, options: .atomic)) != nil else { return .fail("Không lưu được ghi chú. Kiểm tra dung lượng trống của iPhone.") }
            return kept(to, m, "Đã lưu vào \(Kept.place): \(to.lastPathComponent)")
        }
    }

    private static func qr(_ text: String) -> Data? {
        guard let f = CIFilter(name: "CIQRCodeGenerator") else { return nil }
        f.setValue(Data(text.utf8), forKey: "inputMessage")
        f.setValue("M", forKey: "inputCorrectionLevel")
        guard let code = f.outputImage, let cg = CIContext().createCGImage(code, from: code.extent) else { return nil }
        // Phóng to nguyên ô và chừa viền trắng để máy khác quét được.
        let side = CGFloat(900), edge = CGFloat(72)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: side, height: side), format: format).pngData { c in
            UIColor.white.setFill()
            c.fill(CGRect(x: 0, y: 0, width: side, height: side))
            c.cgContext.interpolationQuality = .none
            UIImage(cgImage: cg).draw(in: CGRect(x: edge, y: edge, width: side - 2 * edge, height: side - 2 * edge))
        }
    }

    /// Tệp vừa tạo: hoàn tác là xóa đi.
    func kept(_ url: URL, _ m: LocalMatch, _ text: String) -> Reply {
        undo.push(m.name) { try? FileManager.default.removeItem(at: url) }
        return Reply(text: text)
    }

    // MARK: Ảnh, giấy tờ, ghi âm

    private func toPDF(_ m: LocalMatch) async -> Reply {
        guard active, let top = Self.top() else { return .fail(Self.wake) }
        guard let r = await SystemPick.images(from: top, limit: 50, edge: 2000) else { return .fail("Bạn chưa chọn ảnh nào.") }
        return book(r.pages, "Ảnh ghép", m, "Đã ghép \(r.pages.count) ảnh thành", r.missed > 0 ? " Có \(r.missed) ảnh bị hỏng nên mình bỏ qua." : "")
    }

    private func scan(_ m: LocalMatch) async -> Reply {
        do { return book(try await scanned(), "Quét tài liệu", m, "Đã lưu bản quét vào", "") } catch { return .fail((error as? Stop)?.text ?? "Không quét được.") }
    }

    /// Các trang vừa quét bằng máy ảnh.
    func scanned() async throws -> [Data] {
        let top = try screen()
        guard SystemPick.canScan else { throw Stop("Máy này không có trình quét giấy tờ.") }
        guard let pages = await SystemPick.scan(from: top) else { throw Stop("Bạn đã hủy quét.") }
        return pages
    }

    private func book(_ pages: [Data], _ what: String, _ m: LocalMatch, _ done: String, _ extra: String) -> Reply {
        guard !pages.isEmpty else { return .fail("Không đọc được ảnh nào.") }
        let to = Kept.url(Kept.name(what, "pdf"))
        guard (try? Shots.pdf(pages, to: to)) != nil else { return .fail("Không lưu được PDF. Kiểm tra dung lượng trống của iPhone.") }
        return kept(to, m, "\(done) \(to.lastPathComponent) (\(Kept.size(to))), nằm trong \(Kept.place).\(extra)")
    }

    private func record(_ m: LocalMatch) async -> Reply {
        if m.op == "stop" { return stopMemo() }
        if memo.since != nil { return Reply(text: "Mình đang ghi âm rồi. Nói \"dừng ghi âm\" để lưu.") }
        if let why = await memo.begin() { return .fail(why) }
        return Reply(text: "Đang ghi âm. Nói hoặc gõ \"dừng ghi âm\" để lưu.")
    }

    func stopMemo() -> Reply {
        guard memo.since != nil else { return .fail("Hiện không có bản ghi âm nào đang chạy.") }
        guard let r = memo.finish() else { return .fail("Bản ghi quá ngắn nên không có gì để lưu.") }
        undo.push("Ghi âm") { try? FileManager.default.removeItem(at: r.url) }
        return Reply(text: "Đã lưu bản ghi âm \(LocalClock.spokenLength(r.seconds)) vào \(Kept.place): \(r.url.lastPathComponent)")
    }

    // MARK: Nhiều máy

    static func also(_ n: Int) -> String { n > 0 ? " Đã nhờ \(n) máy khác làm cùng." : " Chưa có máy nào khác nhận được lệnh này nên chỉ làm trên iPhone." }

    /// Nhờ máy tính chạy một lệnh trong bộ lệnh tại máy của nó.
    func onPC(_ phrase: String, _ done: String) async -> Reply {
        guard app.link.online else { return .fail(Self.offline) }
        let r = await app.link.askPC(phrase)
        return r.ok ? Reply(text: done) : .fail(r.text)
    }

    private func sendClipboard(_ m: LocalMatch) async -> Reply {
        guard active else { return .fail(Self.wake) }
        guard app.link.online else { return .fail(Self.offline) }
        let phones = app.link.phones.filter { $0.caps.contains("clipboard") }
        if m.op != "pc", phones.isEmpty { return .fail("Chưa có điện thoại nào khác đang nối.") }
        guard let text = Clips.read() else { return .fail(Self.noClip) }
        guard text.utf16.count <= 100_000 else { return .fail("Đoạn vừa copy dài quá nên không gửi qua clipboard được.") }
        guard await app.link.share(clipboard: text, to: m.op == "pc" ? "pc" : "all") else { return .fail("Không gửi được, vừa mất kết nối.") }
        return Reply(text: "Đã gửi đoạn vừa copy sang " + (m.op == "pc" ? "máy tính." : phones.map(\.name).joined(separator: ", ") + "."))
    }

    func sendPhoto(shot: Bool = false) async -> Reply {
        guard active else { return .fail(Self.wake) }
        guard app.link.online else { return .fail(Self.offline) }
        do {
            let file = try await LastPhoto.copy(screen: shot)
            app.link.send(file, to: "pc")
            return Reply(text: "Đang gửi ảnh \(shot ? "chụp màn hình gần nhất" : "mới nhất trong thư viện") sang máy tính.")
        } catch LastPhoto.Problem.denied {
            return .fail("GlassAgent chưa được xem ảnh. Mở Cài đặt iPhone, Quyền riêng tư, Ảnh để bật.")
        } catch { return .fail(shot ? "Chưa có ảnh chụp màn hình nào trong máy." : "Không thấy ảnh nào trong thư viện mà GlassAgent được xem.") }
    }

    /// Dùng micro hoặc máy ảnh của iPhone cho máy tính. iOS chỉ cho chạy khi GlassAgent đang mở.
    private func sense(_ m: LocalMatch, _ name: String, _ live: Bool, _ set: @escaping (Bool) -> Void) -> Reply {
        if m.op == "off" {
            set(false)
            return Reply(text: live ? "Đã tắt \(name) cho máy tính." : "iPhone đang không làm \(name) cho máy tính.")
        }
        guard active else { return .fail(Self.wake) }
        guard app.link.online else { return .fail(Self.offline) }
        if live { return Reply(text: "iPhone đang làm \(name) cho máy tính rồi.") }
        set(true)
        undo.push(m.name) { set(false) }
        return Reply(text: "iPhone đang làm \(name) cho máy tính. Giữ GlassAgent mở trên màn hình nhé.")
    }

    private func find(_ m: LocalMatch) async -> Reply {
        if m.op == "here" {
            guard active, sounds.ring() else { return .fail("iPhone này chưa đổ chuông được. Mở GlassAgent rồi thử lại nhé.") }
            Task {
                _ = await ask.allowed(.init(title: "Máy đang ở đây", text: "Có người đang tìm iPhone này.", yes: "Tắt chuông", no: nil))
                sounds.stopRing()
            }
            return Reply(text: "Đang đổ chuông. Bấm Tắt chuông khi đã tìm thấy.")
        }
        if m.args["to"] == "pc" { return await onPC("đổ chuông máy này", "Máy tính đang đổ chuông. Bấm Tắt chuông trên máy tính khi đã tìm thấy.") }
        guard app.link.online else { return .fail(Self.offline) }
        guard !app.link.phones.isEmpty else { return .fail("Chưa có điện thoại nào khác đang nối.") }
        let n = await app.link.tell("đổ chuông máy này", to: app.link.phones)
        return n > 0 ? Reply(text: "Đang đổ chuông trên \(n) điện thoại. Tắt chuông trên máy đó khi đã tìm thấy.")
            : .fail("Điện thoại đang nối dùng bản cũ, hãy cập nhật app GlassAgent trên điện thoại đó.")
    }

    // MARK: Chuỗi việc

    private func macro(_ m: LocalMatch) async -> Reply {
        guard active else { return .fail(Self.wake) }
        let quiet = shortcutStep("04", "on", say: "bật không làm phiền", done: "Đang bật Không làm phiền.")
        let sec = m.args["sec"] ?? "1800"
        switch m.id {
        case "91": return await startDay(m)
        case "92": return await chain(m.name, [step("41", "", ["sec": sec, "what": "focus"]), quiet])
        case "93":
            return await chain(m.name, [quiet, {
                self.wait { if !(await self.openMeeting()) { self.app.link.notice = "Không mở được Zoom, Google Meet hay Microsoft Teams." } }
                return Reply(text: "Đang mở ứng dụng họp: Zoom, Google Meet hoặc Microsoft Teams, cái nào có trên máy. Vào họp rồi bạn nhớ xem micro có đang tắt tiếng không nhé.")
            }])
        case "94":
            let length = Int(sec) ?? 1800
            var steps: [() async -> Reply] = [{
                switch await LocalTimers.add(.alarm, "Hết giờ nghỉ trưa", at: Date().addingTimeInterval(Double(length))) {
                case .alarm: return Reply(text: "Mình gọi bạn dậy sau \(LocalClock.spokenLength(length)), chuông vẫn kêu dù đang gạt im lặng.")
                case .notification: return Reply(text: "Mình gọi bạn dậy sau \(LocalClock.spokenLength(length)) bằng một thông báo ngắn, đang gạt im lặng thì không kêu.")
                case .silent: return .fail("GlassAgent chưa được gửi thông báo nên không báo giờ được.")
                }
            }, shortcutStep("02", "on", say: "tắt tiếng", done: "Đang tắt tiếng iPhone.")]
            if app.link.online {
                steps.append {
                    let n = await self.app.link.tell("tắt màn hình", to: self.app.link.peers.filter { $0.id == "pc" })
                    return n > 0 ? Reply(text: "Đã nhờ máy tính tắt màn hình.") : .fail("máy tính chưa nhận lệnh tắt màn hình.")
                }
            }
            return await chain(m.name, steps)
        case "96":
            let on = m.op == "on"
            let focus = on ? quiet : shortcutStep("04", "off", say: "tắt không làm phiền", done: "Đang tắt Không làm phiền.")
            return await chain(m.name, [step("08", on ? "dark" : "light"), step("03", on ? "down" : "up", ["n": "25"]), focus])
        default:
            let glass = app.settings.look == .liquid ? [step("08", "light")] : []
            return await chain(m.name, glass + [step("03", "set", ["n": "30"]), shortcutStep("10", "on", say: "bật tiết kiệm pin", done: "Đang bật Chế độ nguồn điện thấp.")])
        }
    }

    private func startDay(_ m: LocalMatch) async -> Reply {
        if m.op == "save" {
            guard let link = AppLink.named(m.args["app"] ?? "") else {
                return .fail("Mình chưa biết cách mở ứng dụng này trên iPhone. Bạn thử Google Sheets, Google Docs, Gmail hoặc Zalo nhé.")
            }
            let before = app.settings.workApp
            app.settings.workApp = link.names[0]
            undo.push(m.name) { [app] in app.settings.workApp = before }
            return Reply(text: "Đã nhớ ứng dụng làm việc của bạn là \(link.names[0]). Mỗi lần nói \"bắt đầu ngày mới\" mình sẽ mở nó.")
        }
        // iPhone chỉ mở được một ứng dụng mỗi lần: ứng dụng làm việc nếu đã chọn, không thì Lịch.
        let work = app.settings.workApp
        let opener = work.isEmpty ? step("49") : step("171", "", ["app": work])
        let r = await chain(m.name, [step("08", "light"), opener], head: "Chúc bạn ngày mới tốt lành.")
        return work.isEmpty ? Reply(text: r.text + "\nMuốn mở ứng dụng làm việc thay cho Lịch, bạn gõ một lần, ví dụ: \"app làm việc là Google Sheets\".") : r
    }

    private func openMeeting() async -> Bool {
        for id in ["zoom", "meet", "teams"] {
            if let u = AppLink.all.first(where: { $0.id == id }).flatMap({ URL(string: $0.open) }), await UIApplication.shared.open(u) { return true }
        }
        return await UIApplication.shared.open(URL(string: "https://meet.google.com")!)
    }
}
