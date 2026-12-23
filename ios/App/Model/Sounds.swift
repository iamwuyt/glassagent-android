import AVFoundation
import GlassCore
import UIKit

@MainActor let sounds = Sounds()

/// Âm thanh của Lumi. Tệp nằm ở thư mục `sounds` của repo, dùng chung với app Android.
/// Phát ở chế độ âm nền: gạt nút im lặng thì Lumi cũng im, nhạc của app khác vẫn chạy.
@MainActor
final class Sounds {
    enum Holder { case mic, voice, memo, ring }

    static let timbres = [("glass", "Thủy tinh"), ("water", "Giọt nước"), ("minimal", "Tối giản")]

    private(set) lazy var catalog: SoundCatalog = {
        guard let url = file("catalog", "json"), let d = try? Data(contentsOf: url), let c = try? SoundCatalog(json: d) else { return SoundCatalog() }
        return c
    }()

    private var players: [String: AVAudioPlayer] = [:]
    private var music: AVAudioPlayer?
    private var bell: AVAudioPlayer?
    /// Tiếng mưa hoặc tiếng ồn trắng, phát tiếp cả khi tắt màn hình.
    private var backdrop: AVAudioPlayer?
    /// Máy đếm nhịp.
    private var pulse: AVAudioPlayer?
    private var lastAt: [String: Date] = [:]
    /// Đang nghe micro, ghi âm, đổ chuông hoặc đọc câu trả lời: không phát gì để khỏi lẫn tiếng.
    private var holders: Set<Holder> = []

    private var settings: Settings { AppModel.shared.settings }

    private func file(_ name: String, _ ext: String = "m4a") -> URL? { Bundle.main.url(forResource: name, withExtension: ext, subdirectory: "sounds") }

    func hold(_ h: Holder) {
        stop()
        backdrop?.pause()
        pulse?.pause()
        holders.insert(h)
    }

    func release(_ h: Holder) {
        holders.remove(h)
        guard holders.isEmpty, steady, openBackdrop() else { return }
        backdrop?.play()
        pulse?.play()
    }

    // MARK: Tiếng nền

    /// Đang có tiếng phát lặp, nên không được đổi loa về chế độ âm nền.
    private var steady: Bool { backdrop != nil || pulse != nil }

    private func openBackdrop() -> Bool {
        let session = AVAudioSession.sharedInstance()
        return (try? session.setCategory(.playback, options: [.mixWithOthers])) != nil && (try? session.setActive(true)) != nil
    }

    /// `kind` là "rain" hoặc "white". Trả về false khi loa đang bận.
    func ambient(_ kind: String) -> Bool {
        guard holders.isEmpty, openBackdrop(), let p = try? AVAudioPlayer(data: Tones.wav(Tones.noise(kind))) else { return false }
        backdrop?.stop()
        p.numberOfLoops = -1
        p.volume = 0.7
        backdrop = p
        return p.play()
    }

    /// Trả về true nếu tiếng nền đang phát.
    @discardableResult
    func stopAmbient() -> Bool {
        guard let b = backdrop else { return false }
        b.stop()
        backdrop = nil
        return true
    }

    /// Đếm `pace` nhịp mỗi phút cho tới khi tắt.
    func beat(_ pace: Int) -> Bool {
        guard holders.isEmpty, openBackdrop(), let p = try? AVAudioPlayer(data: Tones.wav(Tones.beat(pace))) else { return false }
        pulse?.stop()
        p.numberOfLoops = -1
        pulse = p
        return p.play()
    }

    /// Trả về true nếu máy đếm nhịp đang chạy.
    @discardableResult
    func stopBeat() -> Bool {
        guard let b = pulse else { return false }
        b.stop()
        pulse = nil
        return true
    }

    /// Tiếng trầm ở tai trái rồi tiếng cao ở tai phải.
    func sides() -> Bool {
        guard holders.isEmpty, openBackdrop(), let p = try? AVAudioPlayer(data: Tones.wav(Tones.sides(), channels: 2)) else { return false }
        music?.stop()
        music = p
        return p.play()
    }

    /// Một tiếng chuông pha lê. Người dùng gọi thẳng nên vẫn kêu khi đã tắt tiếng của Lumi.
    func chime() -> Bool {
        guard holders.isEmpty, UIApplication.shared.applicationState != .background, let p = try? AVAudioPlayer(data: Tones.wav(Tones.chime())) else { return false }
        if !steady { try? AVAudioSession.sharedInstance().setCategory(.ambient) }
        music?.stop()
        music = p
        return p.play()
    }

    func play(_ cue: Cue?) {
        switch cue {
        case .sfx(let id): sfx(id)
        case .track(let id): track(id)
        case nil: break
        }
    }

    /// Hiệu ứng ngắn. Cùng một tiếng gọi dồn dập trong 80 ms chỉ phát một lần.
    func sfx(_ id: String) {
        guard ready(settings.soundVolume) else { return }
        let name = settings.soundTimbre + "_" + id
        if let last = lastAt[name], Date().timeIntervalSince(last) < 0.08 { return }
        lastAt[name] = Date()
        guard let p = players[name] ?? file(name).flatMap({ try? AVAudioPlayer(contentsOf: $0) }) else { return }
        players[name] = p
        p.volume = Float(settings.soundVolume / 100)
        p.currentTime = 0
        p.play()
    }

    /// Nhạc theo tác vụ, phát đúng một lần. Bản mới thay bản đang phát.
    func track(_ id: String) {
        stopMusic()
        guard ready(settings.musicVolume), let url = file("track_" + id), let p = try? AVAudioPlayer(contentsOf: url) else { return }
        p.volume = Float(settings.musicVolume / 100)
        p.play()
        music = p
    }

    /// Đổ chuông tìm máy, kêu cả khi đang gạt im lặng. Trả về false nếu đang ghi âm hoặc không phát được.
    func ring() -> Bool {
        guard !holders.contains(.memo), let url = file(settings.soundTimbre + "_ask") ?? file("glass_ask"), let p = try? AVAudioPlayer(contentsOf: url) else { return false }
        hold(.ring)
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        try? AVAudioSession.sharedInstance().setActive(true)
        p.numberOfLoops = -1
        p.volume = 1
        bell = p
        return p.play()
    }

    /// Trả về true nếu chuông đang kêu.
    @discardableResult
    func stopRing() -> Bool {
        guard let b = bell else { return false }
        b.stop()
        bell = nil
        release(.ring)
        return true
    }

    func stopMusic() {
        music?.stop()
        music = nil
    }

    func stop() {
        stopMusic()
        players.values.forEach { $0.stop() }
    }

    private func ready(_ volume: Double) -> Bool {
        #if DEBUG
        // Lúc CI chụp ảnh chỉ màn hình Âm thanh được phát.
        if let demo = Demo.name, demo != "sound" { return false }
        #endif
        guard settings.soundOn, volume > 0, holders.isEmpty, UIApplication.shared.applicationState != .background else { return false }
        let session = AVAudioSession.sharedInstance()
        if !steady, session.category != .ambient { try? session.setCategory(.ambient) }
        return true
    }
}
