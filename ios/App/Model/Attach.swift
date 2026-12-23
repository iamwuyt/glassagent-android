import GlassCore
import PDFKit
import UIKit

/// Tệp đã đọc xong, chờ gửi kèm câu hỏi: phần chữ, và ảnh từng trang khi PDF không có chữ để đọc.
struct Attached: Identifiable, Equatable {
    let id = UUID()
    let name: String
    var text = ""
    var images: [Data] = []
}

struct UnreadableFile: LocalizedError {
    let errorDescription: String?
    init(_ text: String) { errorDescription = text }
}

/// Đọc tệp người dùng chọn hoặc chia sẻ sang app. Chạy ngoài luồng giao diện.
enum AttachReader {
    private static let maxBytes = 25 << 20
    private static let textPages = 25
    /// PDF dạng ảnh: gửi hình của các trang đầu cho model đọc được ảnh.
    private static let imagePages = 6
    private static let docs = DocText { try? ($0 as NSData).decompressed(using: .zlib) as Data }

    static func read(_ url: URL) async throws -> Attached {
        try await Task.detached(priority: .userInitiated) {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            let name = url.lastPathComponent
            if let size = try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize, size > maxBytes { throw UnreadableFile("\(name) lớn hơn 25 MB, Lumi chưa đọc được.") }
            guard let data = try? Data(contentsOf: url) else { throw UnreadableFile("Không mở được \(name).") }
            return try read(name, data)
        }.value
    }

    static func read(_ name: String, _ data: Data) throws -> Attached {
        if data.starts(with: Data("%PDF".utf8)) { return try pdf(name, data) }
        if let jpeg = shrink(data) { return Attached(name: name, images: [jpeg]) }
        guard let text = docs.read(name, data), !text.isEmpty else { throw UnreadableFile("Lumi chưa đọc được \(name). Hãy thử PDF, Word, Excel, PowerPoint hoặc tệp văn bản.") }
        return Attached(name: name, text: text)
    }

    private static func pdf(_ name: String, _ data: Data) throws -> Attached {
        guard let doc = PDFDocument(data: data), !doc.isLocked else { throw UnreadableFile("Không mở được \(name). Tệp có thể bị hỏng hoặc có mật khẩu.") }
        let text = (0..<min(doc.pageCount, textPages)).compactMap { doc.page(at: $0)?.string?.trimmed }.filter { !$0.isEmpty }.joined(separator: "\n\n")
        if !text.isEmpty { return Attached(name: name, text: DocText.clip(text)) }
        let pages = (0..<min(doc.pageCount, imagePages)).compactMap { doc.page(at: $0)?.thumbnail(of: CGSize(width: 1280, height: 1280), for: .cropBox).jpegData(compressionQuality: 0.8) }
        guard !pages.isEmpty else { throw UnreadableFile("\(name) không có trang nào để đọc.") }
        return Attached(name: name, images: pages)
    }

    /// Thu nhỏ còn tối đa 1600 điểm ảnh để gửi nhanh và không vượt giới hạn của hãng.
    static func shrink(_ d: Data) -> Data? {
        guard let img = UIImage(data: d) else { return nil }
        let k = min(1, 1600 / max(img.size.width, img.size.height))
        let size = CGSize(width: img.size.width * k, height: img.size.height * k)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).jpegData(withCompressionQuality: 0.8) { _ in img.draw(in: CGRect(origin: .zero, size: size)) }
    }
}
