package com.glassagent.android.agent.local

import com.glassagent.android.agent.local.LocalMath.pretty
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Các phép tính trả lời thành câu, không đụng tới máy. Cùng cách tính với sums.py (PC) và LocalSums.swift (iPhone), đối chiếu bằng mục "sums" của local_phrases.json. */
object LocalSums {
    private val UNITS = mapOf(
        "kg" to ("kg" to 1.0), "g" to ("kg" to 1000.0), "gam" to ("kg" to 1000.0),
        "lít" to ("lít" to 1.0), "lit" to ("lít" to 1.0), "l" to ("lít" to 1.0), "ml" to ("lít" to 1000.0),
    )

    fun dong(amount: Double): String = "${pretty(floor(amount + 0.5))}đ"

    private fun tenth(value: Double) = pretty(floor(value * 10 + 0.5) / 10)

    private fun round(value: Double, digits: Int) = BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN).toDouble()

    /** Lãi, biên lợi nhuận (trên giá bán) và mức cộng thêm (trên giá vốn). */
    fun margin(cost: Long, sold: Long): String {
        val gain = (sold - cost).toDouble()
        val head = "Vốn ${dong(cost.toDouble())} bán ${dong(sold.toDouble())}"
        return if (gain < 0) "$head là lỗ ${dong(-gain)}."
        else "$head: lãi ${dong(gain)}, biên lợi nhuận ${tenth(gain * 100 / sold)}% giá bán, bằng ${tenth(gain * 100 / cost)}% giá vốn."
    }

    /** Giá bán để lãi [percent] phần trăm, theo cả hai cách người bán hàng hay tính. */
    fun price(cost: Long, percent: Double): String {
        val said = "Vốn ${dong(cost.toDouble())}: lãi ${pretty(percent)}% trên giá vốn thì bán ${dong(cost * (1 + percent / 100))}"
        return said + if (percent < 100) ", biên ${pretty(percent)}% trên giá bán thì bán ${dong(cost / (1 - percent / 100))}." else "."
    }

    fun saving(amount: Long, rate: Double, months: Double): String {
        val gain = amount * rate / 100 * months / 12
        return "Gửi ${dong(amount.toDouble())}, lãi ${pretty(rate)}% một năm trong ${pretty(months)} tháng: lãi ${dong(gain)}, cuối kỳ nhận ${dong(amount + gain)}. Mình tính lãi trả cuối kỳ."
    }

    fun loan(amount: Long, rate: Double, months: Double): String {
        val monthly = rate / 1200
        val each = if (monthly > 0) amount * monthly / (1 - (1 + monthly).pow(-months)) else amount / months
        return "Góp ${dong(amount.toDouble())}, lãi ${pretty(rate)}% một năm trong ${pretty(months)} tháng: mỗi tháng trả ${dong(each)}, " +
            "tổng tiền lãi ${dong(each * months - amount)}. Mình tính theo dư nợ giảm dần, trả đều hằng tháng, chưa gồm phí."
    }

    /** So giá hai gói hàng theo kg hoặc lít. null nếu một bên cân, một bên đong. */
    fun perUnit(cost: Long, size: Double, unit: String, costB: Long, sizeB: Double, unitB: String): String? {
        val (name, scale) = UNITS.getValue(unit)
        val (nameB, scaleB) = UNITS.getValue(unitB)
        if (name != nameB || size == 0.0 || sizeB == 0.0) return null
        val a = cost * scale / size
        val b = costB * scaleB / sizeB
        val both = "Gói ${pretty(size)} $unit: ${dong(a)} mỗi $name.\nGói ${pretty(sizeB)} $unitB: ${dong(b)} mỗi $name.\n"
        val high = max(a, b)
        if (high - min(a, b) < 0.5) return both + "Hai gói có giá như nhau."
        return both + "Gói ${if (a < b) "${pretty(size)} $unit" else "${pretty(sizeB)} $unitB"} rẻ hơn ${tenth((high - min(a, b)) * 100 / high)}%."
    }

    private val KNOWN = listOf(9 to 16, 3 to 4, 4 to 5, 1 to 1, 4 to 3, 3 to 2, 16 to 10, 16 to 9, 21 to 9)

    /** Tỷ lệ rút gọn của khung hình, kèm tỷ lệ quen thuộc gần nhất. */
    fun frame(wide: Int, high: Int): String {
        var step = wide
        var rest = high
        while (rest != 0) step = rest.also { rest = step % rest }
        val exact = "${wide / step}:${high / step}"
        val shape = wide.toDouble() / high
        val (w, h) = KNOWN.minBy { abs(it.first.toDouble() / it.second - shape) }
        val close = abs(w.toDouble() / h / shape - 1) < 0.03
        return "$wide x $high có tỷ lệ $exact" + if (exact != "$w:$h" && close && step < min(wide, high)) ", gần với $w:$h." else "."
    }

    /** Cạnh còn lại của khung có tỷ lệ cho trước. */
    fun side(ratioWide: Int, ratioHigh: Int, edge: Int, want: String): String {
        val tall = want == "high"
        val other = if (tall) edge.toDouble() * ratioHigh / ratioWide else edge.toDouble() * ratioWide / ratioHigh
        return "Khung $ratioWide:$ratioHigh ${if (tall) "rộng" else "cao"} ${edge}px thì ${if (tall) "cao" else "rộng"} ${floor(other + 0.5).toLong()}px."
    }

    fun hex(rgb: List<Int>): String = "#%02X%02X%02X".format(rgb[0], rgb[1], rgb[2])

    /** [HEX, RGB, HSL] của một màu. */
    fun color(rgb: List<Int>): List<String> {
        val (r, g, b) = rgb.map { it / 255.0 }
        val high = maxOf(r, g, b)
        val low = minOf(r, g, b)
        val light = (high + low) / 2
        val span = high - low
        val full = if (span == 0.0) 0.0 else span / if (light <= 0.5) high + low else 2 - high - low
        val hue = when {
            span == 0.0 -> 0.0
            r == high -> (g - b) / span
            g == high -> 2 + (b - r) / span
            else -> 4 + (r - g) / span
        }.let { (it / 6).mod(1.0) }
        fun whole(v: Double) = floor(v + 0.5).toInt()
        return listOf(hex(rgb), "rgb(${rgb.joinToString(", ")})", "hsl(${whole(hue * 360) % 360}, ${whole(full * 100)}%, ${whole(light * 100)}%)")
    }

    private val HEX = Regex("#?([0-9A-Fa-f]{6}|[0-9A-Fa-f]{3})")
    private val RGB = Regex("(?:rgba?\\()?\\s*([0-9]{1,3})[ ,]+([0-9]{1,3})[ ,]+([0-9]{1,3})(?:[ ,/]+[0-9.]+%?)?\\s*\\)?")

    /** Màu viết dạng #1A73E8, 1A73E8, #FFF hoặc rgb(26, 115, 232). */
    fun readColor(text: String): List<Int>? {
        HEX.matchEntire(text.trim())?.groupValues?.get(1)?.let { code ->
            val six = if (code.length == 6) code else code.map { "$it$it" }.joinToString("")
            return six.chunked(2).map { it.toInt(16) }
        }
        return RGB.matchEntire(text.trim())?.groupValues?.drop(1)?.map { it.toInt() }?.takeIf { it.max() <= 255 }
    }

    /** Tổng, trung bình, nhỏ nhất và lớn nhất của các số vừa copy. */
    fun column(found: List<Double>): String =
        "${found.size} số, tổng ${pretty(round(found.sum(), 4))}, trung bình ${pretty(round(found.sum() / found.size, 2))}, nhỏ nhất ${pretty(found.min())}, lớn nhất ${pretty(found.max())}."

    /** Nhóm chi tiêu của một khoản, dò theo từ khóa dài nhất nằm trọn trong tên khoản. */
    fun groupOf(what: String, groups: Map<String, List<String>>): String {
        val low = " " + what.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}_]+"), " ").trim() + " "
        return groups.entries.mapNotNull { (name, words) -> words.filter { " $it " in low }.maxOfOrNull { it.length }?.let { name to it } }.maxByOrNull { it.second }?.first ?: "Khác"
    }

    /** Số phút đi hết quãng đường, làm tròn lên. */
    fun travel(km: Double, speed: Double): Long = ceil(round(km / speed * 60, 6)).toLong()

    /** Chỉ số khối cơ thể, theo ngưỡng cho người châu Á. */
    fun bmi(meters: Double, kilos: Double): String {
        val value = floor(kilos / (meters * meters) * 10 + 0.5) / 10
        val name = if (value < 18.5) "hơi gầy" else if (value < 23) "cân đối" else if (value < 25) "thừa cân" else "béo phì"
        return "BMI ${pretty(value)}, mức $name theo ngưỡng cho người châu Á. Cao ${pretty(meters)} m thì cân nặng hợp lý khoảng ${tenth(18.5 * meters * meters)} đến ${tenth(22.9 * meters * meters)} kg."
    }

    /** Lượng nước mỗi ngày, 30 đến 35 ml cho mỗi kg. */
    fun waterNeed(kilos: Double): String {
        val low = kilos * 0.03
        val high = kilos * 0.035
        return "Người ${pretty(kilos)} kg nên uống khoảng ${tenth(low)} đến ${tenth(high)} lít nước mỗi ngày, cỡ ${floor(low * 4 + 0.5).toInt()} đến ${floor(high * 4 + 0.5).toInt()} cốc 250 ml. " +
            "Trời nóng hoặc tập nặng thì uống thêm."
    }

    private const val SLEEP_CYCLE = 90
    private const val FALL_ASLEEP = 15

    /** Các mốc ngủ đủ 6, 5, 4 chu kỳ. [wake]: [minute] là giờ thức dậy, tính ngược về giờ đi ngủ. */
    fun cycles(minute: Int, wake: Boolean): String {
        val found = (if (wake) listOf(6, 5, 4) else listOf(4, 5, 6)).map { count ->
            val length = count * SLEEP_CYCLE + FALL_ASLEEP
            val at = (if (wake) minute - length else minute + length).mod(1440)
            "%02d:%02d (%s tiếng)".format(at / 60, at % 60, pretty(count * 1.5))
        }
        return found.dropLast(1).joinToString(", ") + " hoặc ${found.last()}"
    }

    /** Số ngày liền nhau tính tới hôm nay. Hôm nay chưa điểm danh thì chuỗi tính tới hôm qua vẫn còn. */
    fun streak(days: List<String>, today: String): Int {
        val done = days.map(LocalDate::parse).toSet()
        var at = LocalDate.parse(today)
        if (at !in done) at = at.minusDays(1)
        var count = 0
        while (at in done) {
            count++
            at = at.minusDays(1)
        }
        return count
    }

    private fun light(rgb: List<Int>): Double {
        val (r, g, b) = rgb.map { v -> (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) } }
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /** Độ tương phản WCAG 2 của hai màu và chỗ dùng được. */
    fun contrast(first: List<Int>, second: List<Int>): String {
        val (low, high) = listOf(light(first), light(second)).sorted()
        val ratio = floor((high + 0.05) / (low + 0.05) * 100) / 100 // cắt bớt chứ không làm tròn, để 4,499 không thành đạt
        val grade = when {
            ratio >= 7 -> "đạt AAA, đọc tốt ở mọi cỡ chữ"
            ratio >= 4.5 -> "đạt AA, đọc được ở cỡ chữ thường"
            ratio >= 3 -> "chỉ đạt cho chữ lớn từ 24px hoặc biểu tượng"
            else -> "chưa đạt, chữ sẽ khó đọc"
        }
        return "${hex(first)} và ${hex(second)} tương phản ${pretty(ratio)}:1, $grade."
    }

    private const val MAX_CREDIT = 30
    private val LETTERS = mapOf("A+" to 4.0, "A" to 4.0, "A-" to 3.7, "B+" to 3.5, "B" to 3.0, "B-" to 2.7, "C+" to 2.5, "C" to 2.0, "C-" to 1.7, "D+" to 1.5, "D" to 1.0, "F" to 0.0)
    private val MARK = Regex("[0-9]{1,2}(?:\\.[0-9]{1,2})?")

    /** Điểm trung bình theo tín chỉ. Mỗi dòng một môn, cuối dòng là tín chỉ và điểm (số hoặc A, B+...), cột nào trước cũng được. */
    fun gpa(text: String): String? {
        var rows = text.lines().map { line ->
            val found = ArrayDeque<String>()
            for (raw in line.trim().trim('|', ';').split(Regex("[\\s|;:]+")).reversed()) {
                val part = raw.uppercase().replace(',', '.')
                val letter = part in LETTERS && found.none { it in LETTERS }
                if (found.size == 2 || !letter && !MARK.matches(part)) break
                found.addFirst(part)
            }
            found.toList()
        }
        val lettered = rows.any { row -> row.any { it in LETTERS } }
        if (lettered) rows = rows.filter { row -> row.any { it in LETTERS } }.map { row -> row.sortedBy { it in LETTERS } }
        else if (rows.any { it.size == 2 }) {
            rows = rows.filter { it.size == 2 }
            // Điểm đứng trước tín chỉ.
            if (rows.any { '.' in it[0] } && rows.none { '.' in it[1] }) rows = rows.map { it.reversed() }
        }
        val marks = rows.filter { it.isNotEmpty() }.map { row -> (if (row.size == 2) row[0].toDouble() else 1.0) to if (lettered) LETTERS.getValue(row.last()) else row.last().toDouble() }
        if (marks.isEmpty() || marks.any { (credit, mark) -> mark > 10 || credit <= 0 || credit > MAX_CREDIT || credit % 1 != 0.0 }) return null
        val credits = marks.sumOf { it.first }
        val average = pretty(floor(marks.sumOf { it.first * it.second } / credits * 100 + 0.5) / 100)
        val counted = "${marks.size} môn, " + if (rows.any { it.size == 2 }) "${pretty(credits)} tín chỉ" else "tính các môn như nhau"
        return "Điểm trung bình $average${if (lettered) " hệ 4" else ""} ($counted)."
    }

    /** Phần trăm làm tròn, kiểu Python để khớp với PC. */
    fun percent(part: Double, whole: Double): Int = Math.rint(part * 100 / whole).roundToInt()
}
