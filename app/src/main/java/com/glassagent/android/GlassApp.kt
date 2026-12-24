package com.glassagent.android

import android.app.Application
import com.glassagent.android.data.AppState

class GlassApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppState.init(this)
        AppState.onSessionDeleted = com.glassagent.android.ui.ChatController::onSessionDeleted
        com.glassagent.android.sound.Sounds.init(this)
        com.glassagent.android.assist.Assistant.init()
        com.glassagent.android.mcp.McpHub.init()
        com.glassagent.android.agent.local.LocalActionRegistry.warmUp()
        com.glassagent.android.bridge.PcBridge.autoStart(this)
        com.glassagent.android.update.AppUpdater.onAppStart(this)
        com.glassagent.android.bug.BugReports.start(this)
        com.glassagent.android.widget.LumiWidgets.watch(this)
    }
}
