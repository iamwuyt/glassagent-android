import ActivityKit
import GlassCore
import SwiftUI
import WidgetKit

/// Gọi Lumi, widget, cách Lumi hiện ra và cách Agent chạy.
extension LocalRunner {
    private static let portrait: CGFloat = 1000
    private static let glasses = ["light": "Sáng", "glass": "Kính lỏng", "dark": "Tối"]
    private static let runs = ["ai": "thuần AI", "hybrid": "kết hợp", "script": "thuần kịch bản"]
    private static let stops = ["battery": "pin yếu", "wifi": "đổi wifi", "captcha": "gặp captcha", "quota": "hết lượt gọi"]

    /// nil: không thuộc nhóm này.
    func lumi(_ m: LocalMatch) async throws -> Reply? {
        let q = m.args["q"] ?? ""
        switch m.id {
        case "482":
            guard active else { throw Stop(Self.wake) }
            app.showAssistant = true
            return Reply(text: "Lumi đang nghe.")
        case "484": return onLockScreen()
        case "485": throw Stop("Agent đang không chạy việc nào trên điện thoại này. Agent trên máy tính thì bạn nói \"tạm dừng agent\" nhé.")
        case "487":
            return Reply(text: "Apple chỉ cho đổi kiểu widget ngay trên màn hình chính. Bạn chạm giữ widget Lumi, chọn Sửa widget, mục Kiểu kính rồi chọn \(Self.glasses[q] ?? "kiểu bạn thích"). Mỗi widget giữ kiểu riêng.")
        case "489":
            return Reply(text: "Bạn đặt một lần theo một trong hai cách:\n- Nút Tác vụ: mở Cài đặt iPhone, Nút Tác vụ, vuốt tới Phím tắt rồi chọn \"Mở trợ lý\" của GlassAgent.\n- Chạm hai lần vào mặt sau: tạo phím tắt có \"Mở trợ lý GlassAgent\", rồi vào Cài đặt iPhone, Trợ năng, Cảm ứng, Chạm vào mặt sau để chọn nó.\nHoặc nói \"Hey Siri, gọi GlassAgent\".")
        case "490": return await greetOnWidget()
        case "491":
            guard active else { throw Stop(Self.wake) }
            guard !UIAccessibility.isReduceMotionEnabled else { throw Stop("Máy đang tắt hiệu ứng chuyển động nên mình không phát đoạn mở app.") }
            app.showAssistant = false
            app.replayIntro()
            return Reply(text: "Lumi chào lại từ đầu đây.")
        case "492":
            guard active else { throw Stop(Self.wake) }
            app.showAssistant = false
            app.replayTour()
            return Reply(text: "Đã mở lại hướng dẫn 8 bước.")
        case "493":
            guard active else { throw Stop(Self.wake) }
            app.showAssistant = false
            app.showSound += 1
            return Reply(text: "Đã mở phần nghe thử tiếng và nhạc của Lumi trong Cài đặt, mục Giao diện.")
        case "494": return flip(m, \.lumiGaze, m.op == "on", m.op == "on" ? "Mắt Lumi sẽ nhìn theo ngón tay bạn." : "Mắt Lumi thôi nhìn theo ngón tay.")
        case "495":
            guard let eyes = LumiEyes(rawValue: q) else { throw Stop("Lumi có mắt trắng, mắt đen hoặc tự đổi theo màu nền.") }
            let before = app.settings.lumiEyes
            app.settings.lumiEyes = eyes
            if before != eyes { undo.push(m.name) { [app] in app.settings.lumiEyes = before } }
            return Reply(text: "Mắt Lumi giờ \(eyes == .auto ? "tự đổi theo màu nền" : eyes == .white ? "màu trắng" : "màu đen").")
        case "496": return try drawLumi()
        case "498":
            guard let how = Self.runs[q] else { throw Stop("Agent có ba cách chạy: thuần AI, kết hợp hoặc thuần kịch bản.") }
            return try await throughPC("chuyển agent sang \(how)")
        case "499": return try await throughPC(m.op == "view" ? "xem điều kiện tự dừng" : "\(m.op == "on" ? "bật" : "tắt") tự dừng khi \(Self.stops[q] ?? "")")
        case "500": return try await freshLook()
        default: return nil
        }
    }

    /// Agent chạy trên máy tính, nên cài đặt của nó cũng nằm ở đó.
    private func throughPC(_ phrase: String) async throws -> Reply {
        guard app.link.online else { throw Stop("Agent chạy trên máy tính nên iPhone cần nối với máy tính để đổi. " + Self.offline) }
        let r = await app.link.askPC(phrase)
        return Reply(text: r.text, ok: r.ok)
    }

    private func onLockScreen() -> Reply {
        guard ActivityAuthorizationInfo().areActivitiesEnabled else { return .fail("Hoạt động trực tiếp đang tắt. Bạn bật trong Cài đặt iPhone, GlassAgent, Hoạt động trực tiếp nhé.") }
        let n = app.link.runs.filter { !$0.state.finished }.count
        return Reply(text: n > 0 ? "Có \(n) việc đang chạy, tiến độ đã hiện ở màn hình khóa và Dynamic Island. Bạn khóa máy để xem."
            : "Hiện chưa có việc nào đang chạy. Lần tới bạn giao việc cho máy tính, tiến độ tự hiện ở màn hình khóa và Dynamic Island.")
    }

    private func greetOnWidget() async -> Reply {
        let placed: Bool = await withCheckedContinuation { c in
            WidgetCenter.shared.getCurrentConfigurations { r in c.resume(returning: ((try? r.get()) ?? []).contains { $0.family == .systemMedium }) }
        }
        WidgetCenter.shared.reloadAllTimelines()
        return Reply(text: placed ? "Widget Lumi cỡ vừa vừa đổi sang câu chào khác, và tự đổi theo buổi trong ngày."
            : "Lời chào nằm trên widget Lumi cỡ vừa. Bạn chạm giữ màn hình chính, chọn Sửa, Thêm tiện ích, GlassAgent rồi chọn cỡ vừa nhé.")
    }

    private func drawLumi() throws -> Reply {
        let light = app.settings.look != .dark, drawing = LumiDrawing(time: 0.4, frame: LumiFrame(mood: .happy, flow: 0.4), light: light)
        let picture = ImageRenderer(content: Canvas { ctx, s in drawing.draw(in: ctx, size: s.width) }.frame(width: Self.portrait, height: Self.portrait))
        picture.scale = 1
        picture.isOpaque = false
        guard let png = picture.uiImage?.pngData() else { throw Stop("Chưa vẽ được ảnh Lumi, bạn thử lại nhé.") }
        let to = Kept.url(Kept.name("Lumi", "png"))
        guard (try? png.write(to: to, options: .atomic)) != nil else { throw Stop("Không lưu được ảnh. Kiểm tra dung lượng trống của iPhone.") }
        undo.push("Xuất ảnh Lumi") { try? FileManager.default.removeItem(at: to) }
        return Reply(text: "Đã lưu Lumi cỡ 1000 x 1000, nền trong suốt: \(to.lastPathComponent), nằm trong \(Kept.place).", image: Pictures.save(png))
    }

    private func freshLook() async throws -> Reply {
        let before = app.settings, plain = Settings()
        func dressed(_ s: Settings, as other: Settings) -> Settings {
            var out = s
            (out.look, out.theme, out.wallpaperAuto, out.lumiEyes) = (other.look, other.theme, other.wallpaperAuto, other.lumiEyes)
            (out.lumiGaze, out.lumiEase, out.oneHand) = (other.lumiGaze, other.lumiEase, other.oneHand)
            return out
        }
        guard dressed(before, as: plain) != before else { return Reply(text: "Giao diện đang đúng mặc định rồi.") }
        guard active else { throw Stop(Self.wake) }
        guard await allowed("Đưa màu, hình nền và mắt Lumi về mặc định: màu Sáng, nền trắng #FFFFFF. Khóa API, cuộc trò chuyện và cài đặt khác giữ nguyên.") else { throw Stop(Self.refused) }
        app.settings = dressed(app.settings, as: plain)
        undo.push("Đưa giao diện về mặc định") { [app] in app.settings = dressed(app.settings, as: before) }
        return Reply(text: "Giao diện đã về mặc định: màu Sáng, nền trắng. Nói \"hoàn tác\" nếu bạn muốn lấy lại như cũ.")
    }
}
