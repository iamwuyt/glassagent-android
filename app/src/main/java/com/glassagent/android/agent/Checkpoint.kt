package com.glassagent.android.agent

import android.content.Context

/** Lưu vị trí đang chạy khi Dịch vụ Trợ năng bị hệ thống tắt, để bật lại xong chạy tiếp đúng bước. */
object Checkpoint {
    data class Point(val skillId: String, val stepIndex: Int, val round: Int, val savedAt: Long, val rounds: Int = Rounds.DEFAULT)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("glass_checkpoint", Context.MODE_PRIVATE)

    fun save(ctx: Context, p: Point) {
        sp(ctx).edit().putString("skillId", p.skillId).putInt("step", p.stepIndex).putInt("round", p.round)
            .putLong("at", p.savedAt).putInt("rounds", p.rounds).apply()
    }

    fun load(ctx: Context, maxAgeMs: Long = 30 * 60_000L, now: Long = System.currentTimeMillis()): Point? {
        val s = sp(ctx)
        val id = s.getString("skillId", null) ?: return null
        val at = s.getLong("at", 0L)
        if (now - at > maxAgeMs) {
            clear(ctx)
            return null
        }
        return Point(id, s.getInt("step", 0), s.getInt("round", 0), at, s.getInt("rounds", Rounds.DEFAULT))
    }

    fun clear(ctx: Context) {
        sp(ctx).edit().clear().apply()
    }
}
