import XCTest

/// Bấm trên màn hình thật như người dùng, không cần mạng và chưa có key nào.
final class ScreenTests: XCTestCase {
    private let app = XCUIApplication()

    override func setUp() {
        continueAfterFailure = false
        XCTAssertTrue(UIAccessibility.isReduceMotionEnabled, "Bật Giảm chuyển động trên iPhone ảo trước, xem build-ios.yml")
        app.launchArguments = ["-demo", "empty"]
        app.launch()
    }

    /// Hỏng thì in những gì đang có trên màn hình ra nhật ký, vì tệp kết quả của Xcode chỉ mở được trên máy Mac.
    override func record(_ issue: XCTIssue) {
        print("MAN_HINH_BEGIN\n\(app.debugDescription)\nMAN_HINH_END")
        super.record(issue)
    }

    private func button(startingWith label: String) -> XCUIElement { app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", label)).firstMatch }
    private func text(containing part: String) -> XCUIElement { app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", part)).firstMatch }
    private func see(_ e: XCUIElement, _ what: String) { XCTAssertTrue(e.waitForExistence(timeout: 30), "Không thấy: \(what)") }

    private func send(_ words: String) {
        let kinds = [XCUIElement.ElementType.textField, .textView].map { NSNumber(value: $0.rawValue) }
        let field = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@ AND elementType IN %@", "Hỏi hoặc giao việc", kinds)).firstMatch
        see(field, "ô nhập")
        field.tap()
        field.typeText(words)
        let button = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", "Gửi")).firstMatch
        see(button, "nút gửi")
        button.tap()
    }

    func testSendAndSeeTheAnswerThenTheMissingKeyCard() {
        send("200 + 10% bằng bao nhiêu")
        see(text(containing: "= 220"), "câu trả lời làm ngay trên máy")
        // Máy khựng lúc chạm gửi từng làm micro bật khi đã nhấc tay, nút khi đó đổi thành "Gửi lời vừa nói". Gửi liền mấy lần để bắt được.
        for (sum, answer) in [("12 + 30", "= 42"), ("7 + 8", "= 15"), ("90 + 15", "= 105")] {
            send("\(sum) bằng bao nhiêu")
            see(text(containing: answer), "kết quả \(sum)")
        }
        send("Viết một bài thơ ngắn về mùa thu")
        see(text(containing: "Chưa có key AI nào"), "thẻ báo thiếu key")
        app.buttons["Để sau"].tap()
        see(text(containing: "Bạn gửi lại tin nhắn khi sẵn sàng"), "dòng ghi lại khi cất thẻ")
    }

    func testEveryModeAndTheSettingsPagesOpen() {
        for mode in ["Tạo ảnh", "Agent", "Code Web", "Máy tính", "Chat"] {
            let menu = button(startingWith: "Chế độ ")
            see(menu, "nút chọn chế độ")
            menu.tap()
            let row = button(startingWith: mode)
            see(row, "chế độ \(mode)")
            row.tap()
            see(button(startingWith: "Chế độ \(mode)"), "đã sang chế độ \(mode)")
        }
        app.buttons["Danh sách phiên"].tap()
        see(app.buttons["Cài đặt"], "nút Cài đặt")
        app.buttons["Cài đặt"].tap()
        see(app.navigationBars["Cài đặt"], "danh sách Cài đặt")
        for page in ["Model", "API Key", "Thiết bị", "Giao diện"] {
            button(startingWith: page).tap()
            see(app.navigationBars[page], "trang \(page)")
            app.navigationBars[page].buttons.firstMatch.tap()
            see(app.navigationBars["Cài đặt"], "quay lại danh sách từ trang \(page)")
        }
    }
}
