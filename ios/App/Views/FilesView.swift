import AVFoundation
import GlassCore
import PhotosUI
import SwiftUI

/// Gửi và nhận ảnh, video với PC và các máy khác.
struct FilesView: View {
    @Environment(AppModel.self) private var app
    @Environment(LinkModel.self) private var link
    @Environment(\.dismiss) private var dismiss
    @State private var target = "pc"
    @State private var picks: [PhotosPickerItem] = []

    var body: some View {
        let receivers = link.targets.filter { $0.caps.contains("files") }
        NavigationStack {
            List {
                Section {
                    if receivers.count > 1 {
                        Picker("Gửi tới", selection: $target) { ForEach(receivers) { Text($0.name).tag($0.id) } }
                    }
                    PhotosPicker(selection: $picks, maxSelectionCount: LinkModel.maxFiles, matching: .any(of: [.images, .videos]), preferredItemEncoding: .current) {
                        Label("Chọn ảnh, video để gửi", systemImage: "photo.badge.plus")
                    }
                    .disabled(!link.online)
                } footer: {
                    Text(link.online ? "Tối đa \(LinkModel.maxFiles) tệp mỗi lần, giữ nguyên chất lượng gốc. Hãy để GlassAgent mở trong lúc chuyển, iOS dừng app khi ra nền." : link.stateText)
                }
                if !link.transfers.isEmpty {
                    Section {
                        ForEach(link.transfers) { TransferRow(transfer: $0) }
                    } header: {
                        HStack {
                            Text("Đã và đang chuyển")
                            Spacer()
                            if link.transfers.contains(where: \.active) { Button("Hủy tất cả") { link.cancelAll() }.font(.footnote) } else { Button("Xóa danh sách") { link.clearFinished() }.font(.footnote) }
                        }
                    }
                }
            }
            .navigationTitle("Ảnh, video").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Đóng") { dismiss() } } }
            .onAppear { if receivers.contains(where: { $0.id == app.settings.target }) { target = app.settings.target } }
            .onChange(of: picks) { _, items in
                guard !items.isEmpty else { return }
                picks = []
                link.send(items, to: receivers.contains { $0.id == target } ? target : "pc")
            }
        }
    }
}

private struct TransferRow: View {
    @Environment(LinkModel.self) private var link
    let transfer: Transfer

    private var detail: String {
        let size = ByteCountFormatter.string(fromByteCount: transfer.size, countStyle: .file)
        switch transfer.state {
        case .waiting: return "Đang chờ"
        case .running: return ByteCountFormatter.string(fromByteCount: transfer.moved, countStyle: .file) + " / " + size
        case .relaying: return "PC đang chuyển cho \(transfer.peer)"
        case .done: return "Xong · " + size
        case .failed(let m): return m
        case .canceled: return "Đã hủy"
        }
    }

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: transfer.sending ? "arrow.up.circle" : "arrow.down.circle").font(.title3).foregroundStyle(transfer.state == .done ? .green : .orange)
            VStack(alignment: .leading, spacing: 4) {
                Text(transfer.name).lineLimit(1).truncationMode(.middle)
                if transfer.state == .running { ProgressView(value: Double(transfer.moved), total: Double(max(transfer.size, transfer.moved, 1))) }
                Text("\(transfer.sending ? "Tới" : "Từ") \(transfer.peer) · \(detail)").font(.caption).foregroundStyle(.secondary)
            }
            if transfer.active { Button("Hủy", systemImage: "xmark") { link.cancel(transfer.id) }.labelStyle(.iconOnly).buttonStyle(.borderless) }
        }
    }
}

/// Quét mã QR ghép nối, hoặc dán chuỗi ghép nối.
struct ScannerView: View {
    @Environment(LinkModel.self) private var link
    @Environment(\.dismiss) private var dismiss
    @State private var problem = ""
    @State private var allowed: Bool?

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                Group {
                    if allowed == true {
                        CameraScanner { use($0) }
                    } else {
                        ContentUnavailableView(allowed == nil ? "Đang mở máy ảnh…" : "GlassAgent chưa được dùng máy ảnh. Bật trong Cài đặt iPhone, hoặc dán mã ghép nối.", systemImage: "camera")
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 24))
                Text(problem.isEmpty ? "Trên máy tính, mở Cài đặt, mục Kết nối điện thoại, rồi đưa mã QR vào khung." : problem)
                    .font(.footnote).foregroundStyle(problem.isEmpty ? AnyShapeStyle(.secondary) : AnyShapeStyle(.orange)).multilineTextAlignment(.center)
                PasteButton(payloadType: String.self) { s in Task { @MainActor in use(s.first ?? "") } }
            }
            .padding()
            .navigationTitle("Quét mã QR").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .topBarLeading) { Button("Đóng") { dismiss() } } }
            .task { allowed = await AVCaptureDevice.requestAccess(for: .video) }
        }
    }

    private func use(_ text: String) {
        if link.pair(text) { dismiss() } else { problem = "Đây không phải mã ghép nối của GlassAgent." }
    }
}

private struct CameraScanner: UIViewControllerRepresentable {
    let found: (String) -> Void

    func makeUIViewController(context: Context) -> Controller { Controller(found: found) }
    func updateUIViewController(_ c: Controller, context: Context) {}

    final class Controller: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
        private let session = AVCaptureSession()
        private let queue = DispatchQueue(label: "glassagent.scanner")
        private let found: (String) -> Void
        private var last = ""
        private lazy var preview = AVCaptureVideoPreviewLayer(session: session)

        init(found: @escaping (String) -> Void) {
            self.found = found
            super.init(nibName: nil, bundle: nil)
        }

        required init?(coder: NSCoder) { nil }

        override func viewDidLoad() {
            super.viewDidLoad()
            preview.videoGravity = .resizeAspectFill
            view.layer.addSublayer(preview)
            guard let camera = AVCaptureDevice.default(for: .video), let input = try? AVCaptureDeviceInput(device: camera), session.canAddInput(input) else { return }
            session.addInput(input)
            let output = AVCaptureMetadataOutput()
            guard session.canAddOutput(output) else { return }
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            output.metadataObjectTypes = [.qr]
        }

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            preview.frame = view.bounds
        }

        override func viewWillAppear(_ animated: Bool) {
            super.viewWillAppear(animated)
            queue.async { [session] in session.startRunning() }
        }

        override func viewDidDisappear(_ animated: Bool) {
            super.viewDidDisappear(animated)
            queue.async { [session] in session.stopRunning() }
        }

        func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput objects: [AVMetadataObject], from connection: AVCaptureConnection) {
            guard let text = (objects.first as? AVMetadataMachineReadableCodeObject)?.stringValue, text != last else { return }
            last = text
            found(text)
        }
    }
}
