package com.glassagent.android.bug

import com.glassagent.android.ai.Http
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Base64

/** Không gửi được, kèm lời giải thích cho người dùng. */
open class BugError(message: String) : Exception(message)

/** Lỗi mạng: giữ lại, lát nữa tự gửi. */
class BugOffline(message: String) : BugError(message)

/** Kho góp ý trên GitHub, cùng cách ghi với PC (backend/bug_report.py) và iPhone (BugReport.swift). */
class BugHub(private val token: String, private val api: String) {
    class Reply(val code: Int, val json: JSONObject) {
        val ok get() = code in 200..299
    }

    private fun call(method: String, path: String, body: JSONObject? = null, vararg ok: Int): Reply {
        val request = Request.Builder().url(api + path).header("Authorization", "Bearer $token").header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28").header("User-Agent", "GlassAgent")
            .method(method, body?.toString()?.toRequestBody("application/json".toMediaType())).build()
        try {
            Http.client.newCall(request).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (res.isSuccessful || res.code in ok) return Reply(res.code, runCatching { JSONObject(text) }.getOrDefault(JSONObject()))
                val limited = res.code == 429 || res.code == 403 && res.header("x-ratelimit-remaining") == "0"
                if (res.code >= 500 || limited) throw BugOffline("GitHub đang bận. Mình giữ lại và tự gửi sau ít phút.")
                throw BugError(
                    when (res.code) {
                        401 -> "Mã truy cập GitHub sai hoặc đã hết hạn. Bạn tạo mã mới rồi dán lại nhé."
                        403 -> NO_WRITE
                        404 -> "Không thấy kho góp ý. Kiểm tra tên kho và mã truy cập có được chọn đúng kho đó không."
                        else -> "GitHub từ chối (mã ${res.code})."
                    },
                )
            }
        } catch (_: IOException) {
            throw BugOffline("Chưa ra được GitHub. Mình giữ lại và tự gửi khi có mạng.")
        }
    }

    /** Tìm kho, chắc chắn kho riêng tư và ghi được. Kho còn trống thì viết tệp giới thiệu để có nhánh chính. Trả về tên đủ và nhánh chính. */
    fun check(name: String): Pair<String, String> = readable {
        val full = if ("/" in name) name else call("GET", "/user").json.getString("login") + "/" + name
        val info = call("GET", "/repos/$full").json
        if (!info.optBoolean("private")) throw BugError("Kho này đang công khai, ai cũng xem được ảnh bạn gửi. Hãy đổi kho sang Private rồi thử lại.")
        if (info.optJSONObject("permissions")?.optBoolean("push", true) == false) throw BugError(NO_WRITE)
        val repo = info.getString("full_name")
        val branch = info.optString("default_branch").ifEmpty { "main" }
        if (!call("GET", "/repos/$repo/git/ref/heads/$branch", null, 404, 409).ok) {
            call("PUT", "/repos/$repo/contents/README.md", JSONObject().put("message", "Tạo kho góp ý").put("content", encode(README.toByteArray())))
        }
        repo to branch
    }

    /** Một nhánh mới, một commit, đủ tệp. Gửi lại cùng mã thì không tạo thêm. Trả về địa chỉ xem. */
    fun push(name: String, key: String, title: String, files: List<Pair<String, ByteArray>>): String = readable {
        val (repo, main) = check(name)
        val root = "/repos/$repo/git"
        val url = "https://github.com/$repo/tree/loi/$key/bao-loi/$key"
        if (call("GET", "$root/ref/heads/loi/$key", null, 404).ok) return@readable url
        val parent = call("GET", "$root/ref/heads/$main").json.getJSONObject("object").getString("sha")
        val base = call("GET", "$root/commits/$parent").json.getJSONObject("tree").getString("sha")
        val tree = JSONArray()
        for ((file, data) in files) {
            val blob = call("POST", "$root/blobs", JSONObject().put("content", encode(data)).put("encoding", "base64")).json.getString("sha")
            tree.put(JSONObject().put("path", "bao-loi/$key/$file").put("mode", "100644").put("type", "blob").put("sha", blob))
        }
        val made = call("POST", "$root/trees", JSONObject().put("base_tree", base).put("tree", tree)).json.getString("sha")
        val commit = call("POST", "$root/commits", JSONObject().put("message", title).put("tree", made).put("parents", JSONArray().put(parent))).json.getString("sha")
        call("POST", "$root/refs", JSONObject().put("ref", "refs/heads/loi/$key").put("sha", commit), 422)
        url
    }

    private fun <T> readable(job: () -> T): T = try {
        job()
    } catch (_: JSONException) {
        throw BugOffline("GitHub trả lời lạ. Mình giữ lại và tự gửi sau ít phút.")
    }

    private fun encode(data: ByteArray) = Base64.getEncoder().encodeToString(data)

    private companion object {
        const val NO_WRITE = "Mã truy cập chưa có quyền ghi. Khi tạo mã, chọn Contents: Read and write."
        const val README = "# Góp ý và báo lỗi GlassAgent\n\nMỗi báo lỗi nằm ở một nhánh riêng tên `loi/<mã>`, trong thư mục `bao-loi/<mã>/`: tệp `bao-loi.md` và các ảnh.\n" +
            "Nhánh nào đã sửa xong thì xóa đi.\n"
    }
}
