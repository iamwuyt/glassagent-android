import GlassCore
import Photos
import SwiftUI
import WebKit

/// Ảnh Lumi vừa vẽ, lưu và chia sẻ được ngay.
struct PictureView: View {
    @Environment(LinkModel.self) private var link
    @State private var picture: UIImage?
    @State private var missing = false
    @State private var large = false
    let file: String

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let picture {
                Button { large = true } label: {
                    Image(uiImage: picture).resizable().scaledToFit().frame(maxHeight: 420).clipShape(RoundedRectangle(cornerRadius: 16))
                }
                .buttonStyle(.plain).accessibilityLabel("Ảnh Lumi vẽ, chạm để xem lớn")
                HStack(spacing: 18) {
                    Button("Lưu vào Ảnh", systemImage: "square.and.arrow.down") { save() }
                    ShareLink("Chia sẻ", item: Image(uiImage: picture), preview: SharePreview("Ảnh Lumi vẽ", image: Image(uiImage: picture)))
                }
                .font(.footnote.weight(.semibold)).foregroundStyle(Color.lumiAccent).buttonStyle(.plain)
            } else if missing {
                Label("Ảnh này không còn trên iPhone", systemImage: "photo").font(.footnote).foregroundStyle(.secondary)
            } else {
                ProgressView().frame(height: 120)
            }
        }
        .task(id: file) {
            let url = Pictures.url(file)
            picture = await Task.detached { UIImage(contentsOfFile: url.path)?.preparingForDisplay() }.value
            missing = picture == nil
        }
        .fullScreenCover(isPresented: $large) {
            if let picture { LargePicture(picture: picture) }
        }
    }

    private func save() {
        Task {
            guard await PHPhotoLibrary.requestAuthorization(for: .addOnly) == .authorized else {
                link.notice = "GlassAgent chưa được thêm ảnh. Mở Cài đặt iPhone để cấp quyền."
                return
            }
            let url = Pictures.url(file)
            do {
                try await PHPhotoLibrary.shared().performChanges { _ = PHAssetChangeRequest.creationRequestForAssetFromImage(atFileURL: url) }
                sounds.sfx("done")
                link.notice = "Đã lưu vào thư viện Ảnh."
            } catch { link.notice = "Không lưu được ảnh: \(error.localizedDescription)" }
        }
    }
}

private struct LargePicture: View {
    @Environment(\.dismiss) private var dismiss
    @State private var zoom = 1.0
    @GestureState private var pinch = 1.0
    let picture: UIImage

    var body: some View {
        ZStack(alignment: .topTrailing) {
            Color.black.ignoresSafeArea()
            Image(uiImage: picture).resizable().scaledToFit().scaleEffect(max(1, zoom * pinch))
                .frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(Rectangle())
                .gesture(MagnifyGesture().updating($pinch) { v, p, _ in p = v.magnification }.onEnded { zoom = min(5, max(1, zoom * $0.magnification)) })
                .onTapGesture(count: 2) { withAnimation { zoom = zoom > 1 ? 1 : 2.5 } }
            RoundButton(icon: "xmark", label: "Đóng") { dismiss() }.padding(16)
        }
        .environment(\.colorScheme, .dark)
    }
}

/// Khung xem trang của chế độ Code Web: xem thử, xem mã, mở lớn, xuất tệp.
struct WebPanel: View {
    private enum Tab: String, CaseIterable, Identifiable {
        case page = "Xem thử", code = "Mã"
        var id: String { rawValue }
    }

    @State private var tab = Tab.page
    @State private var large = false
    @State private var file: URL?
    let html: String

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 6) {
                Picker("Kiểu xem", selection: $tab) { ForEach(Tab.allCases) { Text($0.rawValue).tag($0) } }.pickerStyle(.segmented).labelsHidden()
                if let file { ShareLink(item: file) { icon("square.and.arrow.up") }.accessibilityLabel("Xuất tệp HTML") }
                Button { large = true } label: { icon("arrow.up.left.and.arrow.down.right") }.accessibilityLabel("Mở toàn màn hình")
            }
            .buttonStyle(.plain).padding(8)
            Divider()
            content
        }
        .frame(height: 320)
        .glass(RoundedRectangle(cornerRadius: 22)).clipShape(RoundedRectangle(cornerRadius: 22))
        .padding(.horizontal, 14).padding(.top, 8)
        .task(id: html) {
            let to = URL.temporaryDirectory.appending(path: "trang-web.html")
            file = (try? Data(html.utf8).write(to: to, options: .atomic)) == nil ? nil : to
        }
        .fullScreenCover(isPresented: $large) {
            ZStack(alignment: .topTrailing) {
                Page(html: html).ignoresSafeArea(edges: .bottom)
                RoundButton(icon: "xmark", label: "Đóng") { large = false }.padding(12)
            }
            .background(Color.white)
        }
    }

    @ViewBuilder
    private var content: some View {
        switch tab {
        case .page: Page(html: html)
        case .code:
            ScrollView { Text(verbatim: html).font(.caption.monospaced()).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading).padding(12) }
        }
    }

    private func icon(_ name: String) -> some View {
        Image(systemName: name).font(.system(size: 16, weight: .medium)).frame(width: 44, height: 36).contentShape(Rectangle())
    }
}

/// Trang do AI viết, chạy trong khung riêng: không lưu cookie, không chạm được tệp hay dữ liệu của app.
private struct Page: UIViewRepresentable {
    let html: String

    func makeCoordinator() -> Guard { Guard() }

    func makeUIView(context: Context) -> WKWebView {
        let c = WKWebViewConfiguration()
        c.websiteDataStore = .nonPersistent()
        let v = WKWebView(frame: .zero, configuration: c)
        v.navigationDelegate = context.coordinator
        return v
    }

    func updateUIView(_ view: WKWebView, context: Context) {
        guard context.coordinator.shown != html else { return }
        context.coordinator.shown = html
        view.loadHTMLString(html, baseURL: nil)
    }

    final class Guard: NSObject, WKNavigationDelegate {
        var shown = ""

        /// Người dùng bấm liên kết thì mở bằng Safari, trang trong khung giữ nguyên.
        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping @MainActor (WKNavigationActionPolicy) -> Void) {
            guard let url = action.request.url, ["http", "https"].contains(url.scheme), action.targetFrame?.isMainFrame != false else { return decisionHandler(.allow) }
            if action.navigationType == .linkActivated { UIApplication.shared.open(url) }
            decisionHandler(.cancel)
        }

        #if DEBUG
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { Demo.pageShown() }
        #endif
    }
}
