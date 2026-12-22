import AVFoundation
import Speech

/// Nghe một câu tiếng Việt, tự kết thúc khi người dùng ngừng nói.
@MainActor
final class Listener {
    enum Problem: Error {
        case denied, unavailable
        var text: String {
            self == .denied ? "GlassAgent chưa được dùng micro hoặc nhận dạng giọng nói. Mở Cài đặt iPhone để cấp quyền."
                : "Chưa dùng được nhận dạng giọng nói tiếng Việt. Kiểm tra mạng rồi thử lại, hoặc gõ yêu cầu."
        }
    }

    private let engine = AVAudioEngine()
    private var request: SFSpeechAudioBufferRecognitionRequest?
    private var task: SFSpeechRecognitionTask?
    private var silence: Task<Void, Never>?
    private var finish: ((String) -> Void)?
    private var heard = ""

    static func allowed() async -> Bool {
        let speech = await withCheckedContinuation { c in SFSpeechRecognizer.requestAuthorization { c.resume(returning: $0 == .authorized) } }
        guard speech else { return false }
        return await AVAudioApplication.requestRecordPermission()
    }

    /// `partial` nhận chữ đang nghe và độ lớn giọng nói (0...1). `done` nhận câu cuối, rỗng nếu không nghe thấy gì.
    func start(partial: @escaping @MainActor (String) -> Void, level: @escaping @MainActor (Float) -> Void, done: @escaping (String) -> Void) async throws {
        stop()
        guard await Self.allowed() else { throw Problem.denied }
        guard let recognizer = SFSpeechRecognizer(locale: Locale(identifier: "vi-VN")), recognizer.isAvailable else { throw Problem.unavailable }
        sounds.hold(.mic)
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .duckOthers])
        try session.setActive(true, options: .notifyOthersOnDeactivation)

        let request = SFSpeechAudioBufferRecognitionRequest()
        request.shouldReportPartialResults = true
        request.taskHint = .dictation
        self.request = request
        heard = ""
        finish = done
        let input = engine.inputNode
        let format = input.outputFormat(forBus: 0)
        guard format.sampleRate > 0 else { throw Problem.unavailable }
        input.installTap(onBus: 0, bufferSize: 2048, format: format) { buffer, _ in
            request.append(buffer)
            let v = Self.loudness(buffer)
            Task { @MainActor in level(v) }
        }
        engine.prepare()
        try engine.start()
        wait(7)
        task = recognizer.recognitionTask(with: request) { [weak self] result, error in
            let text = result?.bestTranscription.formattedString
            let ended = error != nil || result?.isFinal == true
            Task { @MainActor in
                guard let self, self.request === request else { return }
                if let text, !text.isEmpty, text != self.heard {
                    self.heard = text
                    partial(text)
                    self.wait(1.5)
                }
                if ended { self.complete() }
            }
        }
    }

    private func wait(_ seconds: Double) {
        silence?.cancel()
        silence = Task { [weak self] in
            try? await Task.sleep(for: .seconds(seconds))
            if !Task.isCancelled { self?.complete() }
        }
    }

    /// Kết thúc sớm và dùng câu đã nghe được.
    func complete() {
        guard let done = finish else { return }
        let text = heard
        stop()
        done(text)
    }

    func stop() {
        finish = nil
        silence?.cancel()
        if engine.isRunning { engine.stop() }
        if request != nil { engine.inputNode.removeTap(onBus: 0) }
        request?.endAudio()
        task?.cancel()
        request = nil
        task = nil
        sounds.release(.mic)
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
        guard let voice = AVSpeechSynthesisVoice(language: "vi-VN") else { return done() }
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
