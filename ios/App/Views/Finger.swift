import SwiftUI
import UIKit
import UIKit.UIGestureRecognizerSubclass

/// Vị trí ngón tay trên màn hình, để mắt Lumi nhìn theo. nil khi không chạm.
@MainActor
enum Finger {
    fileprivate(set) static var at: CGPoint?
}

/// Đặt một lần ở khung ngoài cùng của app.
struct FingerSource: UIViewRepresentable {
    func makeUIView(context: Context) -> UIView { Probe() }
    func updateUIView(_ view: UIView, context: Context) {}

    private final class Probe: UIView {
        private let watcher = Watcher(target: nil, action: nil)

        override func didMoveToWindow() {
            super.didMoveToWindow()
            watcher.view?.removeGestureRecognizer(watcher)
            window?.addGestureRecognizer(watcher)
        }
    }

    /// Chỉ nghe ngóng: không bao giờ nhận thao tác nên nút và danh sách vẫn chạy như thường.
    private final class Watcher: UIGestureRecognizer {
        override init(target: Any?, action: Selector?) {
            super.init(target: target, action: action)
            cancelsTouchesInView = false
            delaysTouchesBegan = false
            delaysTouchesEnded = false
        }

        override func canPrevent(_ other: UIGestureRecognizer) -> Bool { false }
        override func canBePrevented(by other: UIGestureRecognizer) -> Bool { false }
        override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) { track(touches) }
        override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) { track(touches) }
        override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) { rest(event) }
        override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) { rest(event) }
        override func reset() { Finger.at = nil }

        private func track(_ touches: Set<UITouch>) { if let t = touches.first { Finger.at = t.location(in: nil) } }

        private func rest(_ event: UIEvent) {
            let down = event.allTouches?.contains { $0.phase != .ended && $0.phase != .cancelled } ?? false
            guard !down else { return }
            Finger.at = nil
            state = .failed
        }
    }
}
