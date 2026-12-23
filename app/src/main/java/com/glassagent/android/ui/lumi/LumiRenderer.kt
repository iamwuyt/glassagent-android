package com.glassagent.android.ui.lumi

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Vẽ Lumi: vòng kính nhiều lớp và đôi mắt. Mọi số đo theo khung thiết kế 260 đơn vị.
 * Cùng công thức với desktop/src/lumi/drawLumi.js và ios/App/Views/LumiView.swift; sửa một nơi thì sửa cả ba.
 */
class LumiRenderer {
    /** Lệch pha, lệch bán kính, bề rộng, màu đầu, màu cuối. */
    private class Ribbon(val phase: Float, val offset: Float, val width: Float, val from: Int, val to: Int)

    private val path = Path()
    private val rect = RectF()
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val screen = PorterDuffXfermode(PorterDuff.Mode.SCREEN)

    fun draw(canvas: Canvas, size: Float, t: Float, frame: LumiFrame, light: Boolean, symbols: Boolean = true, eyes: Boolean = true) {
        val glow = if (frame.mood == LumiMood.AGENT_TIMER) 1.15f else 1f
        val k = frame.squash.toFloat() * 0.85f
        canvas.save()
        canvas.scale(1 - k, 1 + k, size / 2, size / 2)
        if (frame.mood == LumiMood.DONE) drawDoneWaves(canvas, size, frame.age.toFloat())
        drawRing(canvas, size, t, frame.flow.toFloat(), frame.mood.tone, light, glow, STILL)
        canvas.restore()
        if (eyes) drawFace(canvas, size, t, frame, light, glow, symbols)
    }

    /** Vẽ trong đoạn mở đầu, luôn trên nền trắng. [gazeX], [gazeY] từ -1 đến 1. */
    fun drawIntro(canvas: Canvas, size: Float, t: Float, mood: LumiMood, pose: IntroPose, gazeX: Float, gazeY: Float) {
        drawRing(canvas, size, t, t * pose.speed.toFloat(), mood.tone, true, 1f, pose)
        if (pose.eyes <= 0.02) return
        canvas.saveLayerAlpha(0f, 0f, size, size, (pose.eyes * 255).toInt())
        drawFace(canvas, size, t, LumiFrame(mood).also { it.gazeX = gazeX; it.gazeY = gazeY }, true, 1f, true)
        canvas.restore()
    }

    /** Xong việc: sóng cam lan ba lượt rồi thôi, để không nhấp nháy mãi. */
    private fun drawDoneWaves(canvas: Canvas, size: Float, age: Float) {
        if (age >= DONE_WAVES_MS) return
        val s = size / 260f
        val calm = min(1f, (DONE_WAVES_MS - age) / 1200f)
        ring.shader = null
        ring.xfermode = null
        for (i in 0 until 3) {
            val at = age / 2000f - i * 0.33f
            if (at < 0) continue
            val k = at % 1f
            ring.color = rgba(251, 146, 60, (1 - k) * 0.78f * calm)
            ring.strokeWidth = (3.4f * (1 - k) + 1.1f) * s
            canvas.drawCircle(size / 2, size / 2, (52 + k * 76) * s, ring)
        }
    }

    private fun drawRing(canvas: Canvas, size: Float, t: Float, flow: Float, tone: LumiTone, light: Boolean, glow: Float, pose: IntroPose) {
        val c = size / 2
        val sc = size / 260f
        val r = BASE_R * sc
        val frozen = tone == LumiTone.FROZEN
        val f = if (frozen) 0f else flow
        val wob = (if (frozen) 1.2f else pose.wobble.toFloat()) * sc
        val thick = 1.04f * sc
        drawPulse(canvas, c, r, sc, pose.pulse.toFloat())

        val haloColor = when (tone) {
            LumiTone.PRISM -> if (light) rgba(56, 189, 248, 0.22f * glow) else rgba(139, 92, 246, 0.28f * glow)
            LumiTone.AMBER -> rgba(249, 115, 22, 0.40f * glow)
            LumiTone.CRIMSON -> rgba(244, 63, 94, 0.44f * glow)
            LumiTone.FROZEN -> rgba(125, 211, 252, 0.30f * glow)
        }
        val clear = haloColor and 0x00FFFFFF
        val outer = r + 28 * sc
        val inner = (r - 14 * sc) / outer
        halo.shader = RadialGradient(
            c, c, outer, intArrayOf(clear, clear, haloColor, clear),
            floatArrayOf(0f, inner, inner + (1 - inner) * 0.55f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(c, c, outer, halo)

        val whole = pose.arc >= 0.999
        val last = if (whole) SEGMENTS - 1 else max(3, (SEGMENTS * pose.arc).roundToInt())
        fun wave(phase: Float, offset: Float, k: Float) {
            path.rewind()
            for (i in 0..last) {
                val a = i * TAU / SEGMENTS - TAU / 4
                val rr = r + offset * sc +
                    sin(a * 3 + f * 1.45f + phase) * wob * k +
                    cos(a * 5 - f * 1.1f + phase * 1.7f) * wob * 0.55f * k +
                    sin(a * 7 + f * 0.8f) * wob * 0.24f * k
                val x = c + cos(a) * rr
                val y = c + sin(a) * rr
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (whole) path.close()
        }

        ring.shader = null
        ring.xfermode = null
        wave(0f, 0f, 1f)
        ring.strokeWidth = 22 * thick
        ring.color = if (light) rgba(203, 213, 225, 0.72f) else if (frozen) rgba(186, 230, 253, 0.32f) else rgba(220, 232, 255, 0.18f)
        canvas.drawPath(path, ring)

        ring.color = 0xFF000000.toInt()
        ring.xfermode = if (light) null else screen
        ribbons(tone).forEachIndexed { i, b ->
            wave(b.phase, b.offset, 1.04f)
            val g = f * 0.45f + i * 1.1f
            val gx = cos(g) * r
            val gy = sin(g) * r
            ring.shader = LinearGradient(c + gx, c + gy, c - gx, c - gy, b.from, b.to, Shader.TileMode.CLAMP)
            ring.strokeWidth = b.width * thick
            canvas.drawPath(path, ring)
        }
        ring.shader = null
        ring.xfermode = null

        wave(-0.4f, 8f, 1f)
        ring.strokeWidth = 3 * thick
        ring.color = rgba(255, 255, 255, 0.82f)
        canvas.drawPath(path, ring)
        if (pose.sparkles) drawSparkles(canvas, c, r, sc, t)
    }

    /** Quầng sáng loang ra ngoài vòng, mềm và không có viền cứng. */
    private fun drawPulse(canvas: Canvas, c: Float, r: Float, sc: Float, pulse: Float) {
        if (pulse <= 0.001f || pulse >= 0.999f) return
        val fade = sin(pulse * PI.toFloat()) * (1 - pulse * 0.45f)
        val wave = r * (0.94f + pulse * 0.48f)
        val band = 18 * sc
        val outer = wave + band
        val inner = (wave - band) / outer
        fun stop(k: Float) = inner + (1 - inner) * k
        halo.shader = RadialGradient(
            c, c, outer,
            intArrayOf(rgba(249, 115, 22, 0f), rgba(249, 115, 22, 0f), rgba(249, 115, 22, 0.16f * fade), rgba(56, 189, 248, 0.10f * fade), rgba(56, 189, 248, 0f)),
            floatArrayOf(0f, inner, stop(0.5f), stop(0.75f), 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(c, c, outer, halo)
    }

    private fun drawSparkles(canvas: Canvas, c: Float, r: Float, sc: Float, t: Float) {
        face.shader = null
        face.clearShadowLayer()
        for (k in 0 until 5) {
            val a = t * 1.4f + k * TAU / 5
            val far = r + (20 + sin(t * 3 + k) * 7) * sc
            fill(if (k % 2 == 1) rgba(125, 211, 252, 0.85f) else rgba(251, 146, 60, 0.85f))
            canvas.drawCircle(c + cos(a) * far, c + sin(a) * far, (2.6f + sin(t * 5 + k) * 1.1f) * sc, face)
        }
    }

    private fun drawFace(canvas: Canvas, size: Float, t: Float, f: LumiFrame, light: Boolean, glow: Float, symbols: Boolean) {
        val s = size / 260f
        val mood = f.mood
        val tone = mood.tone
        val ink = when {
            tone == LumiTone.FROZEN -> if (light) 0xFF0284C7.toInt() else 0xFFBAE6FD.toInt()
            eyeColor == LumiEyes.BLACK || eyeColor == LumiEyes.AUTO && light -> DARK
            else -> 0xFFFFFFFF.toInt()
        }
        val dark = ink == DARK
        val sy = if (sin(t * 1.5f) > 0.968f) 0.16f else 1f
        val curious = mood == LumiMood.CURIOUS

        canvas.save()
        canvas.translate(
            size / 2 + f.gazeX * (if (curious) 18 else 14) * s,
            size / 2 + sin(t * 2.2f) * 2.8f * s + f.gazeY * (if (curious) 14 else 10) * s,
        )
        canvas.scale(s, s)
        face.shader = null
        face.strokeWidth = 4.6f
        val shadow = when {
            tone == LumiTone.CRIMSON -> rgba(244, 63, 94, 0.85f)
            tone == LumiTone.AMBER -> rgba(249, 115, 22, 0.68f)
            dark || tone == LumiTone.FROZEN && light -> rgba(15, 23, 42, 0.18f)
            else -> rgba(56, 189, 248, 0.48f)
        }
        face.setShadowLayer(if (dark) 4f else 10f * glow, 0f, 0f, shadow)
        // Ký hiệu ngoài vòng (dấu ?, chữ z) vẽ trước khi bóp mắt, để không giật theo nhịp chớp.
        if (symbols) drawOuterSymbol(canvas, t, mood, light, f.symbol.toFloat(), if (dark) 4f else 10f * glow, shadow)
        canvas.translate(f.lookX.toFloat(), f.lookY.toFloat())
        canvas.rotate(Math.toDegrees(f.tilt + (if (curious) f.gazeX * 0.14 else 0.0)).toFloat())
        val k = f.squash.toFloat() * 0.7f
        canvas.scale(f.lidX.toFloat() * (1 - k), max(0.06f, f.lidY.toFloat() * (1 + k)))
        fill(ink)

        if (f.face >= 0) {
            canvas.rotate(Math.toDegrees(LumiFaces.sway(f.face, t.toDouble())).toFloat())
            LumiFaces.items(f.face, t.toDouble(), sy.toDouble(), if (symbols) f.symbol else 0.0).forEach { drawItem(canvas, it, ink) }
            canvas.restore()
            return
        }
        when (mood) {
            LumiMood.RED_LOCK -> {
                val beat = 1 + sin(t * 5.2f) * 0.08f
                canvas.scale(beat, beat)
                stroke(if (light) 0xFFE11D48.toInt() else ink, 6.2f)
                for (x in floatArrayOf(-20f, 20f)) {
                    canvas.drawLine(x - 9, -9f, x + 9, 9f, face)
                    canvas.drawLine(x + 9, -9f, x - 9, 9f, face)
                }
            }
            LumiMood.DONE, LumiMood.SMILE -> arcs(canvas, ink, 4f, 9f, up = true)
            LumiMood.CUTE -> {
                arcs(canvas, ink, 4f, 9f, up = true)
                fill(rgba(251, 146, 60, 0.72f))
                canvas.drawCircle(-32f, 10f, 5f, face)
                canvas.drawCircle(32f, 10f, 5f, face)
            }
            LumiMood.ZEN -> arcs(canvas, ink, -1f, 8.5f, up = false)
            LumiMood.SLEEPY -> {
                val y = 2 + sin(t * 1.4f) * 2
                pill(canvas, -24f, y, 14f, 8f)
                pill(canvas, 10f, y, 14f, 8f)
            }
            LumiMood.SLEEP -> arcs(canvas, ink, 2f, 8.5f, up = false)
            LumiMood.ASK -> {
                pill(canvas, -24f, -12 * sy, 13f, 24 * sy)
                pill(canvas, 11f, -8 * sy, 13f, 16 * sy)
            }
            LumiMood.THINK -> {
                val x = sin(t * 2.1f) * 6
                pill(canvas, -24 + x, -10 * sy, 12f, 18 * sy)
                pill(canvas, 12 + x, -15 * sy, 12f, 23 * sy)
            }
            LumiMood.WINK -> {
                pill(canvas, -24f, -11 * sy, 13f, 22 * sy)
                stroke(ink, 4.6f)
                arc(canvas, 17f, 2f, 9f, up = true)
            }
            LumiMood.VOICE -> for (i in -1..1) {
                val h = 14 + abs(sin(t * 6.5f + i * 1.2f)) * 20
                pill(canvas, i * 18 - 4.5f, -h / 2, 9f, h)
            }
            LumiMood.INFINITE -> infinity(canvas, t, light)
            LumiMood.FREEZE -> {
                pill(canvas, -22f, -7f, 12f, 14f)
                pill(canvas, 10f, -7f, 12f, 14f)
            }
            LumiMood.PAUSE -> {
                pill(canvas, -23f, -22f, 14f, 44f)
                pill(canvas, 9f, -22f, 14f, 44f)
            }
            LumiMood.RESUME -> {
                canvas.translate(4 + sin(t * 5) * 2.5f, 0f)
                path.rewind()
                path.moveTo(-18f, -21f)
                path.lineTo(22f, 0f)
                path.lineTo(-18f, 21f)
                path.close()
                face.style = Paint.Style.FILL_AND_STROKE
                face.strokeWidth = 7.5f
                canvas.drawPath(path, face)
            }
            LumiMood.CURIOUS -> {
                pill(canvas, -25f, -13 * sy, 14f, 26 * sy)
                pill(canvas, 11f, -11 * sy, 13f, 22 * sy)
                if (sy == 1f) {
                    fill(if (light) 0xFF38BDF8.toInt() else 0xFFFB923C.toInt())
                    canvas.drawCircle(-18 + f.gazeX * 2.2f, -5 + f.gazeY * 1.7f, 2.4f, face)
                    canvas.drawCircle(17.5f + f.gazeX * 2.2f, -4 + f.gazeY * 1.7f, 2.1f, face)
                }
            }
            LumiMood.HAPPY, LumiMood.BLINK_CALM, LumiMood.LOOK_LEFT, LumiMood.AGENT_TIMER -> {
                val x = if (mood == LumiMood.LOOK_LEFT) -7f else 0f
                pill(canvas, -24 + x, -12 * sy, 13f, 24 * sy)
                pill(canvas, 11 + x, -12 * sy, 13f, 24 * sy)
            }
        }
        canvas.restore()
    }

    private fun drawItem(canvas: Canvas, item: LumiFaces.Item, ink: Int) {
        if (item.alpha <= 0.01) return
        val base = when (item.ink) {
            LumiFaces.Ink.INK -> ink
            LumiFaces.Ink.ORANGE -> 0xFFFB923C.toInt()
            LumiFaces.Ink.SKY -> 0xFF38BDF8.toInt()
        }
        val color = (base and 0x00FFFFFF) or ((item.alpha * 255 + 0.5).toInt() shl 24)
        fun n(i: Int) = item.n[i].toFloat()
        when (item.kind) {
            LumiFaces.Kind.PILL -> { fill(color); pill(canvas, n(0), n(1), n(2), n(3)) }
            LumiFaces.Kind.DOT -> { fill(color); canvas.drawCircle(n(0), n(1), n(2), face) }
            LumiFaces.Kind.ARC -> {
                stroke(color, n(5))
                rect.set(n(0) - n(2), n(1) - n(2), n(0) + n(2), n(1) + n(2))
                canvas.drawArc(rect, Math.toDegrees(item.n[3]).toFloat(), Math.toDegrees(item.n[4] - item.n[3]).toFloat(), false, face)
            }
            LumiFaces.Kind.LINE, LumiFaces.Kind.POLY -> {
                val solid = item.kind == LumiFaces.Kind.POLY
                val from = if (solid) 0 else 1
                path.rewind()
                for (i in from until item.n.size step 2) if (i == from) path.moveTo(n(i), n(i + 1)) else path.lineTo(n(i), n(i + 1))
                if (solid) { path.close(); fill(color) } else stroke(color, n(0))
                canvas.drawPath(path, face)
            }
            LumiFaces.Kind.TEXT -> { text(color, n(2), Paint.Align.LEFT); canvas.drawText(item.text, n(0), n(1), face) }
        }
    }

    private fun drawOuterSymbol(canvas: Canvas, t: Float, mood: LumiMood, light: Boolean, symbol: Float, blur: Float, shadow: Int) {
        val lift = (1 - symbol) * 8
        fun faded(c: Int) = (c and 0x00FFFFFF) or ((symbol * 255).toInt() shl 24)
        if (mood == LumiMood.SLEEP) {
            val z = sin(t * 2.2f) * 3 + lift
            text(faded(if (light) 0xFF0284C7.toInt() else 0xFF38BDF8.toInt()), 18f, Paint.Align.LEFT)
            canvas.drawText("z", 64f, -66 + z, face)
            face.textSize = 13f
            canvas.drawText("Z", 78f, -80 - z + lift * 2, face)
        } else if (mood == LumiMood.ASK) {
            val y = -84 + sin(t * 3.4f) * 3.5f + lift
            fill(faded(if (light) 0xFFFFF7ED.toInt() else 0xFF1C1917.toInt()))
            canvas.drawCircle(84f, y, 20f, face)
            stroke(faded(ORANGE), 3.2f)
            canvas.drawCircle(84f, y, 20f, face)
            face.clearShadowLayer()
            text(faded(ORANGE), 23f, Paint.Align.CENTER)
            canvas.drawText("?", 84f, y + 8.5f, face)
            face.setShadowLayer(blur, 0f, 0f, shadow)
        }
    }

    private fun fill(color: Int) {
        face.style = Paint.Style.FILL
        face.color = color
    }

    private fun stroke(color: Int, width: Float) {
        face.style = Paint.Style.STROKE
        face.color = color
        face.strokeWidth = width
    }

    private fun text(color: Int, size: Float, align: Paint.Align) {
        fill(color)
        face.typeface = Typeface.DEFAULT_BOLD
        face.textSize = size
        face.textAlign = align
    }

    private fun pill(canvas: Canvas, x: Float, y: Float, w: Float, h: Float) {
        val r = min(w, h) / 2
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, face)
    }

    private fun arcs(canvas: Canvas, color: Int, y: Float, r: Float, up: Boolean) {
        stroke(color, 4.6f)
        arc(canvas, -17f, y, r, up)
        arc(canvas, 17f, y, r, up)
    }

    private fun arc(canvas: Canvas, x: Float, y: Float, r: Float, up: Boolean) {
        rect.set(x - r, y - r, x + r, y + r)
        canvas.drawArc(rect, if (up) 207f else 27f, 126f, false, face)
    }

    private fun infinity(canvas: Canvas, t: Float, light: Boolean) {
        fun x(u: Float) = 44 * cos(u) / (1 + sin(u) * sin(u))
        fun y(u: Float) = 22 * sin(u) * cos(u) / (1 + sin(u) * sin(u))
        path.rewind()
        for (i in 0 until 96) {
            val u = i * TAU / 96
            if (i == 0) path.moveTo(x(u), y(u)) else path.lineTo(x(u), y(u))
        }
        path.close()
        val colors = if (light) intArrayOf(0xFF0284C7.toInt(), 0xFFEA580C.toInt(), 0xFF7C3AED.toInt())
        else intArrayOf(0xFF38BDF8.toInt(), 0xFFFB923C.toInt(), 0xFFE879F9.toInt())
        stroke(0xFF000000.toInt(), 7.5f)
        face.shader = LinearGradient(-44f, -22f, 44f, 22f, colors, null, Shader.TileMode.CLAMP)
        canvas.drawPath(path, face)
        face.shader = null
        fill(0xFFFFFFFF.toInt())
        val u = (t * 2.1f) % TAU
        canvas.drawCircle(x(u), y(u), 4.4f, face)
    }

    private fun ribbons(tone: LumiTone): List<Ribbon> = RIBBONS.getValue(tone)

    companion object {
        /** Màu mắt dùng chung cho mọi Lumi: trong app, Mini-Bar và widget. */
        @Volatile var eyeColor = LumiEyes.AUTO

        private const val DARK = 0xFF0B0F19.toInt()
        private const val DONE_WAVES_MS = 6_000f
        private val STILL = IntroPose()
        private const val TAU = (PI * 2).toFloat()
        private const val SEGMENTS = 104
        private const val BASE_R = 88f
        private const val ORANGE = 0xFFF97316.toInt()

        private fun rgba(r: Int, g: Int, b: Int, a: Float): Int =
            (min(255f, a * 255f + 0.5f).toInt() shl 24) or (r shl 16) or (g shl 8) or b

        private val RIBBONS = mapOf(
            LumiTone.PRISM to listOf(
                Ribbon(0f, -4.5f, 9.5f, rgba(56, 189, 248, 0.86f), rgba(244, 114, 182, 0.78f)),
                Ribbon(1.5f, 3.5f, 8.5f, rgba(167, 139, 250, 0.80f), rgba(251, 146, 60, 0.76f)),
                Ribbon(3f, 0f, 6.5f, rgba(255, 255, 255, 0.94f), rgba(253, 224, 71, 0.60f)),
            ),
            LumiTone.AMBER to listOf(
                Ribbon(0f, -4f, 9f, rgba(249, 115, 22, 0.92f), rgba(251, 191, 36, 0.84f)),
                Ribbon(1.5f, 4f, 8f, rgba(255, 255, 255, 0.90f), rgba(251, 146, 60, 0.82f)),
            ),
            LumiTone.CRIMSON to listOf(
                Ribbon(0f, -4f, 9.5f, rgba(244, 63, 94, 0.94f), rgba(251, 113, 133, 0.85f)),
                Ribbon(1.5f, 4f, 8f, rgba(255, 228, 230, 0.90f), rgba(225, 29, 72, 0.86f)),
            ),
            LumiTone.FROZEN to listOf(Ribbon(0f, -4f, 8f, rgba(224, 242, 254, 0.88f), rgba(125, 211, 252, 0.75f))),
        )
    }
}
