import GlassCore
import SwiftUI

/// Lúc bắt đầu trò chuyện, Lumi lớn giữa màn hình bay xuống và thu nhỏ vào vòng quanh nút gửi, không biến mất rồi hiện lại.
@MainActor
@Observable
final class LumiFlight {
    static let shared = LumiFlight()
    static let seconds = 0.56

    /// Khung của Lumi giữa màn hình chính, đo liên tục khi màn hình đó đang hiện.
    @ObservationIgnored var home = CGRect.zero
    @ObservationIgnored private var atHome = false
    @ObservationIgnored private var leftAt = Date.distantPast
    var seat = CGRect.zero
    /// Khung xuất phát; nil khi không bay.
    private(set) var from: CGRect?

    func enterHome() { atHome = true }

    func leaveHome() {
        atHome = false
        leftAt = Date()
    }

    /// Gọi khi cuộc trò chuyện vừa có tin đầu tiên, trước hoặc ngay sau lúc Lumi lớn biến mất. Mở lại một cuộc cũ từ nơi khác thì không bay.
    func depart() {
        guard home.width > 0, atHome || Date().timeIntervalSince(leftAt) < 0.3 else { return }
        from = home
        Task {
            try? await Task.sleep(for: .seconds(Self.seconds))
            from = nil
        }
    }
}

/// Lớp trên cùng của app, nơi Lumi bay qua. Tọa độ tính theo cả màn hình.
struct LumiFlightLayer: View {
    let light: Bool
    let mood: LumiMood?
    @State private var landed = false

    var body: some View {
        let flight = LumiFlight.shared
        GeometryReader { g in
            if let from = flight.from {
                let to = landed && flight.seat.width > 0 ? flight.seat : from
                let zero = g.frame(in: .global).origin
                LumiView(size: from.width, light: light, mood: mood)
                    .scaleEffect(to.width / from.width)
                    .position(x: to.midX - zero.x, y: to.midY - zero.y)
                    .animation(.timingCurve(0.6, 0, 0.2, 1, duration: LumiFlight.seconds), value: landed)
                    .onAppear { landed = true }
                    .onDisappear { landed = false }
            }
        }
        .ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true)
    }
}
