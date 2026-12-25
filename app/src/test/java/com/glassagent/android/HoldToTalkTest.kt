package com.glassagent.android

import android.Manifest
import android.content.ComponentName
import android.content.pm.ResolveInfo
import android.content.pm.ServiceInfo
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import com.glassagent.android.ui.components.Ear
import com.glassagent.android.overlay.AppForeground
import com.glassagent.android.ui.components.Perms
import com.glassagent.android.ui.components.VoiceController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.Duration

/** Giữ nút để nói: lần nào giữ cũng phải nghe, ngừng một nhịp không mất chữ, hỏng thì phải nói lý do. */
class HoldToTalkTest : LocalDevice() {
    private val sent = ArrayList<String>()
    private var draft = ""
    private lateinit var voice: VoiceController

    @Before fun open() {
        shadowOf(ctx).grantPermissions(Manifest.permission.RECORD_AUDIO)
        service("com.hang.may", "Tai")
        voice = VoiceController(ctx, { sent.add(it) }, { draft = it })
    }

    @After fun close() {
        voice.destroy()
        Perms.ask = null
    }

    private fun service(pkg: String, name: String) = shadowOf(ctx.packageManager).addResolveInfoForIntent(
        Intent(RecognitionService.SERVICE_INTERFACE),
        ResolveInfo().apply { serviceInfo = ServiceInfo().apply { packageName = pkg; this.name = name } },
    )

    private fun rec(): SpeechRecognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
    private fun later(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun words(t: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(t)) }
    private fun says(t: String) = shadowOf(rec()).triggerOnPartialResults(words(t))
    private fun ends(t: String) = shadowOf(rec()).triggerOnResults(words(t))
    private fun breaks(code: Int) = shadowOf(rec()).triggerOnError(code)
    private fun press() { voice.start(); idle() }

    @Test fun everyHoldUsesTheSameConnection() {
        press()
        val first = rec()
        for (w in listOf("một", "hai", "ba")) {
            if (!voice.holding) press()
            assertTrue(voice.holding)
            says(w)
            assertEquals(w, draft)
            voice.release()
            assertTrue("chờ nốt kết quả", voice.holding)
            ends("$w rồi")
            assertFalse(voice.holding)
            later(500)
        }
        assertEquals(listOf("một rồi", "hai rồi", "ba rồi"), sent)
        assertSame("không hủy rồi nối lại", first, rec())
        later(31_000)
        press()
        assertNotSame("để lâu thì đã trả dịch vụ lại cho máy", first, rec())
    }

    @Test fun lostConnectionIsRetriedWhileHolding() {
        press()
        val first = rec()
        breaks(SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
        assertTrue(voice.holding)
        later(600)
        assertNotSame(first, rec())
        says("mở nhạc")
        voice.release()
        ends("mở nhạc")
        assertEquals(listOf("mở nhạc"), sent)
        assertEquals("", voice.problem)
    }

    @Test fun pausesDoNotSendOrLoseWords() {
        press()
        says("nhắn mẹ")
        ends("nhắn mẹ")
        assertTrue("còn giữ thì chưa gửi", sent.isEmpty() && voice.holding)
        later(200)
        breaks(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        later(200)
        says("tối nay con về")
        assertEquals("nhắn mẹ tối nay con về", draft)
        voice.release()
        breaks(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals("chữ đã hiện thì vẫn gửi", listOf("nhắn mẹ tối nay con về"), sent)
        // Thả tay đúng lúc nghỉ giữa hai đoạn.
        press()
        ends("một")
        voice.release()
        assertEquals("một", sent.last())
        assertFalse(voice.holding)
    }

    @Test fun lockKeepsListeningButNotForever() {
        press()
        voice.lock()
        ends("câu dài")
        assertTrue(voice.locked && sent.isEmpty())
        repeat(5) {
            later(200)
            breaks(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        }
        assertEquals(listOf("câu dài"), sent)
        assertFalse(voice.holding || voice.locked)
        press()
        voice.lock()
        AppForeground.inApp.value = false
        ends("rời app")
        assertFalse("rời app thì thôi nghe", voice.holding)
    }

    @Test fun failuresAreShown() {
        press()
        breaks(SpeechRecognizer.ERROR_NETWORK)
        assertFalse(voice.holding)
        assertTrue(voice.problem, "mạng" in voice.problem)
        press()
        assertEquals("giữ lại thì xóa lời báo cũ", "", voice.problem)
        voice.release()
        later(4100) // dịch vụ im luôn sau khi dừng
        assertFalse("không kẹt ở Đang nghe", voice.holding)
        assertTrue(voice.problem, "chưa nghe rõ" in voice.problem)
        press()
        repeat(3) { breaks(SpeechRecognizer.ERROR_RECOGNIZER_BUSY); later(1000) }
        assertTrue(voice.problem, "đang bận" in voice.problem)
        assertTrue(sent.isEmpty())
    }

    @Test fun missingPermissionIsExplained() {
        shadowOf(ctx).denyPermissions(Manifest.permission.RECORD_AUDIO)
        var grant: (() -> Unit)? = null
        Perms.ask = { _, then -> grant = then }
        press()
        assertFalse(voice.holding)
        assertTrue(voice.problem, "Chưa có quyền micro" in voice.problem)
        grant!!()
        assertTrue(voice.problem, "Đã có quyền micro" in voice.problem)
        val bar = VoiceController(ctx, {}, {}, inApp = false)
        bar.start()
        assertTrue(bar.problem, "Mở GlassAgent" in bar.problem)
    }

    @Test fun googleTakesOverWhenThePhoneMakerServiceCannotHear() {
        val google = ComponentName("com.google.android.googlequicksearchbox", "Nghe")
        fun chosen(v: String?) = Settings.Secure.putString(ctx.contentResolver, "voice_recognition_service", v)
        service(google.packageName, google.className)
        chosen("com.xiaomi.mibrain.speech/.Asr")
        assertEquals(listOf(null, google), Ear.engines(ctx))
        chosen(google.flattenToString())
        assertEquals("máy đang dùng Google thì giữ nguyên", listOf(null), Ear.engines(ctx))
        chosen("com.xiaomi.mibrain.speech/.Asr")
        press()
        breaks(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        later(600)
        assertTrue(voice.holding)
        says("xin chào")
        voice.release()
        ends("xin chào")
        assertEquals(listOf("xin chào"), sent)
        press()
        breaks(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        later(600)
        breaks(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
        assertTrue(voice.problem, "tiếng Việt" in voice.problem)
    }
}
