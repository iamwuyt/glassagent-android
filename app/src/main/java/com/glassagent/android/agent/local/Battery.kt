package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlin.math.abs
import kotlin.math.roundToInt

/** Số liệu pin mà Android luôn cho đọc. [heat] tính bằng độ C, [watts] là công suất đang vào hoặc ra khỏi pin; null khi máy không báo. */
internal class Battery(val level: Int, val charging: Boolean, val heat: Double?, val watts: Double?) {
    companion object {
        /** Sạc tới mức này rồi rút thì pin bền hơn. */
        const val FULL_ENOUGH = 85
        const val WEAK = 30

        fun read(ctx: Context): Battery {
            val now = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            fun n(key: String) = now?.getIntExtra(key, -1) ?: -1
            val level = n(BatteryManager.EXTRA_LEVEL)
            val scale = n(BatteryManager.EXTRA_SCALE)
            val status = n(BatteryManager.EXTRA_STATUS)
            val current = (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
            return Battery(
                if (level >= 0 && scale > 0) level * 100 / scale else -1,
                status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
                n(BatteryManager.EXTRA_TEMPERATURE).takeIf { it > 0 }?.let { it / 10.0 },
                watts(current, n(BatteryManager.EXTRA_VOLTAGE)),
            )
        }

        /** Phần lớn máy báo dòng điện bằng micro ampe, vài hãng báo bằng mili ampe. */
        fun watts(current: Int, millivolts: Int): Double? {
            if (current == Int.MIN_VALUE || current == 0 || millivolts <= 0) return null
            val amps = abs(current.toDouble()) / if (abs(current) < 20_000) 1_000 else 1_000_000
            return (amps * millivolts / 1000 * 10).roundToInt() / 10.0
        }
    }
}
