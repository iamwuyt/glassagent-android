import SwiftUI

@main
struct GlassAgentApp: App {
    @Environment(\.scenePhase) private var phase
    @State private var app = AppModel.shared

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
                .tint(.orange)
                .preferredColorScheme(app.settings.theme.light ? .light : .dark)
                .onOpenURL { url in if url.host() == "assistant" { app.showAssistant = true } }
        }
        .onChange(of: phase) { _, now in
            switch now {
            case .active: app.link.wake()
            case .background:
                app.saveNow()
                app.link.enterBackground()
            default: break
            }
        }
    }
}
