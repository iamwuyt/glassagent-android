package com.glassagent.android.data

/** 30 câu chào ngắn, giống hệt nhau trên ba app: PC desktop/src/lumi/looks.js, iPhone GlassCore/Lumi.swift. */
object Greetings {
    val morning = listOf(
        "Chào buổi sáng, {name}",
        "Sáng nay làm gì trước, {name}?",
        "{name} ơi, vào việc thôi",
        "Một ngày mới, {name}",
        "Sáng nay có gì mới, {name}?",
        "Chúc {name} buổi sáng vui",
        "Lumi sẵn sàng rồi, {name}",
        "Bắt đầu nhẹ nhàng nhé, {name}",
    )
    val afternoon = listOf(
        "Chào buổi chiều, {name}",
        "Chiều nay làm gì, {name}?",
        "{name} ơi, làm tiếp nhé",
        "Giữ nhịp tốt nhé, {name}",
        "Lumi phụ gì được, {name}?",
        "Chúc {name} buổi chiều vui",
        "Còn việc nào nữa, {name}?",
        "Làm gọn rồi nghỉ, {name}",
    )
    val evening = listOf(
        "Chào buổi tối, {name}",
        "Tối nay làm gì, {name}?",
        "{name} ơi, Lumi nghe đây",
        "Buổi tối thư thái, {name}",
        "Khép ngày thật êm, {name}",
        "Mai có kế hoạch gì, {name}?",
        "Còn gì cần xong, {name}?",
    )
    val night = listOf(
        "Khuya rồi, {name}",
        "Đêm yên tĩnh nhé, {name}",
        "Để Lumi làm nốt, {name}",
        "Làm nhanh rồi nghỉ, {name}",
        "Ghi lại ý tưởng, {name}?",
        "Lumi vẫn ở đây, {name}",
        "Ngủ sớm nhé, {name}",
    )

    /** Khung giờ: morning 05-11, afternoon 12-17, evening 18-21, night 22-04. */
    fun slotOf(hour: Int): String = when (hour) {
        in 5..11 -> "morning"
        in 12..17 -> "afternoon"
        in 18..21 -> "evening"
        else -> "night"
    }

    fun listFor(slot: String): List<String> = when (slot) {
        "morning" -> morning
        "afternoon" -> afternoon
        "evening" -> evening
        else -> night
    }

    fun total(): Int = morning.size + afternoon.size + evening.size + night.size

    fun pick(name: String, slot: String, seed: Int): String {
        val list = listFor(slot)
        val idx = ((seed % list.size) + list.size) % list.size
        return list[idx].replace("{name}", name.ifBlank { "Quýt" })
    }
}
