import ActivityKit
import GlassCore
import SwiftUI
import WidgetKit

@main
struct GlassWidgets: WidgetBundle {
    var body: some Widget {
        RunActivityWidget()
        LumiWidget()
    }
}

/// Lệnh đang chạy: màn hình khóa và Dynamic Island.
struct RunActivityWidget: Widget {
    var body: some WidgetConfiguration {
        ActivityConfiguration(for: RunAttributes.self) { context in
            RunCard(run: context.attributes.run, device: context.attributes.device, state: context.state, stale: context.isStale)
        } dynamicIsland: { context in
            island(context)
        }
    }

    private func island(_ context: ActivityViewContext<RunAttributes>) -> DynamicIsland {
        let card = context.state.card
        return DynamicIsland {
            DynamicIslandExpandedRegion(.leading) { StillLumi(mood: card.mood).frame(width: 44, height: 44) }
            DynamicIslandExpandedRegion(.trailing) {
                RunClock(card: card).font(.subheadline.weight(.semibold)).foregroundStyle(Color.lumiOrange).frame(maxWidth: 72, alignment: .trailing)
            }
            DynamicIslandExpandedRegion(.center) { Text(card.title).font(.subheadline.weight(.semibold)).lineLimit(1) }
            DynamicIslandExpandedRegion(.bottom) {
                VStack(alignment: .leading, spacing: 8) {
                    Text(card.line).font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                    HStack(spacing: 8) {
                        Text(context.attributes.device).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        Spacer(minLength: 4)
                        RunButtons(run: context.attributes.run, card: card)
                    }
                }
            }
        } compactLeading: {
            StillLumi(mood: card.mood).frame(width: 24, height: 24)
        } compactTrailing: {
            RunClock(card: card).font(.caption.weight(.semibold)).foregroundStyle(Color.lumiOrange).frame(maxWidth: 44)
        } minimal: {
            StillLumi(mood: card.mood).frame(width: 24, height: 24)
        }
    }
}

struct LumiEntry: TimelineEntry { let date: Date }

struct LumiTimeline: TimelineProvider {
    func placeholder(in context: Context) -> LumiEntry { LumiEntry(date: .now) }
    func getSnapshot(in context: Context, completion: @escaping (LumiEntry) -> Void) { completion(LumiEntry(date: .now)) }
    func getTimeline(in context: Context, completion: @escaping (Timeline<LumiEntry>) -> Void) {
        completion(Timeline(entries: [LumiEntry(date: .now)], policy: .never))
    }
}

/// Lumi trên màn hình chính hoặc màn hình khóa: chạm là mở app và nghe ngay.
struct LumiWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "lumi", provider: LumiTimeline()) { _ in LumiFace() }
            .configurationDisplayName("Lumi")
            .description("Chạm để nói với Lumi.")
            .supportedFamilies([.systemSmall, .accessoryCircular])
            .contentMarginsDisabled()
    }
}

private struct LumiFace: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        StillLumi(mood: .happy).padding(4)
            .containerBackground(scheme == .light ? Color.white : Color(hex: 0x0B0F17), for: .widget)
            .widgetURL(URL(string: "glassagent://assistant"))
            .accessibilityLabel("Nói với Lumi")
    }
}
