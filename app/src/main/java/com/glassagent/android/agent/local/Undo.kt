package com.glassagent.android.agent.local

/** Cách trả lại các việc vừa làm tại máy, chỉ nhớ trong lúc app đang mở. Quy tắc giống PC (registry.py, macros.py). */
object Undo {
    private const val MAX = 20

    /** [back] null: việc này không trả lại được. */
    class Step(val label: String, val back: (suspend () -> Unit)?)

    private val steps = ArrayList<Step>()

    @Synchronized
    fun push(label: String, back: (suspend () -> Unit)?) {
        steps += Step(label, back)
        while (steps.size > MAX) steps.removeAt(0)
    }

    @Synchronized
    fun snapshot(): List<Step> = steps.toList()

    @Synchronized
    fun restore(old: List<Step>) {
        steps.clear()
        steps += old
    }

    fun clear() = restore(emptyList())

    /** Gộp mọi việc ghi được từ sau [old] thành một lần hoàn tác tên [label]. */
    fun merge(old: List<Step>, label: String) {
        val mine = snapshot().filter { s -> s.back != null && old.none { it === s } }
        restore(old)
        if (mine.isNotEmpty()) push(label) { mine.asReversed().forEach { it.back?.invoke() } }
    }

    suspend fun last(): LocalReply {
        val all = snapshot()
        val step = all.lastOrNull() ?: throw LocalError("Chưa có việc nào để hoàn tác kể từ lúc mở GlassAgent.")
        val rest = all.dropLast(1)
        if (step.back != null) {
            restore(rest)
            step.back.invoke()
            return LocalReply("Đã hoàn tác: ${step.label}.")
        }
        val before = rest.lastOrNull { it.back != null }
        restore(rest.dropLastWhile { it.back == null })
        return LocalReply(
            "Việc vừa rồi (${step.label}) không hoàn tác được." +
                if (before == null) "" else " Nói \"hoàn tác\" lần nữa nếu bạn muốn trả lại việc trước đó: ${before.label}.",
        )
    }
}
