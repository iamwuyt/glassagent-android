import Foundation
@testable import GlassCore
import XCTest
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Lỗi nguồn AI và ghép bằng mã PIN.
final class TroubleTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1000)

    private func problem(_ causes: [(String, Error)]) -> AiProblem {
        AiProblem.of(AllKeysFailedError(reasons: [], causes: causes.map { .init(provider: $0.0, error: $0.1) }), now: now)
    }

    func testOneProviderOutOfTurns() {
        let p = problem([("groq", ApiError(code: 429, detail: "rate limit", retryAfter: 60)), ("groq", ApiError(code: 429, detail: "rate limit", retryAfter: 20))])
        XCTAssertEqual(p.kind, .quota)
        XCTAssertEqual(p.title, "Groq đã hết lượt dùng")
        XCTAssertEqual(p.retryAt, now.addingTimeInterval(20))
    }

    func testMixedProblemsNameEachProvider() {
        let p = problem([("gemini", ApiError(code: 401, detail: "bad")), ("groq", ApiError(code: 429, detail: "quota"))])
        XCTAssertEqual(p.provider, "groq")
        XCTAssertNil(p.retryAt)
        XCTAssertTrue(p.body.hasSuffix("Gemini sai key."), p.body)
    }

    func testOtherKinds() {
        XCTAssertEqual(problem([("groq", URLError(.notConnectedToInternet))]).kind, .network)
        XCTAssertEqual(problem([("groq", ApiError(code: 503, detail: "busy"))]).kind, .busy)
        XCTAssertEqual(AiProblem.of(NoKeyError()).kind, .noKey)
        XCTAssertEqual(AiProblem.of(ApiError(code: 0, detail: "Đọc ảnh cần key Gemini")).body, "Đọc ảnh cần key Gemini")
    }

    func testLongWaits() {
        XCTAssertEqual(Http.retryAfter(header: nil, body: "Please try again in 2h14m8.5s. Visit"), 8048.5)
        XCTAssertEqual(Http.retryAfter(header: nil, body: "try again in 1m30s"), 90)
        XCTAssertEqual(Http.retryAfter(header: nil, body: "try again in 7.5s"), 7.5)
        XCTAssertEqual(Http.retryAfter(header: nil, body: "try again in 250ms"), 0.25)
    }

    func testAddresses() {
        XCTAssertEqual(PinPairing.address(" 192.168.1.42 ")?.port, 3777)
        XCTAssertEqual(PinPairing.address("192.168.1.42:4000")?.port, 4000)
        for bad in ["", "192.168.1", "192.168.1.420", "192.168.1.42:", "192.168.1.42:99999", "may-tinh"] { XCTAssertNil(PinPairing.address(bad), bad) }
        XCTAssertEqual(PinPairing.otherNetwork("192.168.1.42", own: ["192.168.31.5"]), "192.168.31.5")
        XCTAssertNil(PinPairing.otherNetwork("192.168.1.42", own: ["10.0.0.2", "192.168.1.9"]))
        XCTAssertNil(PinPairing.otherNetwork("192.168.1.42", own: []))
    }

    func testPhoneOnAnotherNetworkIsNoticed() {
        let pc = ["192.168.1.42", "10.8.0.2"]
        XCTAssertEqual(PinPairing.apart(pc, own: ["172.20.10.4"]), .init(pc: "192.168.1.42", phone: "172.20.10.4"))
        XCTAssertEqual(PinPairing.apart(pc, own: []), .init(pc: "192.168.1.42", phone: ""))
        XCTAssertNil(PinPairing.apart(pc, own: ["192.168.1.9"]))
        XCTAssertNil(PinPairing.apart(pc, own: ["10.8.0.9"]))
        XCTAssertNil(PinPairing.apart([], own: ["192.168.1.9"]))
    }

    func testPinReply() throws {
        let ok = #"{"type":"pin_ok","payload":{"host":"192.168.1.42","port":3777,"token":"t","pcName":"PC","tlsPort":3779,"fp":"abc"}}"#
        XCTAssertEqual(try PinPairing.read(ok, seen: "abc").tlsPort, 3779)
        XCTAssertThrowsError(try PinPairing.read(ok, seen: "khac"))
        XCTAssertThrowsError(try PinPairing.read(#"{"type":"auth_error","payload":{"message":"Mã PIN không đúng, còn 4 lần."}}"#, seen: "abc")) {
            XCTAssertEqual(($0 as? PinError)?.message, "Mã PIN không đúng, còn 4 lần.")
        }
    }
}
