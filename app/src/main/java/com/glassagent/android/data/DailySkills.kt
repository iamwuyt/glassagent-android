package com.glassagent.android.data

/**
 * 100 quy trình hằng ngày có sẵn. Không ghi vào skills.json: luôn đi kèm app, bản cập nhật sau tự có nội dung mới.
 *
 * Mỗi quy trình mở sẵn đúng màn hình ([Skill.open]) rồi để Agent làm theo các bước bằng lời ([Skill.guide]), không dùng tọa độ,
 * nên chạy được trên máy khác hãng, khác cỡ màn hình. Trợ lý giọng nói gọi bằng tên hoặc bằng từ khóa trong [Skill.trigger]
 * (nhiều từ khóa cách nhau dấu phẩy). Quy trình có [Skill.ask] cần thêm thông tin; nói luôn trong câu lệnh cũng được.
 */
object DailySkills {
    const val PREFIX = "daily_"

    private const val CLOCK = "app:Đồng hồ|app:Clock"
    private const val ALARMS = "act:android.intent.action.SHOW_ALARMS|$CLOCK"
    private const val CALENDAR = "app:Lịch|app:Google Calendar|app:Calendar"
    private const val DIAL = "act:android.intent.action.DIAL"
    private const val SMS = "app:Tin nhắn|app:Messages|app:Messaging"
    private const val CAMERA = "act:android.media.action.STILL_IMAGE_CAMERA|app:Máy ảnh|app:Camera"
    private const val PHOTOS = "app:Google Photos|app:Ảnh|app:Bộ sưu tập|app:Thư viện|app:Gallery"
    private const val NOTES = "app:Google Keep|app:Keep|app:Ghi chú|app:Notes"
    private const val SETTINGS = "act:android.settings.SETTINGS"
    private const val BATTERY = "act:android.intent.action.POWER_USAGE_SUMMARY|$SETTINGS"
    private const val GOOGLE = "https://www.google.com/search?q="

    class Group(val name: String, val skills: List<Skill>)

    private fun q(id: String, name: String, trigger: String, open: String, vararg steps: String, ask: String = "", example: String = "") = Skill(
        id = PREFIX + id, name = name, trigger = trigger, mode = "ai", open = open, guide = steps.toList(), ask = ask, example = example,
    )

    val groups: List<Group> = listOf(
        Group(
            "Giờ giấc",
            listOf(
                q(
                    "alarm_set", "Đặt báo thức", "đặt báo thức, hẹn báo thức, báo thức lúc", ALARMS,
                    "Bấm nút thêm báo thức (dấu +).",
                    "Chọn đúng giờ và phút người dùng yêu cầu; nếu có ô nhập số thì nhập số cho nhanh. Để ý buổi sáng hay chiều.",
                    "Nếu người dùng nói ngày lặp lại thì chọn các ngày đó, không nói thì để một lần.",
                    "Bấm Lưu hoặc OK, rồi kiểm tra báo thức vừa tạo đang bật và đọc lại giờ.",
                    ask = "Bạn muốn báo thức lúc mấy giờ?", example = "6 giờ 30 sáng mai",
                ),
                q(
                    "alarm_off", "Tắt báo thức", "tắt báo thức, hủy báo thức", ALARMS,
                    "Tìm báo thức người dùng nói đến trong danh sách, cuộn nếu chưa thấy.",
                    "Gạt công tắc của đúng báo thức đó sang tắt, không xóa.",
                    "Kiểm tra công tắc đã tắt và báo lại giờ của báo thức vừa tắt.",
                    ask = "Bạn muốn tắt báo thức nào?", example = "báo thức 6 giờ",
                ),
                q(
                    "alarm_list", "Xem các báo thức", "xem báo thức, kiểm tra báo thức, có những báo thức nào", ALARMS,
                    "Đọc danh sách báo thức, cuộn hết nếu dài.",
                    "Báo lại những báo thức đang bật theo thứ tự giờ, kèm ngày lặp lại. Không thay đổi gì.",
                ),
                q(
                    "timer", "Hẹn giờ đếm ngược", "hẹn giờ, đếm ngược, bấm giờ", "act:android.intent.action.SHOW_TIMERS|$CLOCK",
                    "Mở mục Hẹn giờ (Bộ hẹn giờ, Timer).",
                    "Nhập đúng số giờ, phút, giây người dùng yêu cầu.",
                    "Bấm Bắt đầu và kiểm tra đồng hồ đang chạy lùi.",
                    ask = "Bạn muốn hẹn giờ bao lâu?", example = "10 phút",
                ),
                q(
                    "stopwatch", "Bấm giờ thể thao", "đồng hồ bấm giờ, bật bấm giờ", CLOCK,
                    "Mở mục Đồng hồ bấm giờ (Stopwatch).",
                    "Nếu còn số cũ thì bấm Đặt lại, rồi bấm Bắt đầu.",
                    "Kiểm tra số đang chạy.",
                ),
                q(
                    "world_clock", "Xem giờ nước khác", "giờ ở nước, xem giờ ở, bây giờ là mấy giờ ở", GOOGLE + "giờ hiện tại ở {q}",
                    "Đọc giờ và ngày hiện tại của nơi người dùng hỏi trên trang kết quả.",
                    "Báo giờ, ngày và chênh bao nhiêu tiếng so với Việt Nam.",
                    ask = "Bạn muốn xem giờ ở đâu?", example = "Nhật Bản",
                ),
                q(
                    "calendar_today", "Xem lịch hôm nay", "lịch hôm nay, hôm nay có lịch gì, hôm nay có việc gì", CALENDAR,
                    "Chuyển sang chế độ xem Ngày hoặc Lịch biểu, chọn hôm nay.",
                    "Đọc hết các sự kiện hôm nay, cuộn nếu dài.",
                    "Báo từng sự kiện theo giờ. Không có thì nói hôm nay trống lịch.",
                ),
                q(
                    "calendar_tomorrow", "Xem lịch ngày mai", "lịch ngày mai, ngày mai có lịch gì, ngày mai có việc gì", CALENDAR,
                    "Chuyển sang chế độ xem Ngày, chọn ngày mai.",
                    "Đọc hết các sự kiện và báo theo giờ. Không có thì nói ngày mai trống lịch.",
                ),
                q(
                    "calendar_add", "Thêm lịch hẹn", "thêm lịch hẹn, tạo lịch hẹn, thêm sự kiện, đặt lịch hẹn", CALENDAR,
                    "Bấm nút tạo mới (dấu +), chọn Sự kiện.",
                    "Nhập tiêu đề, rồi chọn đúng ngày và giờ bắt đầu. Không nói giờ kết thúc thì để mặc định.",
                    "Có địa điểm thì điền vào ô địa điểm. Không mời thêm người.",
                    "Bấm Lưu, mở lại ngày đó để chắc chắn sự kiện đã có.",
                    ask = "Lịch hẹn gì, vào ngày giờ nào?", example = "khám răng 9 giờ sáng thứ Sáu",
                ),
                q(
                    "reminder", "Tạo lời nhắc", "nhắc tôi, tạo lời nhắc, nhắc mình", CALENDAR,
                    "Bấm nút tạo mới (dấu +), chọn Việc cần làm hoặc Lời nhắc; không có thì chọn Sự kiện.",
                    "Nhập nội dung cần nhắc, chọn đúng ngày giờ.",
                    "Bật thông báo đúng giờ nếu có lựa chọn, rồi bấm Lưu và kiểm tra lại.",
                    ask = "Bạn muốn nhắc việc gì, lúc nào?", example = "uống thuốc lúc 8 giờ tối",
                ),
            ),
        ),
        Group(
            "Gọi và nhắn",
            listOf(
                q(
                    "call", "Gọi điện cho người quen", "gọi điện cho, gọi điện thoại cho, gọi cho", DIAL,
                    "Tìm người dùng yêu cầu trong Danh bạ. Nếu họ đọc số thì nhập số.",
                    "Nếu có nhiều người trùng tên thì hỏi lại người dùng chọn ai, không tự đoán.",
                    "Bấm nút gọi của đúng người đó, thấy màn hình đang gọi thì xong.",
                    ask = "Bạn muốn gọi cho ai?", example = "mẹ",
                ),
                q(
                    "call_missed", "Xem cuộc gọi nhỡ", "cuộc gọi nhỡ, xem cuộc gọi nhỡ, ai gọi nhỡ", DIAL,
                    "Mở mục Gần đây (Nhật ký), chọn lọc Nhỡ nếu có.",
                    "Đọc các cuộc gọi nhỡ mới nhất, tối đa 5 cuộc, kèm tên hoặc số và giờ gọi. Không gọi lại.",
                ),
                q(
                    "call_back", "Gọi lại số vừa nhỡ", "gọi lại số vừa nhỡ, gọi lại cuộc gọi nhỡ", DIAL,
                    "Mở mục Gần đây, tìm cuộc gọi nhỡ mới nhất.",
                    "Nếu là số lạ hoặc bị đánh dấu làm phiền, lừa đảo thì hỏi người dùng có chắc muốn gọi không.",
                    "Bấm gọi lại đúng số đó.",
                ),
                q(
                    "sms_send", "Nhắn tin SMS", "nhắn tin cho, gửi tin nhắn cho, nhắn sms cho", SMS,
                    "Bấm bắt đầu cuộc trò chuyện mới, tìm đúng người nhận. Trùng tên thì hỏi lại.",
                    "Nhập đúng nội dung người dùng đọc, thêm dấu câu cho dễ đọc nhưng không đổi ý.",
                    "Kiểm tra lại người nhận và nội dung, rồi bấm Gửi.",
                    ask = "Nhắn cho ai, nội dung gì?", example = "Lan là tối nay mình về muộn",
                ),
                q(
                    "sms_read", "Đọc tin nhắn SMS mới", "đọc tin nhắn, đọc tin nhắn mới, có tin nhắn mới không", SMS,
                    "Xem các cuộc trò chuyện chưa đọc (chữ đậm hoặc có chấm).",
                    "Đọc tối đa 5 tin mới nhất: ai gửi, nội dung chính. Bỏ qua tin quảng cáo, không đọc mã xác thực.",
                    "Không trả lời và không bấm liên kết trong tin.",
                ),
                q(
                    "zalo_send", "Nhắn Zalo", "nhắn zalo cho, gửi zalo cho, nhắn tin zalo cho", "app:Zalo",
                    "Bấm ô Tìm kiếm ở trên cùng, nhập tên người hoặc nhóm nhận.",
                    "Chọn đúng người trong kết quả; trùng tên thì hỏi lại.",
                    "Chạm ô nhập tin, nhập đúng nội dung, kiểm tra lại tên ở đầu khung chat rồi bấm Gửi.",
                    ask = "Nhắn Zalo cho ai, nội dung gì?", example = "chị Hoa là em gửi hàng rồi",
                ),
                q(
                    "zalo_read", "Đọc tin Zalo chưa đọc", "đọc zalo, đọc tin zalo, kiểm tra zalo, có tin zalo mới không", "app:Zalo",
                    "Ở mục Tin nhắn, tìm các cuộc trò chuyện có số tin chưa đọc.",
                    "Đọc dòng xem trước ngoài danh sách, không mở từng cuộc để khỏi báo đã xem.",
                    "Báo tối đa 6 cuộc: tên và nội dung ngắn gọn.",
                ),
                q(
                    "zalo_call", "Gọi Zalo", "gọi zalo cho, gọi video zalo cho, gọi zalo", "app:Zalo",
                    "Bấm Tìm kiếm, nhập tên người cần gọi và mở đúng cuộc trò chuyện. Trùng tên thì hỏi lại.",
                    "Bấm biểu tượng gọi thoại ở góc trên; người dùng nói gọi video thì bấm biểu tượng video.",
                    "Thấy màn hình đang gọi thì xong.",
                    ask = "Bạn muốn gọi Zalo cho ai?", example = "bố",
                ),
                q(
                    "messenger_send", "Nhắn Messenger", "nhắn messenger cho, gửi messenger cho", "app:Messenger",
                    "Bấm Tìm kiếm, nhập tên người nhận và chọn đúng người. Trùng tên thì hỏi lại.",
                    "Nhập đúng nội dung, kiểm tra tên người nhận rồi bấm Gửi.",
                    ask = "Nhắn Messenger cho ai, nội dung gì?", example = "Minh là mai gặp nhé",
                ),
                q(
                    "contact_add", "Lưu số vào danh bạ", "lưu số điện thoại, thêm danh bạ, lưu danh bạ", "app:Danh bạ|app:Contacts|$DIAL",
                    "Bấm nút thêm liên hệ mới (dấu +).",
                    "Nhập tên và số điện thoại đúng như người dùng đọc.",
                    "Bấm Lưu và kiểm tra lại tên, số trên trang liên hệ.",
                    ask = "Tên và số điện thoại cần lưu là gì?", example = "Anh Nam 0912 345 678",
                ),
            ),
        ),
        Group(
            "Cài đặt nhanh",
            listOf(
                q(
                    "wifi", "Bật tắt Wi-Fi", "bật wifi, tắt wifi, bật wi-fi, tắt wi-fi", "act:android.settings.WIFI_SETTINGS",
                    "Xem công tắc Wi-Fi đang bật hay tắt.",
                    "Đưa công tắc về đúng trạng thái người dùng nói. Nếu không nói rõ thì đảo trạng thái hiện tại.",
                    "Khi bật, chờ vài giây rồi báo đang kết nối mạng nào.",
                ),
                q(
                    "wifi_connect", "Kết nối mạng Wi-Fi", "kết nối wifi, vào mạng wifi, đổi wifi", "act:android.settings.WIFI_SETTINGS",
                    "Bật Wi-Fi nếu đang tắt, chờ danh sách mạng hiện ra.",
                    "Chọn đúng tên mạng người dùng nói, cuộn nếu chưa thấy.",
                    "Mạng đã lưu thì chờ kết nối xong. Mạng hỏi mật khẩu thì dừng lại nhờ người dùng tự nhập.",
                    ask = "Bạn muốn vào mạng Wi-Fi nào?", example = "Nha Quyt 5G",
                ),
                q(
                    "bluetooth", "Bật tắt Bluetooth", "bật bluetooth, tắt bluetooth, kết nối tai nghe, kết nối loa", "act:android.settings.BLUETOOTH_SETTINGS",
                    "Đưa công tắc Bluetooth về đúng trạng thái người dùng nói. Nếu không nói rõ thì đảo trạng thái hiện tại.",
                    "Nếu người dùng muốn kết nối tai nghe hoặc loa thì chạm vào thiết bị đã ghép đôi phù hợp và chờ báo Đã kết nối.",
                    "Báo trạng thái cuối cùng.",
                ),
                q(
                    "mobile_data", "Bật tắt dữ liệu di động", "bật dữ liệu di động, tắt dữ liệu di động, bật 4g, tắt 4g, bật 5g, tắt 5g", "act:android.settings.DATA_USAGE_SETTINGS|act:android.settings.WIRELESS_SETTINGS|$SETTINGS",
                    "Tìm công tắc Dữ liệu di động (Mobile data). Không thấy thì vào Mạng và Internet, mục SIM.",
                    "Đưa công tắc về đúng trạng thái người dùng nói và báo lại.",
                ),
                q(
                    "hotspot", "Phát Wi-Fi từ điện thoại", "phát wifi, bật điểm phát sóng, tắt điểm phát sóng, bật hotspot, tắt hotspot", "act:android.settings.WIRELESS_SETTINGS|$SETTINGS",
                    "Tìm mục Điểm phát sóng và chia sẻ kết nối (Điểm truy cập cá nhân, Hotspot).",
                    "Bật hoặc tắt công tắc Điểm phát sóng Wi-Fi đúng như người dùng nói.",
                    "Khi bật, báo tên mạng đang phát. Không đọc mật khẩu.",
                ),
                q(
                    "airplane", "Bật tắt chế độ máy bay", "bật chế độ máy bay, tắt chế độ máy bay", "act:android.settings.AIRPLANE_MODE_SETTINGS|$SETTINGS",
                    "Tìm công tắc Chế độ máy bay.",
                    "Đưa về đúng trạng thái người dùng nói. Sắp bật thì nhớ rằng máy sẽ mất mạng, bấm xong là kết thúc ngay.",
                ),
                q(
                    "flashlight", "Bật tắt đèn pin", "bật đèn pin, tắt đèn pin, bật đèn flash", "quick",
                    "Trong bảng cài đặt nhanh, tìm ô Đèn pin (Flashlight). Chưa thấy thì vuốt sang trang bên.",
                    "Chạm ô đó để đưa về đúng trạng thái người dùng nói.",
                    "Bấm back để đóng bảng cài đặt nhanh.",
                ),
                q(
                    "dnd", "Bật tắt Không làm phiền", "bật không làm phiền, tắt không làm phiền, bật chế độ im lặng, đừng làm phiền", "act:android.settings.ZEN_MODE_SETTINGS|act:android.settings.SOUND_SETTINGS",
                    "Tìm mục Không làm phiền (Do Not Disturb).",
                    "Bật hoặc tắt đúng như người dùng nói. Có nói thời gian thì chọn thời lượng gần nhất.",
                    "Báo trạng thái, và khi nào tự tắt nếu có.",
                ),
                q(
                    "volume", "Chỉnh âm lượng", "chỉnh âm lượng, tăng âm lượng, giảm âm lượng, tắt tiếng", "act:android.settings.SOUND_SETTINGS",
                    "Tìm thanh trượt của loại âm thanh người dùng nói: nhạc và phim, chuông, thông báo hoặc báo thức. Không nói thì chọn nhạc và phim.",
                    "Chạm vào thanh trượt ở vị trí gần mức mong muốn, giảm hoặc tăng khoảng một phần tư nếu không nói mức.",
                    "Không đổi âm lượng báo thức nếu người dùng không yêu cầu.",
                ),
                q(
                    "brightness", "Chỉnh độ sáng màn hình", "chỉnh độ sáng, tăng độ sáng, giảm độ sáng", "act:android.settings.DISPLAY_SETTINGS",
                    "Tìm Độ sáng hoặc Mức sáng, mở ra nếu cần.",
                    "Chạm vào thanh trượt ở mức phù hợp: tăng hoặc giảm khoảng một phần tư nếu không nói mức.",
                    "Báo mức sáng sau khi chỉnh nếu có số.",
                ),
                q(
                    "dark_mode", "Bật tắt giao diện tối", "bật chế độ tối, tắt chế độ tối, bật giao diện tối, tắt giao diện tối, bật nền tối", "act:android.settings.DISPLAY_SETTINGS",
                    "Tìm mục Giao diện tối (Chế độ tối, Dark theme).",
                    "Đưa về đúng trạng thái người dùng nói và kiểm tra màn hình đã đổi màu.",
                ),
                q(
                    "eye_comfort", "Bật tắt lọc ánh sáng xanh", "bật lọc ánh sáng xanh, tắt lọc ánh sáng xanh, bật chế độ đọc sách, bật bảo vệ mắt", "act:android.settings.NIGHT_DISPLAY_SETTINGS|act:android.settings.DISPLAY_SETTINGS",
                    "Tìm mục Ánh sáng đêm (Bảo vệ mắt, Chế độ đọc, Night Light).",
                    "Bật hoặc tắt đúng như người dùng nói.",
                    "Có nói khung giờ thì đặt lịch đúng khung giờ đó.",
                ),
                q(
                    "location", "Bật tắt định vị", "bật định vị, tắt định vị, bật vị trí, tắt vị trí, bật gps, tắt gps", "act:android.settings.LOCATION_SOURCE_SETTINGS",
                    "Đưa công tắc Dùng vị trí về đúng trạng thái người dùng nói.",
                    "Có hộp thoại hỏi thì đọc kỹ, chỉ đồng ý phần bật tắt vị trí. Báo trạng thái cuối cùng.",
                ),
                q(
                    "screen_timeout", "Đổi thời gian tắt màn hình", "thời gian tắt màn hình, màn hình tự tắt sau", "act:android.settings.DISPLAY_SETTINGS",
                    "Tìm mục Thời gian chờ màn hình (Tự động khóa, Ngủ, Screen timeout). Một số máy để mục này trong Màn hình khóa.",
                    "Chọn mức gần nhất với thời gian người dùng nói và báo lại mức đã chọn.",
                    ask = "Bạn muốn màn hình tự tắt sau bao lâu?", example = "2 phút",
                ),
            ),
        ),
        Group(
            "Chăm sóc máy",
            listOf(
                q(
                    "battery_check", "Kiểm tra pin", "kiểm tra pin, pin còn bao nhiêu, xem pin, còn bao nhiêu pin", BATTERY,
                    "Đọc phần trăm pin và thời gian dùng còn lại nếu có.",
                    "Xem danh sách ứng dụng tốn pin, báo 3 ứng dụng tốn nhất. Không thay đổi cài đặt.",
                ),
                q(
                    "battery_saver", "Bật tắt tiết kiệm pin", "bật tiết kiệm pin, tắt tiết kiệm pin", "act:android.settings.BATTERY_SAVER_SETTINGS|$BATTERY",
                    "Tìm công tắc Tiết kiệm pin.",
                    "Đưa về đúng trạng thái người dùng nói và báo lại.",
                ),
                q(
                    "storage_check", "Kiểm tra bộ nhớ trống", "kiểm tra bộ nhớ, bộ nhớ còn bao nhiêu, xem dung lượng", "act:android.settings.INTERNAL_STORAGE_SETTINGS|$SETTINGS",
                    "Đọc dung lượng đã dùng và còn trống.",
                    "Báo 3 nhóm chiếm nhiều nhất (ảnh, ứng dụng, video...). Không xóa gì.",
                ),
                q(
                    "storage_clean", "Dọn tệp rác", "dọn rác, dọn dẹp điện thoại, dọn bộ nhớ, giải phóng bộ nhớ", "app:Files|app:Dọn dẹp|act:android.settings.INTERNAL_STORAGE_SETTINGS",
                    "Mở mục Dọn dẹp (Clean, Giải phóng dung lượng).",
                    "Chỉ chọn tệp rác và bộ nhớ đệm. Không chọn ảnh, video, tài liệu, tệp đã tải xuống.",
                    "Trước khi bấm dọn, kiểm tra lại các mục đã chọn. Báo dung lượng vừa giải phóng.",
                ),
                q(
                    "app_updates", "Cập nhật ứng dụng", "cập nhật ứng dụng, cập nhật các ứng dụng", "app:Play Store|app:CH Play|app:Cửa hàng Play",
                    "Chạm ảnh đại diện ở góc trên, chọn Quản lý ứng dụng và thiết bị.",
                    "Xem có bao nhiêu bản cập nhật, bấm Cập nhật tất cả.",
                    "Không mua gì và không bấm quảng cáo. Báo số ứng dụng đang cập nhật, không cần chờ tải xong.",
                ),
                q(
                    "system_update", "Kiểm tra cập nhật hệ thống", "cập nhật hệ thống, cập nhật điện thoại, kiểm tra cập nhật máy", "act:android.settings.SYSTEM_UPDATE_SETTINGS|act:android.settings.DEVICE_INFO_SETTINGS",
                    "Bấm Kiểm tra bản cập nhật và chờ kết quả.",
                    "Báo máy đã mới nhất chưa, hoặc tên và dung lượng bản mới. Không tự tải, không tự khởi động lại.",
                ),
                q(
                    "data_usage", "Xem dung lượng mạng đã dùng", "xem dung lượng mạng, dùng bao nhiêu dữ liệu, kiểm tra dữ liệu di động", "act:android.settings.DATA_USAGE_SETTINGS|$SETTINGS",
                    "Mở phần mức sử dụng dữ liệu di động của tháng này.",
                    "Báo tổng đã dùng và 3 ứng dụng dùng nhiều nhất. Không đổi cài đặt.",
                ),
                q(
                    "screen_time", "Xem thời gian dùng máy", "thời gian dùng máy, thời gian sử dụng điện thoại, hôm nay dùng máy bao lâu", "app:Digital Wellbeing|app:Thời gian sử dụng|$SETTINGS",
                    "Nếu đang ở Cài đặt thì tìm Sức khỏe kỹ thuật số (Digital Wellbeing, Thời gian sử dụng).",
                    "Đọc tổng thời gian hôm nay và 3 ứng dụng dùng lâu nhất.",
                    "Báo gọn trong 2 câu.",
                ),
            ),
        ),
        Group(
            "Đi lại",
            listOf(
                q(
                    "directions", "Chỉ đường", "chỉ đường đến, chỉ đường tới, tìm đường đến, tìm đường tới, đường đến", "https://www.google.com/maps/dir/?api=1&destination={q}",
                    "Kiểm tra điểm đến đúng nơi người dùng nói. Có nhiều nơi trùng tên thì chọn nơi gần nhất và nói rõ địa chỉ.",
                    "Chọn phương tiện người dùng nói, không nói thì chọn xe máy, không có xe máy thì ô tô.",
                    "Đọc quãng đường, thời gian, rồi bấm Bắt đầu để dẫn đường.",
                    ask = "Bạn muốn đi đến đâu?", example = "chợ Bến Thành",
                ),
                q(
                    "go_home", "Chỉ đường về nhà", "chỉ đường về nhà, đường về nhà", "app:Google Maps|app:Maps|app:Bản đồ",
                    "Bấm ô tìm kiếm, chọn địa điểm Nhà đã lưu. Chưa lưu Nhà thì hỏi người dùng địa chỉ.",
                    "Bấm Đường đi, đọc thời gian và quãng đường, rồi bấm Bắt đầu.",
                ),
                q(
                    "go_work", "Chỉ đường đến chỗ làm", "chỉ đường đi làm, chỉ đường đến chỗ làm, chỉ đường đến công ty", "app:Google Maps|app:Maps|app:Bản đồ",
                    "Bấm ô tìm kiếm, chọn địa điểm Cơ quan đã lưu. Chưa lưu thì hỏi người dùng địa chỉ.",
                    "Bấm Đường đi, đọc thời gian và quãng đường, rồi bấm Bắt đầu.",
                ),
                q(
                    "traffic", "Xem tắc đường", "xem tắc đường, có tắc đường không, tình hình giao thông", "app:Google Maps|app:Maps|app:Bản đồ",
                    "Bấm nút Lớp bản đồ, bật Giao thông.",
                    "Bấm nút vị trí của tôi. Nếu người dùng nói tuyến đường thì tìm tuyến đó.",
                    "Báo đoạn nào màu đỏ hoặc cam, hoặc nói đường thông thoáng.",
                ),
                q(
                    "gas_station", "Tìm cây xăng gần đây", "cây xăng gần đây, tìm cây xăng, cây xăng gần nhất", "https://www.google.com/maps/search/?api=1&query=cây xăng gần đây",
                    "Đọc 3 cây xăng gần nhất đang mở cửa: tên, khoảng cách.",
                    "Mở cây gần nhất để người dùng bấm chỉ đường nếu muốn.",
                ),
                q(
                    "atm", "Tìm cây rút tiền gần đây", "tìm atm, atm gần đây, cây rút tiền gần đây", "https://www.google.com/maps/search/?api=1&query=ATM {q} gần đây",
                    "Có nói tên ngân hàng thì chỉ chọn ATM của ngân hàng đó.",
                    "Báo 3 nơi gần nhất: tên, địa chỉ, khoảng cách.",
                ),
                q(
                    "pharmacy", "Tìm nhà thuốc gần đây", "nhà thuốc gần đây, tìm nhà thuốc, hiệu thuốc gần đây", "https://www.google.com/maps/search/?api=1&query=nhà thuốc đang mở cửa gần đây",
                    "Đọc 3 nhà thuốc gần nhất đang mở cửa: tên, khoảng cách, giờ đóng cửa.",
                    "Mở nơi gần nhất, có số điện thoại thì đọc luôn.",
                ),
                q(
                    "book_ride", "Đặt xe", "đặt xe đến, đặt xe đi, đặt xe, gọi xe đến", "app:Grab|app:Be|app:Xanh SM",
                    "Nhập điểm đến người dùng nói, chọn đúng kết quả. Điểm đón để vị trí hiện tại.",
                    "Chọn loại xe người dùng nói, không nói thì xem giá xe máy và ô tô.",
                    "Dừng trước nút Đặt xe: trả action ask, đọc giá, loại xe và hỏi người dùng có đặt không. Chỉ bấm đặt khi người dùng đồng ý.",
                    ask = "Bạn muốn đặt xe đi đâu?", example = "sân bay Nội Bài",
                ),
                q(
                    "share_location", "Gửi vị trí của tôi", "gửi vị trí cho, chia sẻ vị trí cho", "app:Zalo",
                    "Tìm và mở đúng cuộc trò chuyện với người nhận. Trùng tên thì hỏi lại.",
                    "Bấm nút mở rộng (dấu ba chấm hoặc dấu +) cạnh ô nhập, chọn Vị trí.",
                    "Chọn gửi vị trí hiện tại, không chọn chia sẻ trực tiếp nếu người dùng không yêu cầu, rồi bấm Gửi.",
                    ask = "Bạn muốn gửi vị trí cho ai?", example = "anh Tuấn",
                ),
                q(
                    "bus_route", "Tìm tuyến xe buýt", "tìm xe buýt đến, đi xe buýt đến, tuyến xe buýt đến", "https://www.google.com/maps/dir/?api=1&destination={q}&travelmode=transit",
                    "Đọc 2 cách đi nhanh nhất: số tuyến, trạm lên, trạm xuống, tổng thời gian.",
                    "Báo cả giờ chuyến gần nhất nếu có.",
                    ask = "Bạn muốn đi xe buýt đến đâu?", example = "Đại học Bách khoa",
                ),
            ),
        ),
        Group(
            "Tin tức, tra cứu",
            listOf(
                q(
                    "weather_today", "Thời tiết hôm nay", "thời tiết hôm nay, hôm nay có mưa không, trời hôm nay", GOOGLE + "thời tiết hôm nay",
                    "Đọc nhiệt độ hiện tại, cao nhất, thấp nhất, khả năng mưa.",
                    "Báo gọn trong 2 câu, có mưa thì nhắc mang áo mưa.",
                ),
                q(
                    "weather_place", "Thời tiết một nơi", "thời tiết ở, thời tiết tại, dự báo thời tiết, trời có mưa ở", GOOGLE + "thời tiết {q}",
                    "Đọc dự báo của đúng nơi và ngày người dùng hỏi.",
                    "Báo nhiệt độ, khả năng mưa và gió nếu mạnh.",
                    ask = "Bạn muốn xem thời tiết ở đâu, ngày nào?", example = "Đà Lạt cuối tuần này",
                ),
                q(
                    "news", "Tóm tắt tin nổi bật", "đọc tin tức, tin tức hôm nay, tóm tắt tin tức, có tin gì mới", "https://vnexpress.net/tin-tuc-24h",
                    "Đọc 5 tiêu đề mới nhất, cuộn thêm nếu cần. Bỏ qua quảng cáo.",
                    "Tóm tắt mỗi tin một câu ngắn. Không cần mở từng bài.",
                ),
                q(
                    "news_topic", "Tin theo chủ đề", "đọc tin về, tin tức về, tìm tin về", "https://www.google.com/search?tbm=nws&q={q}",
                    "Đọc 5 tin mới nhất đúng chủ đề, ưu tiên báo lớn.",
                    "Tóm tắt mỗi tin một câu, kèm tên báo và thời gian đăng.",
                    ask = "Bạn muốn nghe tin về chủ đề gì?", example = "xe điện",
                ),
                q(
                    "gold", "Giá vàng hôm nay", "giá vàng, giá vàng hôm nay", GOOGLE + "giá vàng SJC hôm nay",
                    "Tìm giá mua vào, bán ra của vàng miếng SJC và vàng nhẫn. Mở một trang báo hoặc trang SJC nếu trang kết quả không có số.",
                    "Báo giá theo triệu đồng một lượng, kèm giờ cập nhật.",
                ),
                q(
                    "fuel", "Giá xăng hôm nay", "giá xăng, giá xăng hôm nay, giá dầu hôm nay", GOOGLE + "giá xăng dầu hôm nay Petrolimex",
                    "Tìm giá E5 RON 92, RON 95 và dầu diesel mới nhất.",
                    "Báo giá, và tăng hay giảm so với lần trước nếu có. Nói rõ ngày áp dụng.",
                ),
                q(
                    "fx", "Tỷ giá ngoại tệ", "tỷ giá, tỉ giá, tỷ giá đô, đổi tiền", GOOGLE + "tỷ giá {q} hôm nay Vietcombank",
                    "Đọc tỷ giá người dùng hỏi, không nói thì đọc đô la Mỹ. Có số tiền thì tính ra tiền Việt.",
                    "Báo nguồn và giờ cập nhật. Không mở ứng dụng ngân hàng.",
                ),
                q(
                    "lottery", "Kết quả xổ số", "kết quả xổ số, xổ số hôm nay, xổ số", GOOGLE + "kết quả xổ số {q} hôm nay",
                    "Tìm đúng đài hoặc miền người dùng nói, không nói thì lấy miền Bắc. Kiểm tra đúng ngày.",
                    "Báo giải đặc biệt và giải nhất. Chưa đến giờ quay thì nói rõ.",
                ),
                q(
                    "football", "Lịch và tỷ số bóng đá", "tỷ số bóng đá, kết quả bóng đá, lịch bóng đá, lịch thi đấu bóng đá", GOOGLE + "lịch thi đấu tỷ số bóng đá {q} hôm nay",
                    "Đọc trận của đội hoặc giải người dùng nói, không nói thì chọn các trận lớn hôm nay.",
                    "Báo tỷ số hoặc giờ đá theo giờ Việt Nam.",
                ),
                q(
                    "web_search", "Tìm trên Google", "tìm trên google, tra google, tìm google", "$GOOGLE{q}",
                    "Đọc phần trả lời nhanh và 3 kết quả đầu, bỏ qua quảng cáo.",
                    "Chưa rõ thì mở một trang uy tín để đọc. Trả lời ngắn gọn đúng câu hỏi và nói lấy từ trang nào.",
                    ask = "Bạn muốn tìm gì?", example = "cách trồng quýt trong chậu",
                ),
            ),
        ),
        Group(
            "Giải trí",
            listOf(
                q(
                    "youtube_search", "Mở video YouTube", "tìm trên youtube, mở youtube tìm, xem youtube", "https://www.youtube.com/results?search_query={q}",
                    "Chọn video đúng yêu cầu nhất, ưu tiên kênh chính thức, bỏ qua quảng cáo.",
                    "Mở video và kiểm tra đang phát. Có nút Bỏ qua quảng cáo thì bấm.",
                    ask = "Bạn muốn xem gì trên YouTube?", example = "hướng dẫn nấu phở bò",
                ),
                q(
                    "music_play", "Phát nhạc", "phát nhạc, nghe nhạc, bật bài, bật nhạc, mở bài hát", "https://www.youtube.com/results?search_query={q} nhạc",
                    "Máy có Spotify, Zing MP3 hoặc YouTube Music và người dùng nói tên ứng dụng đó thì mở ứng dụng đó để tìm.",
                    "Chọn đúng bài hát hoặc danh sách nhạc phù hợp, bỏ qua quảng cáo.",
                    "Bấm phát và kiểm tra nhạc đang chạy.",
                    ask = "Bạn muốn nghe bài gì hoặc của ai?", example = "nhạc Trịnh Công Sơn",
                ),
                q(
                    "music_pause", "Tạm dừng nhạc", "tạm dừng nhạc, tắt nhạc, ngừng phát nhạc", "notif",
                    "Trong bảng thông báo, tìm thẻ đang phát nhạc hoặc video.",
                    "Bấm nút Tạm dừng rồi bấm back để đóng bảng thông báo. Không có gì đang phát thì báo lại.",
                ),
                q(
                    "music_next", "Chuyển bài kế tiếp", "chuyển bài, bài tiếp theo, bài kế tiếp", "notif",
                    "Trong bảng thông báo, tìm thẻ đang phát nhạc.",
                    "Bấm nút Bài tiếp theo rồi bấm back. Báo tên bài mới nếu thấy.",
                ),
                q(
                    "tiktok_search", "Tìm video TikTok", "tìm trên tiktok, mở tiktok tìm, xem tiktok về", "app:TikTok",
                    "Bấm biểu tượng Tìm kiếm, nhập nội dung người dùng nói và chọn gợi ý phù hợp.",
                    "Mở video đầu tiên đúng chủ đề. Không bấm theo dõi, thích hay bình luận.",
                    ask = "Bạn muốn tìm gì trên TikTok?", example = "mẹo chụp ảnh sản phẩm",
                ),
                q(
                    "radio", "Nghe đài", "nghe đài, mở đài, bật radio, nghe radio", GOOGLE + "nghe đài trực tuyến {q} VOV",
                    "Mở trang nghe trực tuyến của đúng kênh, không nói thì chọn VOV1.",
                    "Bấm phát và kiểm tra đang có tiếng (nút đổi thành tạm dừng).",
                ),
                q(
                    "podcast", "Nghe podcast, sách nói", "nghe podcast, nghe sách nói, mở sách nói", "https://www.youtube.com/results?search_query={q} podcast sách nói",
                    "Chọn tập đúng chủ đề, ưu tiên bản đầy đủ của kênh chính thức.",
                    "Bấm phát và báo tên tập, thời lượng.",
                    ask = "Bạn muốn nghe podcast hay sách nào?", example = "Đắc nhân tâm",
                ),
                q(
                    "karaoke", "Mở karaoke", "hát karaoke, mở karaoke, karaoke bài", "https://www.youtube.com/results?search_query=karaoke {q}",
                    "Chọn bản karaoke đúng bài, đúng tông nam hoặc nữ nếu người dùng nói.",
                    "Mở video, bấm toàn màn hình nếu có nút, kiểm tra đang phát.",
                    ask = "Bạn muốn hát bài gì?", example = "Diễm xưa tông nữ",
                ),
                q(
                    "movie_showtimes", "Xem lịch chiếu phim", "lịch chiếu phim, phim đang chiếu, rạp chiếu phim", GOOGLE + "lịch chiếu phim rạp hôm nay {q}",
                    "Đọc các phim đang chiếu, hoặc suất chiếu của phim và rạp người dùng nói.",
                    "Báo tối đa 5 phim hoặc 5 suất chiếu gần nhất. Không đặt vé, không thanh toán.",
                ),
                q(
                    "kids_video", "Mở video cho bé", "mở video cho bé, mở hoạt hình, bật hoạt hình", "app:YouTube Kids|https://www.youtube.com/results?search_query=hoạt hình thiếu nhi {q}",
                    "Tìm đúng phim hoặc nhân vật người dùng nói, không nói thì chọn hoạt hình thiếu nhi tiếng Việt.",
                    "Chỉ chọn kênh thiếu nhi rõ ràng, nội dung lành mạnh, rồi bấm phát.",
                ),
            ),
        ),
        Group(
            "Mạng xã hội",
            listOf(
                q(
                    "notifications", "Đọc thông báo", "đọc thông báo, có thông báo gì, xem thông báo", "notif",
                    "Đọc các thông báo trong bảng, cuộn xuống nếu còn. Bỏ qua quảng cáo và thông báo hệ thống chạy ngầm.",
                    "Không đọc mã xác thực, số dư hay thông tin ngân hàng.",
                    "Bấm back để đóng bảng, rồi báo tối đa 6 thông báo quan trọng nhất. Không xóa thông báo nào.",
                ),
                q(
                    "facebook_notif", "Xem thông báo Facebook", "thông báo facebook, xem thông báo facebook, kiểm tra facebook", "app:Facebook",
                    "Mở tab Thông báo (hình chuông).",
                    "Đọc các thông báo mới, gộp những cái giống nhau, báo tối đa 6 mục. Không bấm thích, không trả lời.",
                ),
                q(
                    "facebook_post", "Đăng bài Facebook", "đăng bài facebook, đăng facebook, viết bài facebook", "app:Facebook",
                    "Chạm ô Bạn đang nghĩ gì.",
                    "Nhập đúng nội dung người dùng đọc, sửa lỗi chính tả nhưng không đổi ý.",
                    "Kiểm tra đối tượng xem bài (Công khai hay Bạn bè) và giữ nguyên nếu người dùng không nói.",
                    "Bấm Đăng sau khi người dùng duyệt, rồi kiểm tra bài đã lên.",
                    ask = "Bạn muốn đăng nội dung gì?", example = "Hôm nay shop mở cửa đến 9 giờ tối",
                ),
                q(
                    "facebook_page", "Kiểm tra tin nhắn trang bán hàng", "kiểm tra trang, tin nhắn trang, kiểm tra tin nhắn khách", "app:Meta Business Suite|app:Business Suite|app:Facebook",
                    "Mở Hộp thư, xem các tin nhắn và bình luận chưa đọc.",
                    "Báo số tin chưa trả lời, tên khách và họ hỏi gì, tối đa 6 khách. Không tự trả lời.",
                ),
                q(
                    "tiktok_stats", "Xem lượt xem TikTok", "kiểm tra tiktok, lượt xem tiktok, xem kênh tiktok", "app:TikTok",
                    "Mở tab Hồ sơ của tôi.",
                    "Đọc số người theo dõi, lượt thích và lượt xem của 5 video mới nhất.",
                    "Báo video nào nhiều lượt xem nhất.",
                ),
                q(
                    "birthday", "Xem sinh nhật bạn bè", "sinh nhật hôm nay, hôm nay sinh nhật ai, xem sinh nhật", "app:Facebook",
                    "Mở Menu, tìm mục Sinh nhật (hoặc tìm kiếm chữ Sinh nhật).",
                    "Đọc tên người có sinh nhật hôm nay và 3 ngày tới. Không tự gửi lời chúc.",
                ),
                q(
                    "screen_summary", "Tóm tắt màn hình đang mở", "tóm tắt màn hình, đọc màn hình, trên màn hình có gì", "",
                    "Giữ nguyên ứng dụng đang mở. Đọc nội dung trên màn hình, cuộn xuống tối đa 4 lần nếu là bài viết dài.",
                    "Tóm tắt ý chính trong 3 câu. Không bấm gì khác.",
                ),
                q(
                    "translate_screen", "Dịch màn hình đang mở", "dịch màn hình, dịch trang này, dịch cho tôi màn hình", "",
                    "Giữ nguyên ứng dụng đang mở. Đọc chữ nước ngoài trên màn hình.",
                    "Dịch phần chính sang tiếng Việt, ngắn gọn và dễ hiểu. Không bấm gì.",
                ),
            ),
        ),
        Group(
            "Mua sắm, ăn uống",
            listOf(
                q(
                    "shopee_search", "Tìm hàng trên Shopee", "tìm trên shopee, tìm shopee, mua trên shopee", "https://shopee.vn/search?keyword={q}",
                    "Xem kết quả, bỏ qua sản phẩm ghi Tài trợ nếu không phù hợp.",
                    "Chọn 3 sản phẩm bán nhiều, đánh giá từ 4,7 sao trở lên.",
                    "Báo tên ngắn, giá, số đã bán. Không thêm vào giỏ, không đặt mua.",
                    ask = "Bạn muốn tìm món gì trên Shopee?", example = "tai nghe chống ồn dưới 500 nghìn",
                ),
                q(
                    "shopee_orders", "Kiểm tra đơn Shopee", "kiểm tra đơn hàng, đơn hàng shopee, đơn shopee tới đâu rồi", "app:Shopee",
                    "Mở tab Tôi, vào Đơn mua, chọn Chờ giao hàng.",
                    "Đọc tên hàng và trạng thái vận chuyển mới nhất của từng đơn, tối đa 5 đơn.",
                    "Không bấm Đã nhận hàng, không hủy đơn.",
                ),
                q(
                    "shopee_coins", "Điểm danh nhận xu Shopee", "điểm danh shopee, nhận xu shopee, lấy xu shopee", "app:Shopee",
                    "Đóng quảng cáo bật lên nếu có. Mở mục Shopee Xu.",
                    "Bấm nút điểm danh hoặc Nhận xu của hôm nay. Đã nhận rồi thì báo lại.",
                    "Không chơi trò chơi, không mua gì. Báo số xu nhận được.",
                ),
                q(
                    "price_compare", "So sánh giá", "so sánh giá, giá bao nhiêu, xem giá", GOOGLE + "giá {q}",
                    "Đọc giá của đúng sản phẩm ở ít nhất 3 nơi bán khác nhau, bỏ qua hàng cũ nếu người dùng không hỏi.",
                    "Báo nơi rẻ nhất, khoảng giá chung và nhắc nếu có giá thấp bất thường.",
                    ask = "Bạn muốn xem giá món gì?", example = "iPhone 17 256GB",
                ),
                q(
                    "food_order", "Tìm món giao tận nơi", "đặt đồ ăn, gọi đồ ăn, đặt món", "app:ShopeeFood|app:GrabFood|app:Grab",
                    "Vào phần đồ ăn, tìm món người dùng nói.",
                    "Chọn quán gần, đánh giá cao, đang mở cửa; thêm đúng món và số lượng vào giỏ.",
                    "Dừng ở trang đơn hàng: trả action ask, đọc tên quán, món, tổng tiền và hỏi có đặt không. Không tự bấm thanh toán.",
                    ask = "Bạn muốn ăn món gì, mấy phần?", example = "2 phần bún bò",
                ),
                q(
                    "restaurant", "Tìm quán ăn gần đây", "tìm quán ăn, quán ăn gần đây, ăn gì gần đây, tìm quán", "https://www.google.com/maps/search/?api=1&query=quán ăn {q} gần đây",
                    "Chọn 3 quán đang mở, từ 4 sao trở lên và nhiều đánh giá.",
                    "Báo tên, món chính, khoảng cách, số sao.",
                ),
                q(
                    "recipe", "Xem công thức nấu ăn", "công thức nấu, cách nấu, cách làm món", GOOGLE + "cách nấu {q}",
                    "Mở một trang công thức rõ ràng, đóng quảng cáo nếu che màn hình.",
                    "Đọc nguyên liệu và các bước, cuộn hết bài.",
                    "Báo nguyên liệu chính và tóm tắt các bước. Để nguyên trang đó cho người dùng xem.",
                    ask = "Bạn muốn nấu món gì?", example = "canh chua cá lóc",
                ),
                q(
                    "shopping_list", "Ghi danh sách đi chợ", "danh sách đi chợ, ghi đồ cần mua, thêm vào danh sách mua", NOTES,
                    "Tìm ghi chú tên Đi chợ, có rồi thì mở ra, chưa có thì tạo ghi chú mới tên Đi chợ.",
                    "Thêm từng món người dùng đọc thành từng dòng, giữ nguyên các món cũ.",
                    "Quay lại để lưu và đọc lại danh sách.",
                    ask = "Bạn cần mua những gì?", example = "trứng, sữa, rau cải",
                ),
            ),
        ),
        Group(
            "Ảnh, ghi chú, việc",
            listOf(
                q(
                    "photo", "Chụp ảnh", "chụp ảnh, chụp hình", CAMERA,
                    "Chọn chế độ Ảnh. Chờ 2 giây cho máy lấy nét.",
                    "Bấm nút chụp một lần và kiểm tra ảnh thu nhỏ ở góc đã đổi.",
                ),
                q(
                    "selfie", "Chụp ảnh tự sướng", "chụp selfie, chụp tự sướng, chụp ảnh tự sướng", CAMERA,
                    "Chọn chế độ Ảnh, chuyển sang camera trước nếu đang dùng camera sau.",
                    "Đặt hẹn giờ 3 giây nếu dễ thấy nút, rồi bấm chụp một lần.",
                ),
                q(
                    "video_record", "Quay video", "quay video, quay phim", CAMERA,
                    "Chuyển sang chế độ Video.",
                    "Bấm nút quay, thấy đồng hồ đang chạy thì xong. Để người dùng tự bấm dừng.",
                ),
                q(
                    "photo_find", "Tìm ảnh cũ", "tìm ảnh, tìm hình, tìm ảnh chụp", PHOTOS,
                    "Mở Tìm kiếm trong ứng dụng ảnh, nhập nội dung người dùng nói (người, nơi, ngày, đồ vật).",
                    "Mở ảnh phù hợp nhất và báo có bao nhiêu ảnh. Không xóa, không chia sẻ.",
                    ask = "Bạn muốn tìm ảnh gì?", example = "ảnh chụp ở biển tháng 6",
                ),
                q(
                    "scan_doc", "Quét giấy tờ", "quét tài liệu, quét giấy tờ, scan tài liệu", "app:Google Drive|app:Drive|$CAMERA",
                    "Trong Drive, bấm nút máy ảnh hoặc dấu + rồi chọn Quét.",
                    "Khi khung quét mở ra và người dùng đã đặt giấy trước máy, chụp một trang.",
                    "Dừng ở màn hình xem lại để người dùng cắt viền, đặt tên và lưu.",
                ),
                q(
                    "note_add", "Ghi chú nhanh", "ghi chú, tạo ghi chú, ghi lại", NOTES,
                    "Bấm tạo ghi chú mới (dấu +).",
                    "Nhập đúng nội dung người dùng đọc, câu đầu làm tiêu đề nếu dài.",
                    "Quay lại để lưu và kiểm tra ghi chú có trong danh sách.",
                    ask = "Bạn muốn ghi chú gì?", example = "mã kho mới là B12",
                ),
                q(
                    "note_read", "Đọc ghi chú gần nhất", "đọc ghi chú, xem ghi chú", NOTES,
                    "Mở ghi chú người dùng nói đến, không nói thì mở ghi chú sửa gần nhất.",
                    "Đọc nội dung, quá dài thì tóm tắt. Không sửa gì.",
                ),
                q(
                    "voice_record", "Ghi âm", "ghi âm, bật ghi âm, thu âm", "app:Máy ghi âm|app:Ghi âm|app:Trình ghi âm|app:Recorder|app:Voice Recorder",
                    "Bấm nút ghi. Thấy đồng hồ đang chạy thì xong.",
                    "Để người dùng tự bấm dừng và lưu.",
                ),
                q(
                    "gmail_read", "Đọc email mới", "đọc email, kiểm tra email, có email mới không, đọc thư mới", "app:Gmail",
                    "Ở Hộp thư đến, tìm các thư chưa đọc (chữ đậm).",
                    "Đọc người gửi, tiêu đề và dòng xem trước của tối đa 6 thư, ưu tiên mục Chính. Không mở thư quảng cáo.",
                    "Báo gọn, nói thư nào cần trả lời.",
                ),
                q(
                    "gmail_send", "Soạn email", "soạn email, viết email cho, gửi email cho", "app:Gmail",
                    "Bấm Soạn thư, điền người nhận và chọn đúng địa chỉ gợi ý. Trùng tên thì hỏi lại.",
                    "Viết tiêu đề ngắn và nội dung lịch sự theo ý người dùng.",
                    "Kiểm tra lại người nhận và nội dung, rồi bấm Gửi sau khi người dùng duyệt.",
                    ask = "Gửi email cho ai, nội dung gì?", example = "chị Mai xin nghỉ chiều thứ Hai",
                ),
                q(
                    "qr_scan", "Quét mã QR", "quét mã qr, quét qr, quét mã", "app:Google Lens|app:Ống kính|$CAMERA",
                    "Mở chế độ quét và chờ mã hiện trong khung.",
                    "Khi nhận được mã, đọc nội dung hoặc địa chỉ trang web cho người dùng. Không tự mở liên kết, không chuyển tiền.",
                ),
                q(
                    "translate", "Dịch câu", "dịch câu, dịch sang tiếng, dịch giúp", "https://translate.google.com/?sl=auto&tl=en&op=translate&text={q}",
                    "Chọn đúng ngôn ngữ đích người dùng nói, không nói thì câu tiếng Việt dịch sang tiếng Anh, tiếng khác dịch sang tiếng Việt.",
                    "Ô nhập chỉ giữ phần cần dịch, xóa các chữ như \"sang tiếng Anh\".",
                    "Đọc lại bản dịch.",
                    ask = "Bạn muốn dịch câu gì, sang tiếng nào?", example = "sang tiếng Anh xin chào, rất vui được gặp bạn",
                ),
            ),
        ),
    )

    val all: List<Skill> = groups.flatMap { it.skills }

    private val byId = all.associateBy { it.id }

    fun find(id: String): Skill? = byId[id]
}
