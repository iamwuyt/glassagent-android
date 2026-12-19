package com.glassagent.android.agent

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/*
 * Logic thuần (không cần Android) giúp chạy Kĩ Năng ổn định. Có kiểm thử đơn vị trong ApiCompatTest/RobustTest.
 */

/** Tìm phần tử khớp bước đã ghi: ưu tiên resource-id + chữ, chọn phần tử gần vị trí đã ghi nhất. */
object ElementMatcher {
    private fun norm(s: String) = s.trim().lowercase()

    fun textMatches(label: String, target: String): Boolean {
        val a = norm(label)
        val b = norm(target)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        return b.length >= 3 && (a.contains(b) || (a.length >= 3 && b.contains(a)))
    }

    /** Điểm càng nhỏ càng tốt; null = không khớp. */
    fun score(n: UiNode, targetText: String, resId: String, xr: Double, yr: Double, w: Int, h: Int): Double? {
        val idOk = resId.isNotBlank() && n.resId == resId
        val textOk = targetText.isNotBlank() && (textMatches(n.text, targetText) || textMatches(n.desc, targetText))
        if (!idOk && !textOk) return null
        val dx = if (w > 0) n.cx.toDouble() / w - xr else 0.0
        val dy = if (h > 0) n.cy.toDouble() / h - yr else 0.0
        var s = hypot(dx, dy)
        if (idOk && textOk) s -= 0.5
        // Cùng id nhưng chữ khác (ví dụ dòng khác trong danh sách) → xếp sau.
        if (idOk && !textOk && targetText.isNotBlank() && n.label.isNotBlank()) s += 0.3
        if (norm(n.label) == norm(targetText)) s -= 0.2
        if (n.clickable) s -= 0.05
        return s
    }

    fun pick(nodes: List<UiNode>, targetText: String, resId: String, xr: Double, yr: Double, w: Int, h: Int): UiNode? {
        if (targetText.isBlank() && resId.isBlank()) return null
        return nodes.mapNotNull { n -> score(n, targetText, resId, xr, yr, w, h)?.let { n to it } }
            .minByOrNull { it.second }?.first
    }
}

/** Dấu vân tay màn hình: đổi khi chữ, vị trí hoặc trạng thái chọn/bật của phần tử đổi. */
object ScreenSig {
    fun of(pkg: String?, nodes: List<UiNode>): Int {
        var h = (pkg ?: "").hashCode()
        for (n in nodes) {
            h = 31 * h + n.label.hashCode()
            h = 31 * h + n.resId.hashCode()
            h = 31 * h + (n.left / 16) * 7 + (n.top / 16) * 13
            h = 31 * h + (if (n.checked) 1 else 0) + (if (n.selected) 2 else 0)
        }
        return h
    }
}

/** Màn hình "đứng yên" khi 2 lần lấy mẫu liên tiếp cho cùng dấu vân tay. */
class StableTracker {
    private var last: Int? = null
    fun offer(sig: Int): Boolean {
        val stable = last == sig
        last = sig
        return stable
    }
}

/** Phát hiện kẹt: [limit] lần liên tiếp ra cùng một màn hình (hoặc cùng bước thất bại). */
class StuckDetector(private val limit: Int = 5) {
    private var last: Int? = null
    private var count = 0
    fun offer(sig: Int): Boolean {
        if (sig == last) count++ else {
            last = sig
            count = 1
        }
        return count >= limit
    }

    fun reset() {
        last = null
        count = 0
    }
}

/** Ảnh xám nhỏ dạng mảng (0..255). */
class Gray(val w: Int, val h: Int, val px: IntArray) {
    operator fun get(x: Int, y: Int): Int = px[y * w + x]

    fun stddev(): Double {
        if (px.isEmpty()) return 0.0
        val mean = px.average()
        return sqrt(px.sumOf { (it - mean) * (it - mean) } / px.size)
    }

    fun toBytes(): ByteArray = ByteArray(px.size) { px[it].toByte() }

    companion object {
        fun fromBytes(w: Int, h: Int, b: ByteArray): Gray = Gray(w, h, IntArray(b.size) { b[it].toInt() and 0xFF })
    }
}

data class AnchorMatch(val cx: Int, val cy: Int, val score: Double)

/**
 * Tìm ảnh neo (cắt quanh nút lúc ghi) trên ảnh màn hình đã thu nhỏ, kiểu "image recognition" của auto clicker.
 * So sánh độ lệch trung bình sau khi trừ độ sáng trung bình (chịu được đổi sáng/tối nhẹ).
 */
object TemplateMatcher {
    const val ANCHOR_SIZE = 24

    /** Tỉ lệ cạnh ảnh neo so với chiều rộng màn hình. */
    const val ANCHOR_FRACTION = 0.12

    fun find(screen: Gray, tpl: Gray, hintX: Int = -1, hintY: Int = -1, radius: Int = Int.MAX_VALUE, step: Int = 2): AnchorMatch? {
        if (tpl.w > screen.w || tpl.h > screen.h) return null
        val tMean = tpl.px.average()
        val x0 = if (hintX < 0) 0 else (hintX - radius - tpl.w / 2).coerceAtLeast(0)
        val y0 = if (hintY < 0) 0 else (hintY - radius - tpl.h / 2).coerceAtLeast(0)
        val x1 = if (hintX < 0) screen.w - tpl.w else (hintX + radius - tpl.w / 2).coerceAtMost(screen.w - tpl.w)
        val y1 = if (hintY < 0) screen.h - tpl.h else (hintY + radius - tpl.h / 2).coerceAtMost(screen.h - tpl.h)
        var best: AnchorMatch? = null
        fun at(x: Int, y: Int): Double {
            var sum = 0.0
            for (ty in 0 until tpl.h) for (tx in 0 until tpl.w) sum += screen[x + tx, y + ty]
            val sMean = sum / (tpl.w * tpl.h)
            var diff = 0.0
            for (ty in 0 until tpl.h) for (tx in 0 until tpl.w) {
                diff += abs((screen[x + tx, y + ty] - sMean) - (tpl[tx, ty] - tMean))
            }
            return diff / (tpl.w * tpl.h)
        }
        var y = y0
        while (y <= y1) {
            var x = x0
            while (x <= x1) {
                val s = at(x, y)
                if (best == null || s < best.score) best = AnchorMatch(x + tpl.w / 2, y + tpl.h / 2, s)
                x += step
            }
            y += step
        }
        val b = best ?: return null
        // Tinh chỉnh quanh điểm tốt nhất từng điểm ảnh.
        var refined = b
        for (dy in -step..step) for (dx in -step..step) {
            val x = b.cx - tpl.w / 2 + dx
            val yy = b.cy - tpl.h / 2 + dy
            if (x < 0 || yy < 0 || x > screen.w - tpl.w || yy > screen.h - tpl.h) continue
            val s = at(x, yy)
            if (s < refined.score) refined = AnchorMatch(x + tpl.w / 2, yy + tpl.h / 2, s)
        }
        return refined
    }

    /** Ngưỡng chấp nhận: độ lệch trung bình nhỏ hơn 22/255. */
    fun accept(m: AnchorMatch?): Boolean = m != null && m.score < 22.0
}

/** Vùng cấm chạm: thanh trạng thái, thanh điều hướng, và khung Mini-Bar. */
data class Zone(val left: Int, val top: Int, val right: Int, val bottom: Int, val name: String) {
    fun contains(x: Float, y: Float) = x >= left && x <= right && y >= top && y <= bottom
}

object TapZones {
    fun systemZones(w: Int, h: Int, statusBar: Int, navBar: Int): List<Zone> = listOfNotNull(
        if (statusBar > 0) Zone(0, 0, w, statusBar - 1, "thanh trạng thái") else null,
        if (navBar > 0) Zone(0, h - navBar + 1, w, h, "thanh điều hướng") else null,
    )

    fun hit(zones: List<Zone>, x: Float, y: Float): Zone? = zones.firstOrNull { it.contains(x, y) }
}

/** Các bước phục hồi khi gặp màn hình lạ: Back tối đa 3 lần, mở lại app đích, rồi mới nhờ AI. */
object RecoveryPlan {
    enum class Action { BACK, RELAUNCH, AI_LOCATE }

    fun steps(maxBack: Int = 3, hasPackage: Boolean, aiAllowed: Boolean): List<Action> =
        List(maxBack) { Action.BACK } +
            (if (hasPackage) listOf(Action.RELAUNCH) else emptyList()) +
            (if (aiAllowed) listOf(Action.AI_LOCATE) else emptyList())

    /** Số lần phục hồi tối đa trong 1 vòng chạy. */
    const val MAX_PER_ROUND = 3
}

/** Giữ phím giảm âm lượng đủ lâu thì dừng khẩn cấp. */
class LongPressDetector(private val holdMs: Long = 2000L) {
    private var downAt = -1L
    private var fired = false

    /** Trả true đúng 1 lần khi giữ đủ lâu (gọi với mọi sự kiện nhấn/nhả và cả các sự kiện lặp khi giữ). */
    fun onEvent(down: Boolean, now: Long): Boolean {
        if (!down) {
            downAt = -1L
            fired = false
            return false
        }
        if (downAt < 0) downAt = now
        if (!fired && now - downAt >= holdMs) {
            fired = true
            return true
        }
        return false
    }
}

/** Lắc máy: 3 cú vượt ngưỡng gia tốc trong 1,2 giây. */
class ShakeDetector(private val threshold: Double = 2.6, private val count: Int = 3, private val windowMs: Long = 1200L) {
    private val hits = ArrayDeque<Long>()
    private var lastHit = 0L

    fun onSample(ax: Float, ay: Float, az: Float, now: Long): Boolean {
        val g = sqrt((ax * ax + ay * ay + az * az).toDouble()) / 9.81
        if (g < threshold) return false
        if (now - lastHit < 120) return false // 1 cú lắc sinh nhiều mẫu liên tiếp
        lastHit = now
        hits.addLast(now)
        while (hits.isNotEmpty() && now - hits.first() > windowMs) hits.removeFirst()
        if (hits.size >= count) {
            hits.clear()
            return true
        }
        return false
    }
}

/** Hướng dẫn tắt tối ưu pin theo hãng điện thoại. */
object VendorGuide {
    fun steps(manufacturer: String): List<String> {
        val m = manufacturer.lowercase()
        return when {
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> listOf(
                "Cài đặt → Ứng dụng → Quản lý ứng dụng → GlassAgent → Tiết kiệm pin → chọn Không hạn chế.",
                "Cùng trang đó bật Tự khởi động (Autostart).",
                "Mở Đa nhiệm, giữ thẻ GlassAgent → bấm biểu tượng ổ khóa để không bị dọn.",
            )
            m.contains("samsung") -> listOf(
                "Cài đặt → Ứng dụng → GlassAgent → Pin → chọn Không hạn chế.",
                "Cài đặt → Chăm sóc thiết bị → Pin → Giới hạn sử dụng nền → Ứng dụng không bao giờ ngủ → thêm GlassAgent.",
            )
            m.contains("oppo") || m.contains("realme") || m.contains("oneplus") -> listOf(
                "Cài đặt → Pin → Ứng dụng → GlassAgent → bật Cho phép hoạt động nền và Cho phép tự khởi động.",
                "Mở Đa nhiệm, kéo thẻ GlassAgent xuống để khóa.",
            )
            m.contains("vivo") || m.contains("iqoo") -> listOf(
                "Cài đặt → Pin → Mức tiêu thụ điện năng nền cao → bật cho GlassAgent.",
                "i Manager → Quản lý ứng dụng → Tự khởi động → bật GlassAgent.",
            )
            m.contains("huawei") || m.contains("honor") -> listOf(
                "Cài đặt → Pin → Khởi chạy ứng dụng → GlassAgent → tắt Quản lý tự động, bật cả 3 mục.",
            )
            else -> listOf("Cài đặt → Ứng dụng → GlassAgent → Pin → chọn Không hạn chế (hoặc Không tối ưu hóa).")
        }
    }
}
