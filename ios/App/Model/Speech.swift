import AVFoundation
import GlassCore
import Speech

/// Nghe tiếng Việt. Bình thường thì tự kết thúc khi người dùng ngừng nói; giữ nút để nói thì nghe tới lúc thả tay.
@MainActor
final class Listener {
    enum Problem: Error {
        case denied, unavailable
        var text: String {
            self == .denied ? "GlassAgent chưa được dùng micro hoặc nhận dạng giọng nói. Mở Cài đặt iPhone để cấp quyền."
                : "Chưa dùng được nhận dạng giọng nói tiếng Việt. Kiểm tra mạng rồi thử lại, hoặc gõ yêu cầu."
        }
    }

    /// Nơi nhận âm thanh từ luồng thu. Nghe lâu thì iOS bắt mở lượt nhận dạng mới, micro vẫn chạy liền mạch.
    private final class Feed: @unchecked Sendable {
        private let lock = NSLock()
        private var target: SFSpeechAudioBufferRecognitionRequest?
        func aim(_ r: SFSpeechAudioBufferRecognitionRequest?) { lock.withLock { target = r } }
        func append(_ b: AVAudioPCMBuffer) { lock.withLock { target }?.append(b) }
    }

    private let engine = AVAudioEngine()
    private let feed = Feed()
    private var recognizer: SFSpeechRecognizer?
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var silence: Task<Void, Never>?
    private var interruption: NSObjectProtocol?
    private var partial: ((String) -> Void)?
    private var finish: ((String) -> Void)?
    private var heard = HeardText()
    private var holding = false
    private var tapped = false
    /// Các lượt nhận dạng vừa mở đã hỏng liền nhau.
    private var failures = 0
    /// Đổi mỗi lần bắt đầu hoặc dừng, để lần chờ xin quyền cũ không mở micro sau khi đã thả tay.
    private var turn = 0

    static func allowed() async -> Bool {
        let speech = await withCheckedContinuation { c in SFSpeechRecognizer.requestAuthorization { c.resume(returning: $0 == .authorized) } }
        guard speech else { return false }
        return await AVAudioApplication.requestRecordPermission()
    }

    /// `partial` nhận chữ đang nghe, `level` nhận độ lớn giọng nói (0...1). `done` nhận cả câu, rỗng nếu không nghe thấy gì.
    /// `hold`: nghe tới khi gọi `release`, người dùng ngừng nói cũng không dừng.
    func start(hold: Bool = false, partial: @escaping @MainActor (String) -> Void, level: @escaping @MainActor (Float) -> Void, done: @escaping (String) -> Void) async throws {
        stop()
        let mine = turn
        guard await Self.allowed() else { throw Problem.denied }
        guard mine == turn else { throw CancellationError() }
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "vi-VN")), recognizer.isAvailable else { throw Problem.unavailable }
        self.recognizer = recognizer
        sounds.hold(.mic)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .duckOthers])
        try session.setActive(true, options: .notifyOthersOnDeactivation)

        heard = HeardText()
        holding = hold
        failures = 0
        self.partial = partial
        finish = done
        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0 else { throw Problem.unavailable }
        recognize()
        input.installTap(onBus: 0, bufferSize: 2048, format: format) { [feed] buffer, _ in
            feed.append(buffer)
            let v = Self.loudness(buffer)
            Task { @MainActor in level(v) }
        }
        tapped = true
        engine.prepare()
        try engine.start()
        if !hold { wait(7) }
        // Có cuộc gọi tới thì dùng phần đã nghe được.
        interruption = NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.complete() }
        }
    }

    /// Mở một lượt nhận dạng.
    private func recognize() {
        guard let recognizer else { return }
        let request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        request.taskHint = .dictation
        self.request = request
        feed.aim(request)
        let began = Date()
        task = recognizer.recognitionTask(with: request) { [weak self] result, error in
            let text = result?.bestTranscription.formattedString ?? ""
            let ended = error != nil || result?.isFinal == true
            Task { @MainActor in
                guard let self, self.request === request else { return }
                let before = self.heard.text
                self.heard.update(text)
                if self.heard.text != before {
                    self.partial?(self.heard.text)
                    if !self.holding { self.wait(1.5) }
                }
                if ended { self.ended(after: Date().timeIntervalSince(began)) }
            }
        }
    }

    /// iOS kết thúc lượt nhận dạng. Người dùng còn giữ nút thì mở lượt mới và nối tiếp phần đã nghe.
    private func ended(after seconds: Double) {
        failures = seconds < 1 ? failures + 1 : 0
        guard holding, failures < 3 else { return complete() }
        heard.close()
        recognize()
    }

    private func wait(_ seconds: Double) {
        silence?.cancel()
        silence = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            if !Task.isCancelled { self?.complete() }
        }
    }

    /// Thả nút: tắt micro ngay, chờ thêm một chút cho mấy chữ cuối. Trả về false nếu chưa kịp nghe.
    func release() -> Bool {
        guard finish != nil else {
            stop()
            return false
        }
        holding = false
        failures = 0
        silenceMic()
        request?.endAudio()
        wait(1)
        return true
    }

    /// Kết thúc sớm và dùng câu đã nghe được.
    func complete() {
        guard let done = finish else { return }
        let text = heard.text
        stop()
        done(text)
    }

    func stop() {
        turn += 1
        finish = nil
        partial = nil
        holding = false
        silence?.cancel()
        if let interruption { NotificationCenter.default.removeObserver(interruption) }
        interruption = nil
        silenceMic()
        request?.endAudio()
        task?.cancel()
        request = nil
        task = nil
        sounds.release(.mic)
    }

    private func silenceMic() {
        if engine.isRunning { engine.stop() }
        if tapped { engine.inputNode.removeTap(onBus: 0) }
        tapped = false
        feed.aim(nil)
    }

    private nonisolated static func loudness(_ b: AVAudioPCMBuffer) -> Float {
        guard let d = b.floatChannelData?[0], b.frameLength > 0 else { return 0 }
        var sum: Float = 0
        for i in 0..<Int(b.frameLength) { sum += d[i] * d[i] }
        return min(1, sqrt(sum / Float(b.frameLength)) * 12)
    }
}

/// Đọc câu trả lời thành tiếng Việt.
@MainActor
final class Speaker: NSObject, AVSpeechSynthesizerDelegate {
    private let synth = AVSpeechSynthesizer()
    private var done: (() -> Void)?

    override init() {
        super.init()
        synth.delegate = self
    }

    func speak(_ text: String, done: @escaping () -> Void = {}) {
        stop()
        // Đọc thành tiếng sẽ cắt ngang bản ghi âm, hoặc lọt vào micro đang nghe lệnh cho máy tính.
        guard AppModel.shared.local.memo.since == nil, !AppModel.shared.link.senses.micOn, let voice = AVSpeechSynthesisVoice(language: "vi-VN") else { return done() }
        sounds.hold(.voice)
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .spokenAudio, options: .duckOthers)
        try? AVAudioSession.sharedInstance().setActive(true)
        self.done = done
        let u = AVSpeechUtterance(string: String(text.prefix(800)))
        u.voice = voice
        synth.speak(u)
    }

    func stop() {
        done = nil
        sounds.release(.voice)
        if synth.isSpeaking { synth.stopSpeaking(at: .immediate) }
    }

    nonisolated func speechSynthesizer(_ s: AVSpeechSynthesizer, didFinish u: AVSpeechUtterance) {
        Task { @MainActor in
            let d = done
            done = nil
            sounds.release(.voice)
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
            d?()
        }
    }
}
