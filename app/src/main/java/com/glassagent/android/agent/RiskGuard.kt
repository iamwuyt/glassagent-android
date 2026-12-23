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
        "pin", "ma pin", "cvv", "the tin dung", "so the", "thanh toan", "pay now",
    )

    // Mục chỉ để xem, mở ra không mất tiền.
    private val paymentInfo = Regex("\\b(?:lich su|trang thai|huong dan|chinh sach|bien lai) (?:giao dich )?thanh toan\\b")

    // Từ khóa Tầng Cam (giữ dấu để không nhầm "đang" với "đăng")
    private val orangeWords = listOf(
        "gửi", "đăng", "xóa", "xoá", "đăng bài", "chia sẻ", "gửi email",
        "đặt hàng", "đặt đơn", "đặt xe", "mua ngay", "place order",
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

    private val paymentTalk = Regex("(?<!xác nhận )thanh toán(?! ngay)", RegexOption.IGNORE_CASE)

    /** Chữ gõ hộ: nhắc tới "thanh toán" trong một tin nhắn thì chưa phải là trả tiền. */
    fun typed(text: String): String = paymentTalk.replace(Normalizer.normalize(text, Normalizer.Form.NFC), " ")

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
        val norm = paymentInfo.replace(normalize(text), " ")
        val forRed = if (isBattery(text, packageName)) norm.replace(Regex("\\bpin\\b"), " ") else norm
        val redHit = redWords.any { containsWord(forRed, it) } || isSensitivePackage(packageName)
        if (redHit) return if (cfg.redLock) RiskTier.RED else RiskTier.ORANGE
        val orangeHit = orangeWords.any { containsWord(low, it) }
        return if (orangeHit && cfg.orangeAsk) RiskTier.ORANGE else RiskTier.GREEN
    }

    private val batteryWords = Regex("\\b(?:den|tiet kiem|muc|phan tram|sac|dung luong|thoi luong|cham soc|suc khoe) pin\\b")
    private val pinCodeWords = Regex("\\b(?:ma|nhap|doi|xac nhan|khoa|enter|code|confirm) (?:\\w+ )?pin\\b|\\bpin (?:code|so)\\b")
    private val systemPackages = setOf("com.android.settings", "com.android.systemui", "com.miui.securitycenter", "com.samsung.android.lool")

    /** Chữ "pin" ở đây là cục pin hoặc đèn pin, không phải mã PIN. Không chắc thì coi là mã PIN. */
    private fun isBattery(text: String, pkg: String?): Boolean {
        val norm = normalize(text)
        if (pinCodeWords.containsMatchIn(norm)) return false
        if (batteryWords.containsMatchIn(norm)) return true
        return pkg in systemPackages && !Regex("\\bPIN\\b").containsMatchIn(text)
    }

    fun max(a: RiskTier, b: RiskTier): RiskTier = if (a.ordinal >= b.ordinal) a else b

    fun fromKey(k: String): RiskTier = RiskTier.values().firstOrNull { it.key == k } ?: RiskTier.GREEN
}
