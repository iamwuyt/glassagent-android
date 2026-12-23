import AVFoundation
import GlassCore
import Photos
import SwiftUI
import UIKit

/// Giữ màn hình không tự tắt khi GlassAgent đang mở. Nhiều việc cùng xin thì việc cuối cùng xong mới thả.
@MainActor
enum Awake {
    enum Reason { case files, calm, asked }

    private static var reasons: Set<Reason> = []
    private static var end: Task<Void, Never>?

    static var asked: Bool { reasons.contains(.asked) }

    static func set(_ reason: Reason, _ on: Bool) {
        if on { reasons.insert(reason) } else { reasons.remove(reason) }
        UIApplication.shared.isIdleTimerDisabled = !reasons.isEmpty
    }

    static func hold(seconds: Int) {
        letGo()
        set(.asked, true)
        end = Task {
            try? await Task.sleep(for: .seconds(seconds))
            if !Task.isCancelled { set(.asked, false) }
        }
    }

    static func letGo() {
        end?.cancel()
        end = nil
        set(.asked, false)
    }
}

/// Lệnh đổi nét mặt từ câu nói; mọi Lumi đang hiện đều làm theo.
@MainActor
@Observable
final class LumiAsk {
    static let shared = LumiAsk()
    private(set) var count = 0
    private(set) var rest = false

    func change(rest: Bool) {
        self.rest = rest
        count += 1
    }
}

/// Các tác vụ 101 đến 200: tài liệu, ảnh, mạng, sổ tay, thư giãn, điều khiển máy tính và quản lý GlassAgent.
/// Cùng câu chữ với các tệp *Actions.kt trên Android.
extension LocalRunner {
    private static let web: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 10
        c.timeoutIntervalForResource = 10
        return URLSession(configuration: c)
    }()

    /// Lý do không làm được, để cả nhóm trả lời theo cùng một cách.
    private struct Stop: Error { let text: String }

    /// nil: không thuộc nhóm này.
    func twoHundred(_ m: LocalMatch) async -> Reply? {
        do {
            switch m.id {
            case "101": return try await mergePDF(m)
            case "110": return try await aboutPDF()
            case "107", "142", "144": return try recode(m)
            case "121", "124", "126", "127": return try await editPhotos(m)
            case "129": return try await photoGrid(m)
            case "131": return whereAmI()
            case "134":
                guard active else { return .fail(Self.wake) }
                Clips.writeSecret(DayBook.password())
                return Reply(text: "Đã tạo mật khẩu 16 ký tự, bạn dán vào chỗ cần dùng và lưu lại ngay nhé. Mật khẩu chỉ nằm trong clipboard của iPhone 10 phút: mình không hiện, không ghi lại và không gửi sang máy khác.")
            case "138": return try await alive(m.args["site"] ?? "")
            case "139": return await unlink()
            case "145":
                guard active else { return .fail(Self.wake) }
                let id = UUID().uuidString.lowercased(), items = Clips.items
                Clips.write(id)
                undo.push(m.name) { Clips.items = items }
                return Reply(text: "Đã tạo và chép mã \(id)")
            case "146": return try unix(m)
            case "153", "173", "175": return Reply(text: Self.byHand(m))
            case "155", "156", "157", "158", "160", "163", "164": return try comfort(m)
            case "161", "162", "165", "167", "168": return try daily(m)
            case "166":
                let seconds = LocalTimers.focusSeconds
                return Reply(text: seconds < 60 ? "Hôm nay bạn chưa có phiên tập trung nào. Nói \"tập trung 25 phút\" để bắt đầu nhé."
                    : "Hôm nay bạn đã tập trung \(LocalClock.spokenLength(seconds / 60 * 60)).")
            case "169": return Reply(text: try DayBook.bill(m))
            case "170": return Reply(text: DayBook.workdays(Date()))
            case "172": return try await scanCode(m)
            case "181", "182", "183", "184", "185", "186", "187", "188", "189", "190": return try await remote(m)
            case "191", "192", "193", "194", "195", "196", "197", "198", "199", "200": return try await admin(m)
            default: return nil
            }
        } catch let e as Stop { return .fail(e.text)
        } catch let e as DayBook.Problem { return .fail(e.text)
        } catch { return .fail("Không làm được: \(error.localizedDescription)") }
    }

    // MARK: Tài liệu và mã

    private func screen() throws -> UIViewController {
        guard active, let top = Self.top() else { throw Stop(text: Self.wake) }
        return top
    }

    private func pdfs(many: Bool) async throws -> [URL] {
        guard let files = await FilePick.open([.pdf], many: many, on: try screen()), !files.isEmpty else { throw Stop(text: "Bạn chưa chọn tệp nào.") }
        return files
    }

    private func mergePDF(_ m: LocalMatch) async throws -> Reply {
        let files = try await pdfs(many: true)
        guard files.count > 1 else { throw Stop(text: "Bạn chọn từ hai tệp PDF trở lên để gộp nhé.") }
        let sorted = files.sorted { $0.lastPathComponent.localizedStandardCompare($1.lastPathComponent) == .orderedAscending }
        let to = Kept.url(Kept.name("Gộp", "pdf"))
        let pages = try await Task.detached { try Papers.merge(sorted, to: to) }.value
        return kept(to, m, "Đã gộp \(files.count) tệp thành \(to.lastPathComponent), \(pages) trang, xếp theo tên tệp. Tệp nằm trong \(Kept.place).")
    }

    private func aboutPDF() async throws -> Reply {
        let file = try await pdfs(many: false)[0]
        return Reply(text: try await Task.detached { try Papers.about(file) }.value)
    }

    private func recode(_ m: LocalMatch) throws -> Reply {
        guard active else { return .fail(Self.wake) }
        guard let old = Clips.read() else { return .fail(Self.noClip) }
        let new: String, done: String, same: String
        switch m.id {
        case "107":
            new = LocalText.sortLines(old, down: m.op == "za")
            (done, same) = ("Đã xếp theo \(m.op == "za" ? "Z đến A" : "A đến Z"), sẵn sàng để dán:", "Các dòng đã đúng thứ tự rồi.")
        case "142":
            guard let v = LocalText.json(old, pretty: true) else { throw Stop(text: "Đoạn vừa copy không phải JSON đúng cú pháp.") }
            new = v
            (done, same) = ("Đã xếp lại JSON cho dễ đọc, sẵn sàng để dán:", "JSON này đã gọn đẹp rồi.")
        default:
            same = "Đoạn vừa copy không có gì để đổi."
            switch m.op {
            case "enc64": (new, done) = (LocalText.toBase64(old), "Đã mã hóa Base64, sẵn sàng để dán:")
            case "dec64":
                guard let v = LocalText.fromBase64(old) else { throw Stop(text: "Đoạn vừa copy không phải Base64 của một đoạn chữ.") }
                (new, done) = (v, "Đã giải mã Base64, sẵn sàng để dán:")
            case "encurl": (new, done) = (LocalText.toUrl(old), "Đã mã hóa URL, sẵn sàng để dán:")
            default:
                guard let v = LocalText.fromUrl(old) else { throw Stop(text: "Đoạn vừa copy có mã URL bị hỏng.") }
                (new, done) = (v, "Đã giải mã URL, sẵn sàng để dán:")
            }
        }
        guard new != old else { return Reply(text: same) }
        let items = Clips.items
        Clips.write(new)
        undo.push(m.name) { Clips.items = items }
        return Reply(text: done + "\n" + LocalText.short(new))
    }

    private func unix(_ m: LocalMatch) throws -> Reply {
        guard let said = m.args["stamp"] ?? (active ? Clips.read() : nil), let seconds = LocalText.unixSeconds(said) else {
            throw Stop(text: "Mốc Unix có 10 chữ số (giây) hoặc 13 chữ số (mili giây). Bạn copy đúng số đó rồi ra lệnh lại nhé.")
        }
        let at = Date(timeIntervalSince1970: seconds), c = Calendar.local.dateComponents([.year, .month, .day, .hour, .minute, .second], from: at)
        let clock = String(format: "%02d:%02d:%02d", c.hour!, c.minute!, c.second!)
        return Reply(text: "\(said.trimmed) là \(clock), \(LocalClock.weekday(at, .local).lowercased()) ngày \(c.day!)/\(c.month!)/\(c.year!) (giờ của máy này).")
    }

    // MARK: Ảnh

    private func editPhotos(_ m: LocalMatch) async throws -> Reply {
        let spot = m.args["spot"] ?? ""
        let shape = m.op.split(separator: ":").compactMap { Int($0) }
        let tail: String, change: @Sendable (CGImage) -> CGImage?, done: (Int) -> String
        switch m.id {
        // Ghi lại điểm ảnh thôi nên vị trí, tên máy và mọi thông tin ẩn không đi theo.
        case "121": (tail, change, done) = ("sạch", { $0 }, { "Đã xóa vị trí, tên máy và mọi thông tin ẩn trong \($0) ảnh" })
        case "124":
            guard shape.count == 2, shape[0] > 0, shape[1] > 0 else { throw Stop(text: "Bạn nói rõ tỷ lệ, ví dụ: \"cắt ảnh vuông\" hoặc \"cắt ảnh 16:9\".") }
            let (w, h) = (shape[0], shape[1])
            (tail, change, done) = ("\(w)x\(h)", { PhotoEdit.middle($0, w, h) }, { "Đã cắt \($0) ảnh theo tỷ lệ \(w):\(h), lấy phần giữa" })
        case "126": (tail, change, done) = ("đen trắng", { PhotoEdit.gray($0) }, { "Đã đổi \($0) ảnh sang đen trắng" })
        default:
            guard let name = PhotoEdit.spots[spot]?.name else { throw Stop(text: "Bạn nói rõ chỗ cần che, ví dụ: \"làm mờ góc trên bên phải ảnh\" hoặc \"làm mờ phần dưới ảnh\".") }
            (tail, change, done) = ("đã che", { PhotoEdit.hide($0, spot) }, { "Đã che \(name) của \($0) ảnh" })
        }
        guard let picked = await SystemPick.images(from: try screen(), limit: 30, edge: 4096) else { throw Stop(text: "Bạn chưa chọn ảnh nào.") }
        var made: [URL] = [], missed = picked.missed, first: Data?
        for (i, raw) in picked.pages.enumerated() {
            let new = await Task.detached { PhotoEdit.apply(raw, change) }.value
            let to = Kept.url(Kept.name("Ảnh \(tail) \(i + 1)", "jpg"))
            guard let new, (try? new.write(to: to, options: .atomic)) != nil else {
                missed += 1
                continue
            }
            made.append(to)
            first = first ?? new
        }
        guard !made.isEmpty else { throw Stop(text: "Không đọc được ảnh nào.") }
        let gone = made
        undo.push(m.name) { gone.forEach { try? FileManager.default.removeItem(at: $0) } }
        let text = "\(done(made.count)), để ở \(Kept.place). Ảnh gốc giữ nguyên." + (missed > 0 ? " Có \(missed) ảnh bị hỏng nên mình bỏ qua." : "")
            + (m.id == "127" ? " Bạn xem lại đã che hết chưa rồi hãy gửi nhé." : "")
        return Reply(text: text, image: first.flatMap(Pictures.save))
    }

    private func photoGrid(_ m: LocalMatch) async throws -> Reply {
        guard let picked = await SystemPick.images(from: try screen(), limit: 4, edge: 2400) else { throw Stop(text: "Bạn chưa chọn ảnh nào.") }
        guard picked.pages.count == 4 else { throw Stop(text: "Bạn chọn đúng 4 ảnh để ghép lưới 2x2 nhé, vừa rồi là \(picked.pages.count).") }
        let to = Kept.url(Kept.name("Ảnh lưới", "jpg"))
        guard let sheet = await Task.detached(operation: { PhotoEdit.grid(picked.pages) }).value, (try? sheet.write(to: to, options: .atomic)) != nil else { throw Stop(text: "Không ghép được các ảnh này.") }
        undo.push(m.name) { try? FileManager.default.removeItem(at: to) }
        return Reply(text: "Đã ghép 4 ảnh thành lưới 2x2: \(to.lastPathComponent), nằm trong \(Kept.place).", image: Pictures.save(sheet))
    }

    // MARK: Mạng

    private func whereAmI() -> Reply {
        let ip = HomeNet.addresses()
        if let wifi = ip["en0"] { return Reply(text: "Địa chỉ IP của iPhone: \(wifi).\nĐang nối qua Wi-Fi. Tên Wi-Fi nằm trong Cài đặt iPhone, mục Wi-Fi, Apple không cho ứng dụng đọc.") }
        if let cell = ip["pdp_ip0"] { return Reply(text: "Địa chỉ IP của iPhone: \(cell).\nĐang dùng dữ liệu di động nên máy khác trong nhà không thấy địa chỉ này.") }
        return .fail("iPhone chưa nối mạng nào, hoặc mạng này chỉ cấp địa chỉ IPv6.")
    }

    private func alive(_ site: String) async throws -> Reply {
        guard let url = URL(string: "https://" + site), url.host() != nil else { throw Stop(text: "\(site) không phải tên trang web hợp lệ.") }
        func ask(_ kind: String) async throws -> Int {
            var r = URLRequest(url: url)
            r.httpMethod = kind
            r.setValue("Mozilla/5.0", forHTTPHeaderField: "User-Agent")
            return (try await Self.web.data(for: r).1 as? HTTPURLResponse)?.statusCode ?? 0
        }
        let from = Date()
        var code = 0
        do {
            code = try await ask("HEAD")
            if code >= 400 { code = try await ask("GET") } // nhiều trang không nhận kiểu hỏi HEAD
        } catch let e as URLError {
            switch e.code {
            case .timedOut: throw Stop(text: "\(site) không trả lời sau 10 giây.")
            case .serverCertificateUntrusted, .serverCertificateHasBadDate, .serverCertificateNotYetValid, .serverCertificateHasUnknownRoot, .secureConnectionFailed:
                throw Stop(text: "Không vào được \(site): chứng chỉ bảo mật của trang bị lỗi.")
            default: throw Stop(text: "Không vào được \(site): sai tên miền, trang đang sập hoặc máy mất mạng.")
            }
        }
        if code < 400 { return Reply(text: "\(site) đang sống, trả lời sau \(Int(Date().timeIntervalSince(from) * 1000)) ms (mã \(code)).") }
        if [401, 403, 429].contains(code) { return Reply(text: "\(site) đang sống nhưng từ chối câu hỏi tự động (mã \(code)).") }
        return Reply(text: "\(site) có trả lời nhưng đang báo lỗi \(code)" + (code >= 500 ? ", máy chủ của trang gặp sự cố." : "."))
    }

    private func unlink() async -> Reply {
        guard app.link.pairing != nil else { return Reply(text: "iPhone này đang không nối với máy nào.") }
        guard active else { return .fail(Self.wake) }
        guard await ask.allowed(.init(text: "Ngắt kết nối và quên máy tính đã ghép. Muốn nối lại phải quét mã QR mới. Việc này không hoàn tác được.")) else { return .fail("Bạn không cho phép nên mình chưa làm gì cả.") }
        app.link.forget()
        return Reply(text: "Đã ngắt mọi kết nối. Muốn nối lại, bạn quét mã QR ở mục Kết nối PC LAN.")
    }

    // MARK: Việc Apple chỉ cho làm bằng tay

    private static let pages = [
        "battery": "Pin", "access": "Trợ năng", "display": "Màn hình và Độ sáng", "sound": "Âm thanh và Cảm ứng", "storage": "Cài đặt chung, Dung lượng iPhone", "notify": "Thông báo",
        "location": "Quyền riêng tư và Bảo mật, Dịch vụ định vị",
    ]

    private static func byHand(_ m: LocalMatch) -> String {
        switch m.id {
        case "153":
            return "Apple không cho ứng dụng đổi cỡ chữ của máy. Bạn vào Cài đặt iPhone, Màn hình và Độ sáng, Cỡ chữ rồi kéo thanh trượt \(m.op == "up" ? "sang phải" : m.op == "down" ? "sang trái" : "về giữa") nhé."
        case "173": return "Apple không cho ứng dụng mở thẳng trang này. Bạn mở Cài đặt iPhone, vào mục \(pages[m.args["what"] ?? ""] ?? "cần xem") nhé."
        default: return "Trên iPhone, bạn chạm vào đồng hồ ở mép trên màn hình là trang đang xem tự cuộn lên đầu."
        }
    }

    // MARK: Thư giãn

    private func comfort(_ m: LocalMatch) throws -> Reply {
        switch m.id {
        case "155":
            let names = ["rain": "tiếng mưa", "white": "tiếng ồn trắng"]
            guard let name = names[m.op] else { return Reply(text: sounds.stopAmbient() ? "Đã tắt tiếng nền." : "Hiện không có tiếng nền nào đang phát.") }
            guard sounds.ambient(m.op) else { throw Stop(text: "Bạn mở GlassAgent lên rồi ra lệnh lại nhé, máy đang bận loa hoặc app đang ở nền.") }
            undo.push(m.name) { sounds.stopAmbient() }
            return Reply(text: "Đang phát \(name), tắt màn hình vẫn kêu. Nói \"tắt \(name)\" để dừng.")
        case "156":
            guard sounds.chime() else { throw Stop(text: "Máy đang bận loa nên chưa phát được tiếng chuông, bạn thử lại nhé.") }
            return Reply(text: "Đã rung một tiếng chuông pha lê.")
        case "157":
            if m.op == "off" {
                let on = Awake.asked
                Awake.letGo()
                return Reply(text: on ? "Màn hình sẽ tự tắt như bình thường." : "Hiện mình không giữ màn hình sáng.")
            }
            guard active else { throw Stop(text: Self.wake) }
            let seconds = Int(m.args["sec"] ?? "") ?? 1800
            Awake.hold(seconds: seconds)
            undo.push(m.name) { Awake.letGo() }
            return Reply(text: "Mình giữ màn hình sáng trong \(LocalClock.spokenLength(seconds)) khi GlassAgent đang mở. Sang ứng dụng khác thì iPhone tự tắt màn hình như thường.")
        case "158":
            let theme = app.settings.theme, auto = app.settings.wallpaperAuto
            app.pickWallpaper(m.op == "white" ? .white : .black)
            undo.push(m.name) { [app] in
                app.settings.theme = theme
                app.settings.wallpaperAuto = auto
            }
            return Reply(text: "Đã đổi hình nền GlassAgent sang màu \(m.op == "white" ? "trắng" : "đen").")
        case "160": return try show(.clock, "Đã mở đồng hồ toàn màn hình. Chạm vào màn hình để đóng.")
        case "163": return try show(.breathe, "Mình thở cùng nhau một phút nhé: hít vào 4 giây, giữ 7 giây, thở ra 8 giây.")
        default:
            if m.op == "off" {
                guard case .workout = app.calm else { return Reply(text: "Hiện không có bài tập nào đang chạy.") }
                app.calm = nil
                return Reply(text: "Đã dừng bài tập.")
            }
            func n(_ key: String) -> Int { Double(m.args[key] ?? "").map { Int($0) } ?? 0 }
            let work = n("work"), rest = n("rest"), rounds = n("n")
            guard (5...600).contains(work), (5...600).contains(rest), (1...50).contains(rounds) else { throw Stop(text: "Mỗi lượt tập hoặc nghỉ từ 5 đến 600 giây, tối đa 50 hiệp nhé.") }
            return try show(.workout(work: work, rest: rest, rounds: rounds),
                            "Bắt đầu \(rounds) hiệp, mỗi hiệp \(work) giây tập và \(rest) giây nghỉ, hết khoảng \(LocalClock.spokenLength((work + rest) * rounds - rest)).")
        }
    }

    private func show(_ view: CalmView, _ text: String) throws -> Reply {
        guard active else { throw Stop(text: Self.wake) }
        app.calm = view
        return Reply(text: text)
    }

    // MARK: Sổ tay

    private func daily(_ m: LocalMatch) throws -> Reply {
        let before = Disk.load("so-tay", as: DayBook.self) ?? DayBook()
        var book = before
        let text = try book.apply(m, now: Date())
        if book != before {
            Disk.save("so-tay", book)
            // Trả lại đúng mục vừa sửa, không đụng tới các mục khác.
            undo.push(m.name) {
                var now = Disk.load("so-tay", as: DayBook.self) ?? DayBook()
                now.restore(m.id, from: before)
                Disk.save("so-tay", now)
            }
        }
        if m.id == "168", m.op == "done" { sounds.sfx("done") }
        return Reply(text: text)
    }

    // MARK: Quét mã

    private func scanCode(_ m: LocalMatch) async throws -> Reply {
        let top = try screen()
        guard await AVCaptureDevice.requestAccess(for: .video) else { throw Stop(text: "GlassAgent chưa được dùng máy ảnh. Mở Cài đặt iPhone để cấp quyền.") }
        guard let found = await CodeScan.read(on: top) else { throw Stop(text: "Bạn đã đóng máy quét.") }
        let items = Clips.items
        Clips.write(found)
        undo.push(m.name) { Clips.items = items }
        return Reply(text: "Mã chứa: \(LocalText.short(found))\nĐã chép vào clipboard." + (LocalText.links(found).isEmpty ? "" : " Nói \"mở link vừa copy\" nếu bạn tin trang này."))
    }

    // MARK: Điều khiển máy tính

    /// iPhone gửi đúng câu lệnh mà bộ lệnh tại máy của PC hiểu, nên PC tự kiểm tra an toàn và không câu nào chuyển cho AI.
    private func remote(_ m: LocalMatch) async throws -> Reply {
        guard app.link.online else { throw Stop(text: Self.offline) }
        let n = m.args["n"]
        let phrase: String
        switch m.id {
        case "181": phrase = m.op == "pause" ? "tạm dừng nhạc" : "phát nhạc"
        case "182":
            switch m.op {
            case "set": phrase = "đặt âm lượng \(n ?? "50")%"
            case "up": phrase = "tăng âm lượng" + (n.map { " thêm \($0)%" } ?? "")
            case "down": phrase = "giảm âm lượng" + (n.map { " \($0)%" } ?? "")
            case "mute": phrase = "tắt tiếng"
            default: phrase = "bật tiếng"
            }
        case "183": phrase = "tắt màn hình"
        case "184": return try await powerOff(m)
        case "185": return try await remoteScreen(m)
        case "186": phrase = "mở dự án \(m.args["text"] ?? "")".trimmed
        case "187": phrase = m.op == "next" ? "slide tiếp theo" : "slide trước"
        case "188": phrase = m.op == "on" ? "tắt micro" : "bật micro"
        case "189": phrase = m.op == "pause" ? "tạm dừng agent" : "tiếp tục agent"
        default: phrase = "khám máy tính"
        }
        let r = await app.link.askPC(phrase)
        return Reply(text: r.text, ok: r.ok)
    }

    private func powerOff(_ m: LocalMatch) async throws -> Reply {
        if m.op == "off" {
            let r = await app.link.askPC("hủy tắt máy tính")
            return Reply(text: r.text, ok: r.ok)
        }
        let seconds = Int(m.args["sec"] ?? "") ?? 0
        guard (60...24 * 3600).contains(seconds) else { throw Stop(text: "Bạn hẹn từ 1 phút đến 24 giờ nhé.") }
        guard active else { throw Stop(text: Self.wake) }
        let length = LocalClock.spokenLength(seconds)
        sounds.sfx("ask")
        guard await ask.allowed(.init(text: "Tắt \(app.link.name(of: "pc")) sau \(length). Tới giờ Windows đóng hết ứng dụng, việc chưa lưu sẽ mất.")) else {
            return .fail("Bạn không cho phép nên mình chưa làm gì cả.")
        }
        // iPhone vừa hỏi rồi nên không bắt ra tận máy tính bấm lần nữa.
        let r = await app.link.askPC("tắt máy tính sau \(length)", allowed: true)
        return Reply(text: r.text, ok: r.ok)
    }

    private func remoteScreen(_ m: LocalMatch) async throws -> Reply {
        let r = await app.link.askPC("chụp màn hình gửi về điện thoại")
        guard r.ok else { return .fail(r.text) }
        guard let raw = Data(base64Encoded: r.image, options: .ignoreUnknownCharacters), let shown = Pictures.save(raw) else {
            throw Stop(text: "Máy tính không gửi được ảnh màn hình. Bạn kiểm tra máy tính đã nối bằng mã QR mới chưa nhé.")
        }
        let to = Kept.url(Kept.name("Màn hình máy tính", "jpg"))
        guard (try? raw.write(to: to, options: .atomic)) != nil else { return Reply(text: r.text, image: shown) }
        undo.push(m.name) { try? FileManager.default.removeItem(at: to) }
        return Reply(text: "\(r.text)\nĐã lưu \(to.lastPathComponent) trong \(Kept.place).", image: shown)
    }

    // MARK: Quản lý GlassAgent

    private func admin(_ m: LocalMatch) async throws -> Reply {
        switch m.id {
        case "191", "192":
            let before = app.settings.miniBar
            let mode: MiniBarMode = m.id == "192" ? (m.op == "orb" ? .orb : .pill) : m.op == "big" ? .full : .pill
            app.settings.miniBar = mode
            undo.push(m.name) { [app] in app.settings.miniBar = before }
            let name = mode == .full ? "Đã mở lại Mini-Bar đầy đủ" : mode == .orb ? "Đã đổi sang bong bóng Lumi" : "Đã thu gọn Mini-Bar"
            return Reply(text: name + ", bạn sẽ thấy khi có lệnh đang chạy. Apple không cho nổi trên ứng dụng khác nên Mini-Bar chỉ nằm trong GlassAgent và trên màn hình khóa.")
        case "193":
            let before = app.settings.soundOn, on = m.op == "on"
            app.settings.soundOn = on
            if !on { sounds.stop() }
            undo.push(m.name) { [app] in app.settings.soundOn = before }
            return Reply(text: on ? "Đã bật lại tiếng của Lumi." : "Đã tắt mọi tiếng của Lumi. Chuông hẹn giờ vẫn kêu.")
        case "194":
            guard let name = Sounds.timbres.first(where: { $0.0 == m.op })?.1 else { throw Stop(text: "Không có chất âm này.") }
            let before = app.settings.soundTimbre
            app.settings.soundTimbre = m.op
            undo.push(m.name) { [app] in app.settings.soundTimbre = before }
            sounds.sfx("done")
            return Reply(text: "Lumi dùng chất âm \(name).")
        case "195":
            LumiAsk.shared.change(rest: m.op == "rest")
            return Reply(text: m.op == "rest" ? "Lumi đã về nhịp thở bình thường." : "Lumi vừa đổi nét mặt.")
        case "196": return try backup(m)
        case "197": return try await bringIn()
        case "198":
            guard active else { throw Stop(text: Self.wake) }
            guard !app.logLines.isEmpty else { throw Stop(text: "Chưa có nhật ký nào.") }
            app.showLog += 1
            return Reply(text: "Đã mở nhật ký gần nhất.")
        case "199":
            let lines = app.logLines
            guard !lines.isEmpty else { throw Stop(text: "Chưa có nhật ký nào.") }
            let to = Kept.url(Kept.name("Nhật ký", "json"))
            try Self.json(["app": "GlassAgent", "schema": "glassagent-log-1", "entries": lines]).write(to: to, options: .atomic)
            return kept(to, m, "Đã lưu \(lines.count) lệnh gần đây vào \(to.lastPathComponent), nằm trong \(Kept.place). Tệp có câu lệnh và câu trả lời của bạn, bạn xem qua trước khi gửi cho ai nhé.")
        default:
            let rights = await Right.read()
            let bad = rights.filter { $0.state != .on }
            let rows = (bad + rights.filter { $0.state == .on }).map { "\($0.state == .on ? "Được" : $0.state == .off ? "Đang tắt" : "Chưa hỏi"): \($0.name)" }
            return Reply(text: (bad.isEmpty ? "Mọi quyền đều đã bật:" : "Có \(bad.count) quyền chưa bật, chỉ cần khi bạn dùng tới:") + "\n" + rows.joined(separator: "\n")
                + (bad.isEmpty ? "" : "\nQuyền chưa hỏi thì iPhone tự hỏi khi cần. Quyền đang tắt thì bạn bật trong Cài đặt iPhone, mục GlassAgent."))
        }
    }

    private static func json(_ o: [String: Any]) throws -> Data { try JSONSerialization.data(withJSONObject: o, options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]) }

    /// Không kèm API key, mã ghép đôi, địa chỉ, số điện thoại hay nội dung trò chuyện.
    private func backup(_ m: LocalMatch) throws -> Reply {
        let all = (try? JSONSerialization.jsonObject(with: JSONEncoder().encode(app.settings))) as? [String: Any] ?? [:]
        let to = Kept.url(Kept.name("Sao lưu GlassAgent", "json"))
        try Self.json([
            "app": "GlassAgent", "schema": "glassagent-backup-1", "platform": "ios", "exportedAt": ISO8601DateFormatter().string(from: Date()),
            "settings": all.filter { Self.safe.contains($0.key) },
        ]).write(to: to, options: .atomic)
        return kept(to, m, "Đã lưu cài đặt vào \(to.lastPathComponent), nằm trong \(Kept.place). Tệp không có API key, địa chỉ và nội dung trò chuyện. Quy trình nằm trên máy tính, bạn sao lưu ở đó nhé.")
    }

    private static let safe: Set<String> = [
        "theme", "wallpaperAuto", "lumiEyes", "look", "chatModel", "agentModel", "imageModel", "imageRatio", "imageStyle", "web", "think", "speakReplies", "soundOn", "soundTimbre", "soundVolume",
        "musicVolume", "introOnOpen", "miniBar", "acceptCommands", "takeClipboard", "receiveFiles", "notify", "faceID", "workApp",
    ]
    /// Tệp lạ không được tự nới các mục về an toàn và quyền nhận lệnh.
    private static let guarded: Set<String> = ["acceptCommands", "takeClipboard", "receiveFiles", "faceID"]

    /// iPhone không tự giữ quy trình: bản sao lưu của iPhone thì lấy lại cài đặt, tệp quy trình thì chuyển sang máy tính.
    private func bringIn() async throws -> Reply {
        guard let file = await FilePick.open([.json, .plainText], many: false, on: try screen())?.first else { throw Stop(text: "Bạn chưa chọn tệp nào.") }
        let name = file.lastPathComponent
        guard let raw = try? Data(contentsOf: file), raw.count <= 5 * 1024 * 1024, let any = try? JSONSerialization.jsonObject(with: raw) else { throw Stop(text: "\"\(name)\" không phải tệp quy trình của GlassAgent.") }
        if let o = any as? [String: Any], o["platform"] as? String == "ios", let saved = o["settings"] as? [String: Any] {
            let before = app.settings
            var all = (try? JSONSerialization.jsonObject(with: JSONEncoder().encode(before))) as? [String: Any] ?? [:]
            for (k, v) in saved where Self.safe.contains(k) && !Self.guarded.contains(k) { all[k] = v }
            guard let data = try? JSONSerialization.data(withJSONObject: all), let new = try? JSONDecoder().decode(Settings.self, from: data) else { throw Stop(text: "Bản sao lưu \"\(name)\" bị hỏng.") }
            app.settings = new
            undo.push("Lấy lại cài đặt") { [app] in app.settings = before }
            return Reply(text: "Đã lấy lại cài đặt từ \"\(name)\". Các mục về an toàn và nhận lệnh mình để nguyên như hiện tại.")
        }
        guard app.link.online else { throw Stop(text: "Quy trình chạy trên máy tính nên iPhone cần nối với máy tính để chuyển tệp sang. " + Self.offline) }
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let copy = dir.appending(path: name)
        try FileManager.default.copyItem(at: file, to: copy)
        app.link.send(PickedFile(url: copy), to: "pc")
        return Reply(text: "Quy trình chạy trên máy tính nên mình đang gửi \"\(name)\" sang đó. Trên máy tính, bạn gõ \"nhập quy trình từ tệp\" rồi chọn tệp này nhé.")
    }
}
