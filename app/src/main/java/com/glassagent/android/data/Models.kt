package com.glassagent.android.data

enum class Mode(val key: String, val label: String) {
    CHAT("chat", "Chat"),
    IMAGE("img", "Tạo ảnh"),
    AGENT("agent", "Agent"),
    CODE("code", "Code Web");

    companion object {
        fun fromKey(k: String): Mode = values().firstOrNull { it.key == k } ?: CHAT
    }
}

enum class GlassMode(val key: String, val label: String) {
    LIGHT("light", "Sáng"),
    LIQUID("liquid", "Kính lỏng"),
    DARK("dark", "Tối");

    companion object {
        fun fromKey(k: String): GlassMode = values().firstOrNull { it.key == k } ?: LIGHT
    }
}

/** Hình nền. [videoUrl] trống là nền tĩnh vẽ bằng màu; [light] cho biết chữ nằm thẳng trên nền phải tối hay sáng. */
data class ThemeInfo(
    val key: String,
    val label: String,
    val light: Boolean = false,
    val videoUrl: String = "",
)

object Themes {
    private const val BASE = "https://d8j0ntlcm91z4.cloudfront.net/user_38xzZboKViGWJOttwIXH07lWA1P/"
    val all = listOf(
        ThemeInfo("white", "Trắng", light = true),
        ThemeInfo("black", "Đen"),
        ThemeInfo("peach", "Đào", light = true),
        ThemeInfo("mist", "Sương", light = true),
        ThemeInfo("blue", "Chiều xanh"),
        ThemeInfo("amber", "Hổ phách"),
        ThemeInfo("sunset", "Hoàng hôn"),
        ThemeInfo("tea", "Trà ấm"),
        ThemeInfo("lumen_night", "Đêm LŪMEN"),
        ThemeInfo("obsidian", "Obsidian"),
        ThemeInfo("classic", "Video hồ", videoUrl = BASE + "hf_20260826_124724_bc041163-d651-425f-aea3-2acc1efc2c96.mp4"),
        ThemeInfo("terranova", "Terranova", light = true, videoUrl = BASE + "hf_20260816_125506_3a597378-ec85-4ebd-bd22-03b45508ac62.mp4"),
        ThemeInfo("consentinel", "ConSentinel", videoUrl = BASE + "hf_20260912_105953_21ad8049-9088-4a00-bad3-aee6b5575a2b.mp4"),
        ThemeInfo("equilibrium", "Equilibrium", videoUrl = BASE + "hf_20260511_230229_7c9bc431-46cf-489a-948d-e8144d8eb5d4.mp4"),
        ThemeInfo("lumen", "LŪMEN", videoUrl = BASE + "hf_20260813_115057_94c3699b-0fd1-4124-bcf3-3626bb8c1f77.mp4"),
    )

    fun byKey(key: String): ThemeInfo = all.firstOrNull { it.key == key } ?: all[0]

    /** Hình nền theo khung giờ, cùng bảng với bản PC (desktop/src/lumi/looks.js) và iPhone. */
    fun keyForSlot(slot: String): String = when (slot) {
        "morning" -> "peach"
        "afternoon" -> "blue"
        "evening" -> "sunset"
        else -> "lumen_night"
    }

    /** Nền tự đổi theo chế độ làm việc khi người dùng bật Đổi nền theo chế độ. */
    fun keyForMode(mode: Mode): String = when (mode) {
        Mode.CHAT -> "classic"
        Mode.IMAGE -> "consentinel"
        Mode.CODE -> "equilibrium"
        Mode.AGENT -> "lumen"
    }
}

data class Msg(
    val role: String, // "user" hoặc "ai"
    val text: String,
    val thinking: String? = null,
    val sources: List<String> = emptyList(),
    val imagePath: String? = null,
    /** Tên các tệp gửi kèm; ảnh thì ghi là [PHOTO]. */
    val attachments: List<String> = emptyList(),
    /** Chữ đọc được trong tệp gửi kèm, giữ lại để hỏi tiếp về tệp đó. */
    val fileText: String = "",
    /** Thẻ tóm tắt của việc Agent vừa làm, app tự ghi để câu sau còn nhớ; không hiện ra màn hình. Xem agent/RunCard. */
    val card: String = "",
) {
    companion object { const val PHOTO = "ảnh" }
}

data class Session(
    val id: String,
    val mode: String,
    val title: String,
    val pinned: Boolean,
    val updatedAt: Long,
    val messages: List<Msg>,
    val codeHtml: String = "",
    /** Tóm tắt [memoAt] tin đầu tiên của khung Agent, xem agent/Orchestrator. */
    val memo: String = "",
    val memoAt: Int = 0,
)

data class SkillStep(
    val order: Int,
    /** tap, swipe, input, wait, back, home; bước tự học còn có open_app (tên ở [text] hoặc gói ở [resourceId]), notifications, quick_settings. */
    val type: String,
    val xRatio: Double = 0.0,
    val yRatio: Double = 0.0,
    val targetText: String = "",
    val resourceId: String = "",
    val fromX: Double = 0.0,
    val fromY: Double = 0.0,
    val toX: Double = 0.0,
    val toY: Double = 0.0,
    val durationMs: Int = 400,
    val delayMin: Double = 0.8,
    val delayMax: Double = 1.8,
    val riskTier: String = "green",
    val text: String = "",
    /** Ảnh neo xám 24x24 (base64) cắt quanh điểm chạm lúc ghi; dùng khi không tìm được phần tử. */
    val anchor: String = "",
    /** Chờ đến khi chữ này hiện trên màn hình (bước "wait" hoặc trước khi chạm). */
    val waitText: String = "",
    /** Thời hạn chờ tối đa (ms); 0 = mặc định. */
    val timeoutMs: Int = 0,
)

/** Quy trình (playbook) trên PC; điện thoại chỉ xem và ra lệnh PC chạy. */
data class PcPlaybook(val id: String, val title: String, val steps: List<String>, val mode: String = "")

data class MemoryItem(val tag: String, val text: String)

data class Skill(
    val id: String,
    val name: String,
    val trigger: String = "",
    val mode: String = "hybrid",
    val humanize: Boolean = true,
    val steps: List<SkillStep> = emptyList(),
    val memories: List<MemoryItem> = emptyList(),
    val enabled: Boolean = true,
    val successRate: Int = 0,
    val runs: Int = 0,
    /** Gói ứng dụng đích lúc ghi, để mở lại khi phục hồi. */
    val appPackage: String = "",
    /** Số lượt mỗi lần chạy; 0 = lặp theo mục "Thời lượng chạy" (xem agent/Rounds). */
    val rounds: Int = 1,
    /** Các bước viết bằng lời cho Agent. Khác rỗng thì luôn chạy bằng AI, không dùng [steps]. Xem agent/SkillGuide. */
    val guide: List<String> = emptyList(),
    /** Màn hình mở sẵn, thử lần lượt, cách nhau dấu "|": app:Tên, act:hành động hệ thống, https://...{q}, quick, notif. */
    val open: String = "",
    /** Câu hỏi khi thiếu thông tin bắt buộc; rỗng = không cần hỏi. */
    val ask: String = "",
    /** Ví dụ về thông tin cần nói. */
    val example: String = "",
    /** Câu gọi của Kĩ Năng Lumi tự học, ví dụ "Tìm {{từ khóa}} trên Shopee". Rỗng = không phải loại tự học. Xem agent/skills. */
    val phrase: String = "",
    /** Tên các chỗ thay đổi trong câu gọi, kèm giá trị lúc học. */
    val params: List<Pair<String, String>> = emptyList(),
    /** Số token AI đã dùng lúc học, và tổng số đã đỡ tốn nhờ chạy lại. */
    val tokens: Int = 0,
    val saved: Int = 0,
)

data class ScheduleItem(
    val id: String,
    val sourceId: String, // id Kĩ Năng hoặc "current"
    val sourceName: String,
    val hour: Int,
    val minute: Int,
    val freq: String, // daily, weekdays, once
    val enabled: Boolean = true,
    /** Số lượt mỗi lần đến giờ; 0 = lặp theo mục "Thời lượng chạy". */
    val rounds: Int = 1,
)

data class LogEntry(val time: String, val tag: String, val msg: String)
