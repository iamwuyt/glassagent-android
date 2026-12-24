import GlassCore
import PhotosUI
import SwiftUI

/// Báo lỗi hoặc góp ý: viết mô tả, thêm ảnh, gửi thẳng lên kho góp ý riêng tư trên GitHub.
struct BugPage: View {
    @Environment(AppModel.self) private var app
    @State private var note: BugModel.Note?

    var body: some View {
        SettingsList {
            WriteSection(note: $note)
            if app.bugs.account == nil {
                Section { Fold("Nối kho góp ý, làm một lần") { ConnectRows { note = BugModel.Note(text: "Đã nối kho \(app.bugs.account?.repo ?? "").", ok: true) } } }
            }
            sent
        }
        .scrollDismissesKeyboard(.interactively)
    }

    @ViewBuilder
    private var sent: some View {
        let s = app.bugs.state, linked = app.bugs.account != nil
        if linked || !s.waiting.isEmpty || !s.sent.isEmpty {
            Section {
                ForEach(s.waiting, id: \.id) { w in
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Chờ gửi: \(w.title)").lineLimit(2)
                            if !w.error.isEmpty { Text(w.error).font(.caption).foregroundStyle(.secondary) }
                        }
                        Spacer()
                        Button("Bỏ", role: .destructive) { app.bugs.discard(w.id) }.buttonStyle(.borderless)
                    }
                }
                if linked, !s.waiting.isEmpty { BusyButton(title: "Gửi lại ngay", busy: "Đang gửi...") { await app.bugs.flush() } }
                ForEach(s.sent) { x in
                    HStack {
                        Text("Đã gửi: \(x.title)").lineLimit(2)
                        Spacer()
                        if let u = URL(string: x.url) { Link("Xem", destination: u) }
                    }
                }
                if let repo = app.bugs.account?.repo {
                    HStack {
                        Text("Kho riêng tư \(repo)").font(.footnote).foregroundStyle(.secondary)
                        Spacer()
                        Button("Ngắt kho", role: .destructive) { app.bugs.disconnect() }.buttonStyle(.borderless)
                    }
                }
            } header: { Text("Đã viết") }
        }
    }
}

private struct WriteSection: View {
    @Environment(AppModel.self) private var app
    @Binding var note: BugModel.Note?
    @State private var picks: [PhotosPickerItem] = []
    @State private var adding = false

    var body: some View {
        @Bindable var bugs = app.bugs
        let d = bugs.draft
        Section {
            Picker("Loại", selection: $bugs.draft.idea) {
                Text("Lỗi").tag(false)
                Text("Góp ý").tag(true)
            }
            .pickerStyle(.segmented).labelsHidden()
            TextField(d.idea ? "Bạn muốn thêm hay đổi điều gì?" : "Bạn đang làm gì, thấy gì sai?", text: $bugs.draft.text, axis: .vertical)
                .lineLimit(4...12)
                .onChange(of: d.text) { _, t in if t.count > BugReport.maxText { bugs.draft.text = String(t.prefix(BugReport.maxText)) } }
            shots(d.images)
            Text("Nhớ che mật khẩu và số tài khoản trong ảnh.").font(.footnote).foregroundStyle(.secondary)
            if let log = bugs.log { Toggle("Kèm nhật ký: \(log.label)", isOn: $bugs.draft.withLog) }
            if let note { NoteText(note: note) }
            BusyButton(title: "Gửi", busy: "Đang gửi...", main: true) { note = await bugs.send() }.disabled(d.text.trimmed.isEmpty || adding)
        }
        .onChange(of: picks) { _, items in
            guard !items.isEmpty else { return }
            picks = []
            adding = true
            Task {
                note = await bugs.add(items)
                adding = false
            }
        }
    }

    private func shots(_ images: [Data]) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 10) {
                ForEach(Array(images.enumerated()), id: \.element) { i, d in
                    if let img = UIImage(data: d) {
                        Image(uiImage: img).resizable().scaledToFill().frame(width: 64, height: 64).clipShape(RoundedRectangle(cornerRadius: 12))
                            .overlay(alignment: .topTrailing) {
                                Button { app.bugs.draft.images.remove(at: i) } label: {
                                    Image(systemName: "xmark.circle.fill").symbolRenderingMode(.palette).foregroundStyle(.white, .black.opacity(0.6)).padding(4).contentShape(Rectangle())
                                }
                                .buttonStyle(.borderless).accessibilityLabel("Bỏ ảnh")
                            }
                    }
                }
                if images.count < BugReport.maxImages {
                    PhotosPicker(selection: $picks, maxSelectionCount: BugReport.maxImages - images.count, matching: .images) {
                        Label(adding ? "Đang thêm..." : "Thêm ảnh", systemImage: "photo.badge.plus").frame(minHeight: 44)
                    }
                    .buttonStyle(.borderless).disabled(adding)
                }
            }
        }
    }
}

/// Nối kho góp ý: tạo kho riêng tư, tạo mã truy cập chỉ cho kho đó, dán một lần.
private struct ConnectRows: View {
    @Environment(AppModel.self) private var app
    let done: () -> Void
    @State private var token = ""
    @State private var repo = BugReport.repo
    @State private var error = ""

    var body: some View {
        Group {
            Text("Đã nối trên PC thì vào Thiết bị, bấm Lấy key từ PC là xong.").foregroundStyle(.secondary)
            Text("1. Tạo kho \(BugReport.repo), nhớ chọn Private để không ai khác xem được ảnh.")
            Link("Tạo kho", destination: URL(string: "https://github.com/new?name=\(BugReport.repo)&visibility=private")!)
            Text("2. Tạo mã truy cập: chọn Only select repositories và đúng kho vừa tạo, rồi thêm quyền Contents: Read and write.")
            Link("Tạo mã", destination: URL(string: "https://github.com/settings/personal-access-tokens/new")!)
            Text("3. Dán mã vào đây. Mã chỉ nằm trên các máy của bạn.")
            SecureField("github_pat_...", text: $token).textInputAutocapitalization(.never).autocorrectionDisabled()
            TextField("Tên kho", text: $repo).textInputAutocapitalization(.never).autocorrectionDisabled()
            if !error.isEmpty { NoteText(note: BugModel.Note(text: error)) }
            BusyButton(title: "Kiểm tra và lưu", busy: "Đang kiểm tra kho...") {
                do {
                    try await app.bugs.connect(token: token, repo: repo)
                    done()
                } catch let e { error = (e as? BugError)?.text ?? friendly(e) }
            }
            .fontWeight(.semibold).disabled(token.trimmed.isEmpty)
        }
        .font(.subheadline)
    }
}

private struct BusyButton: View {
    let title: String
    let busy: String
    var main = false
    let action: () async -> Void
    @State private var working = false

    var body: some View {
        Group { if main { MainButton(title: working ? busy : title, action: run) } else { Button(working ? busy : title, action: run) } }
            .disabled(working)
    }

    private func run() {
        working = true
        Task {
            await action()
            working = false
        }
    }
}

private struct NoteText: View {
    let note: BugModel.Note
    var body: some View { Text(note.text).font(.footnote).foregroundStyle(note.ok ? Color.green : Color.lumiAccent) }
}
