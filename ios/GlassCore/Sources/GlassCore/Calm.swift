import Foundation

/// Màn hình yên tĩnh: đồng hồ, nhịp thở hoặc bài tập.
public enum CalmView: Equatable, Sendable {
    case clock, breathe
    case workout(work: Int, rest: Int, rounds: Int)
}

/// Đang ở đâu trong nhịp thở hoặc bài tập. `fill` đi từ 0 đến 1.
public struct CalmStep: Equatable, Sendable {
    public enum Kind: Sendable { case breath, ready, work, rest }
    public let label: String
    public let left, round: Int
    public let fill: Double
    public let kind: Kind

    public init(label: String, left: Int, round: Int, fill: Double, kind: Kind) {
        self.label = label
        self.left = left
        self.round = round
        self.fill = fill
        self.kind = kind
    }
}

/// Chỉ tính xem ở mốc này đang làm gì. Cùng công thức với calm.mjs (PC) và Calm.kt (Android).
public enum Calm {
    public static let breathRounds = 3
    public static let readySeconds = 5.0
    private static let breaths: [(String, Double)] = [("Hít vào", 4), ("Giữ hơi", 7), ("Thở ra", 8)]

    public static func breath(at sec: Double) -> CalmStep? {
        let round = Int(sec / 19)
        guard round < breathRounds else { return nil }
        var at = sec - Double(round) * 19
        for (i, (label, length)) in breaths.enumerated() {
            if at < length {
                let u = at / length, ease = u * u * (3 - 2 * u)
                return CalmStep(label: label, left: Int((length - at).rounded(.up)), round: round + 1, fill: [ease, 1, 1 - ease][i], kind: .breath)
            }
            at -= length
        }
        return nil
    }

    /// Hiệp cuối không có quãng nghỉ theo sau.
    public static func workout(at sec: Double, work: Int, rest: Int, rounds: Int) -> CalmStep? {
        if sec < readySeconds { return CalmStep(label: "Chuẩn bị", left: Int((readySeconds - sec).rounded(.up)), round: 1, fill: sec / readySeconds, kind: .ready) }
        let at = sec - readySeconds, w = Double(work), r = Double(rest)
        guard at < Double(rounds) * (w + r) - r else { return nil }
        let round = Int(at / (w + r)), inside = at - Double(round) * (w + r)
        return inside < w ? CalmStep(label: "Tập", left: Int((w - inside).rounded(.up)), round: round + 1, fill: inside / w, kind: .work)
            : CalmStep(label: "Nghỉ", left: Int((w + r - inside).rounded(.up)), round: round + 1, fill: (inside - w) / r, kind: .rest)
    }
}

/// Tiếng nền và chuông tạo ngay trên máy, không cần tệp âm thanh. Cùng công thức với soundEngine.mjs (PC) và Ambient.kt (Android).
public enum Tones {
    public static let rate = 44_100

    /// Một vòng lặp 6 giây liền mạch: 250 ms cuối hòa dần vào đầu vòng.
    public static func noise(_ kind: String) -> [Float] {
        let n = rate * 6, join = rate / 4, white = kind == "white"
        var out = [Float](repeating: 0, count: n)
        var low: Float = 0, drop: Float = 0, soft: Float = 0
        var dice = SystemRandomNumberGenerator()
        var seed = dice.next() | 1 // xorshift nhanh hơn nhiều bộ sinh của hệ điều hành, chỉ dùng cho tiếng ồn
        func roll() -> Float {
            seed ^= seed << 13
            seed ^= seed >> 7
            seed ^= seed << 17
            return Float(seed >> 40) / Float(1 << 24)
        }
        for i in 0..<n {
            let w = roll() * 2 - 1
            var v = w * 0.3
            if !white {
                low += (w - low) * 0.08
                drop = roll() < 0.0009 ? 0.5 * roll() : drop * 0.994
                v = low * 0.9 + w * (0.05 + drop * 0.35)
            }
            soft += (v - soft) * (white ? 0.57 : 0.42)
            out[i] = soft
        }
        for i in 0..<join {
            let k = Float(i) / Float(join)
            out[n - join + i] = out[n - join + i] * (1 - k) + out[join - 1 - i] * k
        }
        return out.map { min(1, max(-1, $0)) }
    }

    /// Chuông pha lê: bốn nốt ngân dài.
    public static func chime() -> [Float] {
        let notes: [(freq: Double, at: Double, dur: Double, gain: Double)] = [(1046.5, 0, 3.4, 0.30), (1568, 0.05, 2.8, 0.17), (2093, 0.1, 2.2, 0.09), (2637, 0.16, 1.6, 0.05)]
        return (0..<rate * 7 / 2).map { i in
            let t = Double(i) / Double(rate)
            var v = 0.0
            for n in notes where t >= n.at && t - n.at <= n.dur {
                let u = t - n.at
                v += sin(2 * .pi * n.freq * u) * n.gain * min(1, u / 0.014) * exp(-6.9 * u / n.dur)
            }
            return Float(min(1, max(-1, v)))
        }
    }

    /// Tệp WAV một kênh 16 bit.
    public static func wav(_ samples: [Float]) -> Data {
        var d = Data()
        func put<T: FixedWidthInteger>(_ v: T) { withUnsafeBytes(of: v.littleEndian) { d.append(contentsOf: $0) } }
        let size = UInt32(samples.count * 2)
        d.append(Data("RIFF".utf8)); put(size + 36); d.append(Data("WAVEfmt ".utf8))
        put(UInt32(16)); put(UInt16(1)); put(UInt16(1)); put(UInt32(rate)); put(UInt32(rate * 2)); put(UInt16(2)); put(UInt16(16))
        d.append(Data("data".utf8)); put(size)
        for s in samples { put(Int16(s * 32_000)) }
        return d
    }
}
