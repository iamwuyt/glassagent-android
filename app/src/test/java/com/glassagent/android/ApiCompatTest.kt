package com.glassagent.android

import com.glassagent.android.ai.ApiException
import com.glassagent.android.ai.ChatTurn
import com.glassagent.android.ai.KeyHints
import com.glassagent.android.ai.LiveModels
import com.glassagent.android.ai.ProviderRouter
import com.glassagent.android.ai.Turns
import com.glassagent.android.data.EncryptedKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiCompatTest {
    @Test fun legacyModelsMigrate() {
        assertEquals("gemini-4-hydrogen", ProviderRouter.migrate("gemini-2.5-flash"))
        assertEquals("deepseek-flash", ProviderRouter.migrate("deepseek-chat"))
        assertEquals("claude-sonnet-5-6", ProviderRouter.migrate("claude-sonnet-4"))
        assertEquals("claude-haiku-5-5", ProviderRouter.migrate("claude-3-5-haiku-20241022"))
        assertEquals("openai/gpt-oss-120b", ProviderRouter.migrate("llama-3.3-70b-versatile"))
        assertEquals("gemini-4-neon", ProviderRouter.migrate("gemini-4-neon"))
    }

    @Test fun everyBuiltInModelHasProvider() {
        ProviderRouter.providers.forEach { p ->
            ProviderRouter.models(p).forEach { m -> assertEquals(p, ProviderRouter.providerOf(m.id)) }
        }
    }

    @Test fun legacyPreferenceStillRoutesToItsProvider() {
        val r = ProviderRouter.resolveChat("claude-3.5-haiku") { p -> if (p == "anthropic") "k" else null }
        assertEquals("anthropic", r!!.provider)
        assertEquals("claude-haiku-5-5", r.model)
    }

    @Test fun candidatesFailOverToOtherProviders() {
        val c = ProviderRouter.candidates("deepseek-flash") { p -> if (p == "deepseek" || p == "groq" || p == "gemini") "k" else null }
        assertEquals(listOf("deepseek", "gemini", "groq"), c.map { it.provider })
    }

    @Test fun keyCleaning() {
        assertEquals("gsk_abc123", EncryptedKeyStore.clean("  gsk_abc123\n"))
        assertEquals("sk-ant-xyz", EncryptedKeyStore.clean("Bearer sk-ant-xyz"))
        assertEquals("AIzaXYZ", EncryptedKeyStore.clean("\"AIza\u200BXYZ\""))
        assertEquals("sk-123", EncryptedKeyStore.clean("DEEPSEEK_API_KEY=sk-123"))
    }

    @Test fun keyHints() {
        assertEquals("gemini", KeyHints.guess("AIzaSyAbc"))
        assertEquals("anthropic", KeyHints.guess("sk-ant-api03-abc"))
        assertEquals("groq", KeyHints.guess("gsk_abc"))
        assertEquals("deepseek", KeyHints.guess("sk-" + "a".repeat(32)))
        assertNull(KeyHints.guess("hello"))
    }

    @Test fun turnsNormalizedForClaude() {
        val t = Turns.normalize(
            listOf(
                ChatTurn("assistant", "Xin chào"),
                ChatTurn("user", "a"),
                ChatTurn("user", "b"),
                ChatTurn("assistant", "  "),
                ChatTurn("assistant", "c"),
                ChatTurn("user", "d"),
            )
        )
        assertEquals(listOf("user", "assistant", "user"), t.map { it.role })
        assertEquals("a\n\nb", t[0].text)
    }

    @Test fun modelMissingDetection() {
        assertTrue(ApiException(404, "models/gemini-2.5-flash is not found").isModelMissing())
        assertTrue(ApiException(400, "The model `llama-3.3-70b-versatile` has been decommissioned").isModelMissing())
        assertFalse(ApiException(400, "API key not valid. Please pass a valid API key.").isModelMissing())
        assertFalse(ApiException(401, "invalid x-api-key").isModelMissing())
    }

    @Test fun liveReplacementPrefersBuiltIn() {
        val ids = listOf("whisper-large-v3", "openai/gpt-oss-20b", "llama-3.1-8b-instant")
        assertEquals("openai/gpt-oss-20b", LiveModels.pick("groq", ids, "openai/gpt-oss-120b"))
        val g = listOf("gemini-3.8-flash-tts", "gemini-9-flash")
        assertEquals("gemini-9-flash", LiveModels.pick("gemini", g, "gemini-4-hydrogen"))
        assertNull(LiveModels.pick("groq", listOf("whisper-large-v3"), "x"))
    }
}
