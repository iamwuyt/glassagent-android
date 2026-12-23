import Darwin
import GlassCore
import PDFKit
import SwiftUI
import UIKit
import UniformTypeIdentifiers

/// Sửa ảnh. Luôn làm ra ảnh mới, ảnh gốc giữ nguyên.
enum PhotoEdit {
    /// Vùng che theo phần của ảnh: trái, trên, phải, dưới. Cùng bảng với images.py và PhotoActions.kt.
    static let spots: [String: (name: String, box: [CGFloat])] = [
        "tl": ("góc trên bên trái", [0, 0, 0.5, 0.34]), "tr": ("góc trên bên phải", [0.5, 0, 1, 0.34]), "bl": ("góc dưới bên trái", [0, 0.66, 0.5, 1]), "br": ("góc dưới bên phải", [0.5, 0.66, 1, 1]),
        "top": ("nửa trên", [0, 0, 1, 0.5]), "bottom": ("nửa dưới", [0, 0.5, 1, 1]), "left": ("nửa trái", [0, 0, 0.5, 1]), "right": ("nửa phải", [0.5, 0, 1, 1]), "mid": ("phần giữa", [0.2, 0.25, 0.8, 0.75]),
    ]

    private static let gridEdge: CGFloat = 1200, gridGap: CGFloat = 16

    /// `raw` là ảnh đã xoay đúng chiều và không còn thông tin ẩn (xem `Shots`).
    static func apply(_ raw: Data, _ change: (CGImage) -> CGImage?) -> Data? {
        guard let from = UIImage(data: raw)?.cgImage, let to = change(from) else { return nil }
        return UIImage(cgImage: to).jpegData(compressionQuality: 0.92)
    }

    /// Phần giữa lớn nhất có tỷ lệ `wide`:`high`.
    static func middle(_ img: CGImage, _ wide: Int, _ high: Int) -> CGImage? {
        let w = max(1, min(img.width, img.height * wide / high)), h = max(1, min(img.height, img.width * high / wide))
        return img.cropping(to: CGRect(x: (img.width - w) / 2, y: (img.height - h) / 2, width: w, height: h))
    }

    static func gray(_ img: CGImage) -> CGImage? {
        guard let c = CGContext(data: nil, width: img.width, height: img.height, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return nil }
        c.draw(img, in: CGRect(x: 0, y: 0, width: img.width, height: img.height))
        return c.makeImage()
    }

    private static func canvas(_ w: Int, _ h: Int) -> CGContext? {
        let c = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)
        c?.interpolationQuality = .high
        return c
    }

    /// Thu vùng cần che về vài ô màu rồi phóng lại, nên không dựng lại được chữ bên dưới.
    static func hide(_ img: CGImage, _ spot: String) -> CGImage? {
        guard let b = spots[spot]?.box else { return nil }
        let w = CGFloat(img.width), h = CGFloat(img.height)
        let box = CGRect(x: (w * b[0]).rounded(.down), y: (h * b[1]).rounded(.down), width: (w * (b[2] - b[0])).rounded(.up), height: (h * (b[3] - b[1])).rounded(.up))
            .intersection(CGRect(x: 0, y: 0, width: w, height: h))
        let cell = max(24, max(w, h) / 24)
        guard let part = img.cropping(to: box) else { return nil }
        let nx = max(1, Int(box.width / cell)), ny = max(1, Int(box.height / cell))
        guard let few = canvas(nx, ny) else { return nil }
        few.draw(part, in: CGRect(x: 0, y: 0, width: nx, height: ny))
        guard let blocks = few.makeImage(), let c = canvas(img.width, img.height) else { return nil }
        c.draw(img, in: CGRect(x: 0, y: 0, width: w, height: h))
        // CGContext tính từ dưới lên, còn `box` tính từ trên xuống.
        c.draw(blocks, in: CGRect(x: box.minX, y: h - box.maxY, width: box.width, height: box.height))
        return c.makeImage()
    }

    static func grid(_ four: [Data]) -> Data? {
        let pics = four.compactMap { UIImage(data: $0)?.cgImage }
        guard pics.count == 4 else { return nil }
        let shape = CGFloat(pics[0].width) / CGFloat(pics[0].height)
        let w = shape >= 1 ? gridEdge : max(1, (gridEdge * shape).rounded()), h = shape >= 1 ? max(1, (gridEdge / shape).rounded()) : gridEdge
        guard let c = canvas(Int(w * 2 + gridGap * 3), Int(h * 2 + gridGap * 3)) else { return nil }
        c.setFillColor(red: 1, green: 1, blue: 1, alpha: 1)
        c.fill(CGRect(x: 0, y: 0, width: c.width, height: c.height))
        for (i, p) in pics.enumerated() {
            guard let part = middle(p, Int(w), Int(h)) else { return nil }
            c.draw(part, in: CGRect(x: gridGap + CGFloat(i % 2) * (w + gridGap), y: gridGap + CGFloat(1 - i / 2) * (h + gridGap), width: w, height: h))
        }
        return c.makeImage().flatMap { UIImage(cgImage: $0).jpegData(compressionQuality: 0.92) }
    }
}

/// Đọc và gộp PDF.
enum Papers {
    struct Problem: LocalizedError {
        let text: String
        var errorDescription: String? { text }
    }

    private static func open(_ url: URL) throws -> PDFDocument {
        guard let d = PDFDocument(url: url) else { throw Problem(text: "\"\(url.lastPathComponent)\" không phải tệp PDF hoặc bị hỏng.") }
        guard !d.isLocked else { throw Problem(text: "\"\(url.lastPathComponent)\" đang khóa bằng mật khẩu, bạn mở khóa trước nhé.") }
        return d
    }

    /// Trả về số trang của tệp gộp.
    static func merge(_ files: [URL], to: URL) throws -> Int {
        let out = PDFDocument()
        for f in files {
            let d = try open(f)
            for i in 0..<d.pageCount { if let p = d.page(at: i) { out.insert(p, at: out.pageCount) } }
        }
        guard out.pageCount > 0, out.write(to: to) else { throw Problem(text: "Không lưu được PDF. Kiểm tra dung lượng trống của iPhone.") }
        return out.pageCount
    }

    static func about(_ url: URL) throws -> String {
        let d = try open(url), a = d.documentAttributes ?? [:]
        guard let box = d.page(at: 0)?.bounds(for: .mediaBox) else { throw Problem(text: "Tệp này không có trang nào.") }
        func cm(_ v: CGFloat) -> String { LocalMath.pretty((Double(v) / 72 * 25.4).rounded() / 10) }
        func said(_ key: PDFDocumentAttribute, _ label: String) -> String? { (a[key] as? String).flatMap { $0.trimmed.isEmpty ? nil : "\(label): \($0)." } }
        let made = (a[PDFDocumentAttribute.creationDateAttribute] as? Date).map { at in
            let c = Calendar.local.dateComponents([.year, .month, .day, .hour, .minute], from: at)
            return "Tạo lúc \(String(format: "%02d:%02d", c.hour!, c.minute!)) ngày \(c.day!)/\(c.month!)/\(c.year!)."
        }
        return ["\"\(url.lastPathComponent)\" có \(d.pageCount) trang, khổ \(cm(box.width)) x \(cm(box.height)) cm.", said(.titleAttribute, "Tiêu đề"), said(.authorAttribute, "Tác giả"), made]
            .compactMap { $0 }.joined(separator: "\n")
    }
}

/// Địa chỉ IPv4 của từng cổng mạng: en0 là Wi-Fi, pdp_ip0 là dữ liệu di động.
enum HomeNet {
    static func addresses() -> [String: String] {
        var out: [String: String] = [:], head: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&head) == 0 else { return out }
        defer { freeifaddrs(head) }
        var at = head
        while let i = at {
            defer { at = i.pointee.ifa_next }
            guard let a = i.pointee.ifa_addr, a.pointee.sa_family == UInt8(AF_INET), i.pointee.ifa_flags & UInt32(IFF_UP) != 0 else { continue }
            var name = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            guard getnameinfo(a, socklen_t(a.pointee.sa_len), &name, socklen_t(name.count), nil, 0, NI_NUMERICHOST) == 0 else { continue }
            out[String(cString: i.pointee.ifa_name)] = String(cString: name)
        }
        return out
    }
}

/// Mở trình chọn tệp của iPhone và chờ kết quả. nil khi người dùng bấm Hủy.
@MainActor
final class FilePick: NSObject, UIDocumentPickerDelegate {
    private var picked: CheckedContinuation<[URL]?, Never>?
    /// Trình chọn tệp chỉ giữ yếu người nghe nên phải giữ ở đây tới khi có kết quả.
    private static var live: FilePick?

    static func open(_ types: [UTType], many: Bool, on top: UIViewController) async -> [URL]? {
        // Bản sao tạm nên đọc được cả tệp trên iCloud và không đụng tới tệp gốc.
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: types, asCopy: true)
        picker.allowsMultipleSelection = many
        let me = FilePick()
        picker.delegate = me
        live = me
        defer { live = nil }
        return await withCheckedContinuation { k in
            me.picked = k
            top.present(picker, animated: true)
        }
    }

    private func finish(_ files: [URL]?) {
        picked?.resume(returning: files)
        picked = nil
    }

    func documentPicker(_ controller: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) { finish(urls) }
    func documentPickerWasCancelled(_ controller: UIDocumentPickerViewController) { finish(nil) }
}

/// Máy quét mã QR toàn màn hình, đóng lại ngay khi đọc được một mã.
@MainActor
enum CodeScan {
    static func read(on top: UIViewController) async -> String? {
        await withCheckedContinuation { k in
            var waiting: CheckedContinuation<String?, Never>? = k
            weak var shown: UIViewController?
            let page = Page { text in
                guard let w = waiting else { return }
                waiting = nil
                shown?.dismiss(animated: true)
                w.resume(returning: text)
            }
            let host = UIHostingController(rootView: page)
            host.modalPresentationStyle = .fullScreen // không vuốt xuống để đóng được, nên lúc nào cũng có kết quả trả về
            shown = host
            top.present(host, animated: true)
        }
    }

    private struct Page: View {
        let done: (String?) -> Void

        var body: some View {
            NavigationStack {
                CameraScanner { done($0) }
                    .ignoresSafeArea(edges: .bottom)
                    .navigationTitle("Quét mã QR").navigationBarTitleDisplayMode(.inline)
                    .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Đóng") { done(nil) } } }
            }
        }
    }
}
