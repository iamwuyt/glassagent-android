import PDFKit
import UIKit

/// Mở một tệp PDF ngay trong app, đúng trang đang học dở.
@MainActor
enum PdfReader {
    /// Trả về false khi tệp hỏng.
    static func show(_ file: URL, page: Int, on top: UIViewController) -> Bool {
        guard let doc = PDFDocument(url: file), doc.pageCount > 0 else { return false }
        let view = PDFView()
        view.autoScales = true
        view.document = doc
        let c = UIViewController()
        c.view = view
        c.title = file.deletingPathExtension().lastPathComponent
        c.navigationItem.leftBarButtonItem = UIBarButtonItem(title: "Đóng", image: nil, primaryAction: UIAction { [weak c] _ in c?.dismiss(animated: true) }, menu: nil)
        let nav = UINavigationController(rootViewController: c)
        nav.modalPresentationStyle = .fullScreen
        top.present(nav, animated: true) {
            if let at = doc.page(at: min(max(page, 1), doc.pageCount) - 1) { view.go(to: at) }
        }
        return true
    }

    static func pages(_ file: URL) -> Int { PDFDocument(url: file)?.pageCount ?? 0 }
}
