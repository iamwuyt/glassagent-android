import AVFoundation
import CoreImage
import GlassCore
import ImageIO
import Observation
import SwiftUI

/// Dùng micro và máy ảnh của iPhone cho PC. Chỉ chạy khi app đang mở và đã nối PC.
@MainActor
@Observable
final class PcSenses {
    private(set) var micOn = false
    private(set) var cameraOn = false
    /// Chữ đang nghe được.
    private(set) var hearing = ""

    @ObservationIgnored private unowned let link: LinkModel
    @ObservationIgnored private let listener = Listener()
    @ObservationIgnored private let camera = CameraFeed()
    @ObservationIgnored private var job: Task<Void, Never>?

    init(link: LinkModel) { self.link = link }

    var session: AVCaptureSession { camera.session }

    // MARK: Micro

    /// Nghe liên tục, mỗi câu nói xong thành một lệnh cho PC.
    func setMic(_ on: Bool) {
        guard on != micOn else { return }
        micOn = on
        job?.cancel()
        hearing = ""
        if on {
            sounds.sfx("voice")
            job = Task { await listen() }
        } else {
            listener.stop()
            sounds.sfx("voice_stop")
        }
    }

    private func listen() async {
        var failures = 0
        while micOn, !Task.isCancelled {
            do {
                hearing = ""
                let said = try await sentence()
                failures = 0
                if micOn, !said.isEmpty { link.command(said, to: "pc") }
            } catch is CancellationError {
                return
            } catch {
                failures += 1
                let p = error as? Listener.Problem
                // Mất mạng thoáng qua thì thử lại vài lần, thiếu quyền thì thôi ngay.
                if p == .denied || failures >= 4 {
                    listener.stop()
                    micOn = false
                    link.notice = (p ?? .unavailable).text
                    return
                }
            }
            try? await Task.sleep(for: .milliseconds(failures > 0 ? 600 : 300))
        }
    }

    private func sentence() async throws -> String {
        let (stream, input) = AsyncStream.makeStream(of: String.self)
        try await listener.start(partial: { [weak self] in self?.hearing = $0 }, level: { _ in }, done: { input.yield($0); input.finish() })
        for await said in stream { return said }
        throw CancellationError()
    }

    // MARK: Máy ảnh

    func setCamera(_ on: Bool) {
        guard on != cameraOn else { return }
        cameraOn = on
        guard on else { return camera.stop() }
        Task {
            guard await AVCaptureDevice.requestAccess(for: .video) else {
                cameraOn = false
                link.notice = "GlassAgent chưa được dùng máy ảnh. Mở Cài đặt iPhone để cấp quyền."
                return
            }
            guard cameraOn else { return }
            let ok = await camera.start { [weak self] jpeg in
                Task { @MainActor in self?.send(jpeg) }
            }
            guard !ok else { return }
            cameraOn = false
            link.notice = "Không mở được máy ảnh của iPhone."
        }
    }

    private func send(_ jpeg: Data) {
        guard cameraOn else { return }
        link.sendFrame(jpeg)
    }

    /// App bị ẩn hoặc mất kết nối thì tắt cả hai, không tự bật lại.
    func stopAll() {
        setMic(false)
        setCamera(false)
    }
}

/// Lấy hình từ camera sau, tối đa 5 khung mỗi giây, nén JPEG. Cùng thông số với bản Android.
private final class CameraFeed: NSObject, AVCaptureVideoDataOutputSampleBufferDelegate, @unchecked Sendable {
    let session = AVCaptureSession()
    private let queue = DispatchQueue(label: "camera-cho-pc")
    private let context = CIContext()
    private var frame: ((Data) -> Void)?
    private var last = 0.0

    func start(_ frame: @escaping (Data) -> Void) async -> Bool {
        await withCheckedContinuation { c in
            queue.async { c.resume(returning: self.open(frame)) }
        }
    }

    func stop() {
        queue.async {
            self.frame = nil
            self.session.stopRunning()
        }
    }

    private func open(_ frame: @escaping (Data) -> Void) -> Bool {
        self.frame = frame
        if session.inputs.isEmpty {
            guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back),
                  let input = try? AVCaptureDeviceInput(device: device), session.canAddInput(input) else { return false }
            let output = AVCaptureVideoDataOutput()
            output.alwaysDiscardsLateVideoFrames = true
            output.setSampleBufferDelegate(self, queue: queue)
            guard session.canAddOutput(output) else { return false }
            session.beginConfiguration()
            // Giữ nguyên phiên âm thanh để micro cho PC chạy cùng lúc được.
            session.automaticallyConfiguresApplicationAudioSession = false
            if session.canSetSessionPreset(.hd1280x720) { session.sessionPreset = .hd1280x720 }
            session.addInput(input)
            session.addOutput(output)
            // iPhone cầm dọc nên xoay hình cho đứng.
            if let lane = output.connection(with: .video), lane.isVideoRotationAngleSupported(90) { lane.videoRotationAngle = 90 }
            session.commitConfiguration()
        }
        session.startRunning()
        return session.isRunning
    }

    func captureOutput(_ output: AVCaptureOutput, didOutput sample: CMSampleBuffer, from connection: AVCaptureConnection) {
        let now = ProcessInfo.processInfo.systemUptime
        guard now - last >= 0.2, let frame, let pixels = CMSampleBufferGetImageBuffer(sample) else { return }
        last = now
        let quality = CIImageRepresentationOption(rawValue: kCGImageDestinationLossyCompressionQuality as String)
        guard let jpeg = context.jpegRepresentation(of: CIImage(cvPixelBuffer: pixels), colorSpace: CGColorSpaceCreateDeviceRGB(), options: [quality: 0.55]) else { return }
        frame(jpeg)
    }
}

/// Hình camera đang gửi, để người dùng luôn thấy PC đang nhìn gì.
struct CameraPreview: UIViewRepresentable {
    let session: AVCaptureSession

    func makeUIView(context: Context) -> Screen {
        let v = Screen()
        let l = v.layer as! AVCaptureVideoPreviewLayer
        l.session = session
        l.videoGravity = .resizeAspectFill
        return v
    }

    func updateUIView(_ view: Screen, context: Context) {}

    final class Screen: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    }
}
