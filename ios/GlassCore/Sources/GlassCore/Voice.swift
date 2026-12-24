import Foundation

/// Việc cần làm sau khi nghe xong một câu.
public enum VoiceIntent: Equatable, Sendable {
    case stop
    /// Giao cho máy khác làm.
    case remote(RemoteTarget, command: String)
    case openApp(AppLink, query: String)
    case reminder(title: String, due: Date?)
    case event(title: String, start: Date, end: Date, place: String)
    case answer(String)
    /// Làm ngay trên iPhone, không gọi AI.
    case local(LocalGuess)
}

public enum RemoteTarget: Equatable, Sendable { case pc, android }

/// Hiểu câu lệnh nói: câu đơn giản xử lý ngay trên máy, câu còn lại nhờ AI phân loại.
public enum VoiceRouter {
    private static let stopWords: Set<String> = [
        "dừng", "dừng lại", "dừng ngay", "thôi", "hủy", "huỷ", "hủy đi", "huỷ đi", "thôi dừng lại", "stop", "không cần nữa",
    ]
    private static let polite = #"^(?:(?:hãy|làm ơn|nhờ bạn|bạn|giúp (?:tôi|mình|em|anh|chị)|cho (?:tôi|mình|em|anh|chị))\s+)+"#
    private static let tail = #"(?:\s+(?:đi|nhé|nha|với|ngay|giúp (?:tôi|mình|em)|cho (?:tôi|mình|em)))+$"#
    private static let pc = #"(?<!\S)(?:(?:ở|trên|bằng|bảo|nhờ)\s+)(?:máy tính(?!\s+bảng)|pc|laptop|máy pc)(?![\p{L}\p{N}])"#
    private static let android = #"(?<!\S)(?:(?:ở|trên|bằng|bảo|nhờ)\s+)(?:điện thoại android|máy android|android|điện thoại kia)(?![\p{L}\p{N}])"#
    private static let openHead = #"^(?:mở|vào|khởi động)\s+(?:ứng dụng\s+|app\s+|phần mềm\s+)?"#

    private static func replace(_ s: String, _ pattern: String, _ with: String = "") -> String {
        s.replacingOccurrences(of: pattern, with: with, options: [.regularExpression, .caseInsensitive])
    }

    static func clean(_ s: String) -> String {
        replace(replace(s.precomposedStringWithCanonicalMapping.lowercased(), #"[.,!?;:"“”]+"#, " "), #"\s+"#, " ").trimmed
    }

    /// Việc iPhone làm được ngay, không gọi AI. Ứng dụng lạ thì để AI hiểu lại câu nói. `near`: đoán cả câu chưa luật nào khớp trọn.
    public static func instant(_ heard: String, _ actions: LocalActions?, near: Bool = false, habits: PersonalHabits? = nil) -> LocalGuess? {
        func known(_ m: LocalMatch) -> Bool { m.id != "171" || AppLink.named(m.args["app"] ?? "") != nil }
        guard var g = actions?.guess(heard, near: near, habits: habits), known(g.best) else { return nil }
        g.others = g.others.filter(known)
        return g
    }

    /// Phân loại không cần mạng; nil = cần hỏi AI. `actions` là bảng tác vụ tại máy, xét sau lệnh dừng và lệnh cho máy khác.
    public static func local(_ heard: String, actions: LocalActions? = nil, near: Bool = false, habits: PersonalHabits? = nil) -> VoiceIntent? {
        let low = clean(heard)
        if stopWords.contains(low) { return .stop }
        // Việc liên máy có lệnh sẵn: làm từ đây, không nhờ AI của máy kia.
        let guess = instant(heard, actions, near: near, habits: habits), mine = guess?.exact == true ? guess : nil
        if let mine, mine.best.lan { return .local(mine) }
        // Giữ nguyên chữ hoa và dấu câu của lệnh gửi sang máy khác.
        let original = replace(heard.precomposedStringWithCanonicalMapping, #"\s+"#, " ").trimmed.trimmingCharacters(in: CharacterSet(charactersIn: ".!?"))
        for (pattern, target) in [(android, RemoteTarget.android), (pc, .pc)] {
            guard original.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil else { continue }
            var cmd = replace(replace(original, pattern, " "), #"\s+"#, " ").trimmed
            cmd = replace(replace(cmd, polite), tail).trimmingCharacters(in: CharacterSet(charactersIn: " ,"))
            if !cmd.isEmpty { return .remote(target, command: cmd) }
        }
        let t = replace(replace(low, polite), tail).trimmed
        if stopWords.contains(t) { return .stop }
        if let mine { return .local(mine) }
        // Người dùng đã chọn để AI lo câu này.
        if habits?.find(heard)?.ai == true { return nil }
        if t.range(of: openHead, options: .regularExpression) != nil, let app = AppLink.named(replace(t, openHead)) {
            return .openApp(app, query: "")
        }
        // Lệnh chỉ đoán thì nhường mọi cách hiểu chắc chắn hơn.
        if let guess { return .local(guess) }
        return nil
    }

    static let dateFormat = "yyyy-MM-dd'T'HH:mm"

    static func formatter(_ zone: TimeZone, _ format: String = dateFormat) -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = zone
        f.dateFormat = format
        return f
    }

    public static func system(now: Date, zone: TimeZone = .current, hasPC: Bool, hasAndroid: Bool) -> String {
        let days = ["Chủ nhật", "Thứ hai", "Thứ ba", "Thứ tư", "Thứ năm", "Thứ sáu", "Thứ bảy"]
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = zone
        let today = days[cal.component(.weekday, from: now) - 1] + " " + formatter(zone).string(from: now)
        let apps = AppLink.all.map { "\($0.id)=\($0.names[0])" + ($0.search == nil ? "" : " (tìm được)") }.joined(separator: ", ")
        return """
        Bạn là Lumi, trợ lý AI của GlassAgent trên iPhone, nói tiếng Việt tự nhiên, xưng "Lumi". Câu người dùng được nhận diện từ giọng nói nên có thể sai chính tả nhẹ.
        Bây giờ là \(today). Chỉ trả về MỘT đối tượng JSON, trong đó "kind" là một trong các loại sau:
        - {"kind":"answer","text":"..."}: câu hỏi hoặc trò chuyện; text ngắn (tối đa 3 câu) để đọc thành tiếng, không markdown, không emoji.
        - {"kind":"reminder","text":"việc cần nhắc","at":"yyyy-MM-ddTHH:mm"}: tạo lời nhắc; bỏ "at" nếu không nói giờ.
        - {"kind":"event","text":"tên sự kiện","at":"yyyy-MM-ddTHH:mm","end":"yyyy-MM-ddTHH:mm","place":""}: thêm vào lịch; phải có ngày giờ bắt đầu.
        - {"kind":"open","app":"mã ứng dụng","text":"từ khóa hoặc địa chỉ nếu có"}: mở ứng dụng. Mã: \(apps).
        - {"kind":"pc","text":"lệnh đầy đủ"}: việc phải làm trên máy tính (mở phần mềm, tệp, trình duyệt trên máy tính). \(hasPC ? "Máy tính đang kết nối." : "Máy tính CHƯA kết nối.")
        - {"kind":"android","text":"lệnh đầy đủ"}: việc phải làm trên điện thoại Android. \(hasAndroid ? "Điện thoại Android đang kết nối." : "Điện thoại Android CHƯA kết nối.")
        iPhone không cho bạn tự bấm trong ứng dụng khác. Nếu việc cần tự bấm và có máy tính hoặc Android đang kết nối làm được thì giao cho máy đó, không thì nói thật là không làm được.
        Thiếu thông tin bắt buộc thì dùng "answer" để hỏi lại. Không bịa thông tin thời gian thực.
        """
    }

    /// Đọc câu trả lời của AI. Không phải JSON đúng dạng thì coi là lời đáp, không bao giờ tự thao tác.
    public static func parse(_ raw: String, zone: TimeZone = .current) -> VoiceIntent {
        guard let o = Json.embedded(in: raw) else { return .answer(speakable(raw)) }
        let text = o.str("text").trimmed
        func date(_ key: String) -> Date? { formatter(zone).date(from: String(o.str(key).trimmed.prefix(16))) }
        switch o.str("kind").lowercased() {
        case "pc" where !text.isEmpty: return .remote(.pc, command: text)
        case "android" where !text.isEmpty: return .remote(.android, command: text)
        case "reminder" where !text.isEmpty: return .reminder(title: text, due: date("at"))
        case "event" where !text.isEmpty:
            guard let start = date("at") else { return .answer("Sự kiện \(text) diễn ra lúc mấy giờ, ngày nào?") }
            let end = date("end").flatMap { $0 > start ? $0 : nil } ?? start.addingTimeInterval(3600)
            return .event(title: text, start: start, end: end, place: o.str("place").trimmed)
        case "open":
            if let app = AppLink.all.first(where: { $0.id == o.str("app") }) { return .openApp(app, query: text) }
            return .answer("Mình chưa biết cách mở ứng dụng này trên iPhone.")
        default: return .answer(speakable(text))
        }
    }

    /// Bỏ ký hiệu markdown để đọc thành tiếng cho tự nhiên.
    public static func speakable(_ s: String) -> String {
        var t = replace(s, #"```[\s\S]*?```"#, " ")
        t = replace(t, #"\[([^\]]+)\]\([^)]+\)"#, "$1")
        t = replace(t, #"(?m)^\s*(?:#+|[-*•]|>)\s+"#, "")
        t = replace(replace(t, #"[*_`]+"#, ""), #"\s+"#, " ").trimmed
        return t.isEmpty ? "Mình chưa hiểu, bạn nói lại giúp nhé." : t
    }
}

/// Ứng dụng mở được bằng liên kết. `search` có {q} là chỗ điền từ khóa; `web` dùng khi máy chưa cài app.
public struct AppLink: Equatable, Sendable, Identifiable {
    public let id: String
    public let names: [String]
    public let open: String
    public let search: String?
    public let web: String?

    init(_ id: String, _ names: [String], _ open: String, search: String? = nil, web: String? = nil) {
        self.id = id
        self.names = names
        self.open = open
        self.search = search
        self.web = web
    }

    public static let all: [AppLink] = [
        AppLink("zalo", ["Zalo"], "zalo://", web: "https://chat.zalo.me"),
        AppLink("facebook", ["Facebook", "Phây búc"], "fb://", web: "https://www.facebook.com"),
        AppLink("messenger", ["Messenger"], "fb-messenger://", web: "https://www.messenger.com"),
        AppLink("youtube", ["YouTube", "Diu túp"], "youtube://", search: "https://www.youtube.com/results?search_query={q}", web: "https://www.youtube.com"),
        AppLink("tiktok", ["TikTok", "Tóp tóp"], "snssdk1233://", search: "https://www.tiktok.com/search?q={q}", web: "https://www.tiktok.com"),
        AppLink("instagram", ["Instagram"], "instagram://", web: "https://www.instagram.com"),
        AppLink("telegram", ["Telegram"], "tg://", web: "https://web.telegram.org"),
        AppLink("spotify", ["Spotify"], "spotify://", search: "spotify:search:{q}", web: "https://open.spotify.com"),
        AppLink("shopee", ["Shopee"], "shopeevn://", search: "https://shopee.vn/search?keyword={q}", web: "https://shopee.vn"),
        AppLink("grab", ["Grab"], "grab://", web: "https://www.grab.com/vn"),
        AppLink("gmail", ["Gmail"], "googlegmail://", web: "https://mail.google.com"),
        AppLink("googlemaps", ["Google Maps"], "comgooglemaps://", search: "https://www.google.com/maps/search/?api=1&query={q}", web: "https://www.google.com/maps"),
        AppLink("sheets", ["Google Sheets", "Google Trang tính"], "googlesheets://", web: "https://docs.google.com/spreadsheets"),
        AppLink("docs", ["Google Docs", "Google Tài liệu"], "googledocs://", web: "https://docs.google.com/document"),
        AppLink("drive", ["Google Drive"], "googledrive://", web: "https://drive.google.com"),
        AppLink("zoom", ["Zoom"], "zoomus://", web: "https://zoom.us/join"),
        AppLink("meet", ["Google Meet"], "gmeet://", web: "https://meet.google.com"),
        AppLink("teams", ["Microsoft Teams", "Teams"], "msteams://", web: "https://teams.microsoft.com"),
        AppLink("maps", ["Bản đồ", "Chỉ đường"], "maps://", search: "https://maps.apple.com/?daddr={q}"),
        AppLink("web", ["Google", "Tìm trên mạng", "Safari"], "https://www.google.com", search: "https://www.google.com/search?q={q}"),
        AppLink("phone", ["Gọi điện", "Điện thoại"], "tel://", search: "tel:{q}"),
        AppLink("sms", ["Tin nhắn"], "sms:", search: "sms:&body={q}"),
        AppLink("mail", ["Mail", "Thư"], "message://", search: "mailto:?body={q}"),
        AppLink("calendar", ["Lịch"], "calshow://"),
        AppLink("reminders", ["Lời nhắc"], "x-apple-reminderkit://"),
        AppLink("notes", ["Ghi chú"], "mobilenotes://"),
        AppLink("photos", ["Ảnh", "Thư viện ảnh"], "photos-redirect://"),
        AppLink("music", ["Nhạc", "Apple Music"], "music://"),
        AppLink("clock", ["Đồng hồ", "Báo thức"], "clock-alarm://"),
        AppLink("appstore", ["App Store"], "itms-apps://", search: "itms-apps://itunes.apple.com/search?media=software&term={q}"),
    ]

    public static func named(_ spoken: String) -> AppLink? {
        let s = VoiceRouter.clean(spoken)
        return all.first { $0.id == s || $0.names.contains { VoiceRouter.clean($0) == s } }
    }

    /// Các địa chỉ cần thử lần lượt.
    public func urls(query: String) -> [URL] {
        let q = query.trimmed
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        let value = id == "phone" ? q.filter { $0.isNumber || $0 == "+" } : (q.addingPercentEncoding(withAllowedCharacters: allowed) ?? "")
        let found = value.isEmpty ? nil : search?.replacingOccurrences(of: "{q}", with: value)
        return [found, open, web].compactMap { $0 }.compactMap { URL(string: $0) }
    }
}

/// Ghép chữ khi nghe liên tục. iOS có lúc bỏ phần đã nghe và bắt đầu câu mới sau một quãng nghỉ, phần cũ phải được giữ lại.
public struct HeardText: Sendable {
    private var kept = ""
    private var live = ""

    public init() {}

    public var text: String { [kept, live].filter { !$0.isEmpty }.joined(separator: " ") }

    public mutating func update(_ new: String) {
        let t = new.trimmed
        guard !t.isEmpty else { return }
        // Câu mới ngắn hẳn đi và không cùng chữ đầu nghĩa là máy đã sang câu khác, không phải sửa lại câu cũ.
        if t.count * 2 < live.count, t.prefix(4).lowercased() != live.prefix(4).lowercased() { kept = text }
        live = t
    }

    /// Hết một lượt nhận dạng; lượt sau bắt đầu lại từ đầu nên phần này được cất đi.
    public mutating func close() {
        kept = text
        live = ""
    }
}
