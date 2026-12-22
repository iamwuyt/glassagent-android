import Foundation
#if canImport(CryptoKit)
import CryptoKit

enum Hash {
    static func sha256(_ d: Data) -> [UInt8] { Array(SHA256.hash(data: d)) }
}
#else

/// Chỉ dùng khi chạy kiểm thử trên Linux (không có CryptoKit).
enum Hash {
    private static let k: [UInt32] = {
        // 32 bit đầu phần thập phân của căn bậc ba 64 số nguyên tố đầu tiên.
        var out: [UInt32] = []
        var n = 2
        while out.count < 64 {
            if !(2..<n).contains(where: { $0 * $0 <= n && n % $0 == 0 }) {
                let r = cbrtl(Float80(n))
                out.append(UInt32((r - r.rounded(.down)) * 4_294_967_296))
            }
            n += 1
        }
        return out
    }()

    static func sha256(_ d: Data) -> [UInt8] {
        var h: [UInt32] = [0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19]
        var m = Array(d) + [0x80]
        while m.count % 64 != 56 { m.append(0) }
        let bits = UInt64(d.count) * 8
        m += (0..<8).map { UInt8(truncatingIfNeeded: bits >> UInt64(56 - 8 * $0)) }
        func rot(_ x: UInt32, _ n: UInt32) -> UInt32 { x >> n | x << (32 - n) }
        for s in stride(from: 0, to: m.count, by: 64) {
            var w = (0..<16).map { i in (0..<4).reduce(UInt32(0)) { $0 << 8 | UInt32(m[s + i * 4 + $1]) } }
            for i in 16..<64 {
                let a = rot(w[i - 15], 7) ^ rot(w[i - 15], 18) ^ w[i - 15] >> 3
                let b = rot(w[i - 2], 17) ^ rot(w[i - 2], 19) ^ w[i - 2] >> 10
                w.append(w[i - 16] &+ a &+ w[i - 7] &+ b)
            }
            var v = h
            for i in 0..<64 {
                let s1 = rot(v[4], 6) ^ rot(v[4], 11) ^ rot(v[4], 25)
                let ch = (v[4] & v[5]) ^ (~v[4] & v[6])
                let t1 = v[7] &+ s1 &+ ch &+ k[i] &+ w[i]
                let s0 = rot(v[0], 2) ^ rot(v[0], 13) ^ rot(v[0], 22)
                let t2 = s0 &+ ((v[0] & v[1]) ^ (v[0] & v[2]) ^ (v[1] & v[2]))
                v = [t1 &+ t2, v[0], v[1], v[2], v[3] &+ t1, v[4], v[5], v[6]]
            }
            for i in 0..<8 { h[i] = h[i] &+ v[i] }
        }
        return h.flatMap { x in (0..<4).map { UInt8(truncatingIfNeeded: x >> UInt32(24 - 8 * $0)) } }
    }
}
#endif
