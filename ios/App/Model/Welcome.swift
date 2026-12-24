import Foundation
import GlassCore

/// Lời thoại mở đầu và hướng dẫn, đọc từ thư mục `lumi` trong app.
enum Welcome {
    static let intros = read("intros").flatMap { try? LumiScript.intros(json: $0) } ?? []
    static let steps = read("tour").flatMap { try? LumiScript.tour(json: $0) } ?? []
    static let guide = read("guide").flatMap { try? LumiScript.guide(json: $0) } ?? []

    /// Bước đầu tiên của hướng dẫn; chỉ khác 0 lúc CI chụp ảnh.
    @MainActor static var firstStep: Int {
        #if DEBUG
        if Demo.name == "tour-send" { return 5 }
        #endif
        return 0
    }

    private static func read(_ name: String) -> Data? {
        Bundle.main.url(forResource: name, withExtension: "json", subdirectory: "lumi").flatMap { try? Data(contentsOf: $0) }
    }
}
