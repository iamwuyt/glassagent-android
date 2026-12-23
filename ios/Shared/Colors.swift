import SwiftUI

/// Màu của Lumi, dùng chung cho app và widget.
extension Color {
    init(hex: UInt32) {
        self.init(red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255)
    }

    static let lumiOrange = Color(hex: 0xF97316)
    /// Cam đậm: chữ trắng trên nền này, hoặc chữ cam trên nền trắng, đọc rõ.
    static let lumiDeep = Color(hex: 0xD4470C)
    /// Nút Cho phép và Tiếp tục.
    static let lumiAllow = Color(hex: 0x047857)

    /// Chữ và nút màu cam, đậm hơn trên nền sáng.
    static let lumiAccent = Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? UIColor(Color(hex: 0xFB923C)) : UIColor(Color(hex: 0xC2410C)) })
}
