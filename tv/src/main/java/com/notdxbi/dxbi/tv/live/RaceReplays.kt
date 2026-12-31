package com.notdxbi.dxbi.tv.live

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.notdxbi.dxbi.tv.MainActivity
import com.notdxbi.dxbi.tv.PlaybackBus
import com.notdxbi.dxbi.tv.phone.LumosSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import lumos.engine.Replays
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A past race that can be watched */
data class RaceReplay(
    val key: String, /** f1, indycar, nascar, motogp or more */ val page: String, val seriesName: String, val tab: String, val title: String, val name: String, val session: String,
    val dayText: String, val picture: String?, val spare: String?, val position: Double, val duration: Double, val watched: Boolean,
) {
    /** The race itself, not qualifying or a show */
    val isRace: Boolean get() = session.isEmpty() || session == "Race"
    /** How far through, for the bar on its card; 0 when it's not started or done */
    val progress: Float get() = if (watched || duration <= 0) 0f else (position / duration).toFloat()
}

/**
 * Past races for the Sports pages of the TV and phone apps: the engine finds them and says which have a video; this keeps its
 * answers on the device, plays the one chosen in the player over the page (Back comes back to the same card), and keeps the
 * place in it, apart from Continue Watching.
 */
class RaceReplays(private val app: Context, private val engine: () -> Replays) {
    private val file = File(app.filesDir, "race-replays.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val saving = Mutex()
    @Volatile private var loaded = false

    private val _races = MutableStateFlow<List<RaceReplay>>(emptyList())
    /** Every race known to have a video, in the order to show them */
    val races: StateFlow<List<RaceReplay>> = _races
    /** Some haven't been asked about yet: more may come */
    val looking = MutableStateFlow(false)
    /** The race being got ready to play (its key) */
    val opening = MutableStateFlow<String?>(null)

    private fun show() {
        val a = JSONArray(engine().list())
        _races.value = (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            fun s(k: String) = o.optString(k)
            RaceReplay(
                s("key"), s("page"), s("seriesName"), s("tab"), s("title"), s("name"), s("session"), s("dayText"),
                s("picture").ifEmpty { null }, s("spare").ifEmpty { null }, o.optDouble("position", 0.0), o.optDouble("duration", 0.0), o.optBoolean("watched"),
            )
        }
    }

    private suspend fun save() = saving.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(engine().saved())
                tmp.renameTo(file)
            }
        }
    }

    /**
     * While a motorsport page is up: what was known at once, then the lists afresh, then whether each race has a video, the ones
     * on [page] first. Runs until the page goes (cancel it)
     */
    suspend fun keepLooking(page: String) = withContext(Dispatchers.Default) {
        val r = engine()
        if (!loaded) {
            withContext(Dispatchers.IO) { runCatching { if (file.exists()) r.restore(file.readText()) } }
            loaded = true
        }
        show()
        try {
            runCatching { r.motor() }
            show(); save()
            var tried = 0
            while (true) {
                val key = r.next(page)
                looking.value = key != null
                // (nothing left to ask: the lists are looked at again now and then while the page stays up)
                if (key == null) { save(); delay(if (r.nothingYet()) 20_000L else 15 * 60_000L); runCatching { r.motor() }; show(); continue }
                // (not while a race is playing: the line's its own)
                if (playing != null) { delay(5_000L); continue }
                val ok = runCatching { r.check(key) }.getOrDefault(false)
                if (ok) show()
                if (++tried % 5 == 0) save()
                Log.i("lumen-replays", "$key: ${if (ok) "has a video" else "nothing to play"}")
                delay(400)
            }
        } finally {
            looking.value = false
            // (the page has gone, and this with it: what was learnt is still kept)
            scope.launch { save() }
        }
    }

    // ---- Playing

    private class Playing(val race: RaceReplay, val left: MutableList<JSONObject>, val activity: java.lang.ref.WeakReference<MainActivity>)
    @Volatile private var playing: Playing? = null
    private var job: Job? = null

    /** Plays [race] over the page, from where they were ([fromStart]: from the beginning) */
    fun play(context: Context, race: RaceReplay, fromStart: Boolean = false) {
        val activity = context.mainActivity() ?: return
        if (opening.value == race.key) return
        opening.value = race.key
        job?.cancel()
        job = scope.launch {
            try {
                val a = JSONArray(runCatching { engine().sources(race.key) }.getOrDefault("[]"))
                val links = (0 until a.length()).map { a.getJSONObject(it) }.toMutableList()
                withContext(Dispatchers.Main) {
                    if (links.isEmpty()) { say("There's no video for this one just now"); return@withContext }
                    val start = if (fromStart) 0.0 else engine().startOf(race.key)
                    start(activity, Playing(race, links, java.lang.ref.WeakReference(activity)), start)
                }
                show()
            } finally {
                // (the card's spinner stays until the player has covered it)
                delay(600)
                if (opening.value == race.key) opening.value = null
            }
        }
    }

    private fun start(activity: MainActivity, p: Playing, fromSeconds: Double) {
        val link = p.left.removeAt(0)
        Log.i("lumen-replays", "playing ${p.race.key}, ${p.left.size} more to fall back on")
        playing = p
        current = this
        activity.play(
            JSONObject()
                .put("url", link.optString("url")).put("headers", link.optJSONObject("headers") ?: JSONObject())
                .put("title", p.race.name).put("subtitle", listOf(p.race.seriesName, p.race.session, p.race.dayText).filter { it.isNotEmpty() }.joinToString("  ·  "))
                .put("videoId", ID + p.race.key).put("hash", "").put("startMs", (fromSeconds * 1000).toLong()).put("torrent", false)
                .put("clock", LumosSettings.on(app.getSharedPreferences("lumos", Context.MODE_PRIVATE), "playerClock"))
                .put("background", p.race.picture ?: "").put("poster", p.race.picture ?: "")
                .put("skips", JSONArray()).put("subtitles", JSONArray()).toString(),
        )
    }

    private var savedAt = 0L

    private fun progress(positionMs: Long, durationMs: Long, paused: Boolean) {
        val p = playing ?: return
        engine().place(p.race.key, positionMs / 1000.0, durationMs / 1000.0)
        val now = System.currentTimeMillis()
        if (paused || now - savedAt > 30_000L) { savedAt = now; scope.launch { save() } }
    }

    private fun closed(positionMs: Long, durationMs: Long, error: String?) {
        val p = playing ?: return
        playing = null
        current = null
        engine().place(p.race.key, positionMs / 1000.0, durationMs / 1000.0)
        scope.launch { show(); save() }
        if (error == null) return
        val activity = p.activity.get()
        if (p.left.isNotEmpty() && activity != null) {
            Log.w("lumen-replays", "that link didn't play ($error): the next one")
            opening.value = p.race.key
            scope.launch(Dispatchers.Main) {
                // (the player that failed goes first)
                delay(400)
                start(activity, p, maxOf(positionMs / 1000.0, engine().startOf(p.race.key)))
                delay(600)
                opening.value = null
            }
        } else {
            engine().failed(p.race.key)
            say("That replay didn't play. Try it again in a moment")
        }
    }

    private fun say(text: String) = scope.launch(Dispatchers.Main) { Toast.makeText(app, text, Toast.LENGTH_LONG).show() }

    companion object {
        const val ID = "replay:"

        /** The one with a race in the player */
        @Volatile private var current: RaceReplays? = null

        /** The player's report, when it's a race that's playing: true when it's been kept here, not for Continue Watching */
        fun progress(positionMs: Long, durationMs: Long, paused: Boolean): Boolean {
            val c = current ?: return false
            c.progress(positionMs, durationMs, paused)
            return true
        }

        fun closed(videoId: String, positionMs: Long, durationMs: Long, error: String?): Boolean {
            if (!videoId.startsWith(ID)) return false
            current?.closed(positionMs, durationMs, error)
            return true
        }

        private fun Context.mainActivity(): MainActivity? {
            var c: Context? = this
            while (c is android.content.ContextWrapper) { if (c is MainActivity) return c; c = c.baseContext }
            return null
        }
    }
}
