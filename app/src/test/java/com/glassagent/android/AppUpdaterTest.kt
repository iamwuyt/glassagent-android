package com.glassagent.android

import android.content.pm.PackageInstaller
import com.glassagent.android.update.AppUpdater
import com.glassagent.android.update.RemoteVersion
import com.glassagent.android.update.UpdateEndpoints
import com.glassagent.android.update.UpdateLogic
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** Tab Cập nhật: đọc version.json, so phiên bản, tải APK và kiểm SHA-256 (máy chủ giả, không gọi mạng). */
class AppUpdaterTest {
    private lateinit var server: MockWebServer
    private val apk = ByteArray(200_000) { (it % 251).toByte() }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun version(run: Int, sha256: String = sha(apk)) = JSONObject()
        .put("sha", "b".repeat(40)).put("run", run).put("builtAt", "2026-12-19T00:00:00Z")
        .put("message", "Thêm tab Cập nhật\n\nchi tiết").put("asset", "app-debug.apk")
        .put("sha256", sha256).put("size", apk.size).toString()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        UpdateEndpoints.versionUrl = server.url("/latest-debug/version.json").toString()
        UpdateEndpoints.assetBase = server.url("/latest-debug").toString().trimEnd('/')
    }

    @After
    fun tearDown() {
        server.shutdown()
        UpdateEndpoints.reset()
    }

    @Test
    fun parseVersionJson() {
        val v = UpdateLogic.parse(version(42))
        assertEquals(42, v.run)
        assertEquals("Thêm tab Cập nhật", v.message)
        assertEquals("app-debug.apk", v.asset)
        assertEquals(sha(apk), v.sha256)
    }

    @Test
    fun compareVersions() {
        val r = RemoteVersion("b".repeat(40), 42, "", "", "app-debug.apk", "", 0)
        assertTrue(UpdateLogic.hasUpdate(41, "a".repeat(40), r))
        assertFalse(UpdateLogic.hasUpdate(42, "b".repeat(40), r))
        assertFalse("bản cũ hơn không được coi là bản mới", UpdateLogic.hasUpdate(50, "c".repeat(40), r))
        // Bản build tại máy (số bản 1, không có mã commit) luôn được mời cập nhật
        assertTrue(UpdateLogic.hasUpdate(1, "", r))
        assertFalse(UpdateLogic.hasUpdate(1, "", r.copy(sha = "", run = 0)))
    }

    @Test
    fun installErrorsAreReadable() {
        assertTrue(UpdateLogic.installError(PackageInstaller.STATUS_FAILURE_CONFLICT, null).contains("gỡ app"))
        assertTrue(UpdateLogic.installError(PackageInstaller.STATUS_FAILURE_ABORTED, null).contains("huỷ"))
        assertTrue(UpdateLogic.installError(PackageInstaller.STATUS_FAILURE_STORAGE, null).contains("bộ nhớ"))
    }

    @Test
    fun checkFindsNewVersion() = runBlocking {
        server.enqueue(MockResponse().setBody(version(9999)))
        val v = AppUpdater.check()
        assertNotNull(v)
        assertEquals(AppUpdater.Phase.Available, AppUpdater.phase)
        assertTrue(AppUpdater.message.contains("#9999"))
    }

    @Test
    fun checkWithoutReleaseExplainsClearly() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        assertNull(AppUpdater.check())
        assertEquals(AppUpdater.Phase.Error, AppUpdater.phase)
        assertTrue(AppUpdater.message.contains("Chưa có bản phát hành"))
    }

    @Test
    fun downloadVerifiesSha256() = runBlocking {
        val dir = Files.createTempDirectory("upd").toFile()
        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val ok = AppUpdater.download(dir, UpdateLogic.parse(version(7)))
        assertNotNull(ok)
        assertTrue(ok!!.readBytes().contentEquals(apk))
        assertEquals("/latest-debug/app-debug.apk", server.takeRequest().path)

        server.enqueue(MockResponse().setBody(Buffer().write(apk)))
        val bad = AppUpdater.download(dir, UpdateLogic.parse(version(7, sha256 = "f".repeat(64))))
        assertNull(bad)
        assertEquals(AppUpdater.Phase.Error, AppUpdater.phase)
        assertTrue(AppUpdater.message.contains("SHA-256"))
        assertFalse(File(dir, "GlassAgent-update.apk.part").exists())
    }
}
