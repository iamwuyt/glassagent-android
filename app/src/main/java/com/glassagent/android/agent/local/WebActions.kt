package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.net.Uri

private val DAILY = listOf(
    "Gmail" to "https://mail.google.com", "Drive" to "https://drive.google.com", "YouTube" to "https://www.youtube.com", "Maps" to "https://www.google.com/maps",
)
private const val FIREFOX = "org.mozilla.firefox"
private const val CHROME = "com.android.chrome"

internal fun web(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)

private fun privateTab(ctx: Context): LocalReply {
    val pm = ctx.packageManager
    if (pm.getLaunchIntentForPackage(FIREFOX) != null && open(ctx, web("https://www.google.com").setPackage(FIREFOX).putExtra("private_browsing_mode", true))) {
        return LocalReply("Đã mở thẻ riêng tư trong Firefox.", opened = true)
    }
    val chrome = pm.getLaunchIntentForPackage(CHROME) ?: throw LocalError("Không tìm thấy Chrome hoặc Firefox trên máy.")
    if (!open(ctx, chrome)) throw LocalError("Máy không cho mở Chrome lúc này.")
    return LocalReply("Chrome không cho ứng dụng khác tự mở thẻ ẩn danh. Mình đã mở Chrome, bạn bấm nút ba chấm rồi chọn Thẻ ẩn danh mới nhé.", opened = true)
}

private fun openLink(m: LocalMatch, ctx: Context): LocalReply {
    val url = m.args["url"] ?: LocalText.links(Clips.read(ctx)).firstOrNull().orEmpty()
    // Không bao giờ mở tệp hay lệnh lạ từ clipboard.
    if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(url)) throw LocalError("Đoạn vừa copy không có link nào.")
    if (!open(ctx, web(url))) throw LocalError("Không tìm thấy trình duyệt trên máy.")
    return LocalReply("Đã mở $url", opened = true)
}

/** Nhóm 6 (51 đến 60, phần làm được trên điện thoại): trang web. */
internal val webActions: Map<String, LocalHandler> = mapOf(
    "51" to { _, ctx ->
        if (DAILY.count { open(ctx, web(it.second)) } == 0) throw LocalError("Không tìm thấy trình duyệt trên máy.")
        LocalReply("Đã mở " + DAILY.dropLast(1).joinToString(", ") { it.first } + " và ${DAILY.last().first}.", opened = true)
    },
    "56" to { _, ctx -> privateTab(ctx) },
    "59" to { m, ctx -> openLink(m, ctx) },
)
