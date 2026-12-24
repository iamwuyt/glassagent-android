import GlassCore
import SwiftUI

/// Máy chủ MCP nối thẳng từ iPhone, và các máy chủ đang nối trên máy tính.
struct McpPage: View {
    @Environment(AppModel.self) private var app
    @State private var adding = false
    @State private var name = ""
    @State private var url = ""
    @State private var token = ""
    @State private var wrong = ""

    var body: some View {
        let mine = app.mcp.servers.filter { !$0.onPc }, pc = app.mcp.servers.filter(\.onPc)
        SettingsList {
            if !mine.isEmpty { Section { ForEach(mine) { row($0) } } }
            if !pc.isEmpty { Section(app.link.name(of: "pc")) { ForEach(pc) { row($0) } } }
            Section {
                if adding { form } else {
                    if app.mcp.servers.isEmpty { Text("Chưa nối máy chủ nào").foregroundStyle(.secondary) }
                    MainButton(title: "Thêm máy chủ") { adding = true }
                }
            }
        }
        .scrollDismissesKeyboard(.interactively)
        .animation(.snappy, value: adding)
        .onAppear { app.mcp.refresh() }
    }

    @ViewBuilder
    private var form: some View {
        TextField("Tên", text: $name)
        TextField("Địa chỉ https://", text: $url).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            .onChange(of: url) { wrong = "" }
        SecureField("Mã truy cập, nếu có", text: $token).textInputAutocapitalization(.never).autocorrectionDisabled()
        if !wrong.isEmpty { Text(wrong).font(.footnote).foregroundStyle(.red) }
        MainButton(title: "Kết nối", action: connect).disabled(url.trimmed.isEmpty)
        Button("Hủy", action: clear).frame(maxWidth: .infinity)
    }

    private func connect() {
        do {
            try app.mcp.add(name: name, url: url, token: token)
            clear()
        } catch { wrong = friendly(error) }
    }

    private func clear() {
        (name, url, token, wrong, adding) = ("", "", "", "", false)
    }

    private func row(_ s: McpServer) -> some View {
        DisclosureGroup {
            Group {
                ForEach(s.tools, id: \.name) { t in
                    LabeledContent(t.name, value: t.tier == McpSafety.green ? "An toàn" : t.tier == McpSafety.red ? "Khóa" : "Cần duyệt").font(.subheadline)
                }
                if !s.onPc { Button("Xóa", role: .destructive) { app.mcp.remove(s) } }
            }
            .plainRows()
        } label: {
            HStack(spacing: 10) {
                StatusDot(color: dot(s.state))
                VStack(alignment: .leading, spacing: 2) {
                    Text(s.name).foregroundStyle(Color.primary).lineLimit(1)
                    if !s.error.isEmpty { Text(s.error).font(.footnote).foregroundStyle(.secondary) }
                }
                Spacer(minLength: 12)
                Text(s.state == "connecting" ? "Đang nối" : s.tools.isEmpty ? "" : "\(s.tools.count) công cụ").foregroundStyle(.secondary).lineLimit(1)
            }
        }
    }

    private func dot(_ state: String) -> Color {
        switch state {
        case "on", "idle": return .green
        case "connecting": return .lumiOrange
        case "error": return .red
        default: return Color.secondary.opacity(0.4)
        }
    }
}
