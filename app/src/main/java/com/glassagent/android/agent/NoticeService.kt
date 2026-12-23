package com.glassagent.android.agent

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import com.glassagent.android.bridge.PcBridge
import com.glassagent.android.data.AppState
import org.json.JSONObject

/**
 * Đọc thông báo mới để đưa lên góc màn hình máy tính, chỉ khi người dùng đã bật tính năng này và cấp quyền Truy cập thông báo.
 * Không lưu lại, không ghi nhật ký nội dung và không bao giờ gửi tin có mã xác minh.
 */
class NoticeService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!AppState.noticeToPc.value || !PcBridge.connected || System.currentTimeMillis() < quietUntil) return
        if (sbn.packageName == packageName || sbn.isOngoing) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.visibility == Notification.VISIBILITY_SECRET) return
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val text = (n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: n.extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().trim()
        if (title.isEmpty() && text.isEmpty() || secretive("$title\n$text")) return
        // Nhiều ứng dụng đăng lại cùng một thông báo mỗi khi cập nhật.
        val same = "${sbn.packageName}|$title|$text"
        if (same == last) return
        last = same
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault("Điện thoại")
        PcBridge.send("notice", JSONObject().put("app", app.take(60)).put("title", title.take(120)).put("text", text.take(400)))
    }

    companion object {
        private var last = ""

        /** Tạm không gửi tới mốc này, tính bằng mili giây. */
        @Volatile
        var quietUntil = 0L

        private val CODE = Regex("(?<![\\p{L}\\d])(?:\\d[ -]?){3,7}\\d(?![\\p{L}\\d])|(?<![\\p{L}\\d])[A-Z]-\\d{4,8}(?!\\d)")
        private val ABOUT_CODE = Regex(
            "\\botp\\b|m[ãa]\\s?pin|\\bpin\\b|m[ãa] (?:x[áa]c|b[ảa]o m[ậa]t|đăng nh[ậa]p|dang nhap|giao d[ịi]ch|k[íi]ch ho[ạa]t|c[ủu]a b[ạa]n|smart)|m[ậa]t kh[ẩa]u|x[áa]c (?:minh|th[ựu]c|nh[ậa]n)" +
                "|verif|passcode|password|(?:security|login|sign[ -]?in|access|one[ -]?time|auth\\w*|confirmation|your) (?:code|pin)|code is|2fa",
            RegexOption.IGNORE_CASE,
        )

        /** Có vẻ chứa mã xác minh hoặc mật khẩu. Thà bỏ sót một thông báo thường còn hơn để lộ mã. */
        fun secretive(text: String): Boolean = ABOUT_CODE.containsMatchIn(text) && (CODE.containsMatchIn(text) || Regex("m[ậa]t kh[ẩa]u|password|otp", RegexOption.IGNORE_CASE).containsMatchIn(text))

        fun granted(ctx: Context): Boolean = ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx)
    }
}
