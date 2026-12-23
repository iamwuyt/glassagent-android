package com.glassagent.android.ui.lumi

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * 30 nét mặt của Lumi và 4 chuỗi câu chuyện, cùng công thức với desktop/src/lumi/faces.mjs và LumiFaces.swift.
 * Sửa công thức thì sửa cả ba rồi chép lại lumi-doi-chieu/faces.json. Không dùng gì của Android nên kiểm thử được trên JVM.
 */
object LumiFaces {
    enum class Kind { PILL, DOT, ARC, LINE, POLY, TEXT }
    enum class Ink { INK, ORANGE, SKY }

    /**
     * Một hình trong nét mặt. [n]: pill x, y, rộng, cao; dot x, y, bán kính; arc x, y, bán kính, từ góc, đến góc, bề dày;
     * line bề dày rồi các điểm; poly các điểm; text x, y, cỡ chữ.
     */
    class Item(val kind: Kind, val n: DoubleArray, val ink: Ink = Ink.INK, val alpha: Double = 1.0, val text: String = "")

    const val COUNT = 30
    private const val TAU = PI * 2

    /** Mỗi chuỗi là một câu chuyện nhỏ. Chuỗi đầu có cảnh ngủ nên không dùng khi đang làm việc. */
    val CHAINS = listOf(
        listOf(9, 22, 20, 21, 8, 12, 23, 3),
        listOf(0, 1, 11, 2, 26, 7, 6, 19),
        listOf(13, 4, 5, 10, 14, 15, 27),
        listOf(28, 24, 17, 25, 16, 29, 18),
    )
    val LIVELY = setOf(6, 19, 21, 27)

    /** Xong việc và cảnh báo thì nảy mạnh như lúc được chạm. */
    val LOUD = setOf(LumiMood.DONE, LumiMood.ASK, LumiMood.RED_LOCK)
    val SLOW = setOf(9, 18, 20, 22)
    val FAST = setOf(19, 21, 27)

    private fun pill(x: Double, y: Double, w: Double, h: Double) = Item(Kind.PILL, doubleArrayOf(x, y, w, h))
    private fun dot(x: Double, y: Double, r: Double, ink: Ink = Ink.INK, a: Double = 1.0) = Item(Kind.DOT, doubleArrayOf(x, y, r), ink, a)
    private fun arc(x: Double, y: Double, r: Double, from: Double, to: Double, w: Double, ink: Ink = Ink.INK, a: Double = 1.0) =
        Item(Kind.ARC, doubleArrayOf(x, y, r, from, to, w), ink, a)
    private fun line(vararg n: Double) = Item(Kind.LINE, n)
    private fun text(s: String, x: Double, y: Double, size: Double, ink: Ink, a: Double) = Item(Kind.TEXT, doubleArrayOf(x, y, size), ink, a, s)
    private fun up(x: Double, y: Double, r: Double, w: Double) = arc(x, y, r, 1.15 * PI, 1.85 * PI, w)
    private fun down(x: Double, y: Double, r: Double, w: Double) = arc(x, y, r, 0.15 * PI, 0.85 * PI, w)
    private fun pair(y: Double, h: Double, dx: Double = 0.0) = listOf(pill(-24 + dx, y, 13.0, h), pill(11 + dx, y, 13.0, h))

    private fun star(x: Double, t: Double): Item {
        val n = DoubleArray(16)
        for (i in 0 until 8) {
            val a = i * PI / 4 + t * 1.2
            val r = if (i % 2 == 1) 12 * 0.34 else 12.0
            n[i * 2] = x + cos(a) * r
            n[i * 2 + 1] = sin(a) * r
        }
        return Item(Kind.POLY, n)
    }

    /**
     * Hình của nét [i] ở giây [t], theo khung 260 đơn vị, gốc ở giữa vòng.
     * [open] là độ mở khi tự chớp, [sym] là độ rõ 0..1 của ký hiệu phụ (z, !, ?, má hồng), vừa hiện vừa trôi lên.
     */
    fun items(i: Int, t: Double, open: Double = 1.0, sym: Double = 1.0): List<Item> {
        val lift = (1 - sym) * 8
        return when (i) {
            0, 1 -> pair(-12 * open, 24 * open)
            2 -> pair(-12.0, 19.0)
            3 -> listOf(up(-17.0, 4.0, 9.0, 4.6), up(17.0, 4.0, 9.0, 4.6))
            4 -> listOf(up(-17.0, 3.0, 9.0, 4.6), pill(11.0, -11.0, 13.0, 22.0))
            5 -> listOf(pill(-24.0, -11.0, 13.0, 22.0), up(17.0, 3.0, 9.0, 4.6))
            6 -> listOf(star(-18.0, t), star(18.0, t))
            7 -> listOf(pill(-26.0, -6.0, 16.0, 12.0), pill(10.0, -6.0, 16.0, 12.0))
            8 -> { val r = 9.5 + sin(t * 4) * 1.2; listOf(dot(-18.0, 0.0, r), dot(18.0, 0.0, r)) }
            9 -> { val y = 2 + sin(t * 1.4) * 2; listOf(pill(-24.0, y, 14.0, 8.0), pill(10.0, y, 14.0, 8.0)) }
            10 -> listOf(line(4.6, -26.0, -7.0, -11.0, 0.0, -26.0, 7.0), line(4.6, 26.0, -7.0, 11.0, 0.0, 26.0, 7.0))
            11 -> listOf(pill(-25.0, -13.0, 14.0, 26.0), pill(12.0, -6.0, 11.0, 13.0))
            12 -> pair(-12 * open, 24 * open, sin(t * 2.8) * 10)
            13 -> { val b = if (sin(t * 5.2) > 0.7) 0.18 else 1.0; pair(-12 * b, 24 * b) }
            14 -> listOf(
                up(-17.0, 3.0, 8.5, 4.4), up(17.0, 3.0, 8.5, 4.4),
                dot(-32.0, 9 + lift / 2, 4.5, Ink.ORANGE, 0.68 * sym), dot(32.0, 9 + lift / 2, 4.5, Ink.ORANGE, 0.68 * sym),
            )
            15 -> listOf(pill(-27.0, -3.5, 19.0, 7.0), pill(8.0, -3.5, 19.0, 7.0))
            16 -> { val p = 1 + sin(t * 4.5) * 0.14; listOf(pill(-24 * p, -11 * p, 13 * p, 22 * p), pill(11 * p, -11 * p, 13 * p, 22 * p)) }
            17 -> (-1..1).map { dot(it * 16.0, sin(t * 4.5 + it * 1.1) * 5, 4.8) }
            18 -> listOf(down(-17.0, -1.0, 8.5, 4.4), down(17.0, -1.0, 8.5, 4.4))
            19 -> pair(-11 - abs(sin(t * 4.2)) * 7, 22.0)
            20 -> {
                val z = sin(t * 2.2) * 3
                listOf(
                    down(-17.0, 2.0, 8.5, 4.2), down(17.0, 2.0, 8.5, 4.2),
                    text("z", 24.0, -16 + z + lift, 14.0, Ink.SKY, sym), text("z", 34.0, -26 - z + lift, 10.0, Ink.SKY, sym),
                )
            }
            21 -> {
                val y = -abs(sin(t * 14)) * 5
                listOf(pill(-25.0, -16 + y, 15.0, 30.0), pill(10.0, -16 + y, 15.0, 30.0), text("!", 30.0, -14 + y + lift, 20.0, Ink.ORANGE, sym))
            }
            22 -> listOf(pill(-24.0, 0.0, 14.0, 7.0), pill(10.0, 0.0, 14.0, 7.0), arc(0.0, 18.0, 5 + abs(sin(t * 1.8)) * 4.5, 0.0, TAU, 3.0))
            23 -> listOf(up(-17.0, 2.0, 8.0, 4.2), up(17.0, 2.0, 8.0, 4.2), dot(34.0, -14.0, 3.5, Ink.SKY, 0.6))
            24 -> listOf(pill(-24.0, -11.0, 14.0, 22.0), pill(11.0, -11.0, 14.0, 22.0), text("?", 30.0, -14 + lift, 14.0, Ink.ORANGE, sym))
            25 -> pair(-10 + sin(t * 4.5) * 4.5, 20.0)
            26 -> { val x = sin(t * 3.2) * 3; listOf(pill(-26 + x, -5.0, 17.0, 10.0), pill(9 + x, -5.0, 17.0, 10.0)) }
            27 -> { val y = sin(t * 7.5) * 5; listOf(pill(-25.0, -12 + y, 14.0, 24.0), pill(11.0, -12 - y, 14.0, 24.0)) }
            28 -> {
                val r = 34 + lift * 0.4
                listOf(
                    pill(-23.0, -9.0, 12.0, 18.0), pill(11.0, -9.0, 12.0, 18.0),
                    arc(0.0, 0.0, r, -0.35, 0.35, 3.0, Ink.SKY, sym), arc(0.0, 0.0, r, PI - 0.35, PI + 0.35, 3.0, Ink.SKY, sym),
                )
            }
            else -> {
                val r = 10 + sin(t * 3.5) * 1.4
                listOf(
                    dot(-18.0, 0.0, r * 0.72, Ink.ORANGE), dot(18.0, 0.0, r * 0.72, Ink.ORANGE),
                    dot(-18.0, -2.0, r * 0.25), dot(18.0, -2.0, r * 0.25),
                )
            }
        }
    }

    /** Góc lắc của cả đôi mắt, cộng thêm vào độ nghiêng của chuyển động. */
    fun sway(i: Int, t: Double) = if (i == 24) sin(t * 2.5) * 0.14 else 0.0

    const val CLOSE_MS = 95.0
    const val OPEN_MS = 155.0

    /** Độ mở của mắt (ngang, dọc) sau khi bắt đầu đổi nét được [ms]: khép nhanh dần, mở ra hơi quá đà rồi về chỗ. */
    fun lidAt(ms: Double): Pair<Double, Double> {
        if (ms < 0 || ms >= CLOSE_MS + OPEN_MS) return 1.0 to 1.0
        if (ms < CLOSE_MS) {
            val u = (ms / CLOSE_MS).pow(2)
            return 1 + 0.14 * u to 1 - 0.92 * u
        }
        val u = (ms - CLOSE_MS) / OPEN_MS - 1
        val back = 1 + 2.70158 * u.pow(3) + 1.70158 * u.pow(2)
        return 1.14 - 0.14 * back to 0.08 + 0.92 * back
    }
}
