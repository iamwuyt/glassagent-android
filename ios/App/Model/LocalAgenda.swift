import Contacts
import EventKit
import GlassCore
import UIKit

/// Lịch họp, giờ trống và danh bạ. Lịch và danh bạ chỉ được đọc trên máy này, không gửi đi đâu.
extension LocalRunner {
    private static let meet = "meet", workday = 8 * 3600, evening = 18 * 3600, night = 22 * 3600
    private static let weekAhead = 7.0 * 86400, maxNames = 6

    /// nil: không thuộc nhóm này.
    func agenda(_ m: LocalMatch) async throws -> Reply? {
        switch m.id {
        case "281": return try await meeting(m)
        case "282": return try await untilMeeting()
        case "287": return try await freeTime()
        case "288": return try await focusEvent(m)
        case "471": return try await callSomeone(m)
        default: return nil
        }
    }

    // MARK: Lịch

    /// Các việc có giờ trong lịch, trừ việc cả ngày và lời mời đã từ chối.
    private func events(_ from: Date, _ to: Date) async throws -> [EKEvent] {
        let store = app.assistant.events
        guard (try? await store.requestFullAccessToEvents()) == true else {
            throw Stop("Bạn cho phép GlassAgent xem lịch trong Cài đặt iPhone, Quyền riêng tư, Lịch rồi nói lại nhé. Lịch chỉ được đọc trên máy này.")
        }
        return store.events(matching: store.predicateForEvents(withStart: from, end: to, calendars: nil))
            .filter { e in !e.isAllDay && !(e.attendees ?? []).contains { $0.isCurrentUser && $0.participantStatus == .declined } }
            .sorted { $0.startDate < $1.startDate }
    }

    private static func title(_ e: EKEvent) -> String {
        let t = (e.title ?? "").trimmed
        return t.isEmpty ? "Việc trong lịch" : t
    }

    private static func clock(_ d: Date) -> String {
        let c = Calendar.local.dateComponents([.hour, .minute], from: d)
        return String(format: "%02d:%02d", c.hour!, c.minute!)
    }

    private func meeting(_ m: LocalMatch) async throws -> Reply {
        if !m.op.isEmpty {
            let link = (m.op == "clip" ? try clipped() : m.args["text"] ?? "").trimmed
            guard link.range(of: "^https://[^\\s]+$", options: [.regularExpression, .caseInsensitive]) != nil else { throw Stop("Link họp cần bắt đầu bằng https://.") }
            booked("Lưu link họp") { $0.keep(Self.meet, link) }
            return Reply(text: "Đã lưu link họp \(link). Nói \"vào cuộc họp tiếp theo\" để mở.")
        }
        guard active else { throw Stop(Self.wake) }
        let now = Date(), midnight = Calendar.local.startOfDay(for: now.addingTimeInterval(86400))
        for e in try await events(now, midnight) where e.endDate > now {
            let words = [e.location, e.notes, e.url?.absoluteString].compactMap { $0 }.joined(separator: "\n")
            guard let link = LocalLinks.meeting(in: words) else { continue }
            return await open([link], "Đã mở phòng họp \"\(Self.title(e))\" lúc \(Self.clock(e.startDate)).", "Máy không có ứng dụng nào mở được link này.")
        }
        guard let link = Self.dayBook.texts[Self.meet] else {
            return Reply(text: "Hôm nay lịch không còn cuộc họp nào có link. Phòng họp cố định thì lưu một lần: \"lưu link họp là https://...\".")
        }
        return await open([link], "Đã mở phòng họp \(link)", "Máy không có ứng dụng nào mở được link này.")
    }

    private func untilMeeting() async throws -> Reply {
        let now = Date()
        var found = LocalTimers.all.filter { $0.kind == .reminder && $0.at > now && " \(LocalText.noTone($0.label).lowercased()) ".contains(" hop ") }.map { (title: $0.label, at: $0.at) }
        do {
            found += try await events(now, now.addingTimeInterval(Self.weekAhead)).filter { $0.startDate > now }.map { (Self.title($0), $0.startDate) }
        } catch where !found.isEmpty {
            // Chưa được xem lịch nhưng đã có lời nhắc họp để trả lời.
        }
        guard let next = found.min(by: { $0.at < $1.at }) else { return Reply(text: "Bảy ngày tới lịch của bạn không có cuộc hẹn nào.") }
        let left = max(60, Int(next.at.timeIntervalSince(now)) / 60 * 60)
        return Reply(text: "Còn \(LocalClock.spokenLength(left)) nữa tới \"\(next.title)\", lúc \(LocalClock.spokenTime(next.at, now: now)).")
    }

    private func freeTime() async throws -> Reply {
        let now = Date(), day = Calendar.local.startOfDay(for: now)
        let evening = day.addingTimeInterval(Double(Self.evening))
        let to = now < evening.addingTimeInterval(-3600) ? evening : day.addingTimeInterval(Double(Self.night))
        guard now < to else { return Reply(text: "Muộn rồi, hôm nay bạn nghỉ ngơi nhé.") }
        let from = max(now, day.addingTimeInterval(Double(Self.workday)))
        let busy = try await events(from, to).map { (from: $0.startDate as Date, to: $0.endDate as Date) }
        let a = Self.clock(from), b = Self.clock(to)
        if busy.isEmpty { return Reply(text: "Từ \(a) đến \(b) lịch của bạn trống hoàn toàn.") }
        let gaps = LocalCommon.gaps(busy, from: from, to: to)
        guard !gaps.isEmpty else { return Reply(text: "Từ giờ đến \(b) không còn khoảng trống nào từ 30 phút trở lên.") }
        let rows = gaps.map { "\(Self.clock($0.from)) đến \(Self.clock($0.to)) (\(LocalClock.spokenLength(Int($0.to.timeIntervalSince($0.from)) / 60 * 60)))" }
        return Reply(text: "Hôm nay bạn còn trống:\n" + rows.joined(separator: "\n"))
    }

    private func focusEvent(_ m: LocalMatch) async throws -> Reply {
        let sec = Int(m.args["sec"] ?? "") ?? 3600, at = LocalCommon.nextSlot(Date())
        let o = await app.assistant.addEvent("Giờ tập trung", at, at.addingTimeInterval(Double(sec)), "")
        if let back = o.undo { undo.push(m.name, back) }
        return Reply(text: o.text, ok: o.ok)
    }

    // MARK: Danh bạ

    private static func phoneBook() async throws -> [Contact] {
        guard (try? await CNContactStore().requestAccess(for: .contacts)) == true else {
            throw Stop("Mình cần quyền xem danh bạ để tìm số. Bạn bật trong Cài đặt iPhone, Quyền riêng tư, Danh bạ rồi nói lại nhé. Danh bạ chỉ đọc trên máy, không gửi đi đâu.")
        }
        return try await Task.detached {
            let keys = [CNContactFormatter.descriptorForRequiredKeys(for: .fullName), CNContactOrganizationNameKey as CNKeyDescriptor, CNContactPhoneNumbersKey as CNKeyDescriptor]
            var all: [Contact] = []
            try CNContactStore().enumerateContacts(with: CNContactFetchRequest(keysToFetch: keys)) { c, _ in
                let name = CNContactFormatter.string(from: c, style: .fullName) ?? c.organizationName
                all += c.phoneNumbers.map { Contact(name: name, phone: $0.value.stringValue) }
            }
            return all
        }.value
    }

    private func callSomeone(_ m: LocalMatch) async throws -> Reply {
        guard active else { throw Stop(Self.wake) }
        let who = m.args["text"] ?? "", found = Contact.matching(try await Self.phoneBook(), who)
        var seen: Set<String> = []
        let names = found.filter { seen.insert(Contact.plain($0.name)).inserted }.map(\.name)
        guard let one = found.first else { throw Stop("Danh bạ không có ai tên \(who).") }
        guard names.count == 1 else {
            throw Stop("Danh bạ có \(names.count) người khớp: \(names.prefix(Self.maxNames).joined(separator: ", ")). Bạn nói rõ tên hơn nhé.")
        }
        let more = found.count > 1 ? " Người này còn \(found.count - 1) số khác trong danh bạ." : ""
        guard await allowed("Mở màn hình gọi cho \(one.name), số \(one.phone).\(more)") else { throw Stop(Self.refused) }
        return await open(["tel:" + one.phone.filter { $0.isNumber || $0 == "+" }], "Đã điền số của \(one.name), bạn bấm nút gọi nhé.", "Máy này không gọi điện được.")
    }

    // MARK: Hỏi trước

    static let refused = "Bạn không cho phép nên mình chưa làm gì cả."

    /// Hỏi trước một việc Tầng Cam. Mã nguồn quyết định khi nào phải hỏi.
    func allowed(_ text: String) async -> Bool {
        sounds.sfx("ask")
        return await ask.allowed(.init(text: text))
    }
}
