package com.glassagent.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.glassagent.android.agent.RunLog
import com.glassagent.android.bug.BugError
import com.glassagent.android.bug.BugReports
import com.glassagent.android.data.AppState
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Base64

private const val TOKEN = "github_pat_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

/** Kho GitHub giả, cùng luật với backend/tests/fake_github.py của PC. */
private class FakeHub : Dispatcher() {
    var private = true
    var push = true
    var broken = false
    val refs = HashMap(mapOf("heads/main" to "c0"))
    val blobs = HashMap<String, ByteArray>()
    val trees = HashMap(mapOf("t0" to emptyMap<String, ByteArray>()))
    val commits = HashMap(mapOf("c0" to "t0"))
    var writes = 0

    private fun json(code: Int, o: JSONObject = JSONObject()) = MockResponse().setResponseCode(code).setBody(o.toString())

    @Synchronized
    override fun dispatch(request: RecordedRequest): MockResponse {
        if (broken) return json(502)
        if (request.getHeader("Authorization") != "Bearer $TOKEN") return json(401)
        val body = runCatching { JSONObject(request.body.readUtf8()) }.getOrDefault(JSONObject())
        val full = request.path!!
        if (full == "/user") return json(200, JSONObject().put("login", "quyt"))
        val root = "/repos/quyt/glassagent-gop-y"
        if (!full.startsWith(root)) return json(404)
        val path = full.removePrefix(root)
        if (request.method == "GET") return when {
            path == "" -> json(200, JSONObject().put("full_name", "quyt/glassagent-gop-y").put("private", private).put("default_branch", "main").put("permissions", JSONObject().put("push", push)))
            path.startsWith("/git/ref/") -> refs[path.removePrefix("/git/ref/")]?.let { json(200, JSONObject().put("object", JSONObject().put("sha", it))) } ?: json(if (refs.isEmpty()) 409 else 404)
            else -> json(200, JSONObject().put("tree", JSONObject().put("sha", commits[path.removePrefix("/git/commits/")])))
        }
        val sha = "s${++writes}"
        when (path) {
            "/contents/README.md" -> refs["heads/main"] = "c0"
            "/git/blobs" -> blobs[sha] = Base64.getDecoder().decode(body.getString("content"))
            "/git/trees" -> trees[sha] = trees[body.getString("base_tree")]!! + body.getJSONArray("tree").let { a -> List(a.length()) { a.getJSONObject(it) } }.associate { it.getString("path") to blobs[it.getString("sha")]!! }
            "/git/commits" -> commits[sha] = body.getString("tree")
            "/git/refs" -> refs[body.getString("ref").removePrefix("refs/")] = body.getString("sha")
        }
        return json(201, JSONObject().put("sha", sha))
    }

    fun branch(id: String) = trees[commits[refs["heads/loi/$id"]]]!!
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class BugReportsTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val hub = FakeHub()
    private val server = MockWebServer().apply { dispatcher = hub }
    private val data = JSONObject(File("../lumi-doi-chieu/bug_pages.json").readText())

    @Before
    fun setUp() {
        AppState.init(ctx)
        server.start()
        BugReports.api = server.url("/").toString().trimEnd('/')
        AppState.keys.bugAccount = null
        BugReports.draft = BugReports.Draft()
        File(ctx.filesDir, "bao-loi").deleteRecursively()
    }

    @After
    fun tearDown() {
        AppState.keys.bugAccount = null
        runCatching { server.shutdown() }
    }

    private fun photo(): Uri {
        val f = File(ctx.cacheDir, "goc.jpg")
        f.outputStream().use { Bitmap.createBitmap(3000, 1000, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        ExifInterface(f.path).apply { setAttribute(ExifInterface.TAG_MAKE, "MAY-ANH-CUA-QUYT"); saveAttributes() }
        assertTrue(f.readBytes().toString(Charsets.ISO_8859_1).contains("MAY-ANH-CUA-QUYT"))
        return Uri.fromFile(f)
    }

    private fun refused(job: suspend () -> Unit): String = try {
        runBlocking { job() }
        ""
    } catch (e: BugError) {
        e.message.orEmpty()
    }

    private fun array(a: JSONArray) = List(a.length()) { a.getString(it) }

    @Test
    fun pageMatchesThePc() {
        val rows = data.getJSONArray("pages")
        for (i in 0 until rows.length()) rows.getJSONObject(i).let { assertEquals(it.getString("out"), BugReports.page(it.getJSONObject("report"), array(it.getJSONArray("images")))) }
        val titles = data.getJSONArray("titles")
        for (i in 0 until titles.length()) assertEquals(titles.getJSONArray(i).getString(1), BugReports.title(titles.getJSONArray(i).getString(0)))
    }

    @Test
    fun reportWithPictureBecomesItsOwnBranch() = runBlocking {
        BugReports.connect(ctx, " $TOKEN\n", "https://github.com/quyt/glassagent-gop-y")
        assertNull(BugReports.addImages(ctx, listOf(photo())))
        BugReports.draft = BugReports.draft.copy(text = "Nút gửi bị lệch")
        assertNull(BugReports.send(ctx, ""))
        val sent = BugReports.state.value.sent.single()
        assertTrue(BugReports.state.value.waiting.isEmpty())
        assertTrue(Regex("\\d{8}-\\d{6}-android-[0-9a-f]{4}").matches(sent.id))
        val files = hub.branch(sent.id)
        assertEquals(setOf("bao-loi/${sent.id}/bao-loi.md", "bao-loi/${sent.id}/anh-1.jpg"), files.keys)
        val page = files["bao-loi/${sent.id}/bao-loi.md"]!!.decodeToString()
        assertTrue(page, page.startsWith("# Lỗi: Nút gửi bị lệch\n") && "- Ứng dụng: Android\n" in page && "![anh-1.jpg](anh-1.jpg)" in page)
        val picture = files["bao-loi/${sent.id}/anh-1.jpg"]!!
        BitmapFactory.decodeByteArray(picture, 0, picture.size).let { assertEquals(2200 to 733, it.width to it.height) }
        assertFalse("MAY-ANH-CUA-QUYT" in picture.toString(Charsets.ISO_8859_1))
        assertEquals("" to 0, BugReports.draft.text to BugReports.draft.images.size)
    }

    @Test
    fun waitsWithoutAccountOrNetworkAndIsSentOnce() = runBlocking {
        BugReports.draft = BugReports.Draft(idea = true, text = "Thêm nút chép nhanh")
        assertTrue(BugReports.send(ctx, "")!!.startsWith("Nối kho"))
        hub.broken = true
        assertTrue(refused { BugReports.connect(ctx, TOKEN, BugReports.REPO) }.startsWith("GitHub đang bận"))
        hub.broken = false
        BugReports.connect(ctx, TOKEN, BugReports.REPO)
        val sent = BugReports.state.value.sent.single()
        val before = hub.writes
        BugReports.flush(ctx)
        assertEquals(before, hub.writes)
        assertTrue(hub.branch(sent.id).values.single().decodeToString().startsWith("# Góp ý: Thêm nút chép nhanh\n"))

        hub.broken = true
        BugReports.draft = BugReports.Draft(text = "Mất mạng")
        assertTrue(BugReports.send(ctx, "")!!.startsWith("GitHub đang bận"))
        hub.broken = false
        BugReports.flush(ctx)
        assertEquals(listOf("Mất mạng", "Thêm nút chép nhanh"), BugReports.state.value.sent.map { it.title })
    }

    @Test
    fun emptyRepoGetsAFirstPage() = runBlocking {
        hub.refs.clear()
        BugReports.connect(ctx, TOKEN, BugReports.REPO)
        assertEquals("c0", hub.refs["heads/main"])
        assertEquals("quyt/glassagent-gop-y", BugReports.state.value.repo)
    }

    @Test
    fun unsafePlacesAreRefused() {
        assertTrue(refused { BugReports.connect(ctx, "ngan", "") }.startsWith("Mã truy cập GitHub chưa đúng"))
        assertTrue(refused { BugReports.connect(ctx, TOKEN, "a b") }.startsWith("Tên kho chưa đúng"))
        assertTrue(refused { BugReports.connect(ctx, TOKEN.replace('a', 'b'), "") }.contains("sai hoặc đã hết hạn"))
        hub.push = false
        assertTrue(refused { BugReports.connect(ctx, TOKEN, "") }.contains("chưa có quyền ghi"))
        hub.push = true
        hub.private = false
        assertTrue(refused { BugReports.connect(ctx, TOKEN, "") }.contains("công khai"))
        assertNull(AppState.keys.bugAccount)
        assertTrue(refused { BugReports.send(ctx, "") }.startsWith("Bạn viết vài chữ"))
        assertEquals(0, hub.writes)
    }

    @Test
    fun repoMadePublicLaterGetsNothing() = runBlocking {
        BugReports.connect(ctx, TOKEN, "")
        hub.private = false
        BugReports.draft = BugReports.Draft(text = "Chuyện riêng")
        assertTrue(BugReports.send(ctx, "")!!.contains("công khai"))
        assertEquals(0, hub.writes)
    }

    @Test
    fun accountFromAnotherDeviceNeverReplacesOurs() {
        val given = JSONObject().put("token", TOKEN).put("repo", "quyt/glassagent-gop-y")
        for (bad in listOf(null, JSONObject(), JSONObject().put("token", TOKEN).put("repo", "../a/b"), JSONObject().put("token", "x").put("repo", "a/b"))) assertFalse(BugReports.adopt(ctx, bad))
        assertNull(BugReports.share())
        assertTrue(BugReports.adopt(ctx, given))
        assertFalse(BugReports.adopt(ctx, JSONObject().put("token", TOKEN).put("repo", "nguoi/khac")))
        assertEquals(given.toString(), BugReports.share().toString())
    }

    @Test
    fun logIsTextOnly() {
        RunLog.saveLocal(ctx, "bật đèn pin", "phien-1", System.currentTimeMillis(), "Đèn pin", false, "Máy không có đèn", RunLog.Tier.GREEN)
        val log = BugReports.log(ctx, "phien-1")
        assertTrue(log, "bật đèn pin" in log && "Đèn pin (lỗi)" in log)
        assertEquals("", BugReports.log(ctx, "phien-khac"))
    }
}
