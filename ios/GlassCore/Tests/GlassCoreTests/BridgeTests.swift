import XCTest
@testable import GlassCore

final class BridgeTests: XCTestCase {
    func testPairingOldAndNewQR() {
        let old = Pairing.parse(#"{"host":"192.168.1.42","port":3777,"token":"t","pcName":"PC","hosts":["192.168.1.42","10.0.0.5"]}"#)
        XCTAssertEqual(old?.hosts, ["192.168.1.42", "10.0.0.5"])
        XCTAssertEqual(old?.secure, false)
        var new = Pairing.parse(#"{"host":"1.2.3.4","token":"t","tlsPort":3779,"fp":"abc"}"#)!
        XCTAssertTrue(new.secure)
        XCTAssertEqual(new.port, 3777)
        // Dấu chứng chỉ đã lưu không bị gói tin sau thay thế.
        new.adoptTLS(from: ["fp": "xyz", "tlsPort": 1])
        XCTAssertEqual(new.fp, "abc")
        for bad in ["", "xin chào", #"{"host":"1.2.3.4"}"#, #"{"token":"t"}"#, #"{"host":"h","token":"t","port":99999}"#] { XCTAssertNil(Pairing.parse(bad), bad) }
    }

    func testMessages() {
        XCTAssertEqual(
            BridgeMessage.parse(#"{"type":"cmd_status","from":"x","payload":{"cmdId":"c-1","state":"done","message":"xong"}}"#), .status(id: "c-1", .done, message: "xong", CommandProgress())
        )
        XCTAssertEqual(BridgeMessage.parse(#"{"type":"cmd_status","payload":{"cmdId":"c","state":"moi"}}"#), .ignored("cmd_status"))
        XCTAssertEqual(
            BridgeMessage.parse(#"{"type":"agent_dispatch","from":"a1","fromName":"Pixel","payload":{"cmdId":"c","prompt":" nhắc tôi "}}"#),
            .command(id: "c", prompt: "nhắc tôi", from: "a1", fromName: "Pixel")
        )
        guard case .command(_, _, _, _, let local) = BridgeMessage.parse(#"{"type":"agent_dispatch","payload":{"cmdId":"c","prompt":"đổ chuông máy này","local":true}}"#) else { return XCTFail() }
        XCTAssertTrue(local)
        let bug = BugAccount(token: String(repeating: "a", count: 30), repo: "quyt/gop-y")
        let frame = BridgeMessage.frame("key_sync", KeySync.payload(["groq": ["gsk_1"]], bug: bug))
        XCTAssertEqual(BridgeMessage.parse(frame), .keys(from: "pc", [.init(provider: "groq", key: "gsk_1")], refused: nil, bug: bug))
        guard case .peers(let p) = BridgeMessage.parse(#"{"type":"peer_list","payload":{"self":"s","peers":[{"id":"pc","name":"PC","platform":"pc","caps":["agent"],"secure":true},{"name":"thiếu id"}]}}"#) else { return XCTFail() }
        XCTAssertEqual(p, [Peer(id: "pc", name: "PC", platform: "pc", caps: ["agent"], secure: true)])
        XCTAssertEqual(BridgeMessage.parse("hỏng"), .ignored(""))
        XCTAssertEqual(BridgeMessage.parse(#"{"type":"clipboard_sync","payload":{"text":"a","source":"android"}}"#), .ignored("clipboard_sync"))
    }

    func testFrames() {
        XCTAssertEqual(BridgeMessage.frame("ping", to: "pc", ["ts": 1]), #"{"payload":{"ts":1},"type":"ping"}"#)
        XCTAssertEqual(Json.object(BridgeMessage.frame("agent_dispatch", to: "b2"))?.str("to"), "b2")
    }

    func testDiscoveryTargets() {
        let t = Discovery.targets(["192.168.1.42", "hỏng", "127.0.0.1"], own: ["192.168.1.7", "172.20.10.2"])
        XCTAssertEqual(t.count, 508)
        XCTAssertTrue(t.contains("192.168.1.42") && t.contains("172.20.10.1"))
        XCTAssertEqual(
            Discovery.parse(#"{"type":"discover_reply","port":3777,"hosts":["10.0.0.5"]}"#, source: "10.0.0.6"), .init(hosts: ["10.0.0.6", "10.0.0.5"], port: 3777)
        )
        XCTAssertNil(Discovery.parse("GLASSAGENT_DISCOVER", source: "1.1.1.1"))
    }
}
