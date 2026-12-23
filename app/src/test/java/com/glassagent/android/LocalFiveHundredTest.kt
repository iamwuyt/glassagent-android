package com.glassagent.android

import com.glassagent.android.agent.local.LocalActionExecutor
import com.glassagent.android.agent.local.LocalActionRegistry
import com.glassagent.android.agent.local.LocalAsk
import com.glassagent.android.agent.local.PickActivity
import com.glassagent.android.data.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.json.JSONObject
import org.junit.Test
import java.io.File

/** Các tác vụ của Đợt 7 và 8 trên Android giả lập. */
class LocalFiveHundredTest : LocalDevice() {
    @Test
    fun sweep() {
        PickActivity.source = { _, _ -> emptyList() }
        val a = JSONObject(File("../lumi-doi-chieu/local_phrases.json").readText()).getJSONArray("say")
        val seen = HashSet<String>()
        val out = StringBuilder()
        for (i in 0 until a.length()) {
            val said = a.getJSONObject(i).getString("say")
            val m = LocalActionRegistry.router.match(said) ?: continue
            if (!seen.add(m.id + m.op + m.args.keys)) continue
            AppState.logs.clear()
            copy("Bút 12.500\nVở 7.500")
            val from = System.currentTimeMillis()
            val job = CoroutineScope(Dispatchers.IO).async { LocalActionExecutor.run(ctx, m, said, "s1") }
            try {
                until(said) { LocalAsk.text?.let { LocalAsk.reply(true) }; job.isCompleted }
                val r = runCatching { job.getCompleted() }
                out.append("${m.id}\t$said\t${System.currentTimeMillis() - from}ms\t${r.getOrNull()?.let { "${it.ok} ${it.text.replace("\n", " / ")}" } ?: r.exceptionOrNull()}\t${AppState.logs.joinToString(" ") { it.toString() }.take(300)}\n")
            } catch (e: AssertionError) {
                out.append("${m.id}\t$said\tTREO\n"); job.cancel()
            }
        }
        File("/tmp/live/sweep.txt").writeText(out.toString())
    }
}
