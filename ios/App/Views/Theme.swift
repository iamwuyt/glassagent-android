import SwiftUI

/// Nền giống bản Android: Hoàng hôn, Terranova, ConSentinel, Equilibrium, LŪMEN.
enum Theme: String, Codable, CaseIterable, Identifiable {
    case sunset, terranova, consentinel, equilibrium, lumen
    var id: String { rawValue }

    var label: String {
        switch self {
        case .sunset: return "Hoàng hôn"
        case .terranova: return "Terranova"
        case .consentinel: return "ConSentinel"
        case .equilibrium: return "Equilibrium"
        case .lumen: return "LŪMEN"
        }
    }

    var light: Bool { self == .terranova }

    var base: [Color] {
        switch self {
        case .sunset: return [0x1B2A4A, 0x3D4D6E, 0xA67458, 0x1C283E].map(Color.init(hex:))
        case .terranova: return [0xEEF4FC, 0xF8FAFC, 0xE2EBF7].map(Color.init(hex:))
        case .consentinel: return [0x130B24, 0x24123D, 0x0E172A].map(Color.init(hex:))
        case .equilibrium: return [0x07131A, 0x0D2230, 0x09111E].map(Color.init(hex:))
        case .lumen: return [0x060A14, 0x0F172A, 0x111827].map(Color.init(hex:))
        }
    }

    var glows: [(color: Color, at: UnitPoint, opacity: Double)] {
        switch self {
        case .sunset: return [(Color(hex: 0xF97316), .init(x: 0.68, y: 0.36), 0.56), (Color(hex: 0x0EA5E9), .init(x: 0.24, y: 0.2), 0.34)]
        case .terranova: return [(Color(hex: 0x7DB4F0), .init(x: 0.3, y: 0.2), 0.56), (Color(hex: 0xFDBA9C), .init(x: 0.7, y: 0.75), 0.45)]
        case .consentinel: return [(Color(hex: 0xEC4899), .init(x: 0.3, y: 0.3), 0.48), (Color(hex: 0x6366F1), .init(x: 0.75, y: 0.7), 0.4)]
        case .equilibrium: return [(Color(hex: 0x10B981), .init(x: 0.25, y: 0.3), 0.4), (Color(hex: 0x0EA5E9), .init(x: 0.8, y: 0.75), 0.33)]
        case .lumen: return [(Color(hex: 0x0EA5E9), .init(x: 0.3, y: 0.25), 0.33), (Color(hex: 0x8B5CF6), .init(x: 0.75, y: 0.75), 0.36)]
        }
    }
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255)
    }
}

struct Backdrop: View {
    let theme: Theme

    var body: some View {
        GeometryReader { g in
            ZStack {
                LinearGradient(colors: theme.base, startPoint: .top, endPoint: .bottom)
                ForEach(Array(theme.glows.enumerated()), id: \.offset) { _, glow in
                    RadialGradient(colors: [glow.color.opacity(glow.opacity), .clear], center: glow.at, startRadius: 0, endRadius: g.size.width * 0.95)
                }
                if !theme.light { LinearGradient(colors: [.black.opacity(0.2), .clear, .black.opacity(0.45)], startPoint: .top, endPoint: .bottom) }
            }
        }
        .ignoresSafeArea()
    }
}

extension View {
    /// Kính lỏng thật từ iOS 26; iOS 17 và 18 dùng lớp mờ có viền sáng.
    @ViewBuilder
    func glass<S: Shape>(_ shape: S, interactive: Bool = false) -> some View {
        if #available(iOS 26, *) {
            glassEffect(.regular.interactive(interactive), in: shape)
        } else {
            background(.ultraThinMaterial, in: shape)
                .overlay(shape.stroke(LinearGradient(colors: [.white.opacity(0.65), .white.opacity(0.15)], startPoint: .top, endPoint: .bottom), lineWidth: 1))
        }
    }
}

struct RoundButton: View {
    let icon: String
    let label: String
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: 17, weight: .medium)).frame(width: 46, height: 46).contentShape(Circle())
        }
        .buttonStyle(.plain)
        .glass(Circle(), interactive: true)
        .accessibilityLabel(label)
    }
}
