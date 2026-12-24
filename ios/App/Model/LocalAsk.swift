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
        var title = "Lumi cần bạn cho phép"
        let text: String
        var yes = "Cho phép"
        /// nil: chỉ có một nút.
        var no: String? = "Không"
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

struct LocalAskCard: View {
    @Environment(\.colorScheme) private var scheme
    let ask: LocalAsk
    /// Tắt khi quanh đó đã có Lumi khác (khung trợ lý).
    var showLumi = true

    var body: some View {
        if let q = ask.question {
            VStack(alignment: .leading, spacing: 12) {
                if let others = q.others { again(q, others) } else { permission(q) }
            }
            .padding(18)
            .glass(RoundedRectangle(cornerRadius: 24))
            .overlay(RoundedRectangle(cornerRadius: 24).strokeBorder(Color.lumiOrange.opacity(0.6), lineWidth: 1))
            .padding(.horizontal, 14).padding(.bottom, 10)
            .transition(.move(edge: .bottom).combined(with: .opacity))
            .accessibilityElement(children: .contain).accessibilityAddTraits(.isModal)
        }
    }

    /// Xin phép một việc Tầng Cam.
    @ViewBuilder
    private func permission(_ q: LocalAsk.Question) -> some View {
        Text(q.title).font(.headline)
        Text(q.text).font(.subheadline).fixedSize(horizontal: false, vertical: true)
        HStack(spacing: 10) {
            if let no = q.no { button(no, .no) }
            button(q.yes, .run, main: true)
        }
    }

    /// Hỏi lại câu dễ nhầm.
    @ViewBuilder
    private func again(_ q: LocalAsk.Question, _ others: [String]) -> some View {
        HStack(spacing: 12) {
            if showLumi { LumiView(size: 52, light: scheme == .light, mood: .ask) }
            Text(q.text).font(.subheadline.weight(.semibold)).fixedSize(horizontal: false, vertical: true)
        }
        button("Chạy ngay", .run, main: true)
        ForEach(Array(others.enumerated()), id: \.offset) { i, name in button(name.prefix(1).uppercased() + name.dropFirst(), .other(i)) }
        HStack(spacing: 10) {
            button("Để AI xử lý", .ai)
            button("Hủy", .no)
        }
    }

    private func button(_ name: String, _ choice: LocalAsk.Choice, main: Bool = false) -> some View {
        Button { ask.answer(choice) } label: {
            Text(name).fontWeight(main ? .semibold : .regular).lineLimit(2).minimumScaleFactor(0.85).multilineTextAlignment(.center)
                .padding(.horizontal, 12).frame(maxWidth: .infinity).frame(minHeight: 44).contentShape(Capsule())
        }
        .buttonStyle(.plain).foregroundStyle(main ? Color.white : Color.primary)
        .background(main ? Color.lumiDeep : Color.primary.opacity(0.08), in: Capsule())
    }
}
