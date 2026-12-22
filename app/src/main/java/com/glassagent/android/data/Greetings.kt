package com.glassagent.android.data

object Greetings {
    val morning = listOf(
        "Chào buổi sáng {name}, hôm nay mình bắt đầu từ việc nào trước?",
        "Sáng nay {name} muốn ưu tiên việc gì trước?",
        "Chào sáng tốt lành {name}, mọi công cụ đã sẵn sàng",
        "{name} ơi, mở đầu buổi sáng thật mượt nào",
        "Một buổi sáng tràn năng lượng cùng {name}",
        "Chào {name}, sáng nay có kế hoạch gì mới không?",
        "Khởi động nhẹ nhàng rồi vào việc thôi {name}",
        "Chào buổi sáng {name}, bắt đầu ngày mới thật gọn nhé",
    )
    val afternoon = listOf(
        "Buổi chiều vui vẻ nhé {name}, Lumi luôn sẵn sàng khi bạn cần.",
        "Chiều nay {name} cần mình phụ một tay việc gì?",
        "Giữ nhịp thật tốt cho buổi chiều nhé {name}",
        "Chào {name}, chiều nay tập trung hoàn thành mục tiêu nào?",
        "{name} ơi, xử lý gọn nốt đầu việc chiều nay nhé",
        "Một buổi chiều thật hiệu quả cùng {name}",
        "Chào {name}, mọi ý tưởng chiều nay bắt đầu từ đây",
        "Sẵn sàng tăng tốc buổi chiều cùng {name}",
    )
    val evening = listOf(
        "Chào buổi tối {name}, cần Lumi phụ việc gì không?",
        "Tối nay {name} muốn tổng kết hay lên lịch cho ngày mai?",
        "Chào {name}, một buổi tối thật thư thái và gọn việc",
        "{name} ơi, để Lumi phụ bạn nốt phần việc tối nay nhé",
        "Chào buổi tối {name}, mình đang lắng nghe bạn đây",
        "Tối nay {name} có ý tưởng nào muốn thử nhanh không?",
        "Khép lại ngày thật êm và hiệu quả nhé {name}",
    )
    val night = listOf(
        "Khuya rồi {name}, cần Lumi phụ nốt việc gì không?",
        "Chào {name}, không gian đêm yên tĩnh rất hợp lên ý tưởng",
        "{name} ơi, việc lặp lại cứ giao Lumi chạy thay cho nhẹ",
        "Đêm muộn rồi {name}, làm nhanh gọn rồi nghỉ ngơi nhé",
        "Một phiên làm việc đêm thật êm cùng {name}",
        "Chào {name}, cần ghi nhanh ý tưởng trước khi nghỉ không?",
        "Luôn sẵn sàng đồng hành cùng {name} dù đã về khuya",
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
