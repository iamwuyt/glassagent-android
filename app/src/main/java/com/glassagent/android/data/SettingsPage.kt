package com.glassagent.android.data

/** Các trang trong Cài đặt. [parent] là trang mà nút quay lại đưa về; null là chính danh sách Cài đặt. */
enum class SettingsPage(val title: String, private val up: String? = "LIST") {
    LIST("Cài đặt", null),
    MODEL("Model"), KEYS("API Key"), QUOTA("Hạn mức"), ROLES("Chế độ Key API", "KEYS"),
    DEVICES("Thiết bị"), ACCESS("Quyền"), SAFETY("An toàn"), ASSIST("Trợ lý giọng nói"),
    LOOK("Giao diện"), SKILLS("Kĩ Năng"), DAILY("Quy trình có sẵn", "SKILLS"), SCHEDULES("Lịch chạy", "SKILLS"), RUN("Cách chạy", "SKILLS"), MCP("Cổng kết nối MCP", "SKILLS"),
    HABITS("Lumi đã học"), LOG("Nhật ký"),
    GUIDE("Hướng dẫn"), BUGS("Báo lỗi"), UPDATE("Cập nhật");

    val parent: SettingsPage? get() = up?.let(::valueOf)
}
