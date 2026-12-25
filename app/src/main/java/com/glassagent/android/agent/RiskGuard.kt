package com.glassagent.android.agent

import java.text.Normalizer
import java.util.Locale

enum class RiskTier(val key: String) {
    GREEN("green"), ORANGE("orange"), RED("red");

    companion object {
        /** Tầng ghi trong nhật ký của bước vừa xét. */
        fun fromLog(t: RunLog.Tier): RiskTier = entries.firstOrNull { it.name == t.name } ?: GREEN
    }
}

/** Tầng Đỏ luôn khóa nên không có mục cài đặt nào ở đây. */
data class RiskConfig(val orangeAsk: Boolean = true)

/** Phân 3 tầng an toàn: Xanh tự chạy, Cam xin duyệt, Đỏ khóa cứng. */
object RiskGuard {
    // Từ khóa Tầng Đỏ (đã bỏ dấu, so khớp theo từ nguyên vẹn)
    private val redWords = listOf(
        "otp", "mat khau", "password", "xac nhan thanh toan", "chuyen tien",
        "pin", "ma pin", "cvv", "the tin dung", "so the", "thanh toan", "pay now",
        "chuyen khoan", "rut tien", "nap tien",
    )

    // Mục chỉ để xem, mở ra không mất tiền.
    private val paymentInfo = Regex("\\b(?:lich su|trang thai|huong dan|chinh sach|bien lai) (?:giao dich )?thanh toan\\b")

    // Từ khóa Tầng Cam (giữ dấu để không nhầm "đang" với "đăng")
    private val orangeWords = listOf(
        "gửi", "đăng", "xóa", "xoá", "đăng bài", "chia sẻ", "gửi email",
        "đặt hàng", "đặt đơn", "đặt xe", "mua ngay", "place order",
        "post", "send", "delete", "publish", "share", "remove", "submit", "tweet",
        "đặt mua", "xác nhận đơn", "xác nhận đặt", "hoàn tất đơn", "order now", "confirm order", "checkout", "check out",
    )

    /** "Mua" chỉ tính khi đứng đầu một nút ngắn: "Mua", "Mua hàng", "Buy now", chứ không phải "Đơn mua" hay "Cách mua vé". */
    private val buy = Regex("^[^\\p{L}\\p{N}]*(?:mua|buy)(?![\\p{L}\\p{N}])(?:[^\\p{L}\\p{N}]+[\\p{L}\\p{N}]+){0,2}[^\\p{L}\\p{N}]*$")

    private val sensitivePackages = listOf(
        "vietcombank", "vcb", "techcombank", "mbbank", "vpbank", "bidv", "agribank",
        "momo", "zalopay", "viettelmoney", "shinhan", "vietinbank", "sacombank",
        "hdbank", "tpbank", "paypal", "wallet", "banking", "bank", "mobile.acb", "vnpay", "napas",
    )

    fun normalize(s: String): String {
        val n = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        return n.replace(Regex("\\p{M}+"), "").replace('đ', 'd')
    }

    private val paymentTalk = Regex("(?<!xác nhận )thanh toán(?! ngay)|chuyển khoản|rút tiền|nạp tiền", RegexOption.IGNORE_CASE)

    /** Chữ gõ hộ: nhắc tới "thanh toán", "chuyển khoản" trong một tin nhắn thì chưa phải là trả tiền. */
    fun typed(text: String): String = paymentTalk.replace(Normalizer.normalize(text, Normalizer.Form.NFC), " ")

    /** 13 đến 19 chữ số qua được phép thử Luhn thì gần như chắc là số thẻ. */
    fun cardNumber(text: String): Boolean = Regex("\\d(?:[ -]?\\d){12,18}").findAll(text).any { m ->
        val digits = m.value.filter { it.isDigit() }.reversed().map { it - '0' }
        digits.any { it > 0 } && digits.mapIndexed { i, d -> if (i % 2 == 0) d else d * 2 - (if (d > 4) 9 else 0) }.sum() % 10 == 0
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
        val norm = paymentInfo.replace(normalize(text), " ")
        val forRed = if (isBattery(text, packageName)) norm.replace(Regex("\\bpin\\b"), " ") else norm
        val redHit = redWords.any { containsWord(forRed, it) } || isSensitivePackage(packageName)
        if (redHit) return RiskTier.RED
        val orangeHit = orangeWords.any { containsWord(low, it) } || buy.matches(low)
        return if (orangeHit && cfg.orangeAsk) RiskTier.ORANGE else RiskTier.GREEN
    }

    private val sendButton = Regex("^[^\\p{L}\\p{N}]*(?:gửi|đăng(?![^\\p{L}\\p{N}]+(?:nhập|ký|kí|xuất))|post|send|publish|submit|tweet)(?:[^\\p{L}\\p{N}]+[\\p{L}\\p{N}]+){0,2}[^\\p{L}\\p{N}]*$")

    /** Nút đưa nội dung vừa soạn đi: Gửi hoặc Đăng, chứ không phải dòng "Bạn: đã gửi ảnh". Xóa, mua, chia sẻ không tính ở đây. */
    fun sends(title: String, resId: String = ""): Boolean =
        sendButton.matches(Normalizer.normalize(title.lowercase(Locale.ROOT), Normalizer.Form.NFC).trim()) || title.isBlank() && containsWord(resId.lowercase(Locale.ROOT), "send")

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
