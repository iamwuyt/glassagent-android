import GlassCore
import Photos
import UIKit

/// Các tác vụ về ảnh trong nhóm 201 đến 500. Luôn làm ra ảnh mới, ảnh gốc giữ nguyên.
extension LocalRunner {
    private static let maxPicked = 30, maxShown = 20, oldDays = 30

    /// nil: không thuộc nhóm này.
    func pictures(_ m: LocalMatch) async throws -> Reply? {
        switch m.id {
        case "311": return try await oldShots()
        case "313": return try await remake(m, "jpg", edge: 8192, { $0 }) { "Đã đổi \($0) ảnh sang JPG" }
        case "315": return try await beforeAfter(m)
        case "316": return try await remake(m, "bản scan", edge: PhotoDraw.scanEdge, { PhotoDraw.scanned($0) }) { "Đã làm \($0) ảnh giống bản scan" }
        case "317": return try await measure()
        case "319": return try await colorsOf(m)
        case "320": return try oneColor(m)
        case "347": return try await warranty(m)
        case "457":
            let spot = m.args["spot"] ?? "", how = m.op
            guard let name = PhotoEdit.spots[spot]?.name else { throw Stop("Bạn nói rõ chỗ cần đánh dấu, ví dụ: \"khoanh tròn góc trên bên phải ảnh\".") }
            return try await remake(m, "đánh dấu", edge: 4096, limit: 1, { PhotoDraw.mark($0, spot, how) }) { _ in "Đã \(how == "circle" ? "khoanh tròn" : "vẽ mũi tên vào") \(name) của ảnh" }
        case "458": return try await readWords(m)
        default: return nil
        }
    }

    private func choose(_ limit: Int, edge: Int) async throws -> (pages: [Data], missed: Int) {
        guard let picked = await SystemPick.images(from: try screen(), limit: limit, edge: edge) else { throw Stop("Bạn chưa chọn ảnh nào.") }
        guard !picked.pages.isEmpty else { throw Stop("Không đọc được ảnh nào.") }
        return picked
    }

    private static func unread(_ n: Int) -> String { n > 0 ? " Có \(n) ảnh bị hỏng nên mình bỏ qua." : "" }

    /// Ghi các tệp vừa làm, hoàn tác là xóa hết.
    private func keep(_ files: [(name: String, data: Data)], _ label: String, folder: URL = .documentsDirectory) throws {
        var made: [URL] = []
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            for f in files {
                let to = folder.appending(path: f.name)
                try f.data.write(to: to, options: .atomic)
                made.append(to)
            }
        } catch {
            made.forEach { try? FileManager.default.removeItem(at: $0) }
            throw Stop("Không lưu được ảnh. Kiểm tra dung lượng trống của iPhone.")
        }
        let gone = made
        undo.push(label) { gone.forEach { try? FileManager.default.removeItem(at: $0) } }
    }

    private func remake(_ m: LocalMatch, _ tail: String, edge: Int, limit: Int = maxPicked, _ change: @escaping @Sendable (CGImage) -> CGImage?, _ done: (Int) -> String) async throws -> Reply {
        let picked = try await choose(limit, edge: edge)
        var made: [(name: String, data: Data)] = [], missed = picked.missed
        for (i, raw) in picked.pages.enumerated() {
            if let new = await Task.detached(operation: { PhotoEdit.apply(raw, change) }).value {
                made.append((Kept.name("Ảnh \(tail) \(i + 1)", "jpg"), new))
            } else { missed += 1 }
        }
        guard let first = made.first else { throw Stop("Không đọc được ảnh nào.") }
        try keep(made, m.name)
        return Reply(text: "\(done(made.count)), để ở \(Kept.place). Ảnh gốc giữ nguyên.\(Self.unread(missed))", image: Pictures.save(first.data))
    }

    private func oldShots() async throws -> Reply {
        let right = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        guard right == .authorized || right == .limited else { throw Stop("GlassAgent chưa được xem ảnh. Mở Cài đặt iPhone, Quyền riêng tư, Ảnh để bật.") }
        let o = PHFetchOptions()
        let since = Date().addingTimeInterval(-Double(Self.oldDays) * 86400) as NSDate
        o.predicate = NSPredicate(format: "(mediaSubtypes & %d) != 0 AND creationDate < %@", PHAssetMediaSubtype.photoScreenshot.rawValue, since)
        let n = PHAsset.fetchAssets(with: .image, options: o).count
        guard n > 0 else { return Reply(text: "Không có ảnh chụp màn hình nào cũ hơn 30 ngày.") }
        return Reply(text: "Có \(n) ảnh chụp màn hình cũ hơn 30 ngày. Mình chưa xóa ảnh nào. Bạn mở ứng dụng Ảnh, album Ảnh màn hình để xem và chọn ảnh cần xóa nhé.")
    }

    private func beforeAfter(_ m: LocalMatch) async throws -> Reply {
        let picked = try await choose(2, edge: PhotoDraw.pairHigh * 2)
        guard picked.pages.count == 2 else { throw Stop("Bạn chọn đúng 2 ảnh nhé, vừa rồi là \(picked.pages.count).") }
        guard let sheet = await Task.detached(operation: { PhotoDraw.pair(picked.pages) }).value else { throw Stop("Không ghép được hai ảnh này.") }
        let name = Kept.name("Trước và sau", "jpg")
        try keep([(name, sheet)], m.name)
        return Reply(text: "Đã ghép hai ảnh theo thứ tự bạn chọn, ảnh đầu là Trước: \(name), nằm trong \(Kept.place).", image: Pictures.save(sheet))
    }

    private func measure() async throws -> Reply {
        guard let picked = await SystemPick.originals(from: try screen(), limit: Self.maxShown) else { throw Stop("Bạn chưa chọn ảnh nào.") }
        let rows = picked.files.compactMap { f in
            PhotoDraw.size(f.data).map { "\"\(f.name)\": \($0.w) x \($0.h) điểm ảnh, \(Kept.size(bytes: f.data.count))." }
        }
        guard !rows.isEmpty else { throw Stop("Không đọc được ảnh nào.") }
        return Reply(text: rows.joined(separator: "\n") + Self.unread(picked.missed + picked.files.count - rows.count))
    }

    private func colorsOf(_ m: LocalMatch) async throws -> Reply {
        guard let picked = await SystemPick.originals(from: try screen(), limit: 1), let photo = picked.files.first else { throw Stop("Bạn chưa chọn ảnh nào.") }
        guard let found = await Task.detached(operation: { PhotoDraw.palette(photo.data) }).value, !found.isEmpty else { throw Stop("Không đọc được ảnh này.") }
        let codes = found.map(Pixels.code).joined(separator: ", ")
        copy(codes, m.name)
        return Reply(text: "\(found.count) màu chính của \"\(photo.name)\": \(codes). Đã chép vào clipboard.", image: Pictures.save(PhotoDraw.swatch(found)))
    }

    private func oneColor(_ m: LocalMatch) throws -> Reply {
        let code = (m.args["hex"] ?? "").uppercased()
        guard let rgb = LocalSums.readColor("#" + code) else { throw Stop("Mã màu này không đúng, ví dụ đúng là #1A73E8.") }
        let screen = UIScreen.main.nativeBounds.size, name = Kept.name("Nền \(code)", "png")
        let w = Int(screen.width), h = Int(screen.height)
        try keep([(name, PhotoDraw.solid(rgb, w, h))], m.name)
        return Reply(text: "Đã tạo ảnh nền #\(code) vừa màn hình này (\(w)x\(h)): \(name), nằm trong \(Kept.place).", image: Pictures.save(PhotoDraw.swatch([rgb])))
    }

    private func warranty(_ m: LocalMatch) async throws -> Reply {
        let what = (m.args["text"] ?? "").components(separatedBy: CharacterSet(charactersIn: "/\\:*?\"<>|\n")).joined(separator: " ").trimmed
        let label = what.isEmpty ? "hóa đơn" : String(what.prefix(60))
        let picked = try await choose(10, edge: 4096)
        let folder = URL.documentsDirectory.appending(path: "Bảo hành"), day = LocalClock.stamp(Date())
        var files: [(name: String, data: Data)] = [], taken: Set<String> = []
        for page in picked.pages {
            var i = 1, name = "\(day) \(label).jpg"
            while taken.contains(name) || FileManager.default.fileExists(atPath: folder.appending(path: name).path) {
                i += 1
                name = "\(day) \(label) \(i).jpg"
            }
            taken.insert(name)
            files.append((name, page))
        }
        try keep(files, "Lưu hóa đơn bảo hành", folder: folder)
        return Reply(text: "Đã cất \(files.count) ảnh hóa đơn \(label) vào \(Kept.place), thư mục Bảo hành. Nói \"nhắc hạn bảo hành sau 30 ngày\" nếu bạn cần mình nhắc.\(Self.unread(picked.missed))")
    }

    private func readWords(_ m: LocalMatch) async throws -> Reply {
        let photo = try await choose(1, edge: 4096).pages[0]
        let lines = try await Task.detached { try PhotoDraw.words(photo) }.value
        guard !lines.isEmpty else { return Reply(text: "Không thấy chữ nào trong ảnh.") }
        copy(lines.joined(separator: "\n"), m.name)
        return Reply(text: "Đã chép \(lines.count) dòng chữ từ ảnh:\n" + lines.prefix(12).joined(separator: "\n") + (lines.count > 12 ? "\n…" : ""))
    }
}
