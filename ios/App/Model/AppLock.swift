import SwiftUI
import UIKit

/// Che toàn bộ GlassAgent cho tới khi xác nhận đúng chủ máy. Dùng cửa sổ riêng để che cả những trang đang mở chồng lên nhau.
@MainActor
final class AppLock {
    static let shared = AppLock()
    private var cover: UIWindow?
    private var locked: Bool
    private var asking = false
    /// Đã hỏi một lần từ lúc khóa; hỏi hỏng thì chờ người dùng bấm Mở khóa, không tự hỏi lại mãi.
    private var asked = false

    private init() { locked = AppModel.shared.settings.appLock }

    private var on: Bool { AppModel.shared.settings.appLock }

    /// App sắp ẩn: che trước để ảnh thu nhỏ trong danh sách ứng dụng không lộ nội dung.
    func hide() {
        guard on, !asking else { return }
        show()
    }

    func lock() {
        guard on else { return }
        locked = true
        asked = false
        show()
    }

    func open() {
        guard on, locked else { return lift() }
        show()
        if !asked { prove() }
    }

    private func prove() {
        guard !asking else { return }
        asking = true
        asked = true
        Task {
            let ok = await Owner.confirm("Mở GlassAgent")
            asking = false
            if ok {
                locked = false
                lift()
            }
        }
    }

    private func show() {
        guard cover == nil, let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }).first else { return }
        let w = UIWindow(windowScene: scene)
        w.windowLevel = .alert + 1
        let app = AppModel.shared
        w.overrideUserInterfaceStyle = app.settings.look.scheme(over: app.wallpaper) == .light ? .light : .dark
        w.rootViewController = UIHostingController(rootView: LockPage { [weak self] in self?.prove() })
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        w.isHidden = false
        cover = w
    }

    private func lift() {
        cover?.isHidden = true
        cover = nil
    }
}

private struct LockPage: View {
    @Environment(\.colorScheme) private var scheme
    let open: () -> Void

    var body: some View {
        VStack(spacing: 22) {
            StillLumi(mood: .happy).frame(width: 120, height: 120)
            Text("GlassAgent đang khóa").font(.headline)
            Button("Mở khóa", action: open).buttonStyle(.borderedProminent).tint(.lumiDeep).controlSize(.large)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background((scheme == .light ? Color.white : Color(hex: 0x05070C)).ignoresSafeArea())
    }
}
