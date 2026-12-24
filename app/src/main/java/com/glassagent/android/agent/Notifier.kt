package com.glassagent.android.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat

/** Thông báo quan trọng (Trợ năng bị tắt, cần bật lại) — mở thẳng màn Trợ năng khi bấm. */
object Notifier {
    private const val CHANNEL = "glass_alert"

    /** [open]: màn hình mở ra khi bấm, mặc định là trang Trợ năng. */
    fun alert(ctx: Context, title: String, text: String, open: Intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), id: Int = 4242) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "GlassAgent cảnh báo", NotificationManager.IMPORTANCE_HIGH))
            }
            val pi = PendingIntent.getActivity(
                ctx, id, open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(id, n)
        } catch (_: Exception) {
        }
    }

    fun clear(ctx: Context, id: Int) = (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(id)
}
