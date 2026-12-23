package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.glassagent.android.agent.AgentRuntime
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import java.io.File

private const val MAX_KEPT = 50
private const val MAX_TEXT = 2000
private const val MAX_CLIP = 1500
private const val CARD_EDGE = 2400
private val HOLE = Regex("\\{([^{}]+)\\}")

private fun length(m: LocalMatch) = m.args["sec"]?.let { LocalClock.spokenLength(it.toInt()) }.orEmpty()

/** Điền {text}, {q}, {time}, {len}, {clip}. Khi [coded], chữ trong ngoặc nhọn mà không phải tên thông số là chữ cần mã hóa cho link. */
private fun fill(template: String, m: LocalMatch, ctx: Context, coded: Boolean): String = HOLE.replace(template) { hole ->
    val name = hole.groupValues[1]
    val value = when (name) {
        "len" -> length(m)
        "clip" -> Clips.read(ctx).trim().take(MAX_CLIP)
        else -> m.args[name] ?: if (coded) name else hole.value
    }
    if (coded) Uri.encode(value) else value
}

private fun openIt(m: LocalMatch, ctx: Context): LocalReply {
    val target = fill(m.data.getValue("open"), m, ctx, coded = true)
    val intent = when {
        target.startsWith("mailto:") -> Intent(Intent.ACTION_SENDTO, Uri.parse(target))
        "://" in target -> web(target)
        else -> Intent(target)
    }
    if (!open(ctx, intent)) throw LocalError(if (target.startsWith("mailto:")) "Máy chưa có ứng dụng email nào." else "Máy này không mở được phần đó.")
    return LocalReply(fill(m.data["say"] ?: "Đã mở ${m.name}.", m, ctx, coded = false), opened = true)
}

/** Một câu lệnh Tầng Xanh đã viết sẵn thành một bước của chuỗi. */
private fun phraseStep(phrase: String): Step {
    val found = LocalActionRegistry.router.match(phrase)?.takeIf { it.tier == "green" } ?: throw LocalError("Chuỗi lệnh có câu không chạy được: $phrase")
    return { ctx -> LocalActionRegistry.handlers.getValue(found.act)(found, ctx) }
}

/** `do`: các câu lệnh làm ngay, cách nhau bằng dấu chấm phẩy. `then`: câu lệnh chạy sau `sec` giây. */
private suspend fun doIt(m: LocalMatch, ctx: Context): LocalReply {
    val steps = m.data["do"].orEmpty().split(";").map { it.trim() }.filter { it.isNotEmpty() }.map { phraseStep(fill(it, m, ctx, coded = false)) }
    val lines = listOfNotNull(m.data["say"]?.let { fill(it, m, ctx, coded = false) }).toMutableList()
    val out = when (steps.size) {
        0 -> null
        1 -> LocalActionRegistry.call(ctx, m.name) { steps[0](ctx) }
        else -> chain(ctx, m.name, steps)
    }
    out?.let { lines += it.text }
    m.data["then"]?.let { then ->
        phraseStep(then)
        LocalTimers.cancel(ctx) { it.label == m.name }
        LocalTimers.add(ctx, "later", m.name, inSeconds(m.args.getValue("sec").toInt()), then = then)
        if (out != null) lines += "${length(m)} nữa mình làm tiếp: $then." else if (lines.isEmpty()) lines += "${length(m)} nữa mình $then."
    }
    return LocalReply(lines.joinToString("\n"), out?.opened == true, out?.image)
}

/** Làm câu lệnh đã hẹn. Chỉ nhận câu Tầng Xanh, vì lúc đó có thể không ai cầm máy. */
internal suspend fun runLater(phrase: String, ctx: Context): String = try {
    LocalActionRegistry.call(ctx, phrase) { phraseStep(phrase)(ctx) }.text
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    "Chưa làm được \"$phrase\": ${(e as? LocalError)?.message ?: (e as? NeedsGrant)?.message ?: "máy không cho làm lúc này."}"
}

private fun wantsImage(m: LocalMatch) = m.data["how"] == "image"

/** Lưu ảnh cần chọn ảnh trước, nên khung trợ lý phải nhường chỗ như các việc mở trình chọn khác. */
internal fun savesImage(m: LocalMatch) = m.act == "saved" && m.op == "save" && wantsImage(m)

private suspend fun saveImage(ctx: Context, key: String, name: String): LocalReply = PickActivity.use(ctx, Pick.IMAGES) { uris ->
    val dir = File(ctx.filesDir, "images").apply { mkdirs() }
    val file = File(dir, "kept_${key}_${System.currentTimeMillis()}.jpg")
    file.outputStream().use { Photos.writeJpeg(Photos.load(ctx, uris[0], CARD_EDGE), it, 92) }
    DayBook.keep(ctx, "Lưu $name", key, file.path, LocalReply("Đã lưu ảnh $name. Ảnh chỉ nằm trên máy này.", image = file.path))
}

private fun example(m: LocalMatch) = m.data["hint"]?.let { "Bạn gõ một lần, ví dụ: \"$it\"." }.orEmpty()

/** Lưu một mẩu chữ hoặc ảnh một lần rồi lấy ra dùng: chữ ký, số tài khoản, địa chỉ email, link hay mở, thẻ thành viên, tên ứng dụng. */
private suspend fun saved(m: LocalMatch, ctx: Context): LocalReply {
    val key = m.data.getValue("key")
    val name = m.data.getValue("name")
    val how = m.data["how"] ?: "copy"
    if (savesImage(m)) return saveImage(ctx, key, name)
    val now = DayBook.kept(ctx, key)
    if (m.op == "save") {
        val value = (if ("clip" in m.args) Clips.read(ctx) else m.args.getValue("text")).trim().take(MAX_TEXT)
        if (how == "open" && !Regex("https?://.+", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).matches(value)) {
            throw LocalError("Mình chỉ lưu link bắt đầu bằng http:// hoặc https://.")
        }
        if ("many" in m.data) {
            val items = (DayBook.texts(now) + value).takeLast(MAX_KEPT)
            return DayBook.keep(ctx, "Lưu $name", key, JSONArray(items), LocalReply("Đã ghi $value. Bảng $name có ${items.size} dòng."))
        }
        return DayBook.keep(ctx, "Lưu $name", key, value, LocalReply("Đã lưu $name: ${LocalText.short(value)}. Nội dung chỉ nằm trên máy này."))
    }
    if (how == "show") {
        val items = DayBook.texts(now).ifEmpty { throw LocalError("Bạn chưa lưu $name. ${example(m)}") }
        return LocalReply("${name.replaceFirstChar { it.uppercase() }}:\n" + DayBook.listed(items))
    }
    val value = (now as? String).orEmpty().ifEmpty { throw LocalError("Bạn chưa lưu $name. ${example(m)}") }
    return when (how) {
        "open" -> {
            if (!open(ctx, web(value))) throw LocalError("Máy không có ứng dụng nào mở được link này.")
            LocalReply("Đã mở $name.", opened = true)
        }
        "mail" -> {
            if (!open(ctx, Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", value, null)))) throw LocalError("Máy chưa có ứng dụng email nào.")
            LocalReply("Đã mở khung soạn email gửi $value.", opened = true)
        }
        "app" -> {
            if (!AgentRuntime.launchApp(ctx, value)) throw LocalError("Không tìm thấy ứng dụng $value trên máy. ${example(m)}")
            LocalReply("Đã mở $value.", opened = true)
        }
        "image" -> {
            if (!File(value).isFile) throw LocalError("Bạn chưa lưu ảnh $name. ${example(m)}")
            LocalReply("Đây là ảnh $name bạn đã lưu.", image = value)
        }
        else -> {
            Clips.write(ctx, value, "Chép $name")
            LocalReply("Đã chép $name, sẵn sàng để dán:\n${LocalText.short(value)}")
        }
    }
}

/** Các hàm dùng chung cho tác vụ chỉ cần dữ liệu trong rules.json. Cùng cách làm với common.py trên PC. */
internal val commonActions: Map<String, LocalHandler> = mapOf(
    "open" to { m, ctx -> openIt(m, ctx) },
    "say" to { m, ctx -> LocalReply(fill(m.data.getValue("say"), m, ctx, coded = false)) },
    "do" to { m, ctx -> doIt(m, ctx) },
    "saved" to { m, ctx -> saved(m, ctx) },
)
