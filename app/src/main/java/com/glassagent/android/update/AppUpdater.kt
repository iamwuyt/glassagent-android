package com.glassagent.android.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import com.glassagent.android.BuildConfig
import com.glassagent.android.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Địa chỉ bản phát hành APK do CI đăng (để biến để bộ kiểm thử trỏ sang máy chủ giả). */
object UpdateEndpoints {
    private const val BASE = "https://github.com/iamwuyt/glassagent-android/releases/download/latest-debug"
    var versionUrl = "$BASE/version.json"
    var assetBase = BASE

    fun reset() {
        versionUrl = "$BASE/version.json"
        assetBase = BASE
    }
}

data class RemoteVersion(
    val sha: String,
    val run: Int,
    val builtAt: String,
    val message: String,
    val asset: String,
    val sha256: String,
    val size: Long,
)

/** Phần logic thuần (không cần Android) để kiểm thử trên JVM. */
object UpdateLogic {
    fun parse(json: String): RemoteVersion {
        val o = JSONObject(json)
        return RemoteVersion(
            sha = o.optString("sha"),
            run = o.optInt("run"),
            builtAt = o.optString("builtAt"),
            message = o.optString("message").lineSequence().firstOrNull().orEmpty(),
            asset = o.optString("asset").ifBlank { "glass-agent.apk" },
            sha256 = o.optString("sha256").lowercase(),
            size = o.optLong("size"),
        )
    }

    /** Có bản mới không: so số bản CI nếu cả hai đều có, nếu không thì so mã commit. */
    fun hasUpdate(currentRun: Int, currentSha: String, remote: RemoteVersion): Boolean {
        if (remote.sha.isBlank() && remote.run <= 0) return false
        if (currentRun > 1 && remote.run > 0) return remote.run > currentRun
        return currentSha.isBlank() || remote.sha != currentSha
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Lời giải thích dễ hiểu cho mã lỗi của PackageInstaller. */
    fun installError(status: Int, raw: String?): String = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "Bạn đã huỷ cài đặt. Bấm Cập nhật để thử lại."
        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
            "Bản GlassAgent đang cài được ký bằng khóa khác nên không cài đè được. Cần gỡ app và cài bản mới 1 lần (tải ở trang GitHub latest-debug); từ đó về sau nút Cập nhật sẽ cài đè được."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Điện thoại không đủ bộ nhớ để cài bản mới."
        PackageInstaller.STATUS_FAILURE_INVALID -> "Tệp APK tải về bị hỏng. Bấm Cập nhật để tải lại."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android đã chặn cài đặt (Play Protect hoặc chính sách máy)."
        else -> "Cài đặt thất bại" + (raw?.let { ": $it" } ?: ".")
    }
}

/** Tab Cài đặt > Cập nhật: kiểm tra, tải APK mới nhất từ GitHub và cài đè. */
object AppUpdater {
    enum class Phase { Idle, Checking, UpToDate, Available, Downloading, NeedPermission, Installing, Done, Error }

    var phase by mutableStateOf(Phase.Idle)
        private set
    var message by mutableStateOf("")
        private set
    var percent by mutableStateOf(0)
        private set
    var remote by mutableStateOf<RemoteVersion?>(null)
        private set
    var justUpdated by mutableStateOf(false)
        private set

    val currentRun: Int get() = BuildConfig.BUILD_RUN
    val currentSha: String get() = BuildConfig.GIT_SHA

    private const val PREFS = "glass_update"
    private const val CHANNEL = "glass_update"
    const val ACTION_INSTALL_STATUS = "com.glassagent.android.UPDATE_INSTALL_STATUS"

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private fun set(p: Phase, msg: String, pct: Int = percent) {
        phase = p
        message = msg
        percent = pct
    }

    /** Gọi khi app mở: nếu vừa cài xong bản mới thì đánh dấu để tab Cập nhật báo "đã cập nhật xong". */
    fun onAppStart(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pendingRun = sp.getInt("pendingRun", 0)
        val pendingSha = sp.getString("pendingSha", "").orEmpty()
        if (pendingRun <= 0 && pendingSha.isBlank()) return
        val ok = (pendingRun > 0 && currentRun >= pendingRun) || (pendingSha.isNotBlank() && pendingSha == currentSha)
        if (ok) {
            justUpdated = true
            set(Phase.Done, "Đã cập nhật xong. Đang chạy bản mới nhất #$currentRun.", 100)
            sp.edit().remove("pendingRun").remove("pendingSha").apply()
        }
    }

    suspend fun check(): RemoteVersion? = withContext(Dispatchers.IO) {
        set(Phase.Checking, "Đang kiểm tra bản mới trên GitHub…", 0)
        try {
            val req = Request.Builder().url(UpdateEndpoints.versionUrl).header("Cache-Control", "no-cache").build()
            val body = client.newCall(req).execute().use { r ->
                if (r.code == 404) throw IllegalStateException("Chưa có bản phát hành mới trên GitHub. Hãy thử lại sau vài phút.")
                if (!r.isSuccessful) throw IllegalStateException("GitHub trả lỗi ${r.code}.")
                r.body?.string().orEmpty()
            }
            val v = UpdateLogic.parse(body)
            remote = v
            if (UpdateLogic.hasUpdate(currentRun, currentSha, v)) {
                set(Phase.Available, "Có bản mới #${v.run}: ${v.message}", 0)
            } else {
                set(Phase.UpToDate, "Bạn đang dùng bản mới nhất (#$currentRun).", 100)
            }
            v
        } catch (e: Exception) {
            set(Phase.Error, "Không kiểm tra được: " + (e.message ?: e.javaClass.simpleName))
            null
        }
    }

    /** Tải APK về bộ nhớ tạm của app, kiểm SHA-256. Trả về tệp, hoặc null nếu lỗi. */
    suspend fun download(dir: File, v: RemoteVersion): File? = withContext(Dispatchers.IO) {
        set(Phase.Downloading, "Đang tải bản mới…", 0)
        try {
            dir.mkdirs()
            val out = File(dir, "GlassAgent-update.apk")
            val tmp = File(dir, "GlassAgent-update.apk.part")
            val req = Request.Builder().url(UpdateEndpoints.assetBase + "/" + v.asset).build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IllegalStateException("Tải APK thất bại (HTTP ${r.code}).")
                val body = r.body ?: throw IllegalStateException("Tệp APK rỗng.")
                val total = body.contentLength().takeIf { it > 0 } ?: v.size
                body.byteStream().use { ins ->
                    tmp.outputStream().use { os ->
                        val buf = ByteArray(64 * 1024)
                        var got = 0L
                        var last = -1
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            os.write(buf, 0, n)
                            got += n
                            val pct = if (total > 0) ((got * 100) / total).toInt() else 0
                            if (pct != last) {
                                last = pct
                                set(Phase.Downloading, "Đang tải bản mới… %.1f MB".format(got / 1048576.0), pct)
                            }
                        }
                    }
                }
            }
            if (v.sha256.isNotBlank() && UpdateLogic.sha256(tmp) != v.sha256) {
                tmp.delete()
                throw IllegalStateException("Tệp tải về bị lỗi (sai SHA-256). Bấm Cập nhật để tải lại.")
            }
            if (out.exists()) out.delete()
            tmp.renameTo(out)
            out
        } catch (e: Exception) {
            set(Phase.Error, e.message ?: "Tải thất bại.")
            null
        }
    }

    /** Toàn bộ quy trình: kiểm tra (nếu cần) → tải → cài. */
    suspend fun update(ctx: Context) {
        val app = ctx.applicationContext
        val v = remote ?: check() ?: return
        if (!UpdateLogic.hasUpdate(currentRun, currentSha, v)) {
            set(Phase.UpToDate, "Bạn đang dùng bản mới nhất (#$currentRun).", 100)
            return
        }
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            set(Phase.NeedPermission, "Cần cho phép GlassAgent cài ứng dụng: bật \"Cho phép từ nguồn này\" rồi quay lại bấm Cập nhật.")
            openInstallPermission(app)
            return
        }
        val apk = download(File(app.cacheDir, "update"), v) ?: return
        install(app, apk, v)
    }

    fun openInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        try {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: Exception) {
        }
    }

    private suspend fun install(ctx: Context, apk: File, v: RemoteVersion) = withContext(Dispatchers.IO) {
        set(Phase.Installing, "Đang cài bản mới #${v.run}… Android sẽ hỏi xác nhận, bấm Cập nhật/Cài đặt.", 100)
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt("pendingRun", v.run).putString("pendingSha", v.sha).apply()
            val pi = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = pi.createSession(params)
            pi.openSession(id).use { s ->
                apk.inputStream().use { ins ->
                    s.openWrite("base.apk", 0, apk.length()).use { os ->
                        ins.copyTo(os, 64 * 1024)
                        s.fsync(os)
                    }
                }
                val intent = Intent(ACTION_INSTALL_STATUS).setPackage(ctx.packageName)
                    .setClass(ctx, UpdateInstallReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val sender = PendingIntent.getBroadcast(ctx, 4711, intent, flags)
                s.commit(sender.intentSender)
            }
        } catch (e: Exception) {
            set(Phase.Error, "Không cài được: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    /** Kết quả cài từ UpdateInstallReceiver. */
    fun onInstallStatus(ctx: Context, status: Int, msg: String?) {
        if (status == PackageInstaller.STATUS_SUCCESS) {
            set(Phase.Done, "Cập nhật xong. Mở lại GlassAgent để dùng bản mới.", 100)
            return
        }
        val text = UpdateLogic.installError(status, msg)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("pendingRun").remove("pendingSha").apply()
        set(Phase.Error, text)
        notify(ctx, "Cập nhật GlassAgent chưa xong", text)
    }

    /** Gọi từ BootReceiver khi Android báo app vừa được cài đè (MY_PACKAGE_REPLACED). */
    fun onPackageReplaced(ctx: Context) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (sp.getInt("pendingRun", 0) <= 0 && sp.getString("pendingSha", "").isNullOrBlank()) return
        notify(ctx, "GlassAgent đã cập nhật xong", "Đang có bản mới nhất #$currentRun. Chạm để mở app.")
    }

    private fun notify(ctx: Context, title: String, text: String) {
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "GlassAgent cập nhật", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(
                ctx, 4712, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            nm.notify(4713, n)
        } catch (_: Exception) {
        }
    }
}
