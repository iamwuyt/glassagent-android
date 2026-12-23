import GlassCore
import UIKit

/// Các tác vụ 201 đến 500. Tệp này lo các hàm dùng chung (mở link, trả lời, chuỗi câu lệnh, lưu một lần dùng lại) và các tác vụ
/// chỉ cần tính toán trong GlassCore; nhóm cần tới máy nằm ở LocalPictures, LocalAgenda, LocalPlaces, LocalGear và LocalLumi.
extension LocalRunner {
    /// nil: không thuộc nhóm này.
    func fiveHundred(_ m: LocalMatch) async -> Reply? {
        await attempt {
            switch m.act {
            case "say": return Reply(text: try LocalCommon.fill(m.data["say"] ?? "", m, clip: { try self.clipped() }))
            case "open": return try await self.perform(try LocalCommon.open(m, clip: { try self.clipped() }), m)
            case "do": return try await self.commands(m)
            case "saved" where m.data["how"] == "image": return try await self.savedImage(m)
            default: break
            }
            if let r = try await self.core(m) { return r }
            if let r = try await self.pictures(m) { return r }
            if let r = try await self.agenda(m) { return r }
            if let r = try await self.places(m) { return r }
            if let r = try await self.gear(m) { return r }
            return try await self.lumi(m)
        }
    }

    // MARK: Dùng chung

    func clipped() throws -> String {
        guard active else { throw Stop(Self.wake) }
        guard let text = Clips.read() else { throw Stop(Self.noClip) }
        return text
    }

    /// Chép kết quả, hoàn tác là trả lại đoạn cũ.
    func copy(_ text: String, _ label: String) {
        let items = Clips.items
        Clips.write(text)
        undo.push(label) { Clips.items = items }
    }

    /// Trả một tệp về nội dung cũ; trước đó chưa có tệp thì xóa.
    func putBack(_ file: URL, _ old: Data?) -> Back {
        {
            guard let old else {
                try? FileManager.default.removeItem(at: file)
                return
            }
            try? old.write(to: file, options: .atomic)
        }
    }

    /// Việc vừa ghi sổ vừa đặt giờ: gộp lại để một lần hoàn tác trả lại cả hai.
    private func together(_ name: String, _ job: () async throws -> Reply?) async rethrows -> Reply? {
        let mark = undo.mark, before = LocalTimers.all
        let r = try await job()
        joinTimers(name, since: mark, before)
        return r
    }

    /// Chưa có gì để hoàn tác thì thôi: `remembering` tự nhớ phần hẹn giờ.
    private func joinTimers(_ name: String, since mark: Int, _ before: [LocalTimer]) {
        guard undo.mark != mark, let back = timersBack(before) else { return }
        undo.push(name, back)
        undo.merge(since: mark, name) { backs in { for b in backs { await b() } } }
    }

    /// Các tác vụ tính toán, sổ tay và ghi chú, đã kiểm thử trong GlassCore.
    private func core(_ m: LocalMatch) async throws -> Reply? {
        guard let rules = actions else { return nil }
        let d = LocalDesk(now: Date(), rules: rules, clip: { try self.clipped() }) { label in LocalTimers.cancel { $0.kind == .reminder && $0.label == label } }
        if let s = try LocalLines.run(m, d) { return try await perform(s, m) }
        var desk = StudyDesk(folder: .documentsDirectory, shown: card)
        let file = desk.touched(m, d), old = file.flatMap { try? Data(contentsOf: $0) }
        if let s = try desk.run(m, d) {
            card = desk.shown
            if let file, (try? Data(contentsOf: file)) != old {
                undo.push(m.name, putBack(file, old))
            }
            return try await perform(s, m)
        }
        return try await together(m.name) {
            guard let s = try self.booked(m.name, { try $0.run(m, d) }) else { return nil }
            return try await self.perform(s, m)
        }
    }

    /// Làm phần đụng tới máy của một kết quả: mở, chép, hẹn giờ, lưu tệp, hiện màu.
    func perform(_ s: Said, _ m: LocalMatch) async throws -> Reply {
        if let link = s.open {
            guard active else { throw Stop(Self.wake) }
            guard let url = URL(string: link), await UIApplication.shared.open(url) else {
                throw Stop(link.hasPrefix("mailto:") ? "Máy chưa có ứng dụng email nào." : m.act == "saved" ? "Máy không có ứng dụng nào mở được link này." : "Máy này không mở được phần đó.")
            }
        }
        if let app = s.app {
            guard active else { throw Stop(Self.wake) }
            guard let link = AppLink.named(app) else {
                throw Stop("Mình chưa biết cách mở \(app) trên iPhone, vì Apple không cho ứng dụng tự tìm các ứng dụng khác. Bạn mở \(app) từ màn hình chính nhé.")
            }
            return await open(link.urls(query: "").map(\.absoluteString), s.text, "Không mở được \(app).")
        }
        if let text = s.copy {
            guard active else { throw Stop(Self.wake) }
            copy(text, m.name)
        }
        if let f = s.file {
            let to = Kept.url(f.name)
            guard (try? Data(f.body.utf8).write(to: to, options: .atomic)) != nil else { throw Stop("Không lưu được tệp. Kiểm tra dung lượng trống của iPhone.") }
            return kept(to, m, "\(s.text) \(f.name), nằm trong \(Kept.place).")
        }
        if let r = s.remind {
            return said(s.text, await LocalTimers.add(.reminder, r.label, at: r.at, every: r.every, month: r.month > 0 ? r.month : nil))
        }
        return Reply(text: s.text, image: s.colors.isEmpty ? nil : Pictures.save(PhotoDraw.swatch(s.colors)))
    }

    // MARK: Chuỗi câu lệnh viết sẵn trong luật

    /// Chỉ những câu khớp bộ lệnh Tầng Xanh mới chạy được.
    private func green(_ phrase: String) throws -> LocalMatch {
        guard let m = actions?.match(phrase), m.tier == "green" else { throw Stop("Chuỗi lệnh có câu không chạy được: \(phrase)") }
        return m
    }

    private func link(_ phrase: String, _ m: LocalMatch) -> () async -> Reply {
        guard AppleShortcut.of(m.turned) != nil else { return { await self.work(m) } }
        return shortcutStep(m.turned, say: phrase, done: "Đang nhờ Phím tắt: \(phrase).")
    }

    private func commands(_ m: LocalMatch) async throws -> Reply {
        let head = try LocalCommon.fill(m.data["say"] ?? "", m, clip: { try self.clipped() })
        let steps = try LocalCommon.steps(m, clip: { try self.clipped() }).map { (phrase: $0, match: try green($0)) }
        let next = try LocalCommon.fill(m.data["then"] ?? "", m, clip: { try self.clipped() })
        if !next.isEmpty { _ = try green(next) }
        let mark = undo.mark, before = LocalTimers.all
        var r = Reply(text: head)
        if steps.count == 1 {
            r = await work(steps[0].match)
            if !head.isEmpty { r.text = head + "\n" + r.text }
        } else if !steps.isEmpty {
            // iPhone chỉ mở được từng ứng dụng một, nên bước cần Phím tắt phải xếp hàng.
            r = await chain(m.name, steps.map { link($0.phrase, $0.match) }, head: head)
        }
        guard r.ok, !next.isEmpty, let sec = m.args["sec"].flatMap(Int.init) else { return r }
        let name = m.name
        LocalTimers.cancel { $0.kind == .later && $0.label == name }
        let how = await LocalTimers.add(.later, name, at: Date().addingTimeInterval(Double(sec)), then: next)
        let length = LocalClock.spokenLength(sec)
        let tail = how == .silent ? "Bạn cho phép GlassAgent gửi thông báo thì mình mới nhắc bạn \(next) được." : "\(length) nữa mình báo, bạn chạm vào thông báo là mình \(next)."
        r.text = [r.text, tail].filter { !$0.isEmpty }.joined(separator: "\n")
        joinTimers(name, since: mark, before)
        return r
    }

    /// Phần hẹn làm sau của một chuỗi lệnh. Apple không cho app chạy khi đang ẩn nên việc này bắt đầu từ thông báo.
    func carryOn(_ phrase: String) async {
        guard let m = try? green(phrase) else { return }
        let r = await run(m)
        app.link.notice = r.ok ? r.text : "Chưa làm được \"\(phrase)\": \(r.text)"
    }

    // MARK: Ảnh lưu một lần, mở lại nhiều lần

    private func savedImage(_ m: LocalMatch) async throws -> Reply {
        let name = m.data["name"] ?? m.name, folder = URL.applicationSupportDirectory.appending(path: "anh-luu")
        let file = folder.appending(path: (m.data["key"] ?? m.id) + ".jpg")
        guard m.op == "save" else {
            guard let raw = try? Data(contentsOf: file) else {
                throw Stop("Bạn chưa lưu ảnh \(name)." + (m.data["hint"].map { " Bạn gõ một lần, ví dụ: \"\($0)\"." } ?? ""))
            }
            return Reply(text: "Đây là ảnh \(name) bạn đã lưu.", image: Pictures.save(raw))
        }
        guard let picked = await SystemPick.images(from: try screen(), limit: 1, edge: 2400) else { throw Stop("Bạn chưa chọn ảnh nào.") }
        guard let photo = picked.pages.first else { throw Stop("Không đọc được ảnh nào.") }
        let old = try? Data(contentsOf: file)
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try photo.write(to: file, options: .atomic)
        } catch { throw Stop("Không lưu được ảnh. Kiểm tra dung lượng trống của iPhone.") }
        undo.push("Lưu \(name)", putBack(file, old))
        return Reply(text: "Đã lưu ảnh \(name). Ảnh chỉ nằm trên máy này.", image: Pictures.save(photo))
    }
}
