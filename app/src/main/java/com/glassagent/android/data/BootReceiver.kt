package com.glassagent.android.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Sau khi khởi động lại máy hoặc cập nhật app, báo thức bị xóa: đặt lại mọi lịch đang bật. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val a = intent.action ?: return
        if (a != Intent.ACTION_BOOT_COMPLETED && a != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val list = AppState.schedules.filter { it.enabled }
        for (item in list) ScheduleRepository.schedule(context.applicationContext, item)
        com.glassagent.android.agent.local.LocalTimers.rearm(context.applicationContext)
        AppState.log("Lịch", "Đã đặt lại ${list.size} lịch sau khi khởi động")
        if (a == Intent.ACTION_MY_PACKAGE_REPLACED) com.glassagent.android.update.AppUpdater.onPackageReplaced(context.applicationContext)
    }
}
