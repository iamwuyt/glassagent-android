import GlassCore
import ImageIO
import UIKit
import Vision

/// Vẽ lên ảnh, đo màu và đọc chữ trong ảnh. Cùng công thức với PictureActions.kt (Android) và pictures.py (PC).
enum PhotoDraw {
    static let pairHigh = 1600, scanEdge = 2600
    private static let red = UIColor(red: 1, green: 0x3B / 255, blue: 0x30 / 255, alpha: 1)

    /// Vẽ theo đúng số điểm ảnh, không nhân theo màn hình.
    private static func sheet(_ w: Int, _ h: Int, clear: Bool = false) -> UIGraphicsImageRenderer {
        let f = UIGraphicsImageRendererFormat()
        f.scale = 1
        f.opaque = !clear
        return UIGraphicsImageRenderer(size: CGSize(width: w, height: h), format: f)
    }

    /// Hai ảnh cùng chiều cao đặt cạnh nhau, có nhãn Trước và Sau.
    static func pair(_ two: [Data]) -> Data? {
        let pics = two.compactMap { UIImage(data: $0)?.cgImage }
        guard pics.count == 2 else { return nil }
        let high = min(pairHigh, min(pics[0].height, pics[1].height))
        let wide = pics.map { max(1, $0.width * high / $0.height) }
        let gap = max(6, high / 100), size = max(16, CGFloat(high) / 22)
        let style: [NSAttributedString.Key: Any] = [.font: UIFont.systemFont(ofSize: size, weight: .bold), .foregroundColor: UIColor.white]
        let all = CGRect(x: 0, y: 0, width: wide[0] + wide[1] + gap, height: high)
        return sheet(Int(all.width), high).jpegData(withCompressionQuality: 0.92) { c in
            UIColor.white.setFill()
            c.fill(all)
            var left: CGFloat = 0
            for (i, p) in pics.enumerated() {
                UIImage(cgImage: p).draw(in: CGRect(x: left, y: 0, width: CGFloat(wide[i]), height: CGFloat(high)))
                let word = (i == 0 ? "Trước" : "Sau") as NSString, box = word.size(withAttributes: style)
                UIColor(red: 0x14 / 255, green: 0x18 / 255, blue: 0x20 / 255, alpha: 1).setFill()
                UIBezierPath(roundedRect: CGRect(x: left + size / 2, y: size / 2, width: size + box.width, height: size * 1.7), cornerRadius: size / 2).fill()
                word.draw(at: CGPoint(x: left + size, y: size * 1.35 - box.height / 2), withAttributes: style)
                left += CGFloat(wide[i] + gap)
            }
        }
    }

    /// Khoanh tròn một vùng, hoặc vẽ mũi tên từ phía giữa ảnh chỉ vào vùng đó.
    static func mark(_ img: CGImage, _ spot: String, _ how: String) -> CGImage? {
        guard let b = PhotoEdit.spots[spot]?.box else { return nil }
        let w = CGFloat(img.width), h = CGFloat(img.height), line = max(3, min(w, h) / 130)
        return sheet(img.width, img.height).image { _ in
            UIImage(cgImage: img).draw(in: CGRect(x: 0, y: 0, width: w, height: h))
            red.set()
            let x = (b[0] + b[2]) / 2 * w, y = (b[1] + b[3]) / 2 * h
            if how == "circle" {
                let rx = (b[2] - b[0]) * w * 0.42, ry = (b[3] - b[1]) * h * 0.42
                let ring = UIBezierPath(ovalIn: CGRect(x: x - rx, y: y - ry, width: rx * 2, height: ry * 2))
                ring.lineWidth = line
                ring.stroke()
                return
            }
            let far = hypot(w / 2 - x, h / 2 - y), middle = far <= line
            let dx = middle ? 0.7071 : (w / 2 - x) / far, dy = middle ? 0.7071 : (h / 2 - y) / far
            let head = line * 5, long = min(w, h) * 0.3, half = head * 0.55
            let shaft = UIBezierPath()
            shaft.move(to: CGPoint(x: x + dx * long, y: y + dy * long))
            shaft.addLine(to: CGPoint(x: x + dx * head * 0.8, y: y + dy * head * 0.8))
            shaft.lineWidth = line
            shaft.stroke()
            let tip = UIBezierPath()
            tip.move(to: CGPoint(x: x, y: y))
            tip.addLine(to: CGPoint(x: x + dx * head + dy * half, y: y + dy * head - dx * half))
            tip.addLine(to: CGPoint(x: x + dx * head - dy * half, y: y + dy * head + dx * half))
            tip.close()
            tip.fill()
        }.cgImage
    }

    private static func rgba(_ img: CGImage) -> [UInt8]? {
        guard let c = PhotoEdit.canvas(img.width, img.height) else { return nil }
        c.draw(img, in: CGRect(x: 0, y: 0, width: img.width, height: img.height))
        guard let from = c.data else { return nil }
        let row = img.width * 4
        var out = [UInt8](repeating: 0, count: row * img.height)
        // Mỗi dòng trong bộ nhớ có thể dài hơn phần có ảnh.
        out.withUnsafeMutableBytes { to in
            for y in 0..<img.height { memcpy(to.baseAddress! + y * row, from + y * c.bytesPerRow, row) }
        }
        return out
    }

    /// Giấy trắng, chữ đậm.
    static func scanned(_ img: CGImage) -> CGImage? {
        guard let px = rgba(img) else { return nil }
        let w = img.width, h = img.height
        var gray = [UInt8](repeating: 0, count: w * h)
        for i in 0..<w * h {
            let r = Int(px[i * 4]), g = Int(px[i * 4 + 1]), b = Int(px[i * 4 + 2])
            gray[i] = UInt8((r * 299 + g * 587 + b * 114) / 1000)
        }
        guard let page = CGDataProvider(data: Data(Pixels.scanned(gray, w, h)) as CFData) else { return nil }
        return CGImage(width: w, height: h, bitsPerComponent: 8, bitsPerPixel: 8, bytesPerRow: w, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.none.rawValue), provider: page, decode: nil, shouldInterpolate: false, intent: .defaultIntent)
    }

    /// Các màu chiếm nhiều diện tích nhất.
    static func palette(_ raw: Data) -> [[Int]]? {
        guard let small = Shots.jpeg(raw, edge: 200, quality: 1), let img = UIImage(data: small)?.cgImage, let px = rgba(img) else { return nil }
        return Pixels.palette(px)
    }

    /// Các dải màu đứng cạnh nhau, kèm câu trả lời có mã màu.
    static func swatch(_ colors: [[Int]]) -> Data {
        let w = 640, h = 240
        return sheet(w, h).pngData { c in
            for (i, v) in colors.enumerated() {
                color(v).setFill()
                let from = w * i / colors.count, to = w * (i + 1) / colors.count
                c.fill(CGRect(x: from, y: 0, width: to - from, height: h))
            }
        }
    }

    static func solid(_ rgb: [Int], _ w: Int, _ h: Int) -> Data {
        sheet(w, h).pngData { c in
            color(rgb).setFill()
            c.fill(CGRect(x: 0, y: 0, width: w, height: h))
        }
    }

    private static func color(_ v: [Int]) -> UIColor { UIColor(red: CGFloat(v[0]) / 255, green: CGFloat(v[1]) / 255, blue: CGFloat(v[2]) / 255, alpha: 1) }

    /// Cỡ ảnh như người xem thấy, tính cả ảnh chụp xoay ngang. nil khi không phải ảnh.
    static func size(_ raw: Data) -> (w: Int, h: Int)? {
        guard let s = CGImageSourceCreateWithData(raw as CFData, nil), let p = CGImageSourceCopyPropertiesAtIndex(s, 0, nil) as? [CFString: Any],
              let w = p[kCGImagePropertyPixelWidth] as? Int, let h = p[kCGImagePropertyPixelHeight] as? Int else { return nil }
        return (p[kCGImagePropertyOrientation] as? Int ?? 1) >= 5 ? (h, w) : (w, h)
    }

    /// Đọc chữ bằng bộ nhận dạng có sẵn trong iPhone, ảnh không rời khỏi máy.
    static func words(_ raw: Data) throws -> [String] {
        guard let img = UIImage(data: raw)?.cgImage else { return [] }
        let ask = VNRecognizeTextRequest()
        ask.recognitionLevel = .accurate
        ask.usesLanguageCorrection = true
        let known = (try? ask.supportedRecognitionLanguages()) ?? []
        ask.recognitionLanguages = known.filter { $0.hasPrefix("vi") } + ["en-US"]
        try VNImageRequestHandler(cgImage: img).perform([ask])
        return (ask.results ?? []).compactMap { $0.topCandidates(1).first?.string.trimmed }.filter { !$0.isEmpty }
    }
}
