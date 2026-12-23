import Foundation

/// 30 nét mặt của Lumi và 4 chuỗi câu chuyện, cùng công thức với desktop/src/lumi/faces.mjs và ui/lumi/LumiFaces.kt.
/// Sửa công thức thì sửa cả ba rồi chép lại lumi-doi-chieu/faces.json.
public enum LumiFaces {
    public enum Kind: String, Sendable { case pill, dot, arc, line, poly, text }
    public enum Ink: String, Sendable { case ink, orange, sky }

    /// Một hình trong nét mặt. `n`: pill x, y, rộng, cao; dot x, y, bán kính; arc x, y, bán kính, từ góc, đến góc, bề dày;
    /// line bề dày rồi các điểm; poly các điểm; text x, y, cỡ chữ.
    public struct Item: Sendable {
        public let kind: Kind
        public let n: [Double]
        public var ink = Ink.ink
        public var alpha = 1.0
        public var text = ""
    }

    public static let count = 30

    /// Mỗi chuỗi là một câu chuyện nhỏ. Chuỗi đầu có cảnh ngủ nên không dùng khi đang làm việc.
    public static let chains = [
        [9, 22, 20, 21, 8, 12, 23, 3],
        [0, 1, 11, 2, 26, 7, 6, 19],
        [13, 4, 5, 10, 14, 15, 27],
        [28, 24, 17, 25, 16, 29, 18],
    ]
    static let lively: Set = [6, 19, 21, 27]
    /// Xong việc và cảnh báo thì nảy mạnh như lúc được chạm.
    static let loud: Set<LumiMood> = [.done, .ask, .redLock]
    static let slow: Set = [9, 18, 20, 22]
    static let fast: Set = [19, 21, 27]

    private static func pill(_ x: Double, _ y: Double, _ w: Double, _ h: Double) -> Item { Item(kind: .pill, n: [x, y, w, h]) }
    private static func dot(_ x: Double, _ y: Double, _ r: Double, _ ink: Ink = .ink, _ a: Double = 1) -> Item { Item(kind: .dot, n: [x, y, r], ink: ink, alpha: a) }
    private static func arc(_ x: Double, _ y: Double, _ r: Double, _ from: Double, _ to: Double, _ w: Double, _ ink: Ink = .ink, _ a: Double = 1) -> Item {
        Item(kind: .arc, n: [x, y, r, from, to, w], ink: ink, alpha: a)
    }
    private static func line(_ n: [Double]) -> Item { Item(kind: .line, n: n) }
    private static func text(_ s: String, _ x: Double, _ y: Double, _ size: Double, _ ink: Ink, _ a: Double) -> Item {
        Item(kind: .text, n: [x, y, size], ink: ink, alpha: a, text: s)
    }
    private static func up(_ x: Double, _ y: Double, _ r: Double, _ w: Double) -> Item { arc(x, y, r, 1.15 * .pi, 1.85 * .pi, w) }
    private static func down(_ x: Double, _ y: Double, _ r: Double, _ w: Double) -> Item { arc(x, y, r, 0.15 * .pi, 0.85 * .pi, w) }
    private static func pair(_ y: Double, _ h: Double, _ dx: Double = 0) -> [Item] { [pill(-24 + dx, y, 13, h), pill(11 + dx, y, 13, h)] }

    private static func star(_ x: Double, _ t: Double) -> Item {
        var n: [Double] = []
        for i in 0..<8 {
            let a = Double(i) * .pi / 4 + t * 1.2
            let r = i % 2 == 1 ? 12 * 0.34 : 12
            n += [x + cos(a) * r, sin(a) * r]
        }
        return Item(kind: .poly, n: n)
    }

    /// Hình của nét `i` ở giây `t`, theo khung 260 đơn vị, gốc ở giữa vòng.
    /// `open` là độ mở khi tự chớp, `sym` là độ rõ 0...1 của ký hiệu phụ (z, !, ?, má hồng), vừa hiện vừa trôi lên.
    public static func items(_ i: Int, _ t: Double, open: Double = 1, sym: Double = 1) -> [Item] {
        let lift = (1 - sym) * 8
        switch i {
        case 0, 1: return pair(-12 * open, 24 * open)
        case 2: return pair(-12, 19)
        case 3: return [up(-17, 4, 9, 4.6), up(17, 4, 9, 4.6)]
        case 4: return [up(-17, 3, 9, 4.6), pill(11, -11, 13, 22)]
        case 5: return [pill(-24, -11, 13, 22), up(17, 3, 9, 4.6)]
        case 6: return [star(-18, t), star(18, t)]
        case 7: return [pill(-26, -6, 16, 12), pill(10, -6, 16, 12)]
        case 8:
            let r = 9.5 + sin(t * 4) * 1.2
            return [dot(-18, 0, r), dot(18, 0, r)]
        case 9:
            let y = 2 + sin(t * 1.4) * 2
            return [pill(-24, y, 14, 8), pill(10, y, 14, 8)]
        case 10: return [line([4.6, -26, -7, -11, 0, -26, 7]), line([4.6, 26, -7, 11, 0, 26, 7])]
        case 11: return [pill(-25, -13, 14, 26), pill(12, -6, 11, 13)]
        case 12: return pair(-12 * open, 24 * open, sin(t * 2.8) * 10)
        case 13:
            let b = sin(t * 5.2) > 0.7 ? 0.18 : 1
            return pair(-12 * b, 24 * b)
        case 14:
            return [
                up(-17, 3, 8.5, 4.4), up(17, 3, 8.5, 4.4),
                dot(-32, 9 + lift / 2, 4.5, .orange, 0.68 * sym), dot(32, 9 + lift / 2, 4.5, .orange, 0.68 * sym),
            ]
        case 15: return [pill(-27, -3.5, 19, 7), pill(8, -3.5, 19, 7)]
        case 16:
            let p = 1 + sin(t * 4.5) * 0.14
            return [pill(-24 * p, -11 * p, 13 * p, 22 * p), pill(11 * p, -11 * p, 13 * p, 22 * p)]
        case 17: return [-1.0, 0, 1].map { dot($0 * 16, sin(t * 4.5 + $0 * 1.1) * 5, 4.8) }
        case 18: return [down(-17, -1, 8.5, 4.4), down(17, -1, 8.5, 4.4)]
        case 19: return pair(-11 - abs(sin(t * 4.2)) * 7, 22)
        case 20:
            let z = sin(t * 2.2) * 3
            return [
                down(-17, 2, 8.5, 4.2), down(17, 2, 8.5, 4.2),
                text("z", 24, -16 + z + lift, 14, .sky, sym), text("z", 34, -26 - z + lift, 10, .sky, sym),
            ]
        case 21:
            let y = -abs(sin(t * 14)) * 5
            return [pill(-25, -16 + y, 15, 30), pill(10, -16 + y, 15, 30), text("!", 30, -14 + y + lift, 20, .orange, sym)]
        case 22: return [pill(-24, 0, 14, 7), pill(10, 0, 14, 7), arc(0, 18, 5 + abs(sin(t * 1.8)) * 4.5, 0, 2 * .pi, 3)]
        case 23: return [up(-17, 2, 8, 4.2), up(17, 2, 8, 4.2), dot(34, -14, 3.5, .sky, 0.6)]
        case 24: return [pill(-24, -11, 14, 22), pill(11, -11, 14, 22), text("?", 30, -14 + lift, 14, .orange, sym)]
        case 25: return pair(-10 + sin(t * 4.5) * 4.5, 20)
        case 26:
            let x = sin(t * 3.2) * 3
            return [pill(-26 + x, -5, 17, 10), pill(9 + x, -5, 17, 10)]
        case 27:
            let y = sin(t * 7.5) * 5
            return [pill(-25, -12 + y, 14, 24), pill(11, -12 - y, 14, 24)]
        case 28:
            let r = 34 + lift * 0.4
            return [
                pill(-23, -9, 12, 18), pill(11, -9, 12, 18),
                arc(0, 0, r, -0.35, 0.35, 3, .sky, sym), arc(0, 0, r, .pi - 0.35, .pi + 0.35, 3, .sky, sym),
            ]
        default:
            let r = 10 + sin(t * 3.5) * 1.4
            return [
                dot(-18, 0, r * 0.72, .orange), dot(18, 0, r * 0.72, .orange),
                dot(-18, -2, r * 0.25), dot(18, -2, r * 0.25),
            ]
        }
    }

    /// Góc lắc của cả đôi mắt, cộng thêm vào độ nghiêng của chuyển động.
    public static func sway(_ i: Int, _ t: Double) -> Double { i == 24 ? sin(t * 2.5) * 0.14 : 0 }

    static let closeMs = 95.0
    static let openMs = 155.0

    /// Độ mở của mắt (ngang, dọc) sau khi bắt đầu đổi nét được `ms` mili giây: khép nhanh dần, mở ra hơi quá đà rồi về chỗ.
    static func lid(at ms: Double) -> (x: Double, y: Double) {
        if ms < 0 || ms >= closeMs + openMs { return (1, 1) }
        if ms < closeMs {
            let u = pow(ms / closeMs, 2)
            return (1 + 0.14 * u, 1 - 0.92 * u)
        }
        let u = (ms - closeMs) / openMs - 1
        let back = 1 + 2.70158 * pow(u, 3) + 1.70158 * pow(u, 2)
        return (1.14 - 0.14 * back, 0.08 + 0.92 * back)
    }
}
