import AVFoundation
import SwiftUI
import UIKit

/// Hình nền động: video không tiếng, lặp mãi. Đứng yên khi tắt chuyển động, bật tiết kiệm pin hoặc app đang ẩn.
struct MovingWallpaper: View {
    let url: URL
    let light: Bool
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.scenePhase) private var phase
    @State private var saving = ProcessInfo.processInfo.isLowPowerModeEnabled

    var body: some View {
        ZStack {
            Color.clear.overlay { if !still && !saving && Self.allowed { LoopingVideo(url: url, playing: phase == .active) } }.clipped()
            scrim
        }
        .allowsHitTesting(false).accessibilityHidden(true)
        .onReceive(NotificationCenter.default.publisher(for: .NSProcessInfoPowerStateDidChange).receive(on: RunLoop.main)) { _ in
            saving = ProcessInfo.processInfo.isLowPowerModeEnabled
        }
    }

    /// Ảnh chụp kiểm tra phải giống nhau giữa các lần nên không dùng video.
    private static var allowed: Bool {
        #if DEBUG
        return Demo.name == nil
        #else
        return true
        #endif
    }

    /// Lớp phủ để chữ nằm trên video vẫn đọc được.
    private var scrim: some View {
        let base = Color(hex: light ? 0xF8FAFC : 0x060A14)
        let alphas = light ? [0.38, 0.18, 0.44] : [0.34, 0.12, 0.48]
        return LinearGradient(colors: alphas.map { base.opacity($0) }, startPoint: .top, endPoint: .bottom)
    }
}

private struct LoopingVideo: UIViewRepresentable {
    let url: URL
    let playing: Bool

    func makeUIView(context: Context) -> Screen { Screen(url: url) }

    func updateUIView(_ view: Screen, context: Context) {
        view.show(url)
        view.play(playing)
    }

    static func dismantleUIView(_ view: Screen, coordinator: ()) { view.play(false) }

    final class Screen: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }

        private let player = AVQueuePlayer()
        private var looper: AVPlayerLooper?
        private var url: URL?

        init(url: URL) {
            super.init(frame: .zero)
            player.isMuted = true
            // Để nhạc của app khác không bị ngắt khi hình nền chạy.
            let session = AVAudioSession.sharedInstance()
            if session.category == .soloAmbient { try? session.setCategory(.ambient) }
            player.preventsDisplaySleepDuringVideoPlayback = false
            let screen = layer as! AVPlayerLayer
            screen.player = player
            screen.videoGravity = .resizeAspectFill
            show(url)
        }

        required init?(coder: NSCoder) { nil }

        func show(_ next: URL) {
            guard next != url else { return }
            url = next
            looper?.disableLooping()
            player.removeAllItems()
            looper = AVPlayerLooper(player: player, templateItem: AVPlayerItem(url: next))
        }

        func play(_ on: Bool) { if on { player.play() } else { player.pause() } }
    }
}
