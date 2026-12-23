import XCTest
@testable import GlassCore

/// Các tác vụ 201 đến 500 chỉ cần tính toán, ghi sổ hoặc ghi tệp.
final class LocalDeskTests: XCTestCase {
    private var rules: LocalActions { LocalActionsTests.shared }
    private var cal: Calendar = {
        var c = Calendar.local
        c.timeZone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!
        return c
    }()
    private var clip = ""
    private var dropped: [String] = []
    private var book = DayBook()

    private func desk(_ now: String) -> LocalDesk {
        LocalDesk(now: VoiceRouter.formatter(cal.timeZone).date(from: now)!, cal: cal, rules: rules, clip: { self.clip }, drop: { self.dropped.append($0); return 1 })
    }

    /// Hiểu câu rồi chạy đúng hàm, như app làm.
    private func say(_ said: String, _ now: String = "2026-12-23T09:05") throws -> Said {
        let m = try XCTUnwrap(rules.match(said), said), d = desk(now)
        let done = try LocalLines.run(m, d) ?? book.run(m, d)
        return try XCTUnwrap(done, "\(said) \(m.act)")
    }

    private func fails(_ said: String, _ why: String, line: UInt = #line) {
        XCTAssertThrowsError(try say(said), line: line) { XCTAssertEqual(($0 as? DayBook.Problem)?.text, why, line: line) }
    }

    func testMoneyBooks() throws {
        XCTAssertEqual(try say("ghi thu 10 triệu lương").text, "Đã ghi khoản thu lương: 10.000.000đ. Tháng này đã thu 10.000.000đ.")
        _ = try say("ghi chi 50k ăn trưa")
        _ = try say("ghi chi 1tr2 sửa xe", "2026-12-24T10:00")
        let groups = try say("chi tiêu theo nhóm").text
        XCTAssertTrue(groups.hasPrefix("Tháng này đã chi 1.250.000đ:\n1. "), groups)
        XCTAssertTrue(groups.contains("1.200.000đ (96%)"), groups)
        XCTAssertEqual(try say("đặt ngân sách tuần 2 triệu", "2026-12-24T10:00").text, "Đã đặt ngân sách mỗi tuần 2.000.000đ. Tuần này đã chi 1.250.000đ.")
        let left = try say("ngân sách tuần còn bao nhiêu", "2026-12-24T10:00").text
        XCTAssertEqual(left, "Tuần này đã chi 1.250.000đ, bằng 62% ngân sách 2.000.000đ. Còn 750.000đ cho 4 ngày, mỗi ngày khoảng 187.500đ.")
        let file = try XCTUnwrap(try say("xuất chi tiêu tháng này ra csv").file)
        XCTAssertEqual(file.name, "Thu chi 2026-12.csv")
        XCTAssertEqual(LocalCommon.csvRows(file.body).count, 4)
        XCTAssertTrue(file.body.hasPrefix("\u{FEFF}Ngày,Giờ,Loại,Nội dung,Nhóm,Số tiền\r\n"))
        XCTAssertEqual(try say("xóa khoản vừa ghi").text, "Đã xóa khoản chi gần nhất: sửa xe, 1.200.000đ.")
    }

    func testRatesAndBills() throws {
        XCTAssertEqual(try say("100 usd bằng bao nhiêu tiền việt").open, LocalLines.google("100 USD to VND"))
        XCTAssertEqual(try say("lưu tỷ giá usd là 26.300").text, "Đã lưu 1 USD = 26.300đ.")
        XCTAssertEqual(try say("100 usd bằng bao nhiêu tiền việt").text, "100 USD = 2.630.000đ, theo tỷ giá 26.300đ bạn lưu ngày 23/12/2026.")
        let bill = try say("nhắc đóng tiền điện ngày 31 hằng tháng")
        XCTAssertEqual(bill.remind, .init(label: "Đóng tiền điện", at: cal.date(from: DateComponents(year: 2026, month: 12, day: 31, hour: 9))!, month: 31))
        XCTAssertTrue(bill.text.hasSuffix("Tháng thiếu ngày thì mình nhắc vào ngày cuối tháng."))
        XCTAssertEqual(dropped, ["Đóng tiền điện"])
    }

    func testSavedOnce() throws {
        fails("chép chữ ký", "Bạn chưa lưu chữ ký. Bạn gõ một lần, ví dụ: \"chữ ký của tôi là Lê An, 0901 234 567\".")
        XCTAssertEqual(try say("chữ ký của tôi là Lê An, 0901 234 567").text, "Đã lưu chữ ký: Lê An, 0901 234 567. Nội dung chỉ nằm trên máy này.")
        XCTAssertEqual(try say("chép chữ ký").copy, "Lê An, 0901 234 567")
        _ = try say("lưu email hay gửi là lan@congty.vn")
        XCTAssertEqual(book.texts["mail"], "lan@congty.vn")
        _ = try say("lưu size giày của mẹ 37")
        XCTAssertEqual(try say("ngân hàng của tôi là Vietcombank").text, "Đã lưu ứng dụng ngân hàng: Vietcombank. Nội dung chỉ nằm trên máy này.")
        XCTAssertEqual(try say("mở app ngân hàng").app, "Vietcombank")
    }

    func testDaysAndHabits() throws {
        XCTAssertEqual(try say("điểm danh thói quen đọc sách", "2026-12-22T21:00").text, "Đã điểm danh \"đọc sách\", ngày đầu tiên của chuỗi.")
        XCTAssertEqual(try say("điểm danh thói quen đọc sách").text, "Đã điểm danh \"đọc sách\", 2 ngày liền.")
        XCTAssertEqual(try say("thêm 15 cái hít đất").text, "Thêm 15 cái hít đất, hôm nay được 15 cái.")
        XCTAssertEqual(try say("tối qua ngủ 6 tiếng").text, "Đã ghi đêm qua ngủ 6 giờ. Người lớn nên ngủ từ 7 tiếng.")
        XCTAssertEqual(try say("ngày thi là 15/6").text, "Đã lưu ngày thi 15/6/2027, còn 174 ngày nữa.")
        XCTAssertEqual(try say("lưu trang sách 120").text, "Đã nhớ trang 120.")
        let pill = try say("nhắc uống thuốc lúc 8 giờ sáng mỗi ngày")
        XCTAssertEqual(pill.remind?.every, 86_400)
        XCTAssertEqual(pill.text, "Mỗi ngày lúc 08:00 mình nhắc bạn uống thuốc, bắt đầu từ 08:00 ngày mai.")
    }

    func testPackingAndLunch() throws {
        let first = try XCTUnwrap(rules.trip.first)
        XCTAssertTrue(try say("đã xếp \(first) vào vali").text.hasPrefix("Đã xếp \(first). Còn thiếu: "))
        XCTAssertTrue(try say("xem danh sách đồ đi công tác").text.contains("1. \(first) (đã xếp)\n"))
        XCTAssertEqual(try say("thêm cơm tấm Cô Ba vào quán ăn trưa").text, "Đã thêm cơm tấm Cô Ba, giờ có 1 quán.")
        XCTAssertEqual(try say("trưa nay ăn gì").text, "Hay là cơm tấm Cô Ba?")
    }

    /// Hoàn tác chỉ trả lại mục đã đổi, việc ghi sau đó ở mục khác vẫn còn.
    func testGivingBack() throws {
        _ = try say("lưu trang sách 5")
        let old = book
        _ = try say("lưu size giày của mẹ 37")
        let new = book
        _ = try say("uống một cốc nước")
        let now = book.giving(back: old, changedTo: new)
        XCTAssertEqual(now.lists, old.lists)
        XCTAssertEqual(now.water, book.water)
        XCTAssertEqual(now.page, book.page)
        XCTAssertEqual(try JSONDecoder().decode(DayBook.self, from: JSONEncoder().encode(book)), book)
    }

    func testCopiedText() throws {
        clip = "Gọi lan@a.vn hoặc nam@b.vn"
        XCTAssertEqual(try say("lọc email trong đoạn vừa copy").copy, "lan@a.vn\nnam@b.vn")
        clip = "xin chào"
        fails("lọc link trong đoạn vừa copy", "Đoạn vừa copy không có link nào.")
        XCTAssertEqual(try say("đổi mã màu #1A73E8").colors, [[26, 115, 232]])
        XCTAssertEqual(try say("chép ngày hôm nay").copy, "23/12/2026")
    }

    func testDeckAndNotes() throws {
        let folder = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: folder) }
        var study = StudyDesk(folder: folder)
        func go(_ said: String) throws -> String {
            let m = try XCTUnwrap(rules.match(said), said)
            let done = try study.run(m, desk("2026-12-23T09:05"))
            return try XCTUnwrap(done, said).text
        }
        XCTAssertThrowsError(try go("thẻ tiếp theo"))
        XCTAssertEqual(try go("thêm từ mới resilient là kiên cường"), "Đã thêm \"resilient\": kiên cường. Bộ thẻ có 1 từ.")
        XCTAssertEqual(try go("thẻ tiếp theo"), "resilient\nBạn thử nhớ nghĩa, rồi nói \"lật thẻ\" để xem.")
        XCTAssertEqual(try go("lật thẻ"), "resilient: kiên cường")
        XCTAssertEqual(try go("từ này khó"), "Đã đánh dấu \"resilient\" là từ khó, mình sẽ hỏi lại sớm hơn.")
        XCTAssertEqual(study.deck(), [.init(word: "resilient", means: "kiên cường", hard: true, seen: 1)])
        XCTAssertEqual(try go("xuất từ khó"), "Đã xuất 1 từ khó vào GlassAgent/Từ khó 2026-12-23.csv")
        XCTAssertEqual(try go("thêm vào ghi chú hôm nay gọi cho kho"), "Đã ghi vào ghi chú hôm nay: gọi cho kho")
        XCTAssertEqual(try String(contentsOf: folder.appending(path: "Ghi chú/2026-12-23.md"), encoding: .utf8), "# Ghi chú 23/12/2026\n\n- 09:05 gọi cho kho\n")
        XCTAssertEqual(try go("gắn thẻ quan trọng cho ghi chú"), "Đã gắn thẻ Quan trọng cho \"2026-12-23\".")
    }

    func testSharedPieces() throws {
        let m = LocalMatch(id: "375", name: "Tra từ", tier: "green", args: ["sec": "1500"], data: ["open": "https://a.vn/?q={clip}&t={xin chào}", "say": "{len} nữa, {x}"])
        let said = LocalCommon.open(m) { " một " }
        XCTAssertEqual(said.open, "https://a.vn/?q=m%E1%BB%99t&t=xin%20ch%C3%A0o")
        XCTAssertEqual(said.text, "25 phút nữa, {x}")
        let d = desk("2026-12-23T09:05")
        XCTAssertEqual(LocalCommon.gaps([(d.at(10, on: d.now), d.at(11, on: d.now))], from: d.at(9, on: d.now), to: d.at(12, on: d.now)).count, 2)
        XCTAssertEqual(d.clock(LocalCommon.nextSlot(d.now, cal)), "09:15")
        XCTAssertEqual(LocalCommon.csvRows(LocalCommon.csvRow(["a,b", "c \"d\"", ""])), [["a,b", "c \"d\"", ""]])
    }
}
