import GlassCore
import SwiftUI

/// Cài đặt, mục Âm thanh: bật tắt, chất âm, âm lượng và nghe thử từng tiếng.
struct SoundPage: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        @Bindable var app = app
        List {
            Section {
                Toggle("Âm thanh của Lumi", isOn: $app.settings.soundOn)
            } footer: {
                Text("Gạt nút im lặng của iPhone thì Lumi cũng im.")
            }
            if app.settings.soundOn {
                Section("Chất âm") {
                    Picker("Chất âm", selection: $app.settings.soundTimbre) { ForEach(Sounds.timbres, id: \.0) { Text($0.1).tag($0.0) } }
                        .pickerStyle(.segmented).labelsHidden()
                }
                Section("Âm lượng") {
                    volume("Hiệu ứng", $app.settings.soundVolume) { sounds.sfx("done") }
                    volume("Nhạc theo tác vụ", $app.settings.musicVolume) { sounds.track("sunset") }
                }
                Section("Nhạc theo tác vụ, phát một lần") {
                    ForEach(sounds.catalog.tracks) { t in
                        item(t.name, t.sec.formatted(.number.locale(Locale(identifier: "vi_VN"))) + " giây") { sounds.track(t.id) }
                    }
                }
                ForEach(SoundCatalog.groups, id: \.0) { g in effects(g.0, g.1) }
            }
        }
        .navigationTitle("Âm thanh").navigationBarTitleDisplayMode(.inline)
        .onChange(of: app.settings.soundOn) { _, on in if on { sounds.sfx("boot") } else { sounds.stop() } }
        .onChange(of: app.settings.soundTimbre) { sounds.sfx("done") }
        .onDisappear { sounds.stopMusic() }
    }

    private func effects(_ group: String, _ title: String) -> some View {
        Section(title) {
            ForEach(sounds.catalog.sfx.filter { $0.group == group }) { s in
                item(s.name, "") {
                    sounds.stopMusic()
                    sounds.sfx(s.id)
                }
            }
        }
    }

    private func item(_ name: String, _ detail: String, _ play: @escaping () -> Void) -> some View {
        Button(action: play) {
            LabeledContent { Text(detail) } label: { Label(name, systemImage: "play.circle") }
        }
        .foregroundStyle(Color.primary)
    }

    private func volume(_ title: String, _ value: Binding<Double>, _ preview: @escaping () -> Void) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            LabeledContent(title, value: "\(Int(value.wrappedValue))%")
            Slider(value: value, in: 0...100, step: 1) { editing in if !editing { preview() } }
                .accessibilityLabel("Âm lượng " + title.lowercased())
        }
    }
}
