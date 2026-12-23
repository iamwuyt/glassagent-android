package com.glassagent.android.ui.lumi

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Cảnh các Lumi gặp nhau khi ghép máy, theo khung 960 x 540, cùng công thức với desktop/src/lumi/lanScene.mjs và LanScene.swift.
 * Hai máy: nhảy lại gần nhau, nối LAN rồi cùng cười. Ba máy trở lên: chạy vòng tròn quanh nhãn ở giữa.
 */
class LanScene(val lumis: List<One>, val beam: Double, val beamY: Double, val linked: Boolean) {
    class One(val x: Double, val y: Double, val size: Double, val face: Int, val rot: Double, val sx: Double, val sy: Double, val labelY: Double)

    companion object {
        const val W = 960.0
        const val H = 540.0
        private const val BASE_Y = 278.0
        private const val LEFT = 0
        private const val RIGHT = 1
        private const val SMILE = 3

        /** [count] là số máy tính cả máy này, tối đa 5; [e] là số giây từ lúc bắt đầu. */
        fun at(count: Int, e: Double): LanScene = if (count <= 2) pair(e) else circle(min(5, count), e)

        private fun pair(e: Double): LanScene {
            val near = min(1.0, e / 2)
            val ease = if (near < 0.5) 2 * near * near else 1 - (-2 * near + 2).pow(2) / 2
            val step = 157 * ease
            val smiling = e >= 3.1
            var y = BASE_Y
            var rot = 0.0
            var stretch = 0.0
            if (e < 2) {
                val hop = e % 1
                val arc = sin(PI * hop).pow(1.35)
                y -= 66 * arc
                rot = arc * 0.08
                stretch = sin(PI * 2 * hop) * 0.06
            } else if (smiling) {
                val joy = (e - 3.1) * 3.4
                y -= abs(sin(joy)) * 12 * min(1.0, (e - 3.1) / 0.4)
                rot = 0.06 * sin(joy)
            } else {
                y -= sin((e - 2) * 5) * 3
            }
            fun one(x: Double, face: Int, r: Double) = One(x, y, 168.0, if (smiling) SMILE else face, r, 1 - stretch, 1 + stretch, BASE_Y + 114)
            return LanScene(listOf(one(185 + step, RIGHT, rot), one(775 - step, LEFT, -rot)), ((e - 2) / 0.85).coerceIn(0.0, 1.0), y, smiling)
        }

        private fun circle(count: Int, e: Double): LanScene {
            val k = if (count > 3) 3.0 / count + 0.12 else 1.0
            val lumis = List(count) { i ->
                val a = e * 1.35 + i * PI * 2 / count
                val size = 148 * k * (0.88 + 0.16 * ((sin(a) + 1) / 2))
                val y = H / 2 + sin(a) * 132 - abs(sin(e * 6.4 + i * 2.1) * 8)
                One(W / 2 + cos(a) * 205, y, size, SMILE, cos(a) * 0.08, 1.0, 1.0, y + size * 0.6)
            }
            return LanScene(lumis, 0.0, H / 2, true)
        }
    }
}
