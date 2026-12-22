package com.glassagent.android.bridge

import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Địa chỉ cầu nối PC của lần ghép nối hiện tại; deviceId do PC cấp trong auth_ok.
 * [fp] khác rỗng: [port] là cổng mã hóa, chỉ tin chứng chỉ có dấu vân tay này.
 */
data class PcEndpoint(val host: String, val port: Int, val token: String, val deviceId: String = "", val fp: String = "") {
    val secure: Boolean get() = fp.isNotEmpty()
}

/** PC trả lời từ chối (sai mã, đã hủy, hết chỗ...): không thử lại, hiện thẳng [message]. */
class PcRefusedException(val code: Int, message: String) : Exception(message)

/** Không ghi được vào bộ nhớ điện thoại: thử lại qua mạng cũng vô ích. */
class SaveFailedException(message: String) : Exception(message)

/**
 * Chuyển ảnh/video với PC qua HTTP trên cổng cầu nối (docs/giao-thuc-mobile-bridge.md 4.10).
 * Không phụ thuộc Android nên kiểm thử được trên JVM.
 */
class FileTransferHttp(
    private val client: OkHttpClient,
    private val retryDelayMs: Long = 1000,
) {
    /** Gửi một tệp lên PC, trả về tên tệp PC đã lưu. [size] < 0 khi không biết trước dung lượng. */
    fun upload(
        ep: PcEndpoint,
        id: String,
        name: String,
        mime: String,
        size: Long,
        open: () -> InputStream,
        /** Máy nhận: id trong peer_list, "all", hoặc rỗng = PC. */
        to: String = "",
        onCall: (Call) -> Unit = {},
        onProgress: (Long) -> Unit = {},
    ): String {
        val body = object : RequestBody() {
            override fun contentType() = mime.toMediaTypeOrNull()
            override fun contentLength() = if (size > 0) size else -1L
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                val buf = ByteArray(BLOCK)
                var sent = 0L
                open().use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        sink.write(buf, 0, n)
                        sent += n
                        onProgress(sent)
                    }
                }
            }
        }
        val url = url(ep, "upload").newBuilder()
            .addQueryParameter("id", id)
            .addQueryParameter("name", name)
            .addQueryParameter("size", size.coerceAtLeast(0).toString())
            .apply { if (to.isNotEmpty() && to != Peer.PC) addQueryParameter("to", to) }
            .build()
        // Expect: PC từ chối (sai mã, hết chỗ, đang tắt nhận) trước khi điện thoại đẩy cả video lên.
        val call = http(ep).newCall(request(ep, url).header("Expect", "100-continue").post(body).build())
        onCall(call)
        return call.execute().use { res ->
            val o = parse(res.body?.string())
            if (!res.isSuccessful) throw refused(res.code, o)
            o.optString("name", name)
        }
    }

    /**
     * Tải một tệp PC vừa mời nhận. Rớt Wi-Fi giữa chừng thì tải tiếp từ byte đã có (Range), không tải lại từ đầu.
     */
    fun download(
        ep: PcEndpoint,
        id: String,
        size: Long,
        out: OutputStream,
        onCall: (Call) -> Unit = {},
        isCanceled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ) {
        var done = 0L
        var failures = 0
        while (done < size) {
            val before = done
            try {
                val req = request(ep, url(ep, "download", id))
                if (done > 0) req.header("Range", "bytes=$done-")
                val call = http(ep).newCall(req.build())
                onCall(call)
                call.execute().use { res ->
                    if (!res.isSuccessful) throw refused(res.code, parse(res.body?.string()))
                    if (done > 0 && res.code != 206) throw PcRefusedException(res.code, "PC không hỗ trợ tải tiếp.")
                    val ins = res.body?.byteStream() ?: throw IOException("PC không gửi dữ liệu")
                    val buf = ByteArray(BLOCK)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        try {
                            out.write(buf, 0, n)
                        } catch (e: IOException) {
                            throw SaveFailedException("Không ghi được vào bộ nhớ máy: ${e.message?.take(80)}")
                        }
                        done += n
                        onProgress(done)
                    }
                }
                if (done < size) throw IOException("Thiếu dữ liệu ($done/$size byte)")
            } catch (e: IOException) {
                if (isCanceled()) throw e
                failures = if (done > before) 1 else failures + 1
                if (failures > MAX_RETRIES) throw e
                Thread.sleep(retryDelayMs * failures)
            }
        }
        if (done != size) throw SaveFailedException("Dung lượng tệp không khớp ($done/$size byte)")
    }

    /** Báo PC trạng thái tệp: waiting (đã nhận lời mời), done, error, canceled. */
    fun report(ep: PcEndpoint, id: String, state: String, message: String = "") {
        val body = JSONObject().put("state", state).put("message", message).toString().toRequestBody("application/json".toMediaType())
        http(ep).newCall(request(ep, url(ep, "status", id)).post(body).build()).execute().close()
    }

    private fun http(ep: PcEndpoint) = if (ep.secure) PinnedTls.client(client, ep.fp) else client

    private fun url(ep: PcEndpoint, vararg path: String): HttpUrl {
        val b = HttpUrl.Builder().scheme(if (ep.secure) "https" else "http").host(ep.host).port(ep.port).addPathSegment("files")
        path.forEach { b.addPathSegment(it) }
        return b.build()
    }

    private fun request(ep: PcEndpoint, url: HttpUrl) =
        Request.Builder().url(url).header("X-Glass-Token", ep.token).header("X-Glass-Device", ep.deviceId)

    private fun parse(text: String?): JSONObject = try {
        JSONObject(text.orEmpty())
    } catch (_: Exception) {
        JSONObject()
    }

    private fun refused(code: Int, o: JSONObject): PcRefusedException {
        val fromPc = o.optString("error", "")
        // Bản PC cũ chưa có đường dẫn /files nên trả 404 không kèm lời giải thích.
        val msg = if (fromPc.isNotBlank()) fromPc
        else if (code == 404) "PC chưa hỗ trợ chuyển ảnh, video. Hãy cập nhật GlassAgent trên PC."
        else "PC báo lỗi HTTP $code"
        return PcRefusedException(code, msg)
    }

    companion object {
        private const val BLOCK = 64 * 1024
        private const val MAX_RETRIES = 5
        private val EXT = mapOf(
            "image/jpeg" to "jpg", "image/png" to "png", "image/gif" to "gif", "image/webp" to "webp",
            "image/heic" to "heic", "image/heif" to "heif", "image/avif" to "avif", "image/bmp" to "bmp",
            "image/x-adobe-dng" to "dng", "video/mp4" to "mp4", "video/quicktime" to "mov", "video/webm" to "webm",
            "video/3gpp" to "3gp", "video/x-matroska" to "mkv", "video/x-msvideo" to "avi", "video/mp2ts" to "ts",
        )

        /** Bỏ đường dẫn và ký tự cấm; thêm đuôi tệp theo MIME nếu thư viện ảnh trả tên không có đuôi. */
        fun cleanName(raw: String, mime: String): String {
            val base = raw.substringAfterLast('/').substringAfterLast('\\')
                .map { if (it < ' ' || it in "<>:\"|?*") '_' else it }.joinToString("").trim(' ', '.').takeLast(120)
                .ifEmpty { if (mime.startsWith("video/")) "video" else "anh" }
            val hasExt = Regex("\\.[A-Za-z0-9]{2,5}$").containsMatchIn(base)
            val ext = EXT[mime]
            return if (hasExt || ext == null) base else "$base.$ext"
        }
    }
}
