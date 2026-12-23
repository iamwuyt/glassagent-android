import XCTest
@testable import GlassCore

final class DocTextTests: XCTestCase {
    private let docs = DocText { data in
        #if canImport(Darwin)
        return try? (data as NSData).decompressed(using: .zlib) as Data
        #else
        return nil // Foundation trên Linux không có phần giải nén
        #endif
    }

    /// Tệp mẫu và kết quả lấy từ bản PC, dùng chung với Android.
    func testReadsOfficeFilesLikeThePc() throws {
        let dir = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../../lumi-doi-chieu/tep").standardizedFileURL
        let want = try JSONDecoder().decode([String: String].self, from: Data(contentsOf: dir.appendingPathComponent("ket-qua.json")))
        XCTAssertEqual(want.count, 3)
        for (name, text) in want {
            #if !canImport(Darwin)
            if name == "mau.docx" { continue } // chỉ tệp này được nén
            #endif
            XCTAssertEqual(docs.read(name, try Data(contentsOf: dir.appendingPathComponent(name))), text, name)
        }
    }

    func testPlainTextIsReadAndBinaryIsRefused() {
        XCTAssertEqual(docs.read("bang.csv", Data("\u{FEFF}a,b\n1,2\n".utf8)), "a,b\n1,2")
        XCTAssertNil(docs.read("phim.mp4", Data([0, 0, 0, 32, 102])))
        XCTAssertNil(docs.read("hong.docx", Data("không phải tệp nén, nhưng đủ dài để đọc mục lục".utf8)))
        XCTAssertNil(docs.read("ngan.xlsx", Data([1])))
    }

    func testLongTextIsCut() {
        let t = docs.read("dai.txt", Data(String(repeating: "a", count: 20_000).utf8)) ?? ""
        XCTAssertTrue(t.hasPrefix(String(repeating: "a", count: DocText.maxChars)))
        XCTAssertTrue(t.hasSuffix("(đã rút gọn bớt phần cuối)"))
    }
}
