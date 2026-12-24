import Foundation

/// Xếp tầng an toàn cho công cụ MCP: Xanh tự chạy, Cam luôn hỏi, Đỏ khóa hẳn. Lời tự khai của máy chủ (readOnlyHint) chỉ được tin
/// khi tên công cụ không nói ngược lại. Cùng quy tắc với backend/mcp/safety_adapter.py, đối chiếu bằng lumi-doi-chieu/mcp.json.
public enum McpSafety {
    public static let green = "green", orange = "orange", red = "red"

    private static let reads: Set = ["get", "list", "search", "read", "query", "find", "describe"]
    private static let writes: Set = [
        "create", "add", "insert", "update", "edit", "write", "delete", "remove", "drop", "move", "rename", "send", "publish", "merge", "upload",
        "execute", "exec", "invite", "assign", "clear", "purge", "install",
    ]
    /// Những từ này cũng là danh từ (get_comment, list_runs), nên chỉ tính khi đứng đầu tên.
    private static let writesFirst: Set = ["set", "put", "patch", "post", "share", "reply", "comment", "push", "run", "start", "stop", "cancel", "close", "archive", "import", "sync"]
    /// Tiền bạc, khóa bí mật và quyền quản trị.
    private static let locked: Set = [
        "pay", "payment", "payments", "payout", "payouts", "refund", "refunds", "charge", "charges", "withdraw", "withdrawal", "billing",
        "password", "passwords", "secret", "secrets", "credential", "credentials", "token", "tokens", "otp",
        "admin", "permission", "permissions", "role", "roles", "grant", "revoke", "sudo",
    ]
    private static let lockedPairs: Set = [
        "transfer money", "transfer funds", "send money", "bank transfer", "api key", "api keys", "access key", "access keys",
        "private key", "private keys", "ssh key", "ssh keys", "add collaborator", "remove collaborator",
    ]
    private static let sqlNote = #"(?s)/\*.*?\*/|--[^\n]*"#
    private static let sqlWrite = #"(?i)\b(?:insert\s+(?:or\s+\w+\s+)?into|replace\s+into|update\s+(?:or\s+\w+\s+)?[\w."'`\[\]]+\s+set|delete\s+from|merge\s+into|truncate\b"#
        + #"|attach\s+(?:database\s+)?["'\w]|detach\s+\w|vacuum\b|pragma\b|grant\s+\w+|revoke\s+\w+|drop\s+(?:table|index|view|trigger|database|schema|column|user|role)\b"#
        + #"|alter\s+(?:table|database|user|role|schema)\b|create\s+(?:or\s+replace\s+)?(?:temp\w*\s+|unique\s+|virtual\s+)?(?:table|index|view|trigger|database|schema|user|role|function)\b)"#

    /// delete_file, sendEmail, API-post-search thành từng từ chữ thường.
    private static func words(_ name: String) -> [String] {
        let spaced = name.replacingOccurrences(of: #"(?<=[a-z0-9])(?=[A-Z])|[^\p{L}\p{N}]+"#, with: " ", options: .regularExpression)
        var w = spaced.lowercased().split(separator: " ").map(String.init)
        if w.count > 1, w[0] == "api", !["key", "keys", "token", "tokens"].contains(w[1]) {
            w.removeFirst() // Notion đặt tên theo cách gọi API: API-post-search là tìm kiếm
            if w[0] == "post", w.count > 1, ["search", "query"].contains(w[1]) { w.removeFirst() }
        }
        return w
    }

    public static func tier(of tool: JSONObject, askFirst: [String] = []) -> String {
        let name = tool.str("name"), w = words(name)
        if w.contains(where: locked.contains) || zip(w, w.dropFirst()).contains(where: { lockedPairs.contains("\($0) \($1)") }) { return red }
        let hints = tool.obj("annotations") ?? [:]
        func hint(_ key: String) -> Bool? { (hints[key] as? NSNumber)?.boolValue }
        let first = w.first ?? ""
        if askFirst.contains(name) || hint("destructiveHint") == true || hint("readOnlyHint") == false || w.contains(where: writes.contains) || writesFirst.contains(first) { return orange }
        return hint("readOnlyHint") == true || reads.contains(first) ? green : orange
    }

    /// Tầng của một lượt gọi cụ thể: công cụ chỉ đọc vẫn thành Cam nếu câu SQL đưa vào có lệnh ghi.
    public static func tier(ofCall tool: JSONObject, _ arguments: JSONObject, askFirst: [String] = []) -> String {
        let tier = tier(of: tool, askFirst: askFirst), text = Json.string(arguments)
        if cardNumber(text) { return red }
        guard tier == green else { return tier }
        let sql = text.replacingOccurrences(of: "\\n", with: "\n").replacingOccurrences(of: sqlNote, with: " ", options: .regularExpression)
        return sql.range(of: sqlWrite, options: .regularExpression) == nil ? green : orange
    }

    /// 13 đến 19 chữ số qua được phép thử Luhn thì gần như chắc là số thẻ.
    static func cardNumber(_ text: String) -> Bool {
        var rest = text[...]
        while let r = rest.range(of: #"[0-9](?:[ -]?[0-9]){12,18}"#, options: .regularExpression) {
            let digits = rest[r].compactMap(\.wholeNumberValue).reversed()
            let sum = digits.enumerated().reduce(0) { $0 + ($1.offset % 2 == 0 ? $1.element : $1.element * 2 - ($1.element > 4 ? 9 : 0)) }
            if sum > 0, sum % 10 == 0 { return true }
            rest = rest[r.upperBound...]
        }
        return false
    }
}
