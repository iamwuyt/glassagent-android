package com.glassagent.android

import android.app.Application
import com.glassagent.android.data.AppState

class GlassApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppState.init(this)
        com.glassagent.android.sound.Sounds.init(this)
        com.glassagent.android.assist.Assistant.init()
        com.glassagent.android.bridge.PcBridge.autoStart(this)
        com.glassagent.android.update.AppUpdater.onAppStart(this)
    }
}
