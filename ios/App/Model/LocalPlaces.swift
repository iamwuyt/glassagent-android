import CoreLocation
import GlassCore
import UIKit

/// Chỗ đỗ xe, đèn trong nhà và các việc nhờ máy khác trong mạng nhà.
extension LocalRunner {
    private static let car = "car"
    /// Câu lệnh và tên link của từng nút đèn.
    private static let lamps = [
        "lampon": (say: "bật đèn", link: "webhook bật đèn"), "lampoff": (say: "tắt đèn", link: "webhook tắt đèn"),
        "lampwork": (say: "cảnh đèn làm việc", link: "webhook đèn làm việc"), "lamprelax": (say: "cảnh đèn thư giãn", link: "webhook đèn thư giãn"),
    ]
    private static let hub: URLSession = {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 5
        c.timeoutIntervalForResource = 5
        return URLSession(configuration: c)
    }()

    /// nil: không thuộc nhóm này.
    func places(_ m: LocalMatch) async throws -> Reply? {
        switch m.id {
        case "351": return try await parkCar(m)
        case "352": return try await backToCar()
        case "384": return try await lamp(m)
        case "389": return try await wakePC()
        case "459": return await sendPhoto(shot: true)
        case "463": return try await filesToAll()
        case "467": return await focusTogether(m)
        case "468": return try await scanToPC(m)
        case "469": return try await measureLink()
        default: return nil
        }
    }

    // MARK: Chỗ đỗ xe

    private func parkCar(_ m: LocalMatch) async throws -> Reply {
        guard active else { throw Stop(Self.wake) }
        let at = try await here(exact: true), off = Int(at.horizontalAccuracy.rounded())
        let spot = String(format: "%.6f,%.6f|%.0f", locale: Locale(identifier: "en_US_POSIX"), at.coordinate.latitude, at.coordinate.longitude, Date().timeIntervalSince1970)
        booked("Lưu chỗ đỗ xe") { $0.keep(Self.car, spot) }
        let doubt = off > 30 ? " Vị trí có thể lệch khoảng \(off) m, bạn nên nhớ thêm số tầng hoặc số cột." : ""
        return Reply(text: "Đã lưu chỗ đỗ xe.\(doubt) Lúc về bạn nói \"dẫn đường về chỗ đỗ xe\".")
    }

    private func backToCar() async throws -> Reply {
        let parts = (Self.dayBook.texts[Self.car] ?? "").components(separatedBy: "|")
        guard parts.count == 2, let at = Double(parts[1]) else { return Reply(text: "Bạn chưa lưu chỗ đỗ xe. Lúc vừa đỗ xong, bạn nói \"lưu chỗ đỗ xe\" nhé.") }
        let to = parts[0]
        return await open(
            ["comgooglemaps://?daddr=\(to)&directionsmode=walking", "maps://?daddr=\(to)&dirflg=w", "https://www.google.com/maps/dir/?api=1&destination=\(to)&travelmode=walking"],
            "Đang dẫn bạn về chỗ đỗ xe đã lưu lúc \(LocalClock.spokenTime(Date(timeIntervalSince1970: at), now: Date())).", "Không mở được bản đồ."
        )
    }

    // MARK: Đèn

    private func lamp(_ m: LocalMatch) async throws -> Reply {
        let key = m.data["key"] ?? m.args["key"] ?? ""
        guard let lamp = Self.lamps[key] else { return .fail("Mình chưa biết đèn này.") }
        if m.op == "save" {
            let link = (m.args["text"] ?? "").trimmed
            if let why = LocalLinks.hookProblem(link) { throw Stop(why) }
            booked("Lưu \(lamp.link)") { $0.keep(key, link) }
            return Reply(text: "Đã lưu \(lamp.link). Từ giờ bạn chỉ cần nói \"\(lamp.say)\".")
        }
        guard let saved = Self.dayBook.texts[key], let url = URL(string: saved) else {
            return Reply(text: "Mình điều khiển đèn qua webhook của Home Assistant hoặc hub trong nhà. Bạn lưu một lần: \"\(lamp.link) là http://192.168.1.10:8123/api/webhook/...\".")
        }
        var ask = URLRequest(url: url)
        ask.httpMethod = "POST"
        ask.httpBody = Data()
        guard let code = (try? await Self.hub.data(for: ask))?.1 as? HTTPURLResponse else {
            throw Stop("Đèn không trả lời. Bạn xem hub có đang bật và cùng mạng nhà không nhé.")
        }
        guard code.statusCode < 400 else { throw Stop("Hub từ chối lệnh (mã \(code.statusCode)). Bạn kiểm tra lại webhook đã lưu nhé.") }
        return Reply(text: "Đã gửi lệnh \(lamp.say).")
    }

    // MARK: Mạng nhà

    private func wakePC() async throws -> Reply {
        guard let pc = app.link.pairing, let packet = pc.mac.flatMap(WakeLan.packet) else {
            throw Stop("Mình chưa biết card mạng của máy tính. Bạn mở GlassAgent trên máy tính, nối điện thoại một lần là mình tự nhớ.")
        }
        let hosts = pc.hosts
        let sent = await Task.detached { Discovery.wake(packet, known: hosts) }.value
        guard sent.wide + sent.direct > 0 else { throw Stop("Không gửi được gói đánh thức. Bạn nối Wi-Fi nhà rồi thử lại nhé.") }
        return Reply(text: "Đã gửi gói đánh thức tới máy tính. Máy chỉ dậy khi đã bật Wake-on-LAN trong BIOS và trong trình điều khiển card mạng, và thường cần cắm dây mạng."
            + (sent.wide > 0 ? "" : " Apple không cho app phát gói này ra cả mạng, nên mình chỉ gửi thẳng tới địa chỉ cũ của máy tính; máy tắt đã lâu thì có thể không nhận được."))
    }

    private func filesToAll() async throws -> Reply {
        guard app.link.online else { throw Stop(Self.offline) }
        guard let files = await FilePick.open([.item], many: true, on: try screen()), !files.isEmpty else { throw Stop("Bạn chưa chọn tệp nào.") }
        let to = [(id: "pc", name: app.link.name(of: "pc"))] + app.link.phones.filter { $0.caps.contains("files") }.map { (id: $0.id, name: $0.name) }
        for t in to { for f in files { app.link.send(try Self.packed(f), to: t.id) } }
        return Reply(text: "Đang gửi \(files.count) tệp sang \(to.map(\.name).joined(separator: ", ")).")
    }

    /// Bản sao riêng để gửi, vì gửi xong thì tệp gửi bị xóa.
    private static func packed(_ file: URL) throws -> PickedFile {
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString), to = dir.appending(path: file.lastPathComponent)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        try FileManager.default.copyItem(at: file, to: to)
        return PickedFile(url: to)
    }

    private func focusTogether(_ m: LocalMatch) async -> Reply {
        let sec = m.args["sec"] ?? "1500"
        let mine = await step("41", "", ["sec": sec, "what": "focus"])()
        let n = await app.link.tell("tập trung \(LocalClock.spokenLength(Int(sec) ?? 1500))")
        return Reply(text: mine.text + Self.also(n), ok: mine.ok || n > 0)
    }

    private func scanToPC(_ m: LocalMatch) async throws -> Reply {
        guard app.link.online else { throw Stop(Self.offline) }
        let pages = try await scanned(), to = Kept.url(Kept.name("Quét tài liệu", "pdf"))
        guard !pages.isEmpty, (try? Shots.pdf(pages, to: to)) != nil else { throw Stop("Không lưu được PDF. Kiểm tra dung lượng trống của iPhone.") }
        app.link.send(try Self.packed(to), to: "pc")
        return kept(to, m, "Đang gửi bản quét sang máy tính (\(Kept.size(to))). Điện thoại vẫn giữ một bản: \(to.lastPathComponent), nằm trong \(Kept.place).")
    }

    private func measureLink() async throws -> Reply {
        guard app.link.online else { throw Stop(Self.offline) }
        guard let speed = await app.link.speed() else { throw Stop("Máy tính không trả lời khi đo. Bạn thử lại sau ít giây nhé.") }
        return Reply(text: "Tốc độ truyền thực tế với \(app.link.name(of: "pc")): \(LocalMath.pretty((speed / 1e5).rounded() / 10)) MB/s.")
    }
}
