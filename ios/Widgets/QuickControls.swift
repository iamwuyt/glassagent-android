import AppIntents
import SwiftUI
import WidgetKit

/// Ba nút cho Trung tâm điều khiển và hai góc dưới màn hình khóa, có từ iOS 18.
@available(iOS 18.0, *)
struct CallLumiControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "com.glassagent.ios.goi-lumi") {
            ControlWidgetButton(action: OpenAssistantIntent()) { Label("Gọi Lumi", systemImage: "waveform") }
        }
        .displayName("Gọi Lumi")
        .description("Mở trợ lý và nghe ngay.")
    }
}

@available(iOS 18.0, *)
struct PcCommandControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "com.glassagent.ios.dieu-khien-pc") {
            ControlWidgetButton(action: PcCommandIntent()) { Label("Điều khiển PC", systemImage: "desktopcomputer") }
        }
        .displayName("Điều khiển PC")
        .description("Nói một lệnh cho máy tính.")
    }
}

@available(iOS 18.0, *)
struct StopLumiControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: "com.glassagent.ios.dung-nhanh") {
            ControlWidgetButton(action: StopLumiIntent()) { Label("Dừng nhanh", systemImage: "stop.fill") }
        }
        .displayName("Dừng nhanh")
        .description("Dừng việc Lumi đang làm.")
    }
}
