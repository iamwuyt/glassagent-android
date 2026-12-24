import SwiftUI

@main
struct GlassAgentApp: App {
    @Environment(\.scenePhase) private var phase
    @State private var app = AppModel.shared
    @State private var greeted = false

    init() {
        #if DEBUG
        Demo.applyIfAsked()
        #endif
        _ = AppModel.shared.link
        _ = AppModel.shared.mcp
        QuickCall.perform = { await AppModel.shared.quick($0) }
        Notifier.start()
        _ = PowerWatch.shared
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(app)
                .environment(app.link)
                .environment(app.assistant)
                .environment(\.look, app.settings.look)
                .tint(Color.lumiAccent)
                .preferredColorScheme(app.settings.look.scheme(over: app.wallpaper))
                .onOpenURL { url in
                    if url.isFileURL { app.receive(shared: url) } else { app.open(link: url) }
                }
                .onAppear { AppLock.shared.hide() }
        }
        .onChange(of: phase) { _, now in
            switch now {
            case .active:
                AppLock.shared.open()
                LocalTimers.refill()
                PowerWatch.shared.look()
                app.link.wake()
                app.lookAtClock()
                app.bugs.flushSoon()
                Notifier.clear()
                // Mở thẳng vào trợ lý thì không chiếu mở đầu.
                if !greeted { if app.showAssistant { app.skipWelcome() } else { app.welcome() } }
                greeted = true
            case .background:
                AppLock.shared.lock()
                app.talk.cancel()
                // App được chạy nền để ghi âm, nên phải tự tắt phần đang nghe.
                if app.assistant.phase == .listening { app.showAssistant = false }
                app.saveNow()
                app.link.enterBackground()
            default: AppLock.shared.hide()
            }
        }
    }
}
