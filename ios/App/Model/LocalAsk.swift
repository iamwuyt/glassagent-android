import GlassCore
import Observation
import SwiftUI

/// Câu hỏi của Lumi trước một việc tại máy: xin phép việc Tầng Cam, hoặc hỏi lại khi câu dễ nhầm. Mã nguồn quyết định khi nào phải hỏi, không phải AI.
@MainActor
@Observable
final class LocalAsk {
    /// Chạy lệnh đang hỏi, lệnh gần nghĩa thứ nhất hoặc thứ hai, nhờ AI, hoặc thôi.
    enum Choice: Equatable { case run, other(Int), ai, no }

    struct Question: Identifiable, Equatable {
        let id = UUID()
        var title = "Lumi xin phép"
        let text: String
        var yes = "Cho phép"
        /// nil: chỉ có một nút.
        var no: String? = "Từ chối"
        /// Khác nil: Lumi hỏi lại vì câu dễ nhầm, kèm tên tối đa hai lệnh gần nghĩa.
        var others: [String]?
    }

    private(set) var question: Question?
    @ObservationIgnored private var waiting: CheckedContinuation<Choice, Never>?
    @ObservationIgnored private var timeout: Task<Void, Never>?

    func allowed(_ q: Question) async -> Bool { await choose(q) == .run }

    /// Không trả lời trong một phút thì coi như không làm.
    func choose(_ q: Question) async -> Choice {
        answer(.no)
        return await withCheckedContinuation { c in
            waiting = c
            question = q
            timeout = Task { [weak self] in
                try? await Task.sleep(for: .seconds(60))
                if !Task.isCancelled { self?.answer(.no) }
            }
        }
    }

    func answer(_ choice: Choice) {
        timeout?.cancel()
        question = nil
        let c = waiting
        waiting = nil
        c?.resume(returning: choice)
    }

    #if DEBUG
    func demo(_ q: Question) { question = q }
    #endif
}

/// Việc Tầng Cam thì xin phép và luôn ghi đủ việc sắp làm; câu dễ nhầm thì hỏi lại, các lệnh gần nghĩa nằm sau nút Ý khác.
struct LocalAskCard: View {
    let ask: LocalAsk
    /// Câu hỏi đang mở các ý khác.
    @State private var more: UUID?

    var body: some View {
        if let q = ask.question {
            VStack(alignment: .leading, spacing: 4) {
                if q.others == nil { Text(q.title).font(.footnote).foregroundStyle(.secondary) }
                Text(q.text).font(.headline).fixedSize(horizontal: false, vertical: true).padding(.bottom, 10)
                Button(q.others == nil ? q.yes : "Chạy ngay") { ask.answer(.run) }.buttonStyle(MainPill())
                if let others = q.others { again(q, others) } else if let no = q.no { quiet(no, .no) }
            }
            .askCard()
            .padding(.horizontal, 14).padding(.bottom, 10)
            .transition(.move(edge: .bottom).combined(with: .opacity))
            .accessibilityElement(children: .contain).accessibilityAddTraits(.isModal)
        }
    }

    @ViewBuilder
    private func again(_ q: LocalAsk.Question, _ others: [String]) -> some View {
        if more == q.id {
            ForEach(Array(others.enumerated()), id: \.offset) { i, name in quiet(name.prefix(1).uppercased() + name.dropFirst(), .other(i)) }
            quiet("Để AI xử lý", .ai)
            quiet("Hủy", .no)
        } else {
            HStack(spacing: 0) {
                Button("Ý khác") { more = q.id }.buttonStyle(QuietPill())
                quiet("Hủy", .no)
            }
        }
    }

    private func quiet(_ name: String, _ choice: LocalAsk.Choice) -> some View {
        Button(name) { ask.answer(choice) }.buttonStyle(QuietPill())
    }
}
