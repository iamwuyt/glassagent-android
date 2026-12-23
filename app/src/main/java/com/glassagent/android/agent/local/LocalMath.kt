package com.glassagent.android.agent.local

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow

/** Đọc số tiếng Việt, tính biểu thức và đổi đơn vị. Cùng cách tính với calc.py (PC) và LocalMath.swift (iPhone). */
object LocalMath {
    private val DIGITS = mapOf(
        "khong" to 0, "mot" to 1, "hai" to 2, "ba" to 3, "bon" to 4, "tu" to 4, "nam" to 5, "lam" to 5, "nham" to 5,
        "sau" to 6, "bay" to 7, "tam" to 8, "chin" to 9,
    )
    private const val MAX_VALUE = 1e15
    private val MARKS = Regex("\\p{Mn}+")

    /** Chữ thường, bỏ dấu. */
    fun fold(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT).replace("đ", "d"), Normalizer.Form.NFD).replace(MARKS, "")

    /** "25", "1,5", "hai mươi lăm", "nửa" thành số. Số viết bằng chữ chỉ tới hàng trăm. */
    fun number(text: String): Double? {
        val t = fold(text).trim()
        if (t.isEmpty()) return null
        if (t[0].isDigit()) return t.replace(",", ".").toDoubleOrNull()
        if (t == "nua") return 0.5
        var total = 0
        var last: Int? = null
        for (word in t.split(" ")) {
            val digit = DIGITS[word]
            when {
                digit != null -> last = (last ?: 0) * 10 + digit
                word == "muoi" -> { // "mười" và "mươi"
                    total += last?.let { it * 10 } ?: 10
                    last = null
                }
                word == "tram" -> {
                    total += (last?.takeIf { it != 0 } ?: 1) * 100
                    last = null
                }
                word != "linh" && word != "le" -> return null
            }
        }
        return (total + (last ?: 0)).toDouble()
    }

    /** Số gọn cho máy đọc: 50, 1.5. */
    fun plain(value: Double): String {
        val d = BigDecimal(value).setScale(6, RoundingMode.HALF_EVEN)
        return if (d.signum() == 0) "0" else d.stripTrailingZeros().toPlainString()
    }

    /** Số kiểu Việt Nam cho người đọc: 1.437,5. */
    fun pretty(value: Double): String {
        val text = plain(value)
        val whole = text.substringBefore('.').removePrefix("-")
        val part = text.substringAfter('.', "")
        val grouped = whole.reversed().chunked(3).joinToString(".").reversed()
        return (if (text.startsWith("-")) "-" else "") + grouped + if (part.isEmpty()) "" else ",$part"
    }

    private val DOTTED = Regex("[1-9][0-9]{0,2}(?:\\.[0-9]{3})+(?:,[0-9]+)?")
    private val COMMAED = Regex("[1-9][0-9]{0,2}(?:,[0-9]{3})+(?:\\.[0-9]+)?")
    private val DECIMAL = Regex("[0-9]+(?:[.,][0-9]+)?")

    /** Số viết bằng chữ số, hiểu cả 1.250.000, 1.250,5 và 1250.5. */
    fun written(text: String): Double? = when {
        DOTTED.matches(text) -> text.replace(".", "").replace(",", ".").toDouble()
        COMMAED.matches(text) -> text.replace(",", "").toDouble()
        DECIMAL.matches(text) -> text.replace(",", ".").toDouble()
        else -> null
    }

    private val MONEY = Regex("([0-9][0-9.,]*) ?(nghin|ngan|trieu|tr|ty|ti|k|cu)?(?: ?([0-9]{1,3}))?(?: ?(?:dong|d|vnd))?")

    /** Số tiền: "35k", "1 triệu 2", "2tr500", "85.000đ". */
    fun money(text: String): Long? {
        val (count, unit, tail) = MONEY.matchEntire(fold(text).trim())?.destructured ?: return null
        val amount = written(count.trimEnd('.', ',')) ?: return null
        if (tail.isNotEmpty() && unit.isEmpty()) return null
        val scale = when (unit) {
            "" -> 1.0
            "nghin", "ngan", "k" -> 1e3
            "ty", "ti" -> 1e9
            else -> 1e6
        }
        val total = amount * scale + if (tail.isEmpty()) 0.0 else tail.toInt() * scale / 10.0.pow(tail.length)
        return if (total in 1.0..MAX_VALUE) Math.round(total) else null
    }

    private val WORDS = listOf(
        "phan tram" to "%", "cong" to "+", "tru" to "-", "nhan" to "*", "chia" to "/", "mu" to "^", "cua" to "*",
        "trieu" to "M", "nghin" to "N", "ngan" to "N", "ty" to "T", "ti" to "T", "k" to "N", "x" to "*", "×" to "*", "÷" to "/", ":" to "/",
    )
    private val SCALE = mapOf("M" to 1e6, "N" to 1e3, "T" to 1e9)
    private val TOKEN = Regex("[0-9][0-9.,]*|[-+*/^()%MNT]|[^ ]")
    private val GOOD = Regex("[0-9][0-9.,]*|[-+*/^()%MNT]")

    private fun tokens(text: String): List<String>? {
        var t = fold(text)
        for ((word, sign) in WORDS) t = t.replace(word, " $sign ")
        return TOKEN.findAll(t).map { it.value }.toList().takeIf { list -> list.isNotEmpty() && list.all { GOOD.matches(it) } }
    }

    private class Broken : Exception()

    private class Value(val n: Double, val percent: Boolean = false)

    /** Cộng trừ nhân chia, lũy thừa, ngoặc và phần trăm (200 + 10% là 220). Chỉ là số học, không chạy mã. */
    private class Parser(val tokens: List<String>) {
        var at = 0
        var operators = 0
        private var depth = 0

        private fun peek() = tokens.getOrElse(at) { "" }

        private fun take() = peek().also { at++ }

        fun sum(): Value {
            var v = product()
            while (peek() == "+" || peek() == "-") {
                val sign = if (take() == "+") 1 else -1
                operators++
                val right = product()
                v = Value(v.n + sign * (if (right.percent) v.n * right.n else right.n))
            }
            return v
        }

        private fun product(): Value {
            var v = power()
            while (peek() == "*" || peek() == "/") {
                val divide = take() == "/"
                operators++
                val right = power().n
                if (divide && right == 0.0) throw Broken()
                v = Value(if (divide) v.n / right else v.n * right)
            }
            return v
        }

        private fun power(): Value {
            if (peek() == "-") {
                take()
                return power().let { Value(-it.n, it.percent) }
            }
            val v = atom()
            if (peek() != "^") return v
            take()
            operators++
            return Value(v.n.pow(power().n)).also { if (!it.n.isFinite()) throw Broken() }
        }

        private fun atom(): Value {
            var n: Double
            if (peek() == "(") {
                if (++depth > 20) throw Broken()
                take()
                n = sum().n
                if (take() != ")") throw Broken()
            } else {
                n = written(take()) ?: throw Broken()
            }
            while (true) n *= SCALE[peek()]?.also { take() } ?: break
            if (peek() != "%") return Value(n)
            take()
            operators++
            return Value(n / 100, percent = true)
        }
    }

    /** Kết quả đã viết kiểu Việt Nam, hoặc null nếu đây không phải một phép tính trọn vẹn. */
    fun calculate(text: String): String? {
        val parser = Parser(tokens(text) ?: return null)
        val value = try {
            parser.sum().n
        } catch (_: Broken) {
            return null
        }
        return if (parser.at == parser.tokens.size && parser.operators > 0 && abs(value) < MAX_VALUE) pretty(value) else null
    }

    private val DATE = Regex("[0-9]+(?:[-/:][0-9]+)+|[0-9.,]+%|[-+][0-9 ]+")

    /** "25/12", "2-9", "24/7" và số điện thoại có gạch không phải phép tính, trừ khi người dùng nói rõ là tính. */
    fun looksLikeDate(text: String): Boolean = DATE.matches(text.trim())

    /** Tên đơn vị nói hoặc viết thành (loại, ký hiệu). */
    private fun unit(name: String, units: Map<String, Map<String, Double>>, names: Map<String, String>): Pair<String, String>? {
        val low = name.trim().lowercase(Locale.ROOT)
        for (candidate in listOf(low, fold(low))) {
            val symbol = names[candidate] ?: names.entries.firstOrNull { fold(it.key) == candidate }?.value ?: candidate
            for ((kind, table) in units) {
                table.keys.firstOrNull { fold(it) == fold(symbol) }?.let { return kind to it }
            }
        }
        return null
    }

    /** "5 km" sang "m" thành "5 km = 5.000 m". */
    fun convert(value: Double, source: String, target: String, units: Map<String, Map<String, Double>>, names: Map<String, String>): String? {
        val (kind, from) = unit(source, units, names) ?: return null
        val (kindTo, to) = unit(target, units, names) ?: return null
        if (kind != kindTo || from == to) return null
        val out = if (kind == "temp") {
            val kelvin = when (from) {
                "°C" -> value + 273.15
                "°F" -> (value - 32) * 5 / 9 + 273.15
                else -> value
            }
            when (to) {
                "°C" -> kelvin - 273.15
                "°F" -> (kelvin - 273.15) * 9 / 5 + 32
                else -> kelvin
            }
        } else value * units.getValue(kind).getValue(from) / units.getValue(kind).getValue(to)
        if (!(abs(out) < MAX_VALUE)) return null
        // Kết quả rất nhỏ thì giữ 6 chữ số lẻ, còn lại 4 chữ số là đủ đọc.
        val shown = if (abs(out) >= 0.01) BigDecimal(out).setScale(4, RoundingMode.HALF_EVEN).toDouble() else out
        return "${pretty(value)} $from = ${pretty(shown)} $to"
    }
}
