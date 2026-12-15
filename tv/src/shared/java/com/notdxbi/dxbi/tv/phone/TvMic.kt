package com.notdxbi.dxbi.tv.phone

import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The TV's own remote microphone, for a box plugged into a TV that listens for it. Harry's rooted LG runs a small voice
 * service (lumen/webos/voice) and writes where it is into the box's settings: Settings.Global "lumen_tv_voice" =
 * http://ip:port. On a box with that set, Search's microphone and Ask AI always listen through the TV's remote.
 */
object TvMic {
    fun url(context: Context): String? =
        runCatching { Settings.Global.getString(context.contentResolver, "lumen_tv_voice") }.getOrNull()?.takeIf { it.startsWith("http") }

    fun inUse(context: Context) = url(context) != null

    /**
     * Listens through the TV: [onPartial] as the words come, then [onDone] with what was said ("" when nothing was
     * heard, null when the TV couldn't listen). Cancelling the job stops the TV listening. Both run on [scope]'s thread.
     */
    fun listen(context: Context, scope: CoroutineScope, onPartial: (String) -> Unit, onDone: (String?) -> Unit): Job {
        val base = url(context)
        return scope.launch {
            if (base == null) { onDone(null); return@launch }
            var connection: HttpURLConnection? = null
            coroutineContext[Job]?.invokeOnCompletion { runCatching { connection?.disconnect() } }
            var said: String? = null
            val ok = runCatching {
                withContext(Dispatchers.IO) {
                    val c = (URL("$base/listen").openConnection() as HttpURLConnection).apply { connectTimeout = 2000; readTimeout = 25000 }
                    connection = c
                    c.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            val o = runCatching { JSONObject(line) }.getOrNull() ?: continue
                            val text = o.optString("text")
                            when (o.optString("event")) {
                                "partial" -> if (text.isNotBlank()) withContext(Dispatchers.Main) { onPartial(text) }
                                "result" -> said = text
                                "end" -> break
                            }
                        }
                    }
                }
            }.isSuccess
            onDone(said?.trim() ?: if (ok) "" else null)
        }
    }
}
