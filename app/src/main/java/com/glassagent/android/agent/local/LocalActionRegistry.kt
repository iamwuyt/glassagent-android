package com.glassagent.android.agent.local

import android.content.Context
import android.content.Intent
import com.glassagent.android.agent.GlassAccessibilityService
import com.glassagent.android.data.AppState
import java.time.LocalDateTime

/** Kết quả một tác vụ. [opened]: đã mở màn hình khác, khung trợ lý nên đóng lại cho người dùng thấy. [image]: đường dẫn ảnh kèm theo. */
class LocalReply(val text: String, val opened: Boolean = false, val image: String? = null)

/** Lý do không làm được, viết cho người dùng đọc. */
class LocalError(message: String) : Exception(message)

/** Máy này không có sẵn thứ được nhắc tới (ví dụ ứng dụng lạ): để AI hiểu lại câu nói. */
class HandOver : Exception()

/** Cần người dùng bật một quyền trước; trang cấp quyền đã được mở. */
class NeedsGrant(message: String) : Exception(message)

typealias LocalHandler = suspend (LocalMatch, Context) -> LocalReply

/** Việc Tầng Cam: nói rõ sắp làm gì rồi mới làm. [ask] rỗng: không có gì phải xin phép, [run] chỉ trả lời. */
class Plan(val ask: String, val run: suspend () -> LocalReply)
typealias LocalPlanner = suspend (LocalMatch, Context) -> Plan

/**
 * Bảng đăng ký các tác vụ chạy ngay trên máy, 0 token AI. Thêm tác vụ: thêm luật vào local-actions/rules.json rồi thêm hàm vào tệp
 * của nhóm tương ứng; LocalActionsTest báo thiếu nếu quên một trong hai.
 */
object LocalActionRegistry {
    val handlers: Map<String, LocalHandler> = LinkedHashMap<String, LocalHandler>().apply {
        for (group in listOf(systemActions, fileActions, clipActions, clockActions, webActions, mediaActions, lanActions, placeActions, toolActions, macroActions,
            docActions, videoActions, photoActions, netActions, comfortActions, dailyActions, screenActions, remoteActions, adminActions,
            commonActions, lineActions, purseActions, noteActions, meetingActions, habitActions, studyActions, pictureActions, gearActions, privacyActions, peerActions, lumiActions)) {
            for ((id, handler) in group) require(put(id, handler) == null) { "Tác vụ $id đăng ký hai lần" }
        }
    }

    /** Các việc Tầng Cam, chỉ chạy sau khi hỏi người dùng. */
    val plans: Map<String, LocalPlanner> = filePlans + lanPlans + placePlans + netPlans + remotePlans + gearPlans + privacyPlans + peerPlans + lumiPlans

    /** Các việc mở trình chọn, máy quét hoặc thao tác trên ứng dụng phía sau: khung trợ lý phải nhường chỗ. */
    val PICKS = setOf(
        "24", "64", "65", "66", "69", "101", "102", "103", "106", "110", "111", "112", "113", "116", "117", "120", "121", "122", "124", "126", "127", "129",
        "172", "174", "175", "176", "177", "178", "197",
        "228", "306", "312", "315", "316", "317", "319", "379", "456", "457", "458", "463", "468",
    )

    /** Tính theo hàm sẽ chạy, vì nhiều câu của nhóm mới dùng lại hàm của nhóm cũ. */
    fun picks(m: LocalMatch): Boolean = m.act in PICKS || savesImage(m)

    val router: LocalActionRouter by lazy { LocalActionRouter(AppState.app.assets.open("rules.json").bufferedReader().use { it.readText() }) }

    /** Dựng sẵn bộ luật để câu lệnh đầu tiên không bị khựng. */
    fun warmUp() {
        Thread {
            router.match("tắt tiếng")
            router.match("tat tieng")
        }.start()
    }

    /** Chạy một tác vụ. [allowed] hỏi người dùng trước việc Tầng Cam; luôn do mã quyết định, không phải AI. */
    suspend fun perform(m: LocalMatch, ctx: Context, allowed: suspend (String) -> Boolean): LocalReply {
        val planner = plans[m.act] ?: return call(ctx, m.name) { handlers.getValue(m.act)(m, ctx) }
        val plan = planner(m, ctx)
        if (plan.ask.isNotEmpty() && !allowed(plan.ask)) throw LocalError("Bạn không cho phép nên mình chưa làm gì cả.")
        return call(ctx, m.name) { plan.run() }
    }

    /** Chạy một việc và nhớ cách hoàn tác. Lần hẹn vừa thêm hoặc vừa bỏ được tự nhớ, việc khác tự gọi [Undo.push]. */
    suspend fun call(ctx: Context, name: String, job: suspend () -> LocalReply): LocalReply {
        val last = Undo.snapshot().lastOrNull()
        val before = LocalTimers.all(ctx)
        val watch = LocalTimers.stopwatch(ctx)
        val out = job()
        if (name == UNDO || Undo.snapshot().lastOrNull() !== last) return out
        val now = LocalTimers.all(ctx)
        val added = (now - before.toSet()).map { it.id }.toSet()
        val gone = before - now.toSet()
        val watchChanged = LocalTimers.stopwatch(ctx) != watch
        Undo.push(
            name,
            if (added.isEmpty() && gone.isEmpty() && !watchChanged) null
            else {
                {
                    LocalTimers.cancel(ctx) { it.id in added }
                    gone.filter { it.at > System.currentTimeMillis() }.forEach { LocalTimers.put(ctx, it) }
                    if (watchChanged) LocalTimers.setStopwatch(ctx, watch)
                }
            },
        )
        return out
    }

    const val UNDO = "Hoàn tác"
}

/** Mở màn hình khác. Dùng dịch vụ Trợ năng khi có, vì Android chặn ứng dụng nền tự mở cửa sổ. */
internal fun open(ctx: Context, vararg intents: Intent): Boolean {
    val from: Context = GlassAccessibilityService.instance ?: ctx
    return intents.any {
        try {
            from.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }
}

internal fun now(): LocalDateTime = LocalDateTime.now()
