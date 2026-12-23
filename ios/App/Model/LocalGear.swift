import GlassCore
import UIKit

/// Ghim, đếm nhịp, giáo trình, pin, dung lượng, một tay và riêng tư.
extension LocalRunner {
    private static let maxPin = 120, moveSeconds = 15, paces = 30...250, maxPDF = 100 * 1024 * 1024, muchTemp = 50 * 1024 * 1024

    /// nil: không thuộc nhóm này.
    func gear(_ m: LocalMatch) async throws -> Reply? {
        switch m.id {
        case "297":
            guard sounds.sides() else { throw Stop("Máy đang bận loa nên chưa thử được, bạn thử lại nhé.") }
            return Reply(text: "Mình vừa phát hai tiếng: tiếng trầm ở bên trái, tiếng cao ở bên phải. Nếu nghe ngược thì tai nghe đang đeo ngược.")
        case "330": return pinNote(m)
        case "341": return try await pinShopping()
        case "361":
            let moves = actions?.stretch ?? []
            return try show(.stretch(moves: moves, sec: Self.moveSeconds), "Bắt đầu giãn cổ và vai, \(moves.count) động tác, mỗi động tác \(Self.moveSeconds) giây. Bạn làm chậm, thấy đau thì dừng.")
        case "369": return try metronome(m)
        case "379": return try await textbook(m)
        case "402": return fullCharge(m)
        case "403": return flip(m, \.lumiEase, m.op == "on", m.op == "on" ? "Khi pin dưới 30% mà chưa cắm sạc, Lumi tự hạ xuống 24 hình mỗi giây." : "Lumi giữ nhịp bình thường cả khi pin yếu.")
        case "405": return await storage()
        case "406": return await cleanTemporary()
        case "408": return flip(m, \.oneHand, m.op == "on", m.op == "on" ? "Đã kéo giao diện GlassAgent xuống nửa dưới màn hình, mọi nút nằm trong tầm ngón cái." : "Đã trả giao diện về đầy màn hình.")
        case "409": return flip(m, \.softTouch, m.op == "on", m.op == "on" ? "Từ giờ GlassAgent chỉ rung thật nhẹ khi bạn khóa micro để nói rảnh tay. Chuông hẹn giờ vẫn rung như cũ." : "Đã trả độ rung như cũ.")
        case "411":
            guard active else { throw Stop(Self.wake) }
            let blank = Clips.blank
            Clips.items = []
            return Reply(text: blank ? "Clipboard không còn chữ, mình đã dọn lại cho chắc." : "Đã xóa trắng clipboard.")
        case "415": return try await lock(m)
        case "416": return try await forgetCommands()
        case "417":
            guard m.op != "off" else { return Reply(text: app.dropTemp() ? "Đã xóa phiên tạm." : "Hiện không có phiên tạm nào.") }
            app.startTemp()
            app.link.notice = "Đã mở phiên tạm."
            return Reply(text: "Đã mở phiên tạm. Tin nhắn và nhật ký của phiên này bị xóa khi bạn đóng app.")
        default: return nil
        }
    }

    /// Bật tắt một mục cài đặt, hoàn tác được khi có đổi.
    func flip(_ m: LocalMatch, _ key: WritableKeyPath<Settings, Bool>, _ on: Bool, _ text: String) -> Reply {
        let before = app.settings[keyPath: key]
        if before != on {
            app.settings[keyPath: key] = on
            undo.push(m.name) { [app] in app.settings[keyPath: key] = before }
        }
        return Reply(text: text)
    }

    // MARK: Ghim

    private func pinNote(_ m: LocalMatch) -> Reply {
        let words = m.op == "off" ? "" : String((m.args["text"] ?? "").prefix(Self.maxPin)), before = app.settings.miniNote
        if words.isEmpty, before.isEmpty { return Reply(text: "Mini-Bar đang không ghim gì.") }
        app.settings.miniNote = words
        undo.push("Ghim ghi chú") { [app] in app.settings.miniNote = before }
        return Reply(text: words.isEmpty ? "Đã bỏ ghim ghi chú trên Mini-Bar." : "Đã ghim lên Mini-Bar: \(words)")
    }

    private func pinShopping() async throws -> Reply {
        let items = Self.dayBook.shopping
        guard !items.isEmpty else { return Reply(text: "Danh sách cần mua đang trống. Nói \"thêm sữa vào danh sách mua\" để ghi nhé.") }
        guard await Notifier.pin("Cần mua \(items.count) món", items.map { "- \($0)" }.joined(separator: "\n")) else { throw Stop("Bạn cho phép GlassAgent gửi thông báo rồi nói lại nhé.") }
        undo.push("Ghim danh sách mua") { Notifier.unpin() }
        return Reply(text: "Bạn khóa máy đi, 10 giây nữa danh sách \(items.count) món hiện trên màn hình khóa. Mua xong bạn vuốt thông báo để gỡ.")
    }

    // MARK: Đếm nhịp, giáo trình

    private func metronome(_ m: LocalMatch) throws -> Reply {
        if m.op == "off" { return Reply(text: sounds.stopBeat() ? "Đã tắt máy đếm nhịp." : "Máy đếm nhịp đang tắt.") }
        let pace = Int((Double(m.args["x"] ?? "") ?? 0).rounded(.down))
        guard Self.paces.contains(pace) else { throw Stop("Máy đếm nhịp chạy từ \(Self.paces.lowerBound) đến \(Self.paces.upperBound) nhịp một phút.") }
        guard sounds.beat(pace) else { throw Stop("Máy đang bận loa nên chưa đếm nhịp được, bạn thử lại nhé.") }
        undo.push("Máy đếm nhịp") { sounds.stopBeat() }
        return Reply(text: "Đang đếm \(pace) nhịp một phút. Nói \"tắt máy đếm nhịp\" để dừng.")
    }

    private func textbook(_ m: LocalMatch) async throws -> Reply {
        let folder = URL.applicationSupportDirectory.appending(path: "giao-trinh")
        guard m.op == "save" else {
            guard let now = Self.dayBook.pdf else { throw Stop("Bạn nói một lần: \"nhớ giáo trình này trang 45\" rồi chọn tệp PDF nhé.") }
            let file = folder.appending(path: now.name)
            guard FileManager.default.fileExists(atPath: file.path) else { throw Stop("Không còn thấy tệp \(now.name). Bạn lưu lại giúp mình nhé.") }
            guard PdfReader.show(file, page: now.page, on: try screen()) else { throw Stop("Không đọc được tệp PDF này.") }
            return Reply(text: "Bạn đang học tới trang \(now.page) của \"\(now.name)\".")
        }
        let page = Int(m.args["first"] ?? "") ?? 0, from = try await pdfs(many: false)[0], name = from.lastPathComponent
        let size = (try? from.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
        guard size <= Self.maxPDF else { throw Stop("Tệp PDF nặng hơn \(Kept.size(bytes: Self.maxPDF)) nên mình không giữ bản sao.") }
        let pages = PdfReader.pages(from)
        guard pages > 0 else { throw Stop("Không đọc được tệp PDF này.") }
        guard (1...pages).contains(page) else { throw Stop("\"\(name)\" chỉ có \(pages) trang.") }
        let to = folder.appending(path: name)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? FileManager.default.removeItem(at: to)
        try FileManager.default.copyItem(at: from, to: to)
        // Chỉ giữ một cuốn đang học để không chiếm chỗ.
        for old in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where old.lastPathComponent != name { try? FileManager.default.removeItem(at: old) }
        booked("Nhớ trang PDF") { $0.pdf = DayBook.Pdf(name: name, page: page) }
        return Reply(text: "Đã nhớ trang \(page) của \"\(name)\". Nói \"mở lại giáo trình\" để đọc tiếp.")
    }

    // MARK: Pin và dung lượng

    private func fullCharge(_ m: LocalMatch) -> Reply {
        let power = PowerWatch.shared, before = power.waiting
        if m.op == "off" {
            power.waiting = false
            if before { undo.push(m.name) { power.waiting = true } }
            return Reply(text: before ? "Đã tắt báo pin 85%." : "Hiện mình không theo dõi pin sạc.")
        }
        if let level = power.level, level >= PowerWatch.full { return Reply(text: "Pin đang \(level)% rồi, bạn rút sạc được luôn.") }
        power.waiting = true
        Notifier.ask()
        if !before { undo.push(m.name) { power.waiting = false } }
        return Reply(text: "Khi pin sạc tới 85% mình báo một lần. Apple không cho ứng dụng theo dõi pin khi đã đóng, nên bạn để GlassAgent mở trên màn hình. Muốn máy tự dừng sạc thì vào Cài đặt iPhone, Pin, Sạc để đặt giới hạn.")
    }

    private func storage() async -> Reply {
        let (kept, temporary) = await Task.detached { (Disk.weigh(.documentsDirectory) + Disk.weigh(.applicationSupportDirectory), Disk.weigh(.temporaryDirectory)) }.value
        let free = await step("90", "", ["what": "disk"])()
        return Reply(text: "GlassAgent đang dùng \(Kept.size(bytes: kept)) cho dữ liệu và \(Kept.size(bytes: temporary)) tệp tạm.\n\(free.text)"
            + (temporary > Self.muchTemp ? "\nNói \"dọn ảnh tạm của GlassAgent\" để lấy lại chỗ." : ""))
    }

    private func cleanTemporary() async -> Reply {
        let busy: Set<String> = memo.since == nil ? [] : [Memo.file.lastPathComponent]
        let freed = await Task.detached { Disk.dropTemporary(except: busy) }.value
        return Reply(text: freed == 0 ? "GlassAgent không có tệp tạm nào cần dọn." : "Đã dọn \(Kept.size(bytes: freed)) tệp tạm. Cuộc trò chuyện và ảnh đã lưu còn nguyên.")
    }

    // MARK: Riêng tư

    /// Không ghi đường hoàn tác: gỡ khóa phải xác nhận lại.
    private func lock(_ m: LocalMatch) async throws -> Reply {
        let on = m.op == "on"
        guard app.settings.appLock != on else { return Reply(text: on ? "GlassAgent đang được khóa rồi." : "GlassAgent đang không khóa.") }
        if on {
            guard Owner.ready else { throw Stop("Máy này chưa đặt khóa màn hình. Bạn vào Cài đặt iPhone, Face ID và Mật mã để đặt rồi thử lại nhé.") }
            app.settings.appLock = true
            return Reply(text: "Từ lần mở app sau, GlassAgent hỏi Face ID, Touch ID hoặc mật mã iPhone trước khi hiện nội dung. Khóa này che giao diện, không mã hóa tệp trên máy.")
        }
        guard active else { throw Stop("Bạn mở GlassAgent rồi nói lại, mình cần xác nhận đúng là bạn trước khi bỏ khóa.") }
        guard await Owner.confirm("Bỏ khóa GlassAgent") else { throw Stop("Chưa xác nhận được bạn nên mình giữ nguyên khóa.") }
        app.settings.appLock = false
        return Reply(text: "Đã bỏ khóa GlassAgent.")
    }

    private func forgetCommands() async throws -> Reply {
        guard active else { throw Stop(Self.wake) }
        let n = app.logCount
        guard await allowed("Xóa \(n) nhật ký chạy và danh sách hoàn tác trên iPhone này. Tin nhắn trong các cuộc trò chuyện vẫn còn. Việc này không hoàn tác được.") else { throw Stop(Self.refused) }
        let gone = app.forgetLog()
        undo = UndoList()
        return Reply(text: "Đã xóa \(gone) nhật ký chạy và danh sách hoàn tác.")
    }
}
