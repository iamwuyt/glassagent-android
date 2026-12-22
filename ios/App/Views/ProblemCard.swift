import GlassCore
import SwiftUI

/// Thẻ báo lỗi nguồn AI, nằm ngay dưới tin nhắn chưa được trả lời. Mỗi lỗi có một nút chính; cuộc trò chuyện giữ nguyên.
struct ProblemCard: View {
    @Environment(AppModel.self) private var app
    @Environment(\.look) private var look
    let id: UUID
    let pending: PendingProblem
    @State private var askingKey: Bool

    init(id: UUID, pending: PendingProblem) {
        self.id = id
        self.pending = pending
        _askingKey = State(initialValue: pending.problem.kind == .auth || pending.problem.kind == .noKey)
    }

    var body: some View {
        let p = pending.problem
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 14) {
                LumiView(size: 64, light: look.scheme(over: app.settings.theme) == .light, mood: p.kind == .network || p.kind == .busy ? .curious : .ask)
                VStack(alignment: .leading, spacing: 4) {
                    Text(p.title).font(.headline)
                    Text(p.body).font(.subheadline).foregroundStyle(.secondary)
                }
            }
            if let at = p.retryAt { fact("Có lượt mới lúc", at.formatted(Date.FormatStyle(date: Calendar.current.isDateInToday(at) ? .omitted : .numeric, time: .shortened, locale: .vi))) }
            if let at = pending.autoAt {
                TimelineView(.periodic(from: .now, by: 1)) { t in fact("Tự thử lại sau", "\(max(0, Int(at.timeIntervalSince(t.date).rounded(.up)))) giây") }
            }
            if askingKey {
                NewKeyForm(start: p.provider.isEmpty ? "groq" : p.provider) { app.retry(id) }
            } else if p.kind == .quota {
                main("Thêm key khác") { askingKey = true }
            } else {
                main(pending.autoAt == nil ? "Gửi lại" : "Thử lại ngay") { app.retry(id) }
            }
            HStack(spacing: 10) {
                if askingKey || p.kind == .quota {
                    second("Gửi lại") { app.retry(id) }
                } else if p.kind == .busy || p.kind == .other {
                    second("Thêm key khác") { askingKey = true }
                }
                second("Để sau") { app.dismissProblem(id) }
            }
        }
        .padding(18)
        .frame(maxWidth: .infinity, alignment: .leading)
        .replySurface(RoundedRectangle(cornerRadius: 24))
    }

    private func fact(_ name: String, _ value: String) -> some View {
        HStack {
            Text(name).foregroundStyle(.secondary)
            Spacer()
            Text(value).fontWeight(.semibold).monospacedDigit()
        }
        .font(.subheadline)
    }

    private func main(_ text: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { MainLabel(text: text) }.buttonStyle(.plain)
    }

    private func second(_ text: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(text).font(.subheadline.weight(.medium)).frame(maxWidth: .infinity).frame(height: 44)
                .background(Color.primary.opacity(0.07), in: RoundedRectangle(cornerRadius: 14)).contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct MainLabel: View {
    let text: String

    var body: some View {
        Text(text).font(.subheadline.weight(.bold)).foregroundStyle(.white).frame(maxWidth: .infinity).frame(height: 48)
            .background(Color.lumiDeep, in: RoundedRectangle(cornerRadius: 14)).contentShape(Rectangle())
    }
}

/// Dán key mới, kiểm tra ngay tại chỗ, đạt thì giữ lại và làm tiếp việc đang dở.
private struct NewKeyForm: View {
    @Environment(AppModel.self) private var app
    @State private var provider: String
    @State private var text = ""
    @State private var note = ""
    @State private var testing = false
    let done: () -> Void

    init(start: String, done: @escaping () -> Void) {
        _provider = State(initialValue: start)
        self.done = done
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Picker("Hãng", selection: $provider) { ForEach(Providers.all, id: \.self) { Text(Providers.label($0)).tag($0) } }.pickerStyle(.segmented)
            SecureField("Dán key \(Providers.label(provider)) vào đây", text: $text)
                .autocorrectionDisabled().textInputAutocapitalization(.never)
                .padding(.horizontal, 14).frame(height: 46)
                .background(Color.primary.opacity(0.07), in: RoundedRectangle(cornerRadius: 14))
                .onChange(of: text) { _, t in
                    note = ""
                    if let p = Providers.guess(key: Providers.clean(key: t)) { provider = p }
                }
            if !note.isEmpty { Text(note).font(.footnote).foregroundStyle(.red) }
            Button(action: check) { MainLabel(text: testing ? "Đang kiểm tra…" : "Kiểm tra key và gửi lại") }
                .buttonStyle(.plain).disabled(testing || text.trimmed.isEmpty).opacity(testing || text.trimmed.isEmpty ? 0.5 : 1)
        }
    }

    private func check() {
        let key = KeyRef(provider: provider, key: Providers.clean(key: text))
        testing = true
        Task {
            let r = await app.testKey(key)
            testing = false
            guard r.ok else {
                note = r.message
                return
            }
            app.addKey(key.key, provider: key.provider)
            done()
        }
    }
}
