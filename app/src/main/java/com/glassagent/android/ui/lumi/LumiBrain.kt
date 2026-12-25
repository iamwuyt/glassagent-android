package com.glassagent.android.ui.lumi

/** Nét mặt của Lumi, tên giống bản PC (desktop/src/lumi/drawLumi.js) và iPhone (ios/Shared/LumiDrawing.swift). */
enum class LumiMood {
    HAPPY, BLINK_CALM, LOOK_LEFT, ZEN, SLEEPY, SMILE, SLEEP,
    CURIOUS, WINK, CUTE, ASK, THINK, VOICE, INFINITE, DONE, AGENT_TIMER, PAUSE, RESUME, FREEZE, RED_LOCK;

    val tone: LumiTone
        get() = when (this) {
            RED_LOCK -> LumiTone.CRIMSON
            FREEZE -> LumiTone.FROZEN
            else -> LumiTone.PRISM
        }
}

/** Android không có tông cam như PC và iPhone: Quýt muốn vòng Lumi luôn nhiều màu, trừ lúc khóa và lúc Smart Stop dừng. */
enum class LumiTone { PRISM, CRIMSON, FROZEN }

/** Màu mắt do người dùng chọn. */
enum class LumiEyes(val key: String, val label: String) {
    AUTO("auto", "Tự động"), WHITE("white", "Trắng"), BLACK("black", "Đen");

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: AUTO
    }
}

/** Mọi thứ cần để vẽ một khung hình. Để nguyên giá trị sẵn có thì ra một hình tĩnh. */
class LumiFrame(var mood: LumiMood = LumiMood.HAPPY) {
    /** Nét 0..29 trong [LumiFaces]; -1 thì vẽ theo [mood]. */
    var face = -1

    /** Quãng đường sóng của vòng đã chạy. Cộng dồn theo tốc độ nên đổi tốc độ không làm vòng giật. */
    var flow = 0.0
    var lidX = 1.0
    var lidY = 1.0
    var squash = 0.0
    var lookX = 0.0
    var lookY = 0.0
    var tilt = 0.0

    /** Độ rõ của ký hiệu phụ (?, z) vừa hiện ra. */
    var symbol = 1.0

    /** Đã mang nét này được bao nhiêu mili giây. */
    var age = Double.MAX_VALUE

    /** Hướng nhìn theo ngón tay, từ -1 đến 1. */
    var gazeX = 0f
    var gazeY = 0f
}

/**
 * Quyết định Lumi đang mang nét nào và chuyển động ra sao, cùng cách tính với lớp LumiMotion trên PC và iPhone.
 * Lúc rảnh và lúc Agent chạy, Lumi đi theo các chuỗi 30 nét, mỗi nét 3 đến 6 giây.
 * Mỗi lần đổi nét đều chớp mắt và nảy nhẹ: khép 95 ms, đổi nét lúc mắt đang khép, rồi mở 155 ms.
 */
class LumiMotion(startMs: Long, private val random: () -> Double = { Math.random() }) {
    val frame = LumiFrame().apply { face = LumiFaces.CHAINS[1][0] }

    /** Lumi vừa ngủ hay vừa thức; để phát tiếng đúng một lần. */
    val asleep get() = frame.mood == LumiMood.SLEEP

    private var chain = 1
    private var stepIdx = 0
    private var pending: Pair<LumiMood, Int>? = null
    private var changedAt = Long.MIN_VALUE / 2
    private var shownAt = startMs
    private var nextFace = startMs + hold()
    private var lastActive = startMs
    private var last = startMs.toDouble()
    private var squashSpeed = 0.0
    private var speed = 0.65

    private fun hold() = 3_000 + (random() * 3_000).toLong()

    fun wake(nowMs: Long) {
        lastActive = nowMs
    }

    /** Đổi sang một nét mặt khác, hoặc về nét thở bình thường khi [rest]. */
    fun jump(nowMs: Long, rest: Boolean) {
        lastActive = nowMs
        val at = LumiFaces.CHAINS.indices.flatMap { c -> LumiFaces.CHAINS[c].indices.map { c to it } }
            .filter { (c, i) -> LumiFaces.CHAINS[c][i].let { if (rest) it == 18 else c > 0 && it != frame.face } }
        val (c, i) = at.getOrNull((random() * at.size).toInt().coerceAtMost(at.size - 1)) ?: return
        chain = c
        stepIdx = i
        nextFace = nowMs + hold()
    }

    /** Nảy lên một cái, ví dụ khi được chạm vào. */
    fun kick(power: Double = LIVELY_KICK) {
        squashSpeed = power
    }

    /** [forced] là nét mặt do app yêu cầu; null thì Lumi tự đổi. [near]: ngón tay đang ở gần. */
    fun step(nowMs: Long, forced: LumiMood? = null, near: Boolean = false, hour: Int = 12) {
        if (forced != null || near) lastActive = nowMs
        val working = forced == LumiMood.AGENT_TIMER
        val mood = forced ?: when {
            near -> LumiMood.CURIOUS
            nowMs - lastActive > SLEEP_AFTER_MS -> LumiMood.SLEEP
            else -> LumiMood.HAPPY
        }
        val story = mood == LumiMood.HAPPY || working
        if (story && (nowMs >= nextFace || (working && chain == 0))) {
            advance(working)
            nextFace = nowMs + hold()
        }
        val face = if (story) LumiFaces.CHAINS[chain][stepIdx] else -1
        if (pending == null && (mood != frame.mood || face != frame.face)) {
            pending = mood to face
            changedAt = nowMs
            kick(if (face in LumiFaces.LIVELY || mood in LumiFaces.LOUD) LIVELY_KICK else 0.032)
        }
        val age = (nowMs - changedAt).toDouble()
        val next = pending
        if (next != null && age >= LumiFaces.CLOSE_MS) {
            frame.mood = next.first
            frame.face = next.second
            pending = null
            shownAt = nowMs
        }
        val (x, y) = LumiFaces.lidAt(age)
        frame.lidX = x
        frame.lidY = y.coerceAtLeast(0.06)
        frame.age = (nowMs - shownAt).toDouble()
        frame.symbol = ((frame.age - 35) / 240).coerceIn(0.0, 1.0)
        move(nowMs, hour)
    }

    private fun advance(working: Boolean) {
        stepIdx++
        if (stepIdx < LumiFaces.CHAINS[chain].size && !(working && chain == 0)) return
        val choices = LumiFaces.CHAINS.indices.filter { it != chain && !(working && it == 0) }
        chain = choices[(random() * choices.size).toInt().coerceAtMost(choices.size - 1)]
        stepIdx = 0
    }

    // Lò xo và các độ lệch tính theo từng nhịp 1/60 giây, nên màn hình 60 hay 120 Hz đều chuyển động như nhau.
    private fun move(nowMs: Long, hour: Int) {
        val f = frame.face
        val x = if (f == 0) -7.0 else if (f == 1) 7.0 else 0.0
        val y = if (f == 2) -7.0 else if (f == 9 || f == 20) 3.0 else 0.0
        val tilt = if (f == 11) -0.09 else if (f == 24) 0.11 else 0.0
        val target = speedOf(frame.mood, f, hour)
        if (nowMs - last > 500) last = nowMs - BEAT_MS
        while (nowMs - last >= BEAT_MS - 0.01) {
            last += BEAT_MS
            squashSpeed = (squashSpeed - frame.squash * 0.22) * 0.76
            frame.squash += squashSpeed
            frame.lookX += (x - frame.lookX) * 0.16
            frame.lookY += (y - frame.lookY) * 0.16
            frame.tilt += (tilt - frame.tilt) * 0.14
            speed += (target - speed) * 0.06
            frame.flow += speed * BEAT_MS / 1000
        }
    }

    companion object {
        const val SLEEP_AFTER_MS = 5 * 60_000L
        private const val BEAT_MS = 1000.0 / 60
        private const val LIVELY_KICK = 0.085

        /** Tốc độ lượn sóng của vòng. */
        fun speedOf(mood: LumiMood, face: Int, hour: Int): Double = when (mood) {
            LumiMood.AGENT_TIMER, LumiMood.RESUME -> 1.45
            LumiMood.VOICE -> 2.0
            LumiMood.PAUSE -> 0.14
            LumiMood.SLEEP -> 0.35
            LumiMood.THINK, LumiMood.CURIOUS -> 1.02
            else -> (if (hour >= 22 || hour < 5) 0.42 else 0.65) *
                if (face in LumiFaces.SLOW) 0.6 else if (face in LumiFaces.FAST) 1.6 else 1.0
        }
    }
}
