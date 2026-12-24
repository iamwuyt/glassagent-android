package com.glassagent.android.ui.lumi

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Dáng của Lumi tại một thời điểm trong đoạn mở đầu. Không dùng gì của Android nên kiểm thử được trên JVM.
 * Cùng công thức với desktop/src/lumi/introPose.mjs và GlassCore/IntroPose.swift; sửa một nơi thì sửa cả ba.
 */
data class IntroPose(
    val scaleX: Double = 1.0,
    val scaleY: Double = 1.0,
    /** Lệch dọc theo khung thiết kế 260 đơn vị. */
    val y: Double = 0.0,
    /** Góc nghiêng, tính bằng radian. */
    val tilt: Double = 0.0,
    val gaze: Double = 0.0,
    /** Độ rõ của mắt, 0..1. */
    val eyes: Double = 1.0,
    /** Phần vòng đã vẽ, 0..1. */
    val arc: Double = 1.0,
    val wobble: Double = 4.8,
    val speed: Double = 0.95,
    /** Quầng sáng loang ra, 0..1. */
    val pulse: Double = 0.0,
    val sparkles: Boolean = false,
    /** Mắt nhìn theo ngón tay. */
    val follow: Boolean = false,
) {
    companion object {
        /** [e] là số giây đã chạy. */
        fun at(id: String, e: Double): IntroPose = when (id) {
            "minimal" -> minimal(e)
            "dynamic" -> dynamic(e)
            "cute" -> cute(e)
            "cinematic" -> cinematic(e)
            else -> interactive(e)
        }

        private fun clamp(x: Double) = x.coerceIn(0.0, 1.0)
        private fun ease(x: Double) = 1 - (1 - clamp(x)).pow(3)
        private fun even(s: Double) = IntroPose(scaleX = s, scaleY = s)

        /** Co giãn giữ nguyên diện tích: cao lên thì hẹp lại. */
        private fun squash(k: Double) = IntroPose(scaleX = 1 / k, scaleY = k)

        private fun minimal(e: Double) = when {
            e < 1.8 -> ease(e / 1.8).let { even(0.38 + 0.62 * it).copy(eyes = it * 0.85, wobble = 2.2, speed = 0.55) }
            e < 3.8 -> IntroPose(wobble = 3.8, speed = 0.8)
            e < 5.3 -> even(1.02).copy(gaze = sin((e - 3.8) / 1.5 * PI * 2) * 0.45, wobble = 4.2, speed = 0.85)
            else -> IntroPose(wobble = 3.6, speed = 0.78)
        }

        private fun dynamic(e: Double): IntroPose {
            fun pulse(from: Double, len: Double) = if (e - from < len) ease((e - from) / len) else 0.0
            return when {
                e < 1.7 -> ease(e / 1.35).let { even(0.56 + 0.44 * it).copy(eyes = it, speed = 1.45, wobble = 4.4, pulse = pulse(0.0, 1.25)) }
                e < 3.7 -> even(1 + sin((e - 1.7) / 2 * PI) * 0.03).copy(speed = 1.5, wobble = 4.2, pulse = pulse(1.7, 1.35))
                e < 5.5 -> even(1 + sin((e - 3.7) / 1.8 * PI) * 0.025).copy(speed = 1.35, wobble = 4.0, pulse = pulse(3.7, 1.25))
                else -> IntroPose(speed = 1.0, wobble = 3.6)
            }
        }

        private fun cute(e: Double): IntroPose = when {
            e < 1.8 -> {
                val p = clamp(e / 1.35)
                val wave = sin(p * PI * 2)
                squash(1 + wave * 0.075 * (1 - p)).copy(
                    y = (1 - ease(p)) * 44 - exp(-4.8 * p) * wave * 10, eyes = ease(e / 0.45), speed = 1.15, wobble = 4.6,
                )
            }
            e < 3.9 -> {
                val look = sin((e - 1.8) / 2.1 * PI * 2)
                IntroPose(y = -look * 2.5, gaze = look * 0.82, tilt = look * 0.11, speed = 1.0, wobble = 4.5)
            }
            e < 6 -> {
                val hop = ((1 - cos((e - 3.9) / 2.1 * PI * 4)) * 0.5).pow(0.82)
                squash(1 + (hop - 0.35) * 0.055).copy(y = -hop * 14, sparkles = true, speed = 1.1, wobble = 4.6)
            }
            else -> {
                val u = e - 6
                IntroPose(y = -sin(u * 2.2) * 2.5, tilt = sin(u * 1.4) * 0.035, sparkles = true, speed = 0.92, wobble = 4.2)
            }
        }

        private fun cinematic(e: Double) = when {
            e < 2.3 -> ease(e / 2.2).let { even(0.85 + 0.15 * it).copy(arc = it, eyes = 0.0, wobble = 2.0, speed = 0.65) }
            e < 4.7 -> IntroPose(eyes = ease((e - 2.3) / 1.4), wobble = 4.4, speed = 0.9, sparkles = true)
            e < 6.8 -> even(1.03).copy(wobble = 4.8, speed = 1.3, sparkles = true)
            else -> IntroPose(wobble = 3.8, speed = 0.85)
        }

        private fun interactive(e: Double) = when {
            e < 1.8 -> ease(e / 1.8).let { even(0.72 + 0.28 * it).copy(eyes = it, wobble = 3.0, speed = 0.6) }
            e < 3.9 -> IntroPose(follow = true, wobble = 4.5, speed = 0.9)
            else -> IntroPose(follow = true, wobble = 4.8, speed = 1.0)
        }
    }
}

/** Lời thoại của Lumi trong thư mục lumi/ của repo, dùng chung với app iPhone. */
object LumiScript {
    data class Beat(val at: Double, val title: String, val sub: String, val mood: LumiMood, val sfx: String)
    data class Intro(val id: String, val sec: Double, val track: String, val button: String, val sheen: Boolean, val beats: List<Beat>) {
        /** Đoạn thoại đang hiện ở giây [e]. */
        fun beatAt(e: Double): Int = beats.indexOfLast { e >= it.at }.coerceAtLeast(0)
    }
    data class Step(val target: String?, val mood: LumiMood, val sfx: String, val title: String, val body: String, val tip: String)

    fun intros(json: String): List<Intro> = JSONArray(json).objects().map { o ->
        Intro(
            o.getString("id"), o.getDouble("sec"), o.getString("track"), o.getString("button"), o.optBoolean("sheen"),
            o.getJSONArray("beats").objects().map { Beat(it.getDouble("at"), it.getString("title"), it.getString("sub"), mood(it), it.getString("sfx")) },
        )
    }

    fun tour(json: String): List<Step> = JSONObject(json).getJSONArray("android").objects().map { o ->
        Step(if (o.isNull("target")) null else o.getString("target"), mood(o), o.getString("sfx"), o.getString("title"), o.getString("body"), o.getString("tip"))
    }

    /** Một ý trong hướng dẫn: [k] là phần in đậm, [tone] là màu chấm tròn đứng trước (rỗng: không có). */
    data class Row(val k: String, val text: String, val tone: String)
    data class Block(val title: String, val text: String, val steps: Boolean, val rows: List<Row>, val say: List<String>)
    data class Section(val id: String, val mood: LumiMood, val title: String, val lead: String, val blocks: List<Block>, val links: List<Pair<String, String>>)

    /** Trung tâm Hướng dẫn, chỉ giữ phần dành cho Android. [Section.links]: tên nút và trang Cài đặt, xem GuideLinks. */
    fun guide(json: String): List<Section> {
        fun JSONObject.here() = !has("on") || "android" in getJSONArray("on").strings()
        return JSONArray(json).objects().map { s ->
            Section(
                s.getString("id"), mood(s), s.getString("title"), s.getString("lead"),
                s.getJSONArray("blocks").objects().filter { it.here() }.map { b ->
                    val rows = b.optJSONArray("rows")?.objects().orEmpty().filter { it.here() }
                    Block(b.getString("title"), b.optString("text"), b.optBoolean("steps"), rows.map { Row(it.getString("k"), it.getString("t"), it.optString("tone")) }, b.optJSONArray("say")?.strings().orEmpty())
                },
                s.getJSONArray("links").objects().filter { it.has("android") }.map { it.getString("label") to it.getString("android") },
            )
        }
    }

    /** Chọn ngẫu nhiên một đoạn, không lặp lại đoạn vừa xem lần trước. */
    fun pick(all: List<Intro>, last: String, random: Double = Math.random()): Intro {
        val pool = all.filter { it.id != last }
        return pool[(random * pool.size).toInt()]
    }

    private fun mood(o: JSONObject) = LumiMood.valueOf(o.getString("mood").uppercase())
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    private fun JSONArray.strings() = List(length()) { getString(it) }
}
