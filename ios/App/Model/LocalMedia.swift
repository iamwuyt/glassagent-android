import AVFoundation
import GlassCore
import ImageIO
import Observation
import Photos
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers
import VisionKit

/// Tệp Lumi làm ra, nằm trong ứng dụng Tệp, mục GlassAgent.
enum Kept {
    static let place = "ứng dụng Tệp, mục GlassAgent"

    static func name(_ what: String, _ ext: String) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd HHmmss"
        return "\(what) \(f.string(from: Date())).\(ext)"
    }

    static func url(_ name: String) -> URL { URL.documentsDirectory.appending(path: name) }

    static func size(_ url: URL) -> String {
        size(bytes: (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
    }

    static func size(bytes: Int) -> String { ByteCountFormatter.string(fromByteCount: Int64(bytes), countStyle: .file) }
}

/// Đọc ảnh và thu nhỏ mà không phải mở cả ảnh gốc vào bộ nhớ. Ảnh ra là JPEG đã xoay đúng chiều, không còn vị trí chụp.
enum Shots {
    static func jpeg(_ data: Data, edge: Int, quality: Double = 0.85) -> Data? {
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceThumbnailMaxPixelSize: edge,
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, nil), let small = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { return nil }
        return UIImage(cgImage: small).jpegData(compressionQuality: quality)
    }

    /// Mỗi ảnh một trang, trang to bằng ảnh, cạnh dài bằng khổ A4.
    static func pdf(_ pages: [Data], to url: URL) throws {
        let first = CGRect(x: 0, y: 0, width: 595, height: 842)
        try UIGraphicsPDFRenderer(bounds: first).writePDF(to: url) { c in
            for d in pages {
                guard let img = UIImage(data: d) else { continue }
                let k = 842 / max(img.size.width, img.size.height, 1)
                let page = CGRect(x: 0, y: 0, width: img.size.width * k, height: img.size.height * k)
                c.beginPage(withBounds: page, pageInfo: [:])
                img.draw(in: page)
            }
        }
    }
}

/// Mở trình chọn ảnh hoặc máy quét của iPhone và chờ kết quả. nil khi người dùng bấm Hủy.
@MainActor
final class SystemPick: NSObject, PHPickerViewControllerDelegate, @preconcurrency VNDocumentCameraViewControllerDelegate, UIAdaptivePresentationControllerDelegate {
    private var picked: CheckedContinuation<[Data]?, Never>?
    private var missed = 0

    /// `missed` là số ảnh không đọc được.
    static func images(from top: UIViewController, limit: Int, edge: Int) async -> (pages: [Data], missed: Int)? {
        var config = PHPickerConfiguration()
        config.selectionLimit = limit
        config.selection = .ordered
        config.filter = .images
        let picker = PHPickerViewController(configuration: config)
        let me = SystemPick()
        me.edge = edge
        picker.delegate = me
        let pages = await me.show(picker, on: top)
        return pages.map { ($0, me.missed) }
    }

    /// Bản gốc của từng ảnh kèm tên, không thu nhỏ và không đổi định dạng.
    static func originals(from top: UIViewController, limit: Int) async -> (files: [(name: String, data: Data)], missed: Int)? {
        var config = PHPickerConfiguration()
        config.selectionLimit = limit
        config.selection = .ordered
        config.filter = .images
        config.preferredAssetRepresentationMode = .current
        let picker = PHPickerViewController(configuration: config)
        let me = SystemPick()
        me.edge = nil
        picker.delegate = me
        let pages = await me.show(picker, on: top)
        return pages.map { (Array(zip(me.names, $0)).map { (name: $0.0, data: $0.1) }, me.missed) }
    }

    static var canScan: Bool { VNDocumentCameraViewController.isSupported }

    static func scan(from top: UIViewController) async -> [Data]? {
        let camera = VNDocumentCameraViewController()
        let me = SystemPick()
        camera.delegate = me
        return await me.show(camera, on: top)
    }

    /// nil: giữ nguyên bản gốc.
    private var edge: Int? = 2000
    private var names: [String] = []

    private func show(_ c: UIViewController, on top: UIViewController) async -> [Data]? {
        await withCheckedContinuation { k in
            picked = k
            top.present(c, animated: true)
            c.presentationController?.delegate = self
        }
    }

    private func finish(_ pages: [Data]?) {
        picked?.resume(returning: pages)
        picked = nil
    }

    func presentationControllerDidDismiss(_ presentationController: UIPresentationController) { finish(nil) }

    func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
        picker.dismiss(animated: true)
        guard !results.isEmpty else { return finish(nil) }
        let edge = edge
        Task {
            var pages: [Data] = []
            // Từng ảnh một để nhiều ảnh lớn không chiếm hết bộ nhớ.
            for r in results {
                let raw: Data? = await withCheckedContinuation { k in
                    r.itemProvider.loadDataRepresentation(forTypeIdentifier: UTType.image.identifier) { d, _ in k.resume(returning: d) }
                }
                let page = await Task.detached { raw.flatMap { d in edge.map { Shots.jpeg(d, edge: $0, quality: 0.82) } ?? d } }.value
                if let page {
                    pages.append(page)
                    names.append(r.itemProvider.suggestedName ?? "Ảnh \(pages.count)")
                } else { missed += 1 }
            }
            finish(pages)
        }
    }

    func documentCameraViewController(_ controller: VNDocumentCameraViewController, didFinishWith scan: VNDocumentCameraScan) {
        let pages = (0..<scan.pageCount).compactMap { scan.imageOfPage(at: $0).jpegData(compressionQuality: 0.82) }
        controller.dismiss(animated: true)
        finish(pages)
    }

    func documentCameraViewControllerDidCancel(_ controller: VNDocumentCameraViewController) {
        controller.dismiss(animated: true)
        finish(nil)
    }

    func documentCameraViewController(_ controller: VNDocumentCameraViewController, didFailWithError error: Error) {
        controller.dismiss(animated: true)
        finish([])
    }
}

/// Ảnh mới nhất trong thư viện: ảnh thường, hoặc ảnh chụp màn hình khi `screen`.
enum LastPhoto {
    enum Problem: Error { case denied, none }

    /// Chép nguyên bản gốc ra thư mục tạm.
    static func copy(screen: Bool = false) async throws -> PickedFile {
        let right = await PHPhotoLibrary.requestAuthorization(for: .readWrite)
        guard right == .authorized || right == .limited else { throw Problem.denied }
        let o = PHFetchOptions()
        o.sortDescriptors = [NSSortDescriptor(key: "creationDate", ascending: false)]
        o.predicate = NSPredicate(format: screen ? "(mediaSubtypes & %d) != 0" : "NOT ((mediaSubtypes & %d) != 0)", PHAssetMediaSubtype.photoScreenshot.rawValue)
        o.fetchLimit = 1
        guard let photo = PHAsset.fetchAssets(with: .image, options: o).firstObject,
              let file = PHAssetResource.assetResources(for: photo).first(where: { $0.type == .photo }) else { throw Problem.none }
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let to = dir.appending(path: file.originalFilename)
        let how = PHAssetResourceRequestOptions()
        how.isNetworkAccessAllowed = true // ảnh có thể đang nằm trên iCloud
        try await PHAssetResourceManager.default().writeData(for: file, toFile: to, options: how)
        return PickedFile(url: to)
    }
}

/// Ghi âm bằng lời. Vẫn ghi khi tắt màn hình hoặc sang app khác, và trong app luôn thấy là đang ghi.
@MainActor
@Observable
final class Memo {
    private(set) var since: Date?
    @ObservationIgnored private var recorder: AVAudioRecorder?
    @ObservationIgnored private var interruption: NSObjectProtocol?

    static let file = URL.temporaryDirectory.appending(path: "ghi-am.m4a")

    /// nil khi đã bắt đầu, hoặc lý do không ghi được.
    func begin() async -> String? {
        guard await AVAudioApplication.requestRecordPermission() else { return "GlassAgent chưa được dùng micro. Mở Cài đặt iPhone để cấp quyền." }
        sounds.hold(.memo)
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker])
            try session.setActive(true)
            let r = try AVAudioRecorder(url: Self.file, settings: [
                AVFormatIDKey: kAudioFormatMPEG4AAC, AVSampleRateKey: 44_100, AVNumberOfChannelsKey: 1, AVEncoderBitRateKey: 96_000,
            ])
            guard r.record() else { throw CancellationError() }
            recorder = r
            since = Date()
            // Có cuộc gọi tới thì iOS tự ngừng ghi, nên ghi tiếp khi cuộc gọi xong.
            interruption = NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] n in
                guard n.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt == AVAudioSession.InterruptionType.ended.rawValue else { return }
                Task { @MainActor in
                    try? AVAudioSession.sharedInstance().setActive(true)
                    self?.recorder?.record()
                }
            }
            return nil
        } catch {
            sounds.release(.memo)
            return "Micro đang bận hoặc GlassAgent chưa mở trên màn hình. Bạn mở GlassAgent rồi thử lại nhé."
        }
    }

    /// Dừng và cất vào ứng dụng Tệp. nil khi không có gì để lưu.
    func finish() -> (url: URL, seconds: Int)? {
        guard let r = recorder else { return nil }
        r.stop()
        if let interruption { NotificationCenter.default.removeObserver(interruption) }
        interruption = nil
        recorder = nil
        since = nil
        sounds.release(.memo)
        let to = Kept.url(Kept.name("Ghi âm", "m4a"))
        guard let length = (try? AVAudioPlayer(contentsOf: Self.file))?.duration, length >= 0.5, (try? FileManager.default.moveItem(at: Self.file, to: to)) != nil else { return nil }
        return (to, max(1, Int(length.rounded())))
    }

    #if DEBUG
    func demo() { since = Date().addingTimeInterval(-42) }
    #endif
}

/// Dải báo đang ghi âm ở đầu màn hình.
struct MemoBar: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        if let since = app.local.memo.since {
            HStack(spacing: 10) {
                Circle().fill(.red).frame(width: 9, height: 9)
                Text("Đang ghi âm").font(.footnote.weight(.semibold))
                Text(since, style: .timer).font(.footnote).monospacedDigit().foregroundStyle(.secondary)
                Spacer(minLength: 4)
                Button("Dừng và lưu") { app.link.notice = app.local.stopMemo().text }.font(.footnote.weight(.semibold)).tint(.lumiAccent)
            }
            .padding(.horizontal, 16).frame(height: 44).glass(Capsule()).padding(.horizontal, 18).padding(.top, 8)
        }
    }
}
