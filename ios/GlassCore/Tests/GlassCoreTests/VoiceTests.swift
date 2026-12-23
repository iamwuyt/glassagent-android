import XCTest
@testable import GlassCore

final class VoiceTests: XCTestCase {
    private let zone = TimeZone(identifier: "Asia/Ho_Chi_Minh")!

    func testRemoteCommands() {
        XCTAssertEqual(VoiceRouter.local("Hãy mở Chrome tìm giá vàng trên máy tính giúp mình nhé."), .remote(.pc, command: "mở Chrome tìm giá vàng"))
        XCTAssertEqual(VoiceRouter.local("Nhờ máy tính tắt nhạc"), .remote(.pc, command: "tắt nhạc"))
        XCTAssertEqual(VoiceRouter.local("Trên điện thoại Android, mở TikTok"), .remote(.android, command: "mở TikTok"))
        // "PC" nằm trong từ khác hoặc không có "trên/ở/bằng" thì không phải lệnh cho PC.
        XCTAssertNil(VoiceRouter.local("mua máy tính nào tốt"))
        XCTAssertNil(VoiceRouter.local("xem phim trên máy tính bảng"))
    }

    func testStopAndOpen() {
        XCTAssertEqual(VoiceRouter.local("Dừng lại!"), .stop)
        XCTAssertEqual(VoiceRouter.local("Mở ứng dụng Zalo đi"), .openApp(AppLink.named("zalo")!, query: ""))
        XCTAssertNil(VoiceRouter.local("Mở Zalo nhắn cho mẹ"))
        XCTAssertNil(VoiceRouter.local("Thời tiết hôm nay thế nào"))
    }

    func testParseActions() {
        let due = VoiceRouter.formatter(zone).date(from: "2026-12-23T07:00")
        XCTAssertEqual(VoiceRouter.parse(#"{"kind":"reminder","text":"uống thuốc","at":"2026-12-23T07:00"}"#, zone: zone), .reminder(title: "uống thuốc", due: due))
        XCTAssertEqual(VoiceRouter.parse(#"{"kind":"reminder","text":"mua sữa"}"#, zone: zone), .reminder(title: "mua sữa", due: nil))
        XCTAssertEqual(
            VoiceRouter.parse(#"{"kind":"event","text":"Họp","at":"2026-12-23T07:00:00","end":"2026-12-22T01:00","place":"P1"}"#, zone: zone),
            .event(title: "Họp", start: due!, end: due!.addingTimeInterval(3600), place: "P1")
        )
        XCTAssertEqual(VoiceRouter.parse(#"{"kind":"pc","text":"mở Word"}"#), .remote(.pc, command: "mở Word"))
    }

    func testBrokenRepliesNeverAct() {
        XCTAssertEqual(VoiceRouter.parse("Hà Nội **đẹp** lắm"), .answer("Hà Nội đẹp lắm"))
        XCTAssertEqual(VoiceRouter.parse(#"{"kind":"open","app":"nganhang","text":"x"}"#), .answer("Mình chưa biết cách mở ứng dụng này trên iPhone."))
        guard case .answer = VoiceRouter.parse(#"{"kind":"event","text":"Họp"}"#) else { return XCTFail("thiếu giờ phải hỏi lại") }
        guard case .answer = VoiceRouter.parse(#"{"kind":"pc","text":""}"#) else { return XCTFail("lệnh rỗng") }
    }

    func testAppLinks() {
        XCTAssertEqual(AppLink.named("youtube")!.urls(query: "nhạc & chill").first?.absoluteString, "https://www.youtube.com/results?search_query=nh%E1%BA%A1c%20%26%20chill")
        XCTAssertEqual(AppLink.named("Gọi điện")!.urls(query: "0912 345 678").first?.absoluteString, "tel:0912345678")
        XCTAssertEqual(Set(AppLink.all.map(\.id)).count, AppLink.all.count)
        for a in AppLink.all { XCTAssertFalse(a.urls(query: "").isEmpty, a.id) }
        XCTAssertTrue(VoiceRouter.system(now: Date(timeIntervalSince1970: 1_798_000_000), zone: zone, hasPC: true, hasAndroid: false).contains("Android CHƯA"))
    }

    func testLongDictationKeepsEarlierSentences() {
        var h = HeardText()
        for t in ["mở", "mở chrome", "mở Chrome tìm giá vàng hôm nay", "rồi", "rồi ghi lại vào sổ"] { h.update(t) }
        XCTAssertEqual(h.text, "mở Chrome tìm giá vàng hôm nay rồi ghi lại vào sổ")
        h.close()
        h.update("rồi ghi lại nữa")
        XCTAssertEqual(h.text, "mở Chrome tìm giá vàng hôm nay rồi ghi lại vào sổ rồi ghi lại nữa")
        var same = HeardText()
        for t in ["mở Chrome tìm giá vàng", "mở Chrome", "mở Chrome tìm giá bạc", ""] { same.update(t) }
        XCTAssertEqual(same.text, "mở Chrome tìm giá bạc")
    }
}
