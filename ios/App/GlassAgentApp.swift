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
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(app)
                .environment(app.link)
                .environment(app.assistant)
                .environment(\.look, app.settings.look)
                .tint(Color.lumiAccent)
                .preferredColorScheme(app.settings.look.scheme(over: app.settings.theme))
                .onOpenURL { url in if url.host() == "assistant" { app.showAssistant = true } }
        }
        .onChange(of: phase) { _, now in
            switch now {
            case .active:
                app.link.wake()
                // Mở thẳng vào trợ lý thì không chiếu mở đầu.
                if !greeted { if app.showAssistant { app.skipWelcome() } else { app.welcome() } }
                greeted = true
            case .background:
                app.saveNow()
                app.link.enterBackground()
            default: break
            }
        }
    }
}
