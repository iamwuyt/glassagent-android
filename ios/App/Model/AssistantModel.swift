import EventKit
import GlassCore
import Observation
import UIKit

/// Trợ lý: hiểu một câu, tự trả lời, làm việc iOS cho phép, hoặc giao cho PC, Android.
@MainActor
@Observable
final class AssistantModel {
    enum Phase: Equatable { case idle, listening, thinking, working, answer, problem }

    struct Outcome {
        var ok = true
        var text: String
        /// Mã lệnh đang chạy ở máy khác.
        var command: String?
        /// Tên ảnh kèm theo, nằm trong `Pictures`.
        var image: String?
        /// Cách trả lại việc vừa làm.
        var undo: LocalRunner.Back?
    }

    private(set) var phase = Phase.idle
    private(set) var heard = ""
    private(set) var reply = ""
    /// Ảnh kèm câu trả lời, như mã QR vừa tạo.
    private(set) var picture: String?
    private(set) var level: Float = 0
    /// Đang thiếu quyền, cần nút mở Cài đặt iPhone.
    private(set) var needsPermission = false

    @ObservationIgnored private unowned let app: AppModel
    @ObservationIgnored private let listener = Listener()
    @ObservationIgnored private let speaker = Speaker()
    @ObservationIgnored let events = EKEventStore()
    @ObservationIgnored private var history: [ChatTurn] = []
    @ObservationIgnored private var job: Task<Void, Never>?
    @ObservationIgnored private var waiting: String?
    @ObservationIgnored private var log: UUID?

    init(app: AppModel) { self.app = app }

    // MARK: Khung trợ lý

    func listen() {
        job?.cancel()
        speaker.stop()
        heard = ""
        picture = nil
        needsPermission = false
        phase = .listening
        // Micro chỉ phục vụ được một nơi.
        app.link.senses.setMic(false)
        app.talk.cancel()
        sounds.stopMusic()
        sounds.sfx("voice")
        job = Task {
            do {
                try await listener.start(
                    partial: { [weak self] in self?.heard = $0 }, level: { [weak self] in self?.level = $0 },
                    done: { [weak self] text in
                        guard let self else { return }
                        level = 0
                        sounds.sfx("voice_stop")
                        if text.isEmpty { phase = .idle } else { handle(text) }
                    }
                )
            } catch is CancellationError {
                // Đã đóng khung trợ lý hoặc nghe lại từ đầu trong lúc chờ xin quyền.
            } catch {
                listener.stop()
                let p = error as? Listener.Problem
                needsPermission = p == .denied
                fail((p ?? .unavailable).text)
            }
        }
    }

    func finishListening() { listener.complete() }

    /// Gõ thay cho nói.
    func finishTyping(_ text: String) {
        listener.stop()
        speaker.stop()
        level = 0
        job?.cancel()
        waiting = nil
        handle(text)
    }

    func close() {
        job?.cancel()
        listener.stop()
        speaker.stop()
        phase = .idle
        heard = ""
        reply = ""
        picture = nil
        waiting = nil
    }

    private func fail(_ text: String) {
        sounds.sfx("confused_tilt")
        reply = text
        phase = .problem
    }

    func handle(_ text: String) {
        heard = text
        reply = ""
        picture = nil
        phase = .thinking
        job = Task {
            let o = await perform(text, allowRemote: true)
            guard !Task.isCancelled else { return }
            if let c = o.command, o.ok {
                // Kết quả có thể đã về trước khi tới đây.
                if let m = app.current.messages.first(where: { $0.commandId == c }), m.commandState?.finished == true {
                    show(m.text, ok: !m.failed)
                } else {
                    waiting = c
                    reply = o.text
                    phase = .working
                }
            } else if o.text.isEmpty {
                app.showAssistant = false
            } else {
                if !o.ok { sounds.sfx("confused_tilt") } else if !app.settings.speakReplies { sounds.sfx(o.text.trimmed.hasSuffix("?") ? "curious" : "done") }
                picture = o.image
                show(o.text, ok: o.ok)
            }
        }
    }

    private func show(_ text: String, ok: Bool) {
        reply = text
        phase = ok ? .answer : .problem
        // Trợ lý hỏi lại thì tự nghe tiếp. Không đọc thành tiếng thì chờ đủ lâu để người dùng đọc câu hỏi.
        let asks = ok && text.trimmed.hasSuffix("?")
        guard app.settings.speakReplies else {
            guard asks else { return }
            job = Task { [weak self] in
                try? await Task.sleep(for: .seconds(2.5))
                if !Task.isCancelled { self?.listenAgain() }
            }
            return
        }
        speaker.speak(VoiceRouter.speakable(text)) { [weak self] in
            if asks { self?.listenAgain() }
        }
    }

    private func listenAgain() {
        if app.showAssistant, phase == .answer { listen() }
    }

    func commandChanged(_ id: String, _ state: CommandState, _ message: String) {
        guard waiting == id else { return }
        switch state {
        case .approval: reply = "Cần bạn duyệt: " + message
        case .paused: reply = "Đang tạm dừng."
        case .queued: reply = "Máy kia đang bận, lệnh đã xếp hàng."
        case .sent, .running: reply = "Đang làm…"
        case .done, .error, .rejected:
            waiting = nil
            let done = message.isEmpty ? (state == .done ? "Đã làm xong." : "Không làm được.") : message
            remember(assistant: done)
            show(done, ok: state == .done)
        }
    }

    // MARK: Hiểu và làm

    /// Dùng chung cho khung trợ lý, Siri và lệnh từ máy khác. `allowRemote` = false để lệnh không chạy vòng giữa các máy.
    func perform(_ text: String, allowRemote: Bool) async -> Outcome {
        let turns = history.suffix(6) + [ChatTurn(.user, text)]
        let outcome: Outcome
        var tier: String?
        do {
            let intent: VoiceIntent
            if let quick = VoiceRouter.local(text, actions: app.local.actions) {
                intent = quick
            } else {
                let link = app.link
                let system = VoiceRouter.system(now: Date(), hasPC: allowRemote && link.online, hasAndroid: allowRemote && android != nil)
                let r = try await app.gateway.complete(preferred: app.settings.chatModel, ChatRequest(turns: Array(turns), system: system, web: app.settings.web, json: true, fit: true))
                intent = VoiceRouter.parse(r.text)
            }
            try Task.checkCancellation()
            if case .local(let m) = intent { tier = m.tier }
            outcome = await act(intent, allowRemote: allowRemote)
        } catch {
            outcome = Outcome(ok: false, text: friendly(error))
        }
        history = Array(turns)
        record(Message(fromUser: true, text: text))
        if outcome.command == nil && !outcome.text.isEmpty { remember(assistant: outcome.text, failed: !outcome.ok, tier: tier, image: outcome.image) }
        return outcome
    }

    private func remember(assistant text: String, failed: Bool = false, tier: String? = nil, image: String? = nil) {
        if !failed { history = (history + [ChatTurn(.assistant, text)]).suffix(8) }
        var m = Message(fromUser: false, text: text, by: tier == nil ? "Trợ lý" : LocalActions.label, failed: failed)
        if tier != nil {
            m.device = "iPhone này"
            m.at = Date()
            m.tier = tier
            m.image = image
        }
        record(m)
    }

    /// Ghi lại để xem trong Lịch sử, mỗi lần mở app một cuộc trò chuyện.
    private func record(_ m: Message) {
        if log == nil || !app.conversations.contains(where: { $0.id == log }) {
            let c = Conversation(mode: .chat)
            log = c.id
            app.conversations.insert(c, at: 0)
        }
        app.edit(log!) { $0.messages.append(m) }
    }

    private var android: Peer? { app.link.targets.first { $0.platform == "android" } }

    private func act(_ intent: VoiceIntent, allowRemote: Bool) async -> Outcome {
        switch intent {
        case .stop: return Outcome(text: "")
        case .answer(let t): return Outcome(text: t)
        case .local(let m):
            guard allowRemote || !m.lan || m.op == "here" else { return Outcome(ok: false, text: "iPhone không chuyển tiếp lệnh nhận từ máy khác.") }
            let r = await app.local.run(m)
            return Outcome(ok: r.ok, text: r.text, image: r.image)
        case .remote(let target, let command):
            guard allowRemote else { return Outcome(ok: false, text: "iPhone không chuyển tiếp lệnh nhận từ máy khác.") }
            guard app.link.online else { return Outcome(ok: false, text: "Chưa kết nối với máy tính. Mở Cài đặt, mục Kết nối PC LAN.") }
            guard let id = target == .pc ? "pc" : android?.id else { return Outcome(ok: false, text: "Điện thoại Android chưa kết nối với máy tính.") }
            return Outcome(text: "Đã giao cho \(app.link.name(of: id)): \(command)", command: app.link.command(command, to: id))
        case .openApp(let link, let query):
            for url in link.urls(query: query) where await UIApplication.shared.open(url) { return Outcome(text: "Đã mở \(link.names[0]).") }
            return Outcome(ok: false, text: UIApplication.shared.applicationState == .active ? "Không mở được \(link.names[0])." : "Hãy mở GlassAgent trên iPhone rồi thử lại, iOS không cho mở ứng dụng khác khi app đang ở nền.")
        case .reminder(let title, let due): return await addReminder(title, due)
        case .event(let title, let start, let end, let place): return await addEvent(title, start, end, place)
        }
    }

    private func spoken(_ d: Date) -> String {
        d.formatted(Date.FormatStyle(date: .omitted, time: .shortened, locale: .vi))
            + " " + d.formatted(Date.FormatStyle(locale: .vi).weekday(.wide).day().month(.defaultDigits))
    }

    func addReminder(_ title: String, _ due: Date?) async -> Outcome {
        guard (try? await events.requestFullAccessToReminders()) == true else {
            return Outcome(ok: false, text: "GlassAgent chưa được dùng Lời nhắc. Mở Cài đặt iPhone, Quyền riêng tư, Lời nhắc để bật.")
        }
        let r = EKReminder(eventStore: events)
        r.title = title
        r.calendar = events.defaultCalendarForNewReminders()
        if let due {
            r.dueDateComponents = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: due)
            r.addAlarm(EKAlarm(absoluteDate: due))
        }
        do {
            try events.save(r, commit: true)
            return Outcome(text: "Đã tạo lời nhắc \(title)" + (due.map { ", lúc " + spoken($0) } ?? "") + ".", undo: { [events] in try? events.remove(r, commit: true) })
        } catch { return Outcome(ok: false, text: "Không tạo được lời nhắc: \(error.localizedDescription)") }
    }

    func addEvent(_ title: String, _ start: Date, _ end: Date, _ place: String) async -> Outcome {
        guard (try? await events.requestWriteOnlyAccessToEvents()) == true else {
            return Outcome(ok: false, text: "GlassAgent chưa được dùng Lịch. Mở Cài đặt iPhone, Quyền riêng tư, Lịch để bật.")
        }
        let e = EKEvent(eventStore: events)
        e.title = title
        e.startDate = start
        e.endDate = end
        e.location = place.isEmpty ? nil : place
        e.calendar = events.defaultCalendarForNewEvents
        do {
            try events.save(e, span: .thisEvent)
            return Outcome(text: "Đã thêm vào lịch: \(title), \(spoken(start)).", undo: { [events] in try? events.remove(e, span: .thisEvent) })
        } catch { return Outcome(ok: false, text: "Không thêm được vào lịch: \(error.localizedDescription)") }
    }
}
