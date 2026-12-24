import AVFoundation
import CoreLocation
import GlassCore
import Network
import UIKit

/// Làm ngay trên iPhone các việc trong `LocalActions`, không gọi AI. Việc Apple không cho app tự làm thì đi qua app Phím tắt.
@MainActor
final class LocalRunner {
    struct Reply {
        var text: String
        var ok = true
        /// Tên ảnh kèm theo, nằm trong `Pictures`.
        var image: String?

        static func fail(_ text: String) -> Reply { Reply(text: text, ok: false) }
    }

    /// Lý do không làm được, để mọi nhóm trả lời theo cùng một cách.
    struct Stop: Error {
        let text: String
        init(_ text: String) { self.text = text }
    }

    private static let busyText = "Mình đang bận lái xe, lát gọi lại nhé"
    private static let water = "Uống nước", stretch = "Đứng dậy giãn cơ"
    private static let step = 10

    /// nil khi app thiếu tệp luật; lúc đó mọi câu đều do AI xử lý.
    let actions = Bundle.main.url(forResource: "rules", withExtension: "json", subdirectory: "local-actions")
        .flatMap { try? Data(contentsOf: $0) }.flatMap { LocalActions(json: $0) }

    unowned let app: AppModel
    /// Câu hỏi trước việc Tầng Cam.
    let ask = LocalAsk()
    let memo = Memo()
    /// Cách trả lại các việc vừa làm.
    var undo = UndoList<Back>()
    /// Từ trên thẻ từ vựng đang mở.
    var card = ""
    /// Việc đang chờ phím tắt chạy xong mới tới lượt, vì iPhone chỉ mở được từng ứng dụng một.
    private var later: [Back] = []
    private var laterUntil = Date.distantPast

    typealias Back = @MainActor () async -> Void

    init(app: AppModel) {
        self.app = app
        Task.detached(priority: .utility) { [actions] in actions?.warmUp() }
    }

    /// Có đoán cả câu chưa luật nào khớp trọn không. Người dùng chọn chạy ngay thì câu lạ để AI hiểu.
    var guesses: Bool { app.settings.localConfirm != .off }

    /// Điều làm tiếp sau khi hiểu một câu.
    enum Next {
        case run(LocalMatch), ai
        /// Người dùng bấm Hủy, hoặc không trả lời.
        case stop(Reply)
    }

    /// Lumi hỏi lại khi câu dễ nhầm (theo cài đặt), rồi mới quyết định chạy lệnh nào, và nhớ lựa chọn cho lần sau.
    /// `learns`: false ở phiên tạm. `onAsk` được gọi khi thẻ hỏi vừa hiện.
    func decide(_ g: LocalGuess, _ said: String, learns: Bool = true, onAsk: (LocalAsk.Question) -> Void = { _ in }) async -> Next {
        guard g.mustAsk(app.settings.localConfirm) else {
            if g.learned { app.habits.used(said) }
            return .run(g.best)
        }
        func learn(_ m: LocalMatch?) {
            if learns, let actions { app.habits.learn(said, m, actions) }
        }
        let q = LocalAsk.Question(text: g.question(), others: g.others.map { LocalGuess.label($0) })
        sounds.sfx("curious")
        onAsk(q)
        switch await ask.choose(q) {
        case .run:
            // Câu rõ ràng mà bấm "Chạy ngay" thì không có gì để học.
            if g.learned || g.mustAsk(.auto) { learn(g.best) }
            return .run(g.best)
        case .other(let i):
            learn(g.others[i])
            return .run(g.others[i])
        case .ai:
            learn(nil)
            return .ai
        case .no:
            sounds.sfx("reject_cancel")
            return .stop(.fail("Mình dừng ở đây, chưa làm gì cả."))
        }
    }

    /// Chạy một tác vụ và nhớ cách hoàn tác.
    func run(_ m: LocalMatch) async -> Reply {
        if m.id == "100" {
            let step = undo.take()
            await step.back?()
            return Reply(text: step.text, ok: step.ok)
        }
        return await remembering(m.name) { await self.work(m) }
    }

    /// Lần hẹn vừa thêm hoặc vừa bỏ được tự nhớ, việc khác tự ghi vào `undo`.
    func remembering(_ name: String, _ job: () async -> Reply) async -> Reply {
        let mark = undo.mark, before = LocalTimers.all, watch = LocalTimers.stopwatch
        let r = await job()
        guard r.ok, undo.mark == mark else { return r }
        let watchChanged = LocalTimers.stopwatch != watch, back = timersBack(before)
        guard back != nil || watchChanged else {
            undo.push(name, nil)
            return r
        }
        undo.push(name) {
            await back?()
            if watchChanged { LocalTimers.stopwatch = watch }
        }
        return r
    }

    /// Cách trả các lần hẹn về như `before`; nil khi không có gì đổi.
    func timersBack(_ before: [LocalTimer]) -> Back? {
        let now = LocalTimers.all
        let added = Set(now.map(\.id)).subtracting(before.map(\.id)), kept = Set(now.map(\.id))
        let gone = before.filter { !kept.contains($0.id) }
        guard !added.isEmpty || !gone.isEmpty else { return nil }
        return {
            LocalTimers.cancel { added.contains($0.id) }
            for t in gone where t.lives { await LocalTimers.put(t) }
        }
    }

    /// Chạy lần lượt, bước hỏng không chặn bước sau. Hoàn tác một lần là trả lại cả chuỗi.
    func chain(_ name: String, _ steps: [() async -> Reply], head: String = "") async -> Reply {
        let mark = undo.mark
        var lines = head.isEmpty ? [] : [head]
        for (i, step) in steps.enumerated() {
            let r = await remembering(name, step)
            lines.append("\(i + 1). " + (r.ok ? "" : "Chưa làm được: ") + r.text)
        }
        undo.merge(since: mark, name) { backs in { for b in backs { await b() } } }
        await runLater()
        return Reply(text: lines.joined(separator: "\n"))
    }

    /// Một bước trong chuỗi việc, viết như câu lệnh đã nhận ra.
    func step(_ id: String, _ op: String = "", _ args: [String: String] = [:]) -> () async -> Reply {
        let m = LocalMatch(id: id, name: actions?.names[id] ?? "", tier: "green", op: op, args: args)
        return { await self.work(m) }
    }

    /// nil: việc này không thuộc nhóm đang hỏi.
    func attempt(_ job: () async throws -> Reply?) async -> Reply? {
        do { return try await job() } catch let e as Stop { return .fail(e.text)
        } catch let e as DayBook.Problem { return .fail(e.text)
        } catch { return .fail("Không làm được: \(error.localizedDescription)") }
    }

    func work(_ said: LocalMatch) async -> Reply {
        let m = said.turned
        if let r = await extra(m) { return r }
        if let r = await twoHundred(m) { return r }
        if let r = await fiveHundred(m) { return r }
        if let s = AppleShortcut.of(m) { return await shortcut(s, m) }
        switch m.id {
        case "03": return brightness(m)
        case "05":
            let name = m.args["what"] == "wifi" ? "Wi-Fi" : "Bluetooth"
            return Reply(text: "Apple không cho ứng dụng mở thẳng trang \(name). Bạn vuốt từ góc trên bên phải xuống rồi giữ vào ô \(name) nhé.")
        case "07": return torch(m)
        case "08":
            guard let look = Look(rawValue: m.op) else { return .fail("Không có giao diện này.") }
            let before = app.settings.look
            app.settings.look = look
            undo.push(m.name) { [app] in app.settings.look = before }
            return Reply(text: "Đã chuyển sang giao diện \(look.label).")
        case "09": return Reply(text: "Apple không cho ứng dụng chụp màn hình thay bạn. Bạn bấm cùng lúc nút nguồn và nút tăng âm lượng nhé.")
        case "41", "42", "43", "44", "45", "46", "50": return await clock(m)
        case "47": return tellTime(m)
        case "48": return daysUntil(m)
        case "49": return await open(["calshow:\(Int(Date().timeIntervalSinceReferenceDate))"], "Đã mở lịch hôm nay.", "Không mở được ứng dụng Lịch.")
        case "283":
            let now = Date()
            let due = m.args["sec"].flatMap(Double.init).map { now.addingTimeInterval($0) } ?? LocalClock.at(m.args, now: now, guess: true)
            let o = await app.assistant.addReminder(m.args["text"] ?? "", due)
            if let back = o.undo { undo.push(m.name, back) }
            return Reply(text: o.text, ok: o.ok)
        case "81": return await go(m, \.homeAddress, "nhà")
        case "82": return await go(m, \.workAddress, "cơ quan")
        case "83":
            let q = m.args["q"] ?? ""
            return await open(["comgooglemaps://?q=" + enc(q), "maps://?q=" + enc(q)], "Đã mở bản đồ tìm \(q) gần đây.", "Không mở được bản đồ.")
        case "84": return await call(m)
        case "85": return await open(["sms:&body=" + enc(Self.busyText)], "Đã soạn sẵn \"\(Self.busyText)\". Bạn chọn người nhận rồi tự bấm gửi.", "Không mở được Tin nhắn.")
        case "86": return await shareLocation()
        case "89":
            for (name, url) in [("MoMo", "momo://"), ("ZaloPay", "zalopay://")] where active {
                if await UIApplication.shared.open(URL(string: url)!) { return Reply(text: "Đã mở \(name). Bạn tự bấm Quét mã, GlassAgent không thao tác tiền.") }
            }
            return Reply(text: "Bạn mở Máy ảnh của iPhone rồi đưa mã QR vào khung hình nhé.")
        case "90": return await status(m)
        case "99": return Reply(text: m.op == "convert" ? m.args["out"] ?? "" : "\(m.args["expr"] ?? "") = \(m.args["out"] ?? "")")
        case "171":
            guard let link = AppLink.named(m.args["app"] ?? "") else { return .fail("Mình chưa biết ứng dụng này.") }
            return await open(link.urls(query: "").map(\.absoluteString), "Đã mở \(link.names[0]).", "Không mở được \(link.names[0]).")
        default: return .fail("iPhone chưa làm được việc này.")
        }
    }

    // MARK: Phím tắt

    private func shortcut(_ s: AppleShortcut, _ m: LocalMatch) async -> Reply {
        guard active else { return .fail(Self.wake) }
        let input = m.id == "01" || m.id == "02" ? volume(m) : ""
        guard app.settings.shortcuts.contains(s.name) else {
            app.show(guide: ShortcutGuide(shortcut: s, input: input))
            return Reply(text: "Apple chỉ cho làm việc này qua ứng dụng Phím tắt. Bạn tạo phím tắt \"\(s.name)\" một lần theo hướng dẫn vừa mở, từ lần sau nói là chạy ngay.")
        }
        let level = m.id == "01" || m.id == "02" ? Self.percent(AVAudioSession.sharedInstance().outputVolume) : nil
        guard await start(s, input: input) else { return .fail("Không mở được ứng dụng Phím tắt. Bạn cài lại ứng dụng này từ App Store nhé.") }
        if let back = opposite(s, m, level) { undo.push(m.name, back) }
        return Reply(text: "Đã nhờ Phím tắt chạy \"\(s.name)\".")
    }

    /// Âm lượng trả về mức cũ; bật và tắt trả lại bằng phím tắt ngược lại nếu người dùng đã tạo.
    private func opposite(_ s: AppleShortcut, _ m: LocalMatch, _ level: Int?) -> Back? {
        if let level { return { _ = await self.start(s, input: Self.amount(level)) } }
        var turned = m
        turned.op = m.op == "on" ? "off" : m.op == "off" ? "on" : ""
        guard !turned.op.isEmpty, let other = AppleShortcut.of(turned), other.name != s.name, app.settings.shortcuts.contains(other.name) else { return nil }
        return { _ = await self.start(other, input: "") }
    }

    /// Bước cần phím tắt trong một chuỗi việc: chỉ chạy khi người dùng đã tạo sẵn, không chen hướng dẫn vào giữa chuỗi.
    func shortcutStep(_ id: String, _ op: String, say: String, done: String) -> () async -> Reply {
        shortcutStep(LocalMatch(id: id, name: actions?.names[id] ?? "", tier: "green", op: op), say: say, done: done)
    }

    func shortcutStep(_ m: LocalMatch, say: String, done: String) -> () async -> Reply {
        let loud = m.id == "01" || m.id == "02"
        return {
            guard let s = AppleShortcut.of(m), self.app.settings.shortcuts.contains(s.name) else {
                return .fail("việc này cần phím tắt. Bạn nói \"\(say)\" một lần để tạo, từ lần sau mình tự chạy.")
            }
            let level = loud ? Self.percent(AVAudioSession.sharedInstance().outputVolume) : nil
            let input = loud ? self.volume(m) : ""
            self.wait { _ = await self.start(s, input: input) }
            if let back = self.opposite(s, m, level) { self.undo.push(m.name, back) }
            return Reply(text: done)
        }
    }

    func wait(_ job: @escaping Back) {
        if Date() > laterUntil { later = [] }
        later.append(job)
        laterUntil = Date().addingTimeInterval(60)
    }

    private func runLater() async {
        guard !later.isEmpty, Date() < laterUntil else { return later = [] }
        await later.removeFirst()()
    }

    func start(_ s: AppleShortcut, input: String) async -> Bool { await UIApplication.shared.open(s.url(input: input)) }

    /// Phím tắt chạy xong thì gọi lại app. Báo lỗi tức là phím tắt đã bị xóa hoặc tạo chưa đúng, nên hiện lại hướng dẫn.
    func finished(_ url: URL) {
        let q = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func value(_ k: String) -> String? { q.first { $0.name == k }?.value }
        if value("result") != "error" {
            Task {
                try? await Task.sleep(for: .milliseconds(400)) // chờ GlassAgent về hẳn phía trước
                await runLater()
            }
            return
        }
        later = []
        guard let name = value("name"), let s = AppleShortcut.all.first(where: { $0.name == name }) else { return }
        app.settings.shortcuts.removeAll { $0 == name }
        app.show(guide: ShortcutGuide(shortcut: s, input: "", failed: true))
    }

    /// Mức âm lượng cho tác vụ Đặt âm lượng: số từ 0 đến 1, viết theo dấu thập phân của máy.
    private func volume(_ m: LocalMatch) -> String {
        let now = Self.percent(AVAudioSession.sharedInstance().outputVolume)
        var want: Int
        if m.id == "02" {
            if m.op == "on", now > 0 { UserDefaults.standard.set(now, forKey: "volumeBefore") }
            let before = UserDefaults.standard.integer(forKey: "volumeBefore")
            want = m.op == "on" ? 0 : now > 0 ? now : before > 0 ? before : 50
        } else {
            want = level(m, now)
        }
        return Self.amount(min(100, max(0, want)))
    }

    private static func percent(_ v: Float) -> Int { Int((v * 100).rounded()) }

    private static func amount(_ percent: Int) -> String {
        (Double(percent) / 100).formatted(.number.precision(.fractionLength(0...2)).locale(.current))
    }

    private func level(_ m: LocalMatch, _ now: Int) -> Int {
        let n = m.args["n"].flatMap(Double.init).map { Int($0.rounded()) } ?? Self.step
        return min(100, max(0, m.op == "set" ? n : m.op == "up" ? now + n : now - n))
    }

    // MARK: Máy

    static let wake = "Hãy mở GlassAgent trên iPhone rồi thử lại, iOS không cho làm việc này khi app đang ở nền."

    var active: Bool { UIApplication.shared.applicationState != .background }

    func enc(_ s: String) -> String {
        var ok = CharacterSet.alphanumerics
        ok.insert(charactersIn: "-._~")
        return s.addingPercentEncoding(withAllowedCharacters: ok) ?? ""
    }

    func open(_ urls: [String], _ done: String, _ failed: String) async -> Reply {
        guard active else { return .fail(Self.wake) }
        for u in urls.compactMap({ URL(string: $0) }) where await UIApplication.shared.open(u) { return Reply(text: done) }
        return .fail(failed)
    }

    private func brightness(_ m: LocalMatch) -> Reply {
        guard active else { return .fail(Self.wake) }
        let before = UIScreen.main.brightness
        let want = level(m, Self.percent(Float(before)))
        undo.push(m.name) { UIScreen.main.brightness = before }
        UIScreen.main.brightness = CGFloat(want) / 100
        return Reply(text: "Độ sáng đang ở \(want)%.")
    }

    /// Bật đèn pin nếu đang tắt, tắt nếu đang bật.
    func flipTorch() -> Reply {
        let on = AVCaptureDevice.default(for: .video)?.isTorchActive == true
        guard let m = actions?.match(on ? "tắt đèn pin" : "bật đèn pin") else { return .fail("Máy này không có đèn pin.") }
        return torch(m)
    }

    private func torch(_ m: LocalMatch) -> Reply {
        guard let cam = AVCaptureDevice.default(for: .video), cam.hasTorch else { return .fail("Máy này không có đèn pin.") }
        do {
            try cam.lockForConfiguration()
            defer { cam.unlockForConfiguration() }
            if m.op == "on" { try cam.setTorchModeOn(level: AVCaptureDevice.maxAvailableTorchLevel) } else { cam.torchMode = .off }
            var back = m
            back.op = m.op == "on" ? "off" : "on"
            undo.push(m.name) { _ = self.torch(back) }
            return Reply(text: m.op == "on" ? "Đã bật đèn pin." : "Đã tắt đèn pin.")
        } catch { return .fail("Đèn pin đang bận, có thể máy ảnh đang được dùng.") }
    }

    private func status(_ m: LocalMatch) async -> Reply {
        let what = m.args["what"] ?? "all"
        var lines: [String] = []
        if what == "pin" || what == "all" {
            let d = UIDevice.current
            d.isBatteryMonitoringEnabled = true
            lines.append(d.batteryLevel < 0 ? "Chưa đọc được mức pin." : "Pin \(Int((d.batteryLevel * 100).rounded()))%, \(d.batteryState == .unplugged ? "không cắm sạc" : "đang cắm sạc").")
        }
        if what == "disk" || what == "all" {
            let v = try? URL.documentsDirectory.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey, .volumeTotalCapacityKey])
            if let free = v?.volumeAvailableCapacityForImportantUsage, let total = v?.volumeTotalCapacity {
                lines.append("Bộ nhớ còn trống \(LocalMath.pretty((Double(free) / 1e8).rounded() / 10)) GB trên \(Int((Double(total) / 1e9).rounded())) GB.")
            } else { lines.append("Chưa đọc được bộ nhớ.") }
        }
        if what == "net" || what == "all" { lines.append(await Self.network()) }
        return Reply(text: lines.joined(separator: "\n"))
    }

    private static func network() async -> String {
        let monitor = NWPathMonitor()
        defer { monitor.cancel() }
        let paths = AsyncStream<NWPath> { c in
            monitor.pathUpdateHandler = { c.yield($0) }
            monitor.start(queue: .global())
        }
        for await p in paths {
            guard p.status == .satisfied else { return "Mạng: chưa kết nối." }
            return "Mạng: đang dùng " + (p.usesInterfaceType(.wifi) ? "Wi-Fi." : p.usesInterfaceType(.cellular) ? "dữ liệu di động." : "kết nối khác.")
        }
        return "Mạng: chưa rõ."
    }

    // MARK: Giờ giấc

    private func clock(_ m: LocalMatch) async -> Reply {
        let sec = m.args["sec"].flatMap { Int($0) } ?? 0
        let length = LocalClock.spokenLength(sec)
        let after = Date().addingTimeInterval(Double(sec))
        switch m.id {
        case "41":
            let focus = m.args["what"] == "focus"
            let how = await LocalTimers.add(focus ? .focus : .timer, focus ? "phiên tập trung" : "hẹn \(length)", at: after)
            return said(focus ? "Bắt đầu tập trung \(length). Hết giờ mình báo." : "Đã hẹn \(length).", how, rings: !focus)
        case "42":
            return said("Nghỉ mắt \(length) nhé. Nhìn ra xa khoảng 6 mét cho mắt thư giãn.", await LocalTimers.add(.rest, "nghỉ mắt", at: after))
        case "43", "50":
            let label = m.id == "43" ? Self.water : Self.stretch, low = label.lowercased()
            let removed = LocalTimers.cancel { $0.kind == .reminder && $0.label == label }
            if m.op == "off" { return Reply(text: removed > 0 ? "Đã tắt lời nhắc \(low)." : "Hiện không có lời nhắc \(low) nào.") }
            // iPhone không nhận thông báo lặp dày hơn một phút.
            let every = m.op == "repeat", gap = every ? max(60, sec) : sec
            let how = await LocalTimers.add(.reminder, label, at: Date().addingTimeInterval(Double(gap)), every: every ? gap : 0)
            let spoken = LocalClock.spokenLength(gap)
            return said(every ? "Cứ \(spoken) mình nhắc bạn \(low) một lần." : "\(spoken) nữa mình nhắc bạn \(low).", how)
        case "44":
            let now = Date(), at = sec > 0 ? after : LocalClock.at(m.args, now: now)
            return said("Đã đặt báo thức \(LocalClock.spokenTime(at, now: now)).", await LocalTimers.add(.alarm, "Báo thức", at: at), rings: true)
        case "45":
            if m.op == "start" {
                LocalTimers.startStopwatch()
                return Reply(text: "Đã bấm giờ.")
            }
            return LocalTimers.stopStopwatch().map { Reply(text: "Đã dừng bấm giờ: \(LocalClock.spokenLength($0)).") } ?? .fail("Đồng hồ bấm giờ chưa chạy.")
        default: return cancel(m)
        }
    }

    func said(_ text: String, _ how: LocalTimers.Sound, rings: Bool = false) -> Reply {
        switch how {
        case .silent: return .fail("Bạn cho phép GlassAgent gửi thông báo trong Cài đặt iPhone rồi nói lại nhé, nếu không mình không báo giờ được.")
        case .notification where rings: return Reply(text: text + " Máy chỉ báo bằng một thông báo ngắn, đang gạt im lặng thì không kêu.")
        default: return Reply(text: text)
        }
    }

    private func cancel(_ m: LocalMatch) -> Reply {
        switch m.args["what"] {
        case "ring":
            let ours = sounds.stopRing()
            if ours { ask.answer(.run) }
            return Reply(text: LocalTimers.silence() || ours ? "Đã tắt chuông." : "Không có chuông nào của GlassAgent đang kêu.")
        case "timer":
            let n = LocalTimers.cancel { [.timer, .focus, .rest].contains($0.kind) }
            return Reply(text: n > 0 ? "Đã tắt \(n) bộ đếm giờ." : "Không có bộ đếm giờ nào đang chạy.")
        default:
            let t = m.args["time"].map { $0.components(separatedBy: ":").compactMap { Int($0) } }
            // "Hủy báo thức 6 giờ" chưa nói sáng hay chiều thì khớp cả 6:00 lẫn 18:00.
            let n = LocalTimers.cancel { a in
                guard a.kind == .alarm else { return false }
                guard let t else { return true }
                let c = Calendar.local.dateComponents([.hour, .minute], from: a.at)
                return c.minute == t[1] && (c.hour == t[0] || m.args["vague"] != nil && c.hour == t[0] + 12)
            }
            return Reply(text: n > 0 ? "Đã tắt \(n) báo thức." : "Lumi không giữ báo thức nào như vậy. Báo thức trong ứng dụng Đồng hồ thì bạn tắt ở đó nhé.")
        }
    }

    private func tellTime(_ m: LocalMatch) -> Reply {
        var cal = Calendar.local
        if m.op == "zone" { cal.timeZone = m.args["zone"].flatMap(TimeZone.init(identifier:)) ?? .current }
        let now = Date(), c = cal.dateComponents([.year, .month, .day, .hour, .minute], from: now)
        let day = LocalClock.weekday(now, cal)
        if m.op == "date" { return Reply(text: "Hôm nay là \(day), ngày \(c.day!)/\(c.month!)/\(c.year!).") }
        let text = String(format: "%02d:%02d, ", c.hour!, c.minute!) + "\(day.lowercased()) \(c.day!)/\(c.month!)."
        return Reply(text: m.op == "zone" ? "Ở \(m.args["place"] ?? "") đang là \(text)" : "Bây giờ là \(text)")
    }

    private func daysUntil(_ m: LocalMatch) -> Reply {
        let name = m.args["date"] ?? "", cal = Calendar.local, today = cal.startOfDay(for: Date())
        guard let day = LocalClock.targetDay(name, today: today, tet: actions?.tet ?? []) else { return .fail("Ngày này không có trong lịch.") }
        let c = cal.dateComponents([.year, .month, .day], from: day)
        let date = "\(c.day!)/\(c.month!)/\(c.year!)"
        let shown = name == "tet" ? "Tết Nguyên đán (\(date))" : "ngày \(date)"
        let n = cal.dateComponents([.day], from: today, to: day).day ?? 0
        return Reply(text: n < 0 ? "Đã qua \(shown) được \(-n) ngày." : n == 0 ? "Hôm nay chính là \(shown)." : "Còn \(n) ngày nữa đến \(shown).")
    }

    // MARK: Đường đi, cuộc gọi, vị trí

    private func go(_ m: LocalMatch, _ saved: WritableKeyPath<Settings, String>, _ name: String) async -> Reply {
        if m.op == "save" {
            let before = app.settings[keyPath: saved]
            app.settings[keyPath: saved] = String((m.args["text"] ?? "").prefix(200))
            undo.push(m.name) { [app] in app.settings[keyPath: saved] = before }
            return Reply(text: "Đã lưu địa chỉ \(name): \(app.settings[keyPath: saved]). Địa chỉ chỉ nằm trên máy này.")
        }
        let to = app.settings[keyPath: saved]
        guard !to.isEmpty else { return Reply(text: "Mình chưa biết địa chỉ \(name). Bạn nói một lần, ví dụ: \"địa chỉ \(name) là 12 Lý Thường Kiệt, Hà Nội\".") }
        return await open(["comgooglemaps://?daddr=" + enc(to), "maps://?daddr=" + enc(to)], "Đã mở chỉ đường tới \(to).", "Không mở được bản đồ.")
    }

    /// iPhone luôn hỏi lại trước khi gọi, người dùng tự bấm Gọi.
    private func call(_ m: LocalMatch) async -> Reply {
        var tel = m.args["tel"] ?? ""
        switch m.op {
        case "save":
            let before = app.settings.favoritePhone
            app.settings.favoritePhone = tel
            undo.push(m.name) { [app] in app.settings.favoritePhone = before }
            return Reply(text: "Đã lưu số ưu tiên \(tel). Sau này bạn chỉ cần nói \"gọi số ưu tiên\".")
        case "fav":
            tel = app.settings.favoritePhone
            if tel.isEmpty { return Reply(text: "Mình chưa biết số ưu tiên. Bạn nói một lần, ví dụ: \"số ưu tiên là 0912345678\".") }
        default: if tel.isEmpty { return Reply(text: "Bạn nói kèm số nhé, ví dụ: \"gọi 0912345678\". Apple không cho mở bàn phím gọi trống.") }
        }
        return await open(["tel:" + tel], "Đã điền sẵn số \(tel), bạn bấm Gọi nhé.", "Máy này không gọi điện được.")
    }

    /// Vị trí hiện tại. `exact` thì chờ GPS bắt rõ hơn.
    func here(exact: Bool = false) async throws -> CLLocation {
        do { return try await OneLocation().get(exact ? kCLLocationAccuracyBest : kCLLocationAccuracyHundredMeters) } catch {
            throw Stop((error as? CLError)?.code == .denied ? "GlassAgent chưa được xem vị trí. Mở Cài đặt iPhone, Quyền riêng tư, Dịch vụ định vị để bật." : "Chưa lấy được vị trí, bạn thử lại nhé.")
        }
    }

    /// Mở bảng chia sẻ có sẵn liên kết bản đồ; người dùng tự chọn người nhận và bấm gửi.
    private func shareLocation() async -> Reply {
        guard active else { return .fail(Self.wake) }
        let place: CLLocation
        do { place = try await here() } catch { return .fail((error as? Stop)?.text ?? "") }
        let link = String(format: "https://www.google.com/maps?q=%.5f,%.5f", locale: Locale(identifier: "en_US_POSIX"), place.coordinate.latitude, place.coordinate.longitude)
        let sheet = UIActivityViewController(activityItems: ["Vị trí của mình: \(link)"], applicationActivities: nil)
        guard let top = Self.top() else { return .fail("Không mở được bảng chia sẻ.") }
        sheet.popoverPresentationController?.sourceView = top.view
        sheet.popoverPresentationController?.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.maxY - 80, width: 1, height: 1)
        top.present(sheet, animated: true)
        return Reply(text: "Đã tạo liên kết vị trí, bạn chọn người nhận rồi tự bấm gửi.")
    }

    static func top() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first { $0.activationState == .foregroundActive }
        var c = scene?.keyWindow?.rootViewController
        while let next = c?.presentedViewController, !next.isBeingDismissed { c = next }
        return c
    }
}

/// Phím tắt cần người dùng tạo một lần.
struct ShortcutGuide: Identifiable {
    let shortcut: AppleShortcut
    let input: String
    /// Vừa chạy thử mà ứng dụng Phím tắt báo lỗi.
    var failed = false

    var id: String { shortcut.id }
}

/// Xin quyền và lấy vị trí hiện tại một lần.
@MainActor
private final class OneLocation: NSObject, @preconcurrency CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private var waiting: CheckedContinuation<CLLocation, Error>?

    func get(_ accuracy: CLLocationAccuracy) async throws -> CLLocation {
        try await withCheckedThrowingContinuation { c in
            waiting = c
            manager.desiredAccuracy = accuracy
            manager.delegate = self // gọi ngay locationManagerDidChangeAuthorization với quyền hiện có
        }
    }

    private func finish(_ r: Result<CLLocation, Error>) {
        waiting?.resume(with: r)
        waiting = nil
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        switch manager.authorizationStatus {
        case .notDetermined: manager.requestWhenInUseAuthorization()
        case .denied, .restricted: finish(.failure(CLError(.denied)))
        default: manager.requestLocation()
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        if let l = locations.last { finish(.success(l)) }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) { finish(.failure(error)) }
}
