package com.glassagent.android.assist

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.glassagent.android.R
import com.glassagent.android.agent.AgentRuntime
import com.glassagent.android.bridge.PcBridge

/** Ô "Điều khiển PC": mở khung nghe, câu nói được gửi thẳng cho máy tính. */
class PcTileService : AssistTileService() {
    override fun beforeOpen() = Assistant.askForPc()
}

/** Ô "Dừng nhanh": dừng Agent trên máy này và lệnh đang chạy trên máy tính. Không cần mở khóa. */
class StopTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = if (AgentRuntime.ui.value.running || PcBridge.running().isNotEmpty()) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        AgentRuntime.stop()
        PcBridge.stopCommands()
        onStartListening()
    }
}

/** Ba ô của Lumi trong bảng cài đặt nhanh. */
enum class QuickTile(val title: String, val service: Class<out TileService>, val icon: Int) {
    LUMI("Trợ lý", AssistTileService::class.java, R.drawable.ic_assist),
    PC("Điều khiển PC", PcTileService::class.java, R.drawable.ic_tile_pc),
    STOP("Dừng nhanh", StopTileService::class.java, R.drawable.ic_bar_stop);

    /** Android hỏi người dùng rồi tự thêm ô. [done] nhận true khi ô đã có trong bảng. */
    @RequiresApi(33)
    fun add(ctx: Context, done: (Boolean) -> Unit) {
        val bar = ctx.getSystemService(StatusBarManager::class.java) ?: return done(false)
        bar.requestAddTileService(ComponentName(ctx, service), title, Icon.createWithResource(ctx, icon), ctx.mainExecutor) {
            done(it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)
        }
    }

    companion object {
        val canAdd: Boolean get() = Build.VERSION.SDK_INT >= 33
    }
}
