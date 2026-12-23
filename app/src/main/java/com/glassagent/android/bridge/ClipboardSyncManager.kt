package com.glassagent.android.bridge

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.glassagent.android.agent.local.Clips
import com.glassagent.android.data.AppState
import org.json.JSONObject

object ClipboardSyncManager {
    @Volatile
    var lastFromPc: String = ""
    private var lastSent: String = ""
    private var cm: ClipboardManager? = null
    private var listener: ClipboardManager.OnPrimaryClipChangedListener? = null

    fun start(ctx: Context) {
        stop()
        val m = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm = m
        val l = ClipboardManager.OnPrimaryClipChangedListener {
            if (!AppState.syncClipboard.value) return@OnPrimaryClipChangedListener
            if (m.primaryClipDescription?.let(Clips::secret) == true) return@OnPrimaryClipChangedListener // mật khẩu chỉ ở lại máy này
            val t = readLocal(ctx)
            if (t.isNotEmpty() && t != lastFromPc && t != lastSent) pushToPc(t)
        }
        listener = l
        m.addPrimaryClipChangedListener(l)
    }

    fun stop() {
        listener?.let { cm?.removePrimaryClipChangedListener(it) }
        listener = null
    }

    fun readLocal(ctx: Context): String {
        return try {
            val m = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            m.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: ""
        } catch (e: Exception) {
            ""
        }
    }

    fun setLocal(ctx: Context, text: String) {
        val m = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        m.setPrimaryClip(ClipData.newPlainText("GlassAgent", text))
    }

    fun pushToPc(text: String): Boolean {
        lastSent = text
        val ok = PcBridge.send(
            "clipboard_sync",
            JSONObject().put("text", text).put("timestamp", System.currentTimeMillis()).put("source", "android"),
        )
        if (ok) AppState.log("PC", "Gửi clipboard sang PC (${text.length} ký tự)")
        return ok
    }
}
