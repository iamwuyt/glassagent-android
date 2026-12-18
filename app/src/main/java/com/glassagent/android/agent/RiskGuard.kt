package com.glassagent.android.agent

import java.text.Normalizer
import java.util.Locale

enum class RiskTier(val key: String) { GREEN("green"), ORANGE("orange"), RED("red") }

data class RiskConfig(val orangeAsk: Boolean = true, val redLock: Boolean = true)

/** Phân 3 tầng an toàn: Xanh tự chạy, Cam xin duyệt, Đỏ khóa cứng. */
object RiskGuard {
    // Từ khóa Tầng Đỏ (đã bỏ dấu, so khớp theo từ nguyên vẹn)
    private val redWords = listOf(
        "otp", "mat khau", "password", "xac nhan thanh toan", "chuyen tien",
        "pin", "ma pin", "cvv", "the tin dung", "so the", "thanh toan ngay",
    )

    // Từ khóa Tầng Cam (giữ dấu để không nhầm "đang" với "đăng")
    private val orangeWords = listOf(
        "gửi", "đăng", "xóa", "xoá", "đăng bài", "chia sẻ", "gửi email",
        "post", "send", "delete", "publish", "share", "remove", "submit", "tweet",
    )

    private val sensitivePackages = listOf(
        "vietcombank", "vcb", "techcombank", "mbbank", "vpbank", "bidv", "agribank",
        "momo", "zalopay", "viettelmoney", "shinhan", "vietinbank", "sacombank",
        "hdbank", "tpbank", "paypal", "wallet", "banking", "bank",
    )

    fun normalize(s: String): String {
        val n = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return n.replace(Regex("\\p{M}+"), "").replace('đ', 'd')
    }

    private fun containsWord(haystack: String, word: String): Boolean {
        val re = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(word) + "(?![\\p{L}\\p{N}])")
        return re.containsMatchIn(haystack)
    }

    fun isSensitivePackage(pkg: String?): Boolean {
        if (pkg == null) return false
        val p = pkg.lowercase(Locale.ROOT)
        return sensitivePackages.any { p.contains(it) }
    }

    fun classify(text: String, packageName: String?, cfg: RiskConfig): RiskTier {
        val low = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFC)
        val norm = normalize(text)
        val redHit = redWords.any { containsWord(norm, it) } || isSensitivePackage(packageName)
        if (redHit) return if (cfg.redLock) RiskTier.RED else RiskTier.ORANGE
        val orangeHit = orangeWords.any { containsWord(low, it) }
        return if (orangeHit && cfg.orangeAsk) RiskTier.ORANGE else RiskTier.GREEN
    }

    fun max(a: RiskTier, b: RiskTier): RiskTier = if (a.ordinal >= b.ordinal) a else b

    fun fromKey(k: String): RiskTier = RiskTier.values().firstOrNull { it.key == k } ?: RiskTier.GREEN
}
