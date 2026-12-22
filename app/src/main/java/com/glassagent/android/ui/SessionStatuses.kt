package com.glassagent.android.ui

import com.glassagent.android.agent.Halted
import com.glassagent.android.agent.RunUi
import com.glassagent.android.data.PendingProblem
import com.glassagent.android.data.SessionStatus
import com.glassagent.android.data.SessionStatus.Tone

/** Dòng trạng thái của một phiên trong danh sách. Hàm thuần, có kiểm thử. */
object SessionStatuses {
    fun of(id: String, run: RunUi, halted: Halted?, busy: Boolean, problem: PendingProblem?, unseen: Boolean): SessionStatus? = when {
        run.running && run.sessionId == id -> when {
            run.approvalText != null -> SessionStatus("Chờ bạn duyệt · ${run.title}", Tone.ASK)
            run.paused -> SessionStatus("Đang tạm dừng · ${run.title}", Tone.PAUSE)
            else -> SessionStatus("Đang chạy · ${run.title}", Tone.LIVE)
        }
        halted != null && halted.sessionId == id -> SessionStatus("Chờ bật quyền Trợ năng", Tone.ASK)
        busy -> SessionStatus("Đang trả lời", Tone.LIVE)
        problem != null -> SessionStatus(problem.problem.title, Tone.BAD)
        unseen -> SessionStatus("Đã xong, chưa xem", Tone.DONE)
        else -> null
    }
}
