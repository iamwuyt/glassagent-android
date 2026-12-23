package com.glassagent.android

import com.glassagent.android.agent.local.JpegPdf
import com.glassagent.android.agent.local.LocalError
import com.glassagent.android.agent.local.LocalFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Việc với tệp trên thư mục thật: không mất tệp nào, hoàn tác trả đúng chỗ, tệp nén xấu không ghi ra ngoài. */
class LocalFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String, text: String = path) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun tree() = tmp.root.walk().filter { it.isFile }.associate { it.relativeTo(tmp.root).path to it.readText() }

    @Test fun tidyMovesByKindAndComesBack() {
        file("anh.JPG"); file("hop dong.pdf"); file("la.xyz"); file(".an.jpg"); file("dang-tai.pdf.crdownload")
        file("Ảnh/anh.JPG", "có sẵn")
        val before = tree()
        val t = LocalFiles.tidy(tmp.root, LocalFiles.groups(tmp.root))
        assertEquals(2, t.done.size)
        assertEquals("có sẵn", File(tmp.root, "Ảnh/anh.JPG").readText())
        assertEquals("anh.JPG", File(tmp.root, "Ảnh/anh (2).JPG").readText())
        assertTrue(File(tmp.root, "la.xyz").exists() && File(tmp.root, "dang-tai.pdf.crdownload").exists())
        assertEquals(0, LocalFiles.back(t))
        assertEquals(before, tree())
        assertFalse(File(tmp.root, "Tài liệu").exists())
        assertTrue(File(tmp.root, "Ảnh").exists())
    }

    @Test fun undoNeverOverwritesNewerFile() {
        file("a.pdf", "cũ")
        val t = LocalFiles.tidy(tmp.root, LocalFiles.groups(tmp.root))
        file("a.pdf", "mới")
        assertEquals(1, LocalFiles.back(t))
        assertEquals("mới", File(tmp.root, "a.pdf").readText())
        assertEquals("cũ", File(tmp.root, "Tài liệu/a.pdf").readText())
    }

    @Test fun zipThenUnzip() {
        val a = file("a.txt", "một")
        val b = file("con/a.txt", "hai")
        val zip = File(tmp.root, "Tài liệu quý.zip")
        zip.outputStream().use { LocalFiles.zip(listOf(a.name to { a.inputStream() }, b.name to { b.inputStream() }), it) }
        val out = LocalFiles.unzip(zip)
        assertEquals("Tài liệu quý", out.name)
        assertEquals(mapOf("a.txt" to "một", "a (2).txt" to "hai"), out.listFiles()!!.associate { it.name to it.readText() })
        assertEquals("Tài liệu quý (2)", LocalFiles.unzip(zip).name)
    }

    @Test fun badZipLeavesNothingBehind() {
        val slip = File(tmp.root, "xau.zip")
        ZipOutputStream(slip.outputStream()).use { z ->
            for (n in listOf("../ra-ngoai.txt", "trong.txt")) {
                z.putNextEntry(ZipEntry(n)); z.write(1); z.closeEntry()
            }
        }
        val out = LocalFiles.unzip(slip)
        assertEquals(listOf("trong.txt"), out.list()!!.toList())
        assertFalse(File(tmp.root, "ra-ngoai.txt").exists())
        file("hong.zip", "không phải zip")
        assertTrue(assertThrows(LocalError::class.java) { LocalFiles.unzip(File(tmp.root, "hong.zip")) }.message!!.contains("bị hỏng"))
        // Bật cờ mật khẩu trong tiêu đề tệp đầu tiên.
        val locked = File(tmp.root, "khoa.zip")
        locked.writeBytes(slip.readBytes().also { it[6] = (it[6].toInt() or 1).toByte() })
        assertTrue(assertThrows(LocalError::class.java) { LocalFiles.unzip(locked) }.message!!.contains("mật khẩu"))
        assertFalse(File(tmp.root, "hong").exists() || File(tmp.root, "khoa").exists())
    }

    @Test fun findsTheBiggest() {
        for (i in 1..12) file("sau/$i.bin", "x".repeat(i * 100))
        val (top, whole) = LocalFiles.biggest(tmp.root, System.currentTimeMillis() + 5_000)
        assertTrue(whole)
        assertEquals((12 downTo 3).map { "$it.bin" }, top.map { it.name })
        assertFalse(LocalFiles.biggest(tmp.root, 0).second)
        assertEquals("1,5 GB", LocalFiles.size(1_610_612_736))
        assertEquals("2 KB", LocalFiles.size(2048))
    }

    /** Bảng vị trí trong PDF phải trỏ đúng từng vật thể, nếu không trình đọc báo tệp hỏng. */
    @Test fun pdfOffsetsAreExact() {
        val out = ByteArrayOutputStream()
        JpegPdf(out).apply { add(ByteArray(50) { 7 }, 2000, 1000); add(ByteArray(9), 100, 300); finish() }
        val raw = out.toString("ISO-8859-1")
        val xref = raw.substringAfterLast("startxref\n").substringBefore("\n").toInt()
        val rows = raw.substring(xref).split("\n").drop(3).takeWhile { it.endsWith(" n ") }
        assertEquals(8, rows.size)
        rows.forEachIndexed { i, r -> assertTrue("vật thể ${i + 1}", raw.startsWith("${i + 1} 0 obj", r.take(10).toInt())) }
        assertTrue(raw.contains("/MediaBox[0 0 842.00 421.00]") && raw.contains("/Count 2"))
    }
}
