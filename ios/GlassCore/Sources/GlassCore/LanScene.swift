import Foundation

/// Cảnh các Lumi gặp nhau khi ghép máy, theo khung 960 x 540, cùng công thức với desktop/src/lumi/lanScene.mjs và ui/lumi/LanScene.kt.
/// Hai máy: nhảy lại gần nhau, nối LAN rồi cùng cười. Ba máy trở lên: chạy vòng tròn quanh nhãn ở giữa.
public struct LanScene: Sendable {
    public struct One: Sendable {
        public let x, y, size: Double
        public let face: Int
        public let rot, sx, sy, labelY: Double
    }

    public static let width = 960.0
    public static let height = 540.0
    private static let baseY = 278.0
    private static let left = 0, right = 1, smile = 3

    public let lumis: [One]
    public let beam: Double
    public let beamY: Double
    public let linked: Bool

    /// `count` là số máy tính cả máy này, tối đa 5; `e` là số giây từ lúc bắt đầu.
    public static func at(_ count: Int, _ e: Double) -> LanScene { count <= 2 ? pair(e) : circle(min(5, count), e) }

    private static func pair(_ e: Double) -> LanScene {
        let near = min(1, e / 2)
        let ease = near < 0.5 ? 2 * near * near : 1 - pow(-2 * near + 2, 2) / 2
        let step = 157 * ease
        let smiling = e >= 3.1
        var y = baseY, rot = 0.0, stretch = 0.0
        if e < 2 {
            let hop = e.truncatingRemainder(dividingBy: 1)
            let arc = pow(sin(.pi * hop), 1.35)
            y -= 66 * arc
            rot = arc * 0.08
            stretch = sin(.pi * 2 * hop) * 0.06
        } else if smiling {
            let joy = (e - 3.1) * 3.4
            y -= abs(sin(joy)) * 12 * min(1, (e - 3.1) / 0.4)
            rot = 0.06 * sin(joy)
        } else {
            y -= sin((e - 2) * 5) * 3
        }
        func one(_ x: Double, _ face: Int, _ r: Double) -> One {
            One(x: x, y: y, size: 168, face: smiling ? smile : face, rot: r, sx: 1 - stretch, sy: 1 + stretch, labelY: baseY + 114)
        }
        return LanScene(lumis: [one(185 + step, right, rot), one(775 - step, left, -rot)], beam: min(1, max(0, (e - 2) / 0.85)), beamY: y, linked: smiling)
    }

    private static func circle(_ count: Int, _ e: Double) -> LanScene {
        let k = count > 3 ? 3 / Double(count) + 0.12 : 1
        let lumis = (0..<count).map { n -> One in
            let i = Double(n)
            let a = e * 1.35 + i * .pi * 2 / Double(count)
            let size = 148 * k * (0.88 + 0.16 * ((sin(a) + 1) / 2))
            let y = height / 2 + sin(a) * 132 - abs(sin(e * 6.4 + i * 2.1) * 8)
            return One(x: width / 2 + cos(a) * 205, y: y, size: size, face: smile, rot: cos(a) * 0.08, sx: 1, sy: 1, labelY: y + size * 0.6)
        }
        return LanScene(lumis: lumis, beam: 0, beamY: height / 2, linked: true)
    }
}
