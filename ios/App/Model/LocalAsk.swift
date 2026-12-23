import Observation
import SwiftUI

/// Câu hỏi của Lumi trước một việc tại máy cần người dùng đồng ý. Mã nguồn quyết định khi nào phải hỏi, không phải AI.
@MainActor
@Observable
final class LocalAsk {
    struct Question: Identifiable, Equatable {
        let id = UUID()
        var title = "Lumi cần bạn cho phép"
        let text: String
        var yes = "Cho phép"
        /// nil: chỉ có một nút.
        var no: String? = "Không"
    }

    private(set) var question: Question?
    @ObservationIgnored private var waiting: CheckedContinuation<Bool, Never>?
    @ObservationIgnored private var timeout: Task<Void, Never>?

    /// Không trả lời trong một phút thì coi như không cho phép.
    func allowed(_ q: Question) async -> Bool {
        answer(false)
        return await withCheckedContinuation { c in
            waiting = c
            question = q
            timeout = Task { [weak self] in
                try? await Task.sleep(for: .seconds(60))
                if !Task.isCancelled { self?.answer(false) }
            }
        }
    }

    func answer(_ yes: Bool) {
        timeout?.cancel()
        question = nil
        let c = waiting
        waiting = nil
        c?.resume(returning: yes)
    }

    #if DEBUG
    func demo(_ q: Question) { question = q }
    #endif
}

struct LocalAskCard: View {
    let ask: LocalAsk

    var body: some View {
        if let q = ask.question {
            VStack(alignment: .leading, spacing: 12) {
                Text(q.title).font(.headline)
                Text(q.text).font(.subheadline).fixedSize(horizontal: false, vertical: true)
                HStack(spacing: 10) {
                    if let no = q.no {
                        Button { ask.answer(false) } label: { Text(no).frame(maxWidth: .infinity).frame(height: 44).contentShape(Capsule()) }
                            .buttonStyle(.plain).background(Color.primary.opacity(0.08), in: Capsule())
                    }
                    Button { ask.answer(true) } label: { Text(q.yes).fontWeight(.semibold).frame(maxWidth: .infinity).frame(height: 44).contentShape(Capsule()) }
                        .buttonStyle(.plain).foregroundStyle(.white).background(Color.lumiDeep, in: Capsule())
                }
            }
            .padding(18)
            .glass(RoundedRectangle(cornerRadius: 24))
            .overlay(RoundedRectangle(cornerRadius: 24).strokeBorder(Color.lumiOrange.opacity(0.6), lineWidth: 1))
            .padding(.horizontal, 14).padding(.bottom, 10)
            .transition(.move(edge: .bottom).combined(with: .opacity))
            .accessibilityElement(children: .contain).accessibilityAddTraits(.isModal)
        }
    }
}
