package com.glassagent.android.agent.local

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.PriorityQueue
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.roundToInt

/** Việc với tệp và thư mục, không phụ thuộc Android nên kiểm thử được trên JVM. Tên thư mục và lời báo giống PC (files.py). */
object LocalFiles {
    private val KINDS = mapOf(
        "Ảnh" to "jpg jpeg png gif webp bmp svg heic heif tif tiff ico psd ai",
        "Tài liệu" to "pdf doc docx xls xlsx csv ppt pptx txt md rtf odt ods odp epub",
        "Video" to "mp4 mov mkv avi webm wmv m4v flv",
        "Âm thanh" to "mp3 wav m4a flac ogg aac wma opus",
        "Tệp nén" to "zip rar 7z tar gz bz2 xz",
        "Bộ cài" to "exe msi msix appx apk iso dmg",
    )
    private val KIND_OF = KINDS.flatMap { (kind, exts) -> exts.split(" ").map { it to kind } }.toMap()

    /** Chừa lại chừng này khi giải nén, để máy không cạn bộ nhớ. */
    private const val SPARE = 1L shl 30
    const val BIG = 500L shl 20

    private val PART = Regex("[0-9]+|[^0-9]+")

    /** Thứ tự tên tệp như người đọc: "trang 2" đứng trước "trang 10". */
    val NATURAL = Comparator<String> { a, b ->
        val x = PART.findAll(LocalMath.fold(a)).map { it.value }.toList()
        val y = PART.findAll(LocalMath.fold(b)).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val both = x[i][0].isDigit() && y[i][0].isDigit()
            val c = if (both) x[i].toBigInteger().compareTo(y[i].toBigInteger()) else x[i].compareTo(y[i])
            if (c != 0) return@Comparator c
        }
        x.size.compareTo(y.size)
    }

    fun size(bytes: Long): String {
        var n = bytes.toDouble()
        for (unit in listOf("byte", "KB", "MB")) {
            if (n < 1024) return "${n.roundToInt()} $unit"
            n /= 1024
        }
        return "${LocalMath.pretty((n * 10).roundToInt() / 10.0)} GB"
    }

    /** Tên chưa có ai dùng: "a.txt", "a (2).txt"... */
    fun freeName(f: File): File {
        if (!f.exists()) return f
        val ext = if (f.extension.isEmpty()) "" else "." + f.extension
        return generateSequence(2) { it + 1 }.map { File(f.parentFile, "${f.nameWithoutExtension} ($it)$ext") }.first { !it.exists() }
    }

    /** Các tệp nằm ngay trong [folder], xếp theo loại. Tệp ẩn, tệp đang tải và loại lạ thì để yên. */
    fun groups(folder: File): Map<String, List<File>> = folder.listFiles().orEmpty()
        .filter { it.isFile && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }
        .mapNotNull { f -> KIND_OF[f.extension.lowercase()]?.let { it to f } }.groupBy({ it.first }, { it.second })

    class Tidied(val done: List<Pair<File, File>>, val missed: Int, val made: List<File>)

    fun tidy(folder: File, groups: Map<String, List<File>>): Tidied {
        val made = groups.keys.map { File(folder, it) }.filter { it.mkdir() }
        val done = ArrayList<Pair<File, File>>()
        var missed = 0
        for ((kind, files) in groups) for (f in files) {
            val to = freeName(File(File(folder, kind), f.name))
            if (f.renameTo(to)) done += f to to else missed++
        }
        return Tidied(done, missed, made)
    }

    /** Trả tệp về chỗ cũ, xóa thư mục vừa tạo nếu đã trống. Trả về số tệp không trả được. */
    fun back(t: Tidied): Int {
        val lost = t.done.asReversed().count { (old, new) -> old.exists() || !new.renameTo(old) }
        t.made.forEach { it.delete() }
        return lost
    }

    /** Giải nén vào thư mục mới cạnh tệp nén. Tệp có mật khẩu, hỏng hoặc quá lớn thì không để lại gì. */
    fun unzip(source: File): File {
        val target = freeName(File(source.parentFile, source.nameWithoutExtension))
        val root = target.canonicalPath + File.separator
        var room = source.parentFile!!.usableSpace - SPARE
        target.mkdir()
        try {
            ZipInputStream(source.inputStream().buffered()).use { zip ->
                var any = false
                while (true) {
                    val e = zip.nextEntry ?: break
                    any = true
                    val out = File(target, e.name)
                    if (!out.canonicalPath.plus(if (e.isDirectory) File.separator else "").startsWith(root)) continue // đường dẫn trỏ ra ngoài
                    if (e.isDirectory) {
                        out.mkdirs()
                        continue
                    }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { to ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            room -= n
                            if (room < 0) throw LocalError("\"${source.name}\" bung ra quá lớn, máy không đủ chỗ.")
                            to.write(buf, 0, n)
                        }
                    }
                }
                if (!any) throw ZipException()
            }
            return target
        } catch (e: Exception) {
            target.deleteRecursively()
            if (e is ZipException && e.message.orEmpty().contains("encrypted")) throw LocalError("\"${source.name}\" có đặt mật khẩu nên mình không tự giải nén được.")
            if (e is IOException || e is IllegalArgumentException) throw LocalError("\"${source.name}\" bị hỏng hoặc chưa tải xong.")
            throw e
        }
    }

    /** Nén các tệp [items] (tên, cách mở). Hai tệp trùng tên thì tên sau thêm số. */
    fun zip(items: List<Pair<String, () -> InputStream>>, out: OutputStream) {
        val used = HashSet<String>()
        ZipOutputStream(out.buffered()).use { zip ->
            for ((name, source) in items) {
                val stem = name.substringBeforeLast('.', name)
                val ext = name.removePrefix(stem)
                zip.putNextEntry(ZipEntry(generateSequence(1) { it + 1 }.map { if (it == 1) name else "$stem ($it)$ext" }.first { used.add(it.lowercase()) }))
                source().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** Mười tệp nặng nhất dưới [root], và đã xem hết chưa trước lúc [until]. */
    fun biggest(root: File, until: Long): Pair<List<File>, Boolean> {
        val top = PriorityQueue<Pair<Long, File>>(compareBy { it.first })
        val stack = ArrayDeque(listOf(root))
        while (stack.isNotEmpty()) {
            if (System.currentTimeMillis() > until) return top.sortedByDescending { it.first }.map { it.second } to false
            for (f in stack.removeLast().listFiles().orEmpty()) {
                if (f.isDirectory) stack.addLast(f)
                else {
                    top.add(f.length() to f)
                    if (top.size > 10) top.poll()
                }
            }
        }
        return top.sortedByDescending { it.first }.map { it.second } to true
    }
}

/** Ghép ảnh JPEG thành PDF, mỗi ảnh một trang. Ảnh được chép nguyên vào tệp nên nhẹ và không giảm nét thêm. */
class JpegPdf(private val out: OutputStream) {
    private var at = 0L
    private val offsets = ArrayList<Long>()
    private val pages = ArrayList<Int>()

    init {
        write("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n".toByteArray(Charsets.ISO_8859_1))
        // Vật thể 1 (danh mục) và 2 (danh sách trang) ghi sau cùng.
        offsets += 0L
        offsets += 0L
    }

    private fun write(b: ByteArray) {
        out.write(b)
        at += b.size
    }

    private fun write(s: String) = write(s.toByteArray(Charsets.US_ASCII))

    private fun put(id: Int, body: () -> Unit) {
        while (offsets.size < id) offsets += 0L
        offsets[id - 1] = at
        write("$id 0 obj\n")
        body()
        write("\nendobj\n")
    }

    /** Thêm một trang. Cạnh dài của trang bằng khổ A4 (842 điểm). */
    fun add(jpeg: ByteArray, width: Int, height: Int) {
        val k = 842.0 / maxOf(width, height)
        val w = "%.2f".format(java.util.Locale.US, width * k)
        val h = "%.2f".format(java.util.Locale.US, height * k)
        val image = offsets.size + 1
        put(image) {
            write("<</Type/XObject/Subtype/Image/Width $width/Height $height/ColorSpace/DeviceRGB/BitsPerComponent 8/Filter/DCTDecode/Length ${jpeg.size}>>stream\n")
            write(jpeg)
            write("\nendstream")
        }
        val draw = "q $w 0 0 $h 0 0 cm /I Do Q"
        put(image + 1) { write("<</Length ${draw.length}>>stream\n$draw\nendstream") }
        put(image + 2) { write("<</Type/Page/Parent 2 0 R/MediaBox[0 0 $w $h]/Resources<</XObject<</I $image 0 R>>>>/Contents ${image + 1} 0 R>>") }
        pages += image + 2
    }

    fun finish() {
        put(2) { write("<</Type/Pages/Count ${pages.size}/Kids[${pages.joinToString(" ") { "$it 0 R" }}]>>") }
        put(1) { write("<</Type/Catalog/Pages 2 0 R>>") }
        val xref = at
        write("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { write("%010d 00000 n \n".format(it)) }
        write("trailer\n<</Size ${offsets.size + 1}/Root 1 0 R>>\nstartxref\n$xref\n%%EOF\n")
        out.flush()
    }
}
