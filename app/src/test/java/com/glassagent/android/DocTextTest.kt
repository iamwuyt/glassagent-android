package com.glassagent.android

import androidx.compose.ui.geometry.Rect
import com.glassagent.android.ai.DocText
import com.glassagent.android.ui.lumi.LumiFlight
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DocTextTest {
    /** Tệp mẫu và kết quả lấy từ bản PC, dùng chung với iPhone. */
    private val dir = File("../lumi-doi-chieu/tep")

    @Test fun readsOfficeFilesLikeThePc() {
        val want = JSONObject(File(dir, "ket-qua.json").readText())
        want.keys().forEach { assertEquals(it, want.getString(it), DocText.read(it, File(dir, it).readBytes())) }
    }

    @Test fun plainTextIsReadAndBinaryIsRefused() {
        assertEquals("a,b\n1,2", DocText.read("bang.csv", "\uFEFFa,b\n1,2\n".toByteArray()))
        assertNull(DocText.read("phim.mp4", byteArrayOf(0, 0, 0, 32, 102)))
        assertNull(DocText.read("hong.docx", "không phải tệp nén".toByteArray()))
    }

    @Test fun longTextIsCut() {
        val t = DocText.read("dai.txt", "a".repeat(20_000).toByteArray())!!
        assertTrue(t.startsWith("a".repeat(DocText.MAX_CHARS)) && t.endsWith("(đã rút gọn bớt phần cuối)"))
    }

    @Test fun lumiFliesFromHomeToSeat() {
        val from = Rect(100f, 200f, 400f, 500f)
        val to = Rect(20f, 900f, 104f, 984f)
        assertEquals(from, LumiFlight.at(from, to, 0f))
        assertEquals(to, LumiFlight.at(from, to, 1f))
        assertEquals(192f, LumiFlight.at(from, to, 0.5f).width, 0.01f)
    }
}
