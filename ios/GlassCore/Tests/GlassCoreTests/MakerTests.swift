import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
@testable import GlassCore

final class MakerTests: XCTestCase {
    private static let picture = Data(repeating: 7, count: 900)

    func testFreeSourceNeedsNoKeyAndGetsTheStyle() async throws {
        final class Seen: @unchecked Sendable { var urls: [String] = [] }
        let seen = Seen()
        let g = LlmGateway(send: { r in
            seen.urls.append(r.url!.absoluteString)
            return (Self.picture, 200, [:])
        })
        let made = try await g.image(selected: "pollinations-flux", prompt: "Mèo & trăng", ratio: "16:9", style: "Anime", reference: nil)
        XCTAssertEqual(made.source, "pollinations-flux")
        XCTAssertFalse(made.fellBack)
        XCTAssertTrue(seen.urls[0].contains("width=1024&height=576"))
        XCTAssertTrue(seen.urls[0].contains("anime%20illustration") && seen.urls[0].contains("M%C3%A8o%20%26%20tr%C4%83ng"), seen.urls[0])
    }

    func testReferenceGoesToGeminiThenFallsBack() async throws {
        let ai = FakeAI()
        ai.respond = { c in
            if c.path.hasSuffix(":generateContent") { return (200, ["candidates": [["content": ["parts": [["inlineData": ["data": Self.picture.base64EncodedString()]]]]]]], [:]) }
            return (500, ["error": "hỏng"], [:])
        }
        let g = ai.gateway(KeyConfig(keys: ["groq": ["g"], "gemini": ["k"]]))
        let made = try await g.image(selected: "pollinations-flux", prompt: "Đổi nền", ratio: "1:1", style: "Tối giản", reference: Data([1]))
        XCTAssertEqual(made.data, Self.picture)
        XCTAssertEqual(ai.calls.map(\.key), ["k"])
        let parts = ai.calls[0].body.list("contents")[0].list("parts")
        XCTAssertEqual(parts.count, 2)

        // Không có ảnh tham chiếu thì đi đúng nguồn đã chọn trước, lỗi mới tới Gemini.
        let other = try await g.image(selected: "pollinations-flux", prompt: "Núi", ratio: "1:1", style: "Anime", reference: nil)
        XCTAssertTrue(other.fellBack)
        XCTAssertEqual(other.source, "gemini-3.1-flash-image")
    }

    func testAllSourcesDown() async {
        let off = LlmGateway(send: { _ in throw URLError(.notConnectedToInternet) })
        do {
            _ = try await off.image(selected: "pollinations-flux", prompt: "a", ratio: "1:1", style: "", reference: nil)
            XCTFail("phải báo lỗi")
        } catch { XCTAssertTrue(error is URLError) }
        XCTAssertEqual(ImageMaker.chain(selected: "gemini-3.1-flash-image", hasGemini: false), ["pollinations-flux", "ai-horde-sdxl"])
    }

    func testWebPageIsTakenOutOfTheReply() {
        let r = WebPage.split("Đây là trang.\n```HTML\n<html><p>a</p></html>\n```\nBạn muốn đổi màu không?")
        XCTAssertEqual(r.html, "<html><p>a</p></html>")
        XCTAssertEqual(r.text, "Đây là trang.\n\nBạn muốn đổi màu không?")
        XCTAssertEqual(WebPage.split("```html\n<html>dở").html, "<html>dở")
        XCTAssertEqual(WebPage.split("<!DOCTYPE html><html></html>").html, "<!DOCTYPE html><html></html>")
        XCTAssertNil(WebPage.split("Bạn cần trang gì?").html)
    }
}
