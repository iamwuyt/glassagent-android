package com.glassagent.android.mcp

import com.glassagent.android.agent.RiskGuard
import org.json.JSONObject

/**
 * Xếp tầng an toàn cho công cụ MCP: Xanh tự chạy, Cam luôn hỏi, Đỏ khóa hẳn. Lời tự khai của máy chủ (readOnlyHint) chỉ được tin
 * khi tên công cụ không nói ngược lại. Cùng quy tắc với backend/mcp/safety_adapter.py, đối chiếu bằng lumi-doi-chieu/mcp.json.
 */
object McpSafety {
    const val GREEN = "green"
    const val ORANGE = "orange"
    const val RED = "red"

    private val reads = setOf("get", "list", "search", "read", "query", "find", "describe")
    private val writes = setOf(
        "create", "add", "insert", "update", "edit", "write", "delete", "remove", "drop", "move", "rename", "send", "publish", "merge", "upload",
        "execute", "exec", "invite", "assign", "clear", "purge", "install",
    )

    /** Những từ này cũng là danh từ (get_comment, list_runs), nên chỉ tính khi đứng đầu tên. */
    private val writesFirst = setOf("set", "put", "patch", "post", "share", "reply", "comment", "push", "run", "start", "stop", "cancel", "close", "archive", "import", "sync")

    /** Tiền bạc, khóa bí mật và quyền quản trị. */
    private val locked = setOf(
        "pay", "payment", "payments", "payout", "payouts", "refund", "refunds", "charge", "charges", "withdraw", "withdrawal", "billing",
        "password", "passwords", "secret", "secrets", "credential", "credentials", "token", "tokens", "otp",
        "admin", "permission", "permissions", "role", "roles", "grant", "revoke", "sudo",
    )
    private val lockedPairs = setOf(
        "transfer money", "transfer funds", "send money", "bank transfer", "api key", "api keys", "access key", "access keys",
        "private key", "private keys", "ssh key", "ssh keys", "add collaborator", "remove collaborator",
    )
    private val sqlNote = Regex("/\\*.*?\\*/|--[^\\n]*", RegexOption.DOT_MATCHES_ALL)
    private val sqlWrite = Regex(
        "\\b(?:insert\\s+(?:or\\s+\\w+\\s+)?into|replace\\s+into|update\\s+(?:or\\s+\\w+\\s+)?[\\w.\"'`\\[\\]]+\\s+set|delete\\s+from|merge\\s+into|truncate\\b" +
            "|attach\\s+(?:database\\s+)?[\"'\\w]|detach\\s+\\w|vacuum\\b|pragma\\b|grant\\s+\\w+|revoke\\s+\\w+|drop\\s+(?:table|index|view|trigger|database|schema|column|user|role)\\b" +
            "|alter\\s+(?:table|database|user|role|schema)\\b|create\\s+(?:or\\s+replace\\s+)?(?:temp\\w*\\s+|unique\\s+|virtual\\s+)?(?:table|index|view|trigger|database|schema|user|role|function)\\b)",
        RegexOption.IGNORE_CASE,
    )

    /** delete_file, sendEmail, API-post-search thành từng từ chữ thường. */
    private fun wordsOf(name: String): List<String> {
        var words = name.replace(Regex("(?<=[a-z0-9])(?=[A-Z])|[^\\p{L}\\p{N}]+"), " ").lowercase().split(" ").filter { it.isNotEmpty() }
        if (words.size > 1 && words[0] == "api" && words[1] !in setOf("key", "keys", "token", "tokens")) {
            words = words.drop(1) // Notion đặt tên theo cách gọi API: API-post-search là tìm kiếm
            if (words[0] == "post" && words.getOrNull(1) in setOf("search", "query")) words = words.drop(1)
        }
        return words
    }

    fun tierOf(tool: JSONObject, askFirst: Collection<String> = emptyList()): String {
        val name = tool.optString("name", "")
        val words = wordsOf(name)
        if (words.any { it in locked } || words.zipWithNext { a, b -> "$a $b" }.any { it in lockedPairs }) return RED
        val hints = tool.optJSONObject("annotations") ?: JSONObject()
        val first = words.firstOrNull()
        if (name in askFirst || hints.opt("destructiveHint") == true || hints.opt("readOnlyHint") == false || words.any { it in writes } || first in writesFirst) return ORANGE
        return if (hints.opt("readOnlyHint") == true || first in reads) GREEN else ORANGE
    }

    /** Tầng của một lượt gọi cụ thể: công cụ chỉ đọc vẫn thành Cam nếu câu SQL đưa vào có lệnh ghi. */
    fun tierOfCall(tool: JSONObject, arguments: JSONObject, askFirst: Collection<String> = emptyList()): String {
        val tier = tierOf(tool, askFirst)
        val text = arguments.toString().replace("\\/", "/")
        if (RiskGuard.cardNumber(text)) return RED
        return if (tier == GREEN && sqlWrite.containsMatchIn(sqlNote.replace(text.replace("\\n", "\n"), " "))) ORANGE else tier
    }
}
