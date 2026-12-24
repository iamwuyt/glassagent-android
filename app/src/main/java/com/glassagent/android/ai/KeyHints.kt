package com.glassagent.android.ai

/** Đoán hãng từ tiền tố key để cảnh báo khi người dùng dán nhầm tab. */
object KeyHints {
    fun guess(raw: String): String? {
        val k = com.glassagent.android.data.EncryptedKeyStore.clean(raw)
        return when {
            k.startsWith("AIza") -> "gemini"
            k.startsWith("sk-ant-") -> "anthropic"
            k.startsWith("gsk_") -> "groq"
            k.startsWith("sk-or-") -> "openrouter"
            k.startsWith("sk-proj-") -> null // key OpenAI, app chưa hỗ trợ
            k.startsWith("sk-") && k.length in 30..40 -> "deepseek"
            else -> null
        }
    }
}
