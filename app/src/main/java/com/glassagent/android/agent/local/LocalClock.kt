package com.glassagent.android.agent.local

import com.glassagent.android.agent.local.LocalMath.fold
import com.glassagent.android.agent.local.LocalMath.number
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Giờ và ngày nói bằng tiếng Việt. Cùng cách tính với clock.py (PC) và LocalClock.swift (iPhone). */
object LocalClock {
    private val SECONDS = mapOf("tieng dong ho" to 3600, "tieng" to 3600, "gio" to 3600, "h" to 3600, "phut" to 60, "p" to 60, "giay" to 1, "s" to 1)
    private const val MAX_SECONDS = 24 * 3600
    private val WEEKDAYS = listOf("Thứ hai", "Thứ ba", "Thứ tư", "Thứ năm", "Thứ sáu", "Thứ bảy", "Chủ nhật")

    fun weekday(d: LocalDate): String = WEEKDAYS[d.dayOfWeek.value - 1]

    /** Số giây của "1 tiếng 30 phút", "2 tiếng rưỡi", "nửa tiếng". */
    fun duration(g: Map<String, String>): Int? {
        val first = number(g["a"].orEmpty()) ?: return null
        val size = SECONDS[fold(g["ua"].orEmpty())] ?: return null
        var total = first * size
        if ("aruoi" in g) total += size / 2.0
        g["b"]?.let { b ->
            val more = number(b)
            if (more == null || size == 1) return null
            total += more * (g["ub"]?.let { SECONDS.getValue(fold(it)).toDouble() } ?: (size / 60.0))
        }
        return (total + 0.5).toInt().takeIf { it in 1..MAX_SECONDS }
    }

    private val MARK = Regex("[0-9]+(?:[.,][0-9]+)?|phut|giay|p|s")

    /** Mốc trong video, tính bằng giây: "giây 15", "1:20", "1 phút 10 giây", "2,5". */
    fun mark(said: String): Double? {
        val text = fold(said).replace(" thu ", " ")
        if (':' in text) return text.split(":").fold(0.0) { total, part -> total * 60 + (part.trim().toIntOrNull() ?: return null) }
        var parts = MARK.findAll(text).map { it.value }.toList()
        // "phút 1 giây 20": đơn vị đứng trước số.
        if (parts.isNotEmpty() && !parts[0][0].isDigit()) parts = parts.chunked(2).filter { it.size == 2 }.flatMap { listOf(it[1], it[0]) }
        var total = 0.0
        var count: Double? = null
        var found = false
        for (part in parts + "giay") {
            if (part[0].isDigit()) count = part.replace(",", ".").toDouble()
            else count?.let {
                total += it * if (part[0] == 'p') 60 else 1
                count = null
                found = true
            }
        }
        return total.takeIf { found }
    }

    /** {"time": "18:30", "day": "1", "vague": "1"}: day là số ngày kể từ hôm nay, vague là chưa rõ sáng hay chiều. */
    fun timeOfDay(g: Map<String, String>): Map<String, String>? {
        val hour = number(g["h"].orEmpty()) ?: return null
        val minute = if ("ruoi" in g) 30.0 else g["m"]?.let { number(it) ?: return null } ?: 0.0
        if (hour % 1 != 0.0 || minute % 1 != 0.0 || hour > 24 || minute > 59) return null
        var h = hour.toInt()
        var m = minute.toInt()
        val part = fold(g["buoi"] ?: g["buoia"] ?: "").replace("buoi ", "")
        var day = when (fold(g["ngay"] ?: g["ngaya"] ?: g["ngayb"] ?: "")) {
            "" -> null
            "hom nay", "nay" -> 0
            "mai", "ngay mai" -> 1
            else -> 2
        }
        if (part == "sang" && h == 12) h = 0
        else if (part == "trua" && h <= 2 || part in listOf("chieu", "toi") && h < 12 || part in listOf("dem", "khuya") && h in 6..11) h += 12
        else if (part in listOf("toi", "dem", "khuya") && h == 12) h = 24
        g["kem"]?.let { k ->
            val less = number(k)
            if (less == null || less < 1 || less > 59 || m != 0) return null
            h = if (h == 0) 23 else h - 1
            m = 60 - less.toInt()
        }
        if (h == 24) { // "12 giờ đêm nay" là 0 giờ của ngày hôm sau
            h = 0
            day = day?.plus(1)
        }
        return buildMap {
            put("time", "%02d:%02d".format(h, m))
            if (day != null) put("day", day.toString())
            if (part.isEmpty() && h in 1..11) put("vague", "1")
        }
    }

    /** Thời điểm gần nhất đúng với giờ đã nói. [guess]: "3 giờ" chưa rõ sáng hay chiều thì lấy lần tới gần nhất. */
    fun at(args: Map<String, String>, now: LocalDateTime, guess: Boolean = false): LocalDateTime {
        val (h, m) = args.getValue("time").split(":").map { it.toInt() }
        var t = now.withHour(h).withMinute(m).truncatedTo(ChronoUnit.MINUTES)
        val vague = "vague" in args
        val day = args["day"]
        if (day != null) {
            t = t.plusDays(day.toLong())
            if (t <= now && vague) t = t.plusHours(12)
        } else if (t <= now && guess && vague && t.plusHours(12) > now) return t.plusHours(12)
        return if (t > now) t else t.plusDays(1)
    }

    /** Ngày sắp tới của "tet", "25/12" hoặc "2/9/2027". */
    fun targetDay(name: String, today: LocalDate, tet: List<String>): LocalDate? {
        if (name == "tet") return tet.map { LocalDate.parse(it) }.firstOrNull { it >= today }
        val p = name.split("/").map { it.toInt() }
        return try {
            if (p.size == 3) LocalDate.of(p[2], p[1], p[0])
            else LocalDate.of(today.year, p[1], p[0]).let { if (it >= today) it else LocalDate.of(today.year + 1, p[1], p[0]) }
        } catch (_: DateTimeException) {
            null
        }
    }

    /** 1500 thành "25 phút", 5400 thành "1 giờ 30 phút". */
    /** Lần tới sau [now] của ngày [day] hằng tháng, đúng giờ [at]. Tháng thiếu ngày thì lấy ngày cuối tháng. */
    fun monthly(day: Int, at: LocalTime, now: LocalDateTime): LocalDateTime =
        generateSequence(YearMonth.from(now)) { it.plusMonths(1) }.map { it.atDay(minOf(day, it.lengthOfMonth())).atTime(at.withSecond(0).withNano(0)) }.first { it > now }

    fun spokenLength(seconds: Int): String =
        listOf(seconds / 3600 to "giờ", seconds / 60 % 60 to "phút", seconds % 60 to "giây")
            .filter { it.first > 0 }.joinToString(" ") { "${it.first} ${it.second}" }.ifEmpty { "0 giây" }

    /** "06:30 ngày mai". */
    fun spokenTime(at: LocalDateTime, now: LocalDateTime): String {
        val d = at.toLocalDate()
        val day = when (ChronoUnit.DAYS.between(now.toLocalDate(), d)) {
            0L -> "hôm nay"
            1L -> "ngày mai"
            else -> "${weekday(d).lowercase()} ${d.dayOfMonth}/${d.monthValue}"
        }
        return "%02d:%02d %s".format(at.hour, at.minute, day)
    }
}
