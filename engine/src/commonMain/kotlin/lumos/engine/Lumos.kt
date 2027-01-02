package lumos.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import lumos.iptv.EpgEnrichment
import lumos.iptv.SavedSportsTeam
import lumos.iptv.SportsFixture
import lumos.iptv.TeamScheduleGroup

/** What came across from Stremio; [stremioKey] is kept (Keychain) to keep Stremio in step while Lumen's in use */
data class Imported(val titles: Int, val addons: List<String>, val stremioKey: String)

/** One of the people watching (Lumen's viewers, synced) */
data class Profile(val id: String, val name: String, val colour: String?, val kids: Boolean)

/**
 * A profile of someone else's Lumos account, shown beside this account's own (a guest on a family TV): its watching is
 * kept on [account] (read and saved with [token]), never on the account the TV is signed in to. [id] is its id here;
 * [remote] is its id on [account].
 */
data class LinkedProfile(val id: String, val name: String, val colour: String?, val remote: String, val token: String, val account: String)

/** Another account signed in for a moment: its profiles to choose one from (see [Lumos.linkSignIn]) */
class LinkOffer(val session: Session, val profiles: List<Profile>)

/** Somewhere to carry on watching */
data class Resume(
    val id: String,
    val type: String,
    val video: String,
    val name: String,
    val poster: String?,
    val position: Double,
    val duration: Double,
    val at: Long,
) {
    val fraction: Double get() = if (duration > 0) (position / duration).coerceIn(0.0, 1.0) else 0.0
}

/**
 * The whole app below the screens, as Swift (and Kotlin) sees it: simple calls that answer lists.
 * The app keeps [state] on disk between launches and gives it back with [restore].
 */
class Lumos(private val syncServer: String) {
    internal val http = Engine.defaultHttp()
    internal var engine = Engine(emptyList(), null, http)
    val sync = Sync(syncServer, http)

    /** The time now, in ms since 1970 (the app sets it: common Kotlin has no wall clock here) */
    var clock: () -> Long = { 0L }

    /** Match my internet speed (Lumen's quickPlaySpeed, on by default) and what each network is known to do */
    var matchSpeed = true
    internal val speed = Speed(http) { clock() }

    /** Synced values by key, with when each changed, and what changed here since the last sync */
    internal val values = mutableMapOf<String, Entry>()
    private val dirty = mutableSetOf<String>()
    private var since = 0L

    val signedIn: Boolean get() = sync.session != null
    var viewer: String = "main"

    fun configure(addonUrls: List<String>, torBoxKey: String?) {
        engine = Engine(addonUrls, torBoxKey, http)
    }

    fun useSession(token: String, account: String) { sync.session = Session(token, account) }

    /** Signs out: the session and everything of the account kept in memory, so the next account to sign in on this TV starts clean */
    fun signOut() {
        sync.session = null
        values.clear()
        dirty.clear()
        since = 0
        viewer = "main"
        viewerChosen = false
        choices.clear()
        episodesOut.clear()
        episodesAsked.clear()
        linked.clear()
        linkSince.clear()
        stremio = null
    }

    // ---- Profiles ----

    fun profiles(): List<Profile> = accountProfiles() + linked.map { Profile(it.id, it.name, it.colour, false) }

    private fun accountProfiles(): List<Profile> = values["viewers"]?.v?.obj()?.get("list").arr().mapNotNull { it.obj() }.mapNotNull { v ->
        Profile(v.str("id") ?: return@mapNotNull null, v.str("name") ?: "Viewer", v.str("colour"), v.bool("kids") == true || v.int("kidsAge") != null)
    }

    // ---- Linked profiles: one profile of another account, kept on that account ----

    private val linked = mutableListOf<LinkedProfile>()
    private val linkSince = mutableMapOf<String, Long>()

    fun linkedProfile(id: String): LinkedProfile? = linked.firstOrNull { it.id == id }
    fun isLinked(id: String): Boolean = linked.any { it.id == id }

    /** Signs in another account with its Stremio key (not this TV's own session) and lists its profiles */
    @Throws(Exception::class)
    suspend fun linkSignIn(stremioKey: String, deviceName: String): LinkOffer {
        val other = Sync(syncServer, http)
        val session = other.signInWithStremio(stremioKey, deviceName)
        val entries = other.sync(0, emptyList()).second
        val list = entries.firstOrNull { it.k == "viewers" }?.v?.obj()?.get("list").arr().mapNotNull { it.obj() }.mapNotNull { v ->
            Profile(v.str("id") ?: return@mapNotNull null, v.str("name") ?: "Viewer", v.str("colour"), false)
        }.ifEmpty { listOf(Profile("main", "Me", "#2f80ff", false)) }
        return LinkOffer(session, list)
    }

    /** Brings one of [offer]'s profiles in; its id here */
    fun addLinkedProfile(offer: LinkOffer, profile: Profile, now: Long): String {
        linked.firstOrNull { it.account == offer.session.account && it.remote == profile.id }?.let { return it.id }
        val id = "l" + now.toString(36)
        linked += LinkedProfile(id, profile.name, profile.colour, profile.id, offer.session.token, offer.session.account)
        return id
    }

    /** Takes a linked profile off this TV: its local copy goes; the other account is untouched */
    fun removeLinkedProfile(id: String) {
        if (!linked.removeAll { it.id == id }) return
        linkSince.remove(id)
        values.keys.filter { it.substringAfter(':', "") == id }.forEach { values.remove(it); dirty.remove(it) }
        if (viewer == id) viewer = accountProfiles().firstOrNull()?.id ?: "main"
    }

    private fun linkSync(l: LinkedProfile) = Sync(syncServer, http, Session(l.token, l.account))

    /** One round with each linked account: this profile's changes up under its id there, what changed there down */
    private suspend fun syncLinked() {
        for (l in linked.toList()) {
            val mine = dirty.filter { it.substringAfter(':', "") == l.id }.mapNotNull { values[it] }
            val out = mine.map { Entry(it.k.substringBefore(':') + ":" + l.remote, it.t, it.v) }
            val (now, entries) = runCatching { linkSync(l).sync(linkSince[l.id] ?: 0, out) }.getOrNull() ?: continue
            for (c in mine) if (values[c.k] === c) dirty.remove(c.k)
            for (e in entries) {
                if (e.k.substringAfter(':', "") != l.remote) continue
                val key = e.k.substringBefore(':') + ":" + l.id
                val had = values[key]
                values[key] = if (e.k.substringBefore(':') in MERGED && had != null) {
                    Entry(key, maxOf(e.t, had.t), mergeTitles(had.v.obj() ?: JsonObject(emptyMap()), e.v.obj() ?: JsonObject(emptyMap())))
                } else if (had == null || e.t >= had.t) Entry(key, e.t, e.v) else had
            }
            linkSince[l.id] = now
        }
    }

    fun chooseProfile(id: String) { viewer = id; viewerChosen = true }

    // Adding, renaming, recolouring and removing people (Lumen's viewers.add/rename/recolour/remove), synced
    private fun viewersNow(): JsonObject = values["viewers"]?.v?.obj()
        ?: buildJsonObject { putJsonArray("list") { add(buildJsonObject { put("id", "main"); put("name", "Me"); put("colour", "#2f80ff") }) }; put("current", "main") }

    private fun saveViewers(list: List<JsonObject>, removed: List<String>, now: Long) {
        val old = viewersNow()
        put("viewers", buildJsonObject {
            put("list", JsonArray(list))
            put("current", old.str("current") ?: "main")
            put("removed", JsonArray(removed.takeLast(50).map(::JsonPrimitive)))
        }, now)
    }

    private fun viewerList() = viewersNow()["list"].arr().mapNotNull { it.obj() }
    private fun removedViewers() = viewersNow().strings("removed")

    /** A new person ([colour] one of Lumen's, as #rrggbb); their id */
    fun addProfile(name: String, colour: String, now: Long): String {
        val id = "v" + now.toString(36)
        saveViewers(viewerList() + buildJsonObject { put("id", id); put("name", name.trim().take(20)); put("colour", colour) }, removedViewers(), now)
        return id
    }

    fun renameProfile(id: String, name: String, now: Long) {
        if (name.isBlank()) return
        if (isLinked(id)) { for (i in linked.indices) if (linked[i].id == id) linked[i] = linked[i].copy(name = name.trim().take(20)); return }
        saveViewers(viewerList().map { if (it.str("id") == id) JsonObject(it + ("name" to JsonPrimitive(name.trim().take(20)))) else it }, removedViewers(), now)
    }

    fun recolourProfile(id: String, colour: String, now: Long) {
        if (isLinked(id)) { for (i in linked.indices) if (linked[i].id == id) linked[i] = linked[i].copy(colour = colour); return }
        saveViewers(viewerList().map { if (it.str("id") == id) JsonObject(it + ("colour" to JsonPrimitive(colour))) else it }, removedViewers(), now)
    }

    /** Takes a person off (never the last one); kept in "removed" so another device doesn't bring them back */
    fun removeProfile(id: String, now: Long) {
        if (isLinked(id)) { removeLinkedProfile(id); return }
        val list = viewerList()
        if (list.size < 2 || list.none { it.str("id") == id }) return
        saveViewers(list.filter { it.str("id") != id }, removedViewers() + id, now)
        if (viewer == id) viewer = list.first { it.str("id") != id }.str("id") ?: "main"
    }
    private var viewerChosen = false

    // ---- Signing in ----

    @Throws(Exception::class)
    suspend fun createAccount(setup: String, deviceName: String): Session = sync.createAccount(setup, deviceName)
    @Throws(Exception::class)
    suspend fun startSignIn(deviceName: String): PendingSignIn = sync.startSignIn(deviceName)
    /** Signs in with a Stremio session key (see [Sync.signInWithStremio]) */
    @Throws(Exception::class)
    suspend fun signInWithStremio(key: String, deviceName: String): Session = sync.signInWithStremio(key, deviceName)

    /** Stremio's session key for a typed email and password (the TV's keyboard); neither is kept */
    @Throws(Exception::class)
    suspend fun stremioLogin(email: String, password: String): String = sync.stremioLogin(email, password)
    @Throws(Exception::class)
    suspend fun pollSignIn(pending: PendingSignIn): Session? = sync.poll(pending)
    @Throws(Exception::class)
    suspend fun approveSignIn(code: String): String = sync.approve(code)
    /** Once: Lumen's profiles and Stremio's history into Lumos, and the account's stream addons (for the app to keep) */
    @Throws(Exception::class)
    suspend fun importStremio(email: String, password: String): Imported = importStremio(sync.stremioLogin(email, password))

    /** The same, with a Stremio session key already had (Stremio's link code, finished on a phone: the TV's way) */
    @Throws(Exception::class)
    suspend fun importStremio(key: String): Imported {
        val addons = runCatching { sync.stremioStreamAddons(key) }.getOrDefault(emptyList())
        val titles = if (signedIn) sync.importStremio(key).also { syncNow() } else 0
        useStremio(key)
        return Imported(titles, addons, key)
    }

    /**
     * Top Picks for a profile, from the sync server (see [Sync.picks]), and with them newFilms: [title], the films just out to
     * stream in series they've watched ([Sync.sequels]; left out when they couldn't be had: the app keeps the ones it has)
     */
    @Throws(Exception::class)
    suspend fun picks(viewer: String): String = coroutineScope {
        val link = linkedProfile(viewer)
        val films = async {
            var last: JsonObject? = null
            // (a long history takes the server a few asks, the first time)
            withTimeoutOrNull(SEQUELS_MS) {
                for (i in 0 until 6) {
                    last = runCatching { link?.let { linkSync(it).sequels(it.remote) } ?: sync.sequels(viewer) }.getOrNull() ?: break
                    if (last?.bool("partial") != true) break
                }
            }
            last
        }
        val rows = link?.let { linkSync(it).picks(it.remote) } ?: sync.picks(viewer)
        val found = films.await()?.get("films") as? JsonArray ?: return@coroutineScope rows
        val answer = runCatching { json.parseToJsonElement(rows).jsonObject }.getOrNull() ?: return@coroutineScope rows
        JsonObject(answer + ("newFilms" to found)).toString()
    }

    /** AI search for a profile, from the sync server (see [Sync.ask]) */
    @Throws(Exception::class)
    suspend fun ask(viewer: String, prompt: String): String = linkedProfile(viewer)?.let { linkSync(it).ask(it.remote, prompt) } ?: sync.ask(viewer, prompt)

    /** A title's review scores, from the sync server (see [Sync.scores]) */
    @Throws(Exception::class)
    suspend fun scores(id: String, type: String): String = sync.scores(id, type)

    /**
     * Whether a film is out to stream yet (see [Release]): {notOut, notice}, from the sync server's TMDB dates.
     * {notOut: false} when they aren't known (not signed in, not a film, no answer): its streams decide then.
     */
    suspend fun movieRelease(id: String, now: Long): String {
        if (!signedIn || !id.startsWith("tt")) return Release.read(null, now).toString()
        val facts = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(sync.labels(listOf(id), facts = true)) }.getOrNull()
            ?.obj()?.get("facts")?.obj()?.get(id)?.obj()?.takeIf { it.str("kind") == "movie" }
        return Release.read(facts, now).toString()
    }

    /** Sends a problem report (see [Sync.sendLogs]); its reference */
    @Throws(Exception::class)
    suspend fun sendLogs(gz: String, device: String, version: String, note: String?, crash: Boolean): String = sync.sendLogs(gz, device, version, note, crash)

    // ---- Keeping Stremio in step (while Lumen's still used) ----

    private var stremio: StremioBridge? = null
    private var lastPull = 0L

    fun useStremio(authKey: String?) { stremio = authKey?.takeIf { it.isNotBlank() }?.let { StremioBridge(it, http) } }
    val keepsStremio: Boolean get() = stremio != null

    /** Tells Stremio where this title got to (when the player closes); false when it couldn't */
    @Throws(Exception::class)
    suspend fun tellStremio(id: String, type: String, video: String, name: String, poster: String?, position: Double, duration: Double, now: Long): Boolean {
        val bridge = stremio ?: return false
        // (Stremio's library is the main profile's, as in Lumen: the others' watching stays in Lumos)
        if (viewer != "main") return false
        val finished = duration > 0 && position / duration >= FINISHED
        return runCatching { bridge.progress(id, type, name, poster, video, position, duration, now, finished) }.isSuccess
    }

    /** A whole title marked watched, or put in or taken out of My List, told to Stremio (main profile only, as [tellStremio]) */
    @Throws(Exception::class)
    suspend fun tellStremioMark(id: String, type: String, name: String, poster: String?, watched: Boolean?, inList: Boolean?, now: Long): Boolean {
        val bridge = stremio ?: return false
        if (viewer != "main" || !Regex("""^tt\d+$""").matches(id)) return false
        return runCatching {
            watched?.let { bridge.watched(id, type, name, poster, it, now) }
            inList?.let { bridge.library(id, type, name, poster, it, now) }
        }.isSuccess
    }

    /** Continue Watching's Remove, told to Stremio too (main profile only) */
    @Throws(Exception::class)
    suspend fun tellStremioRemoved(id: String, type: String, name: String, poster: String?, now: Long): Boolean {
        val bridge = stremio ?: return false
        if (viewer != "main" || !Regex("""^tt\d+$""").matches(id)) return false
        return runCatching { bridge.rewind(id, type, name, poster, now) }.isSuccess
    }

    /**
     * What was watched in Lumen since: Stremio's history merged into Lumos again, title by title (at most
     * every 10 minutes). False when nothing was asked
     */
    @Throws(Exception::class)
    suspend fun pullFromStremio(now: Long, key: String): Boolean {
        if (!signedIn || stremio == null || now - lastPull < 10 * 60_000) return false
        lastPull = now
        runCatching { sync.importStremio(key) }.getOrElse { return false }
        return syncNow()
    }

    // ---- Progress ----

    /**
     * Part-way through, or a show's next episode not started yet ("Up Next": Lumen and Stremio keep a show that way once an
     * episode's finished, the next one at 0). A place forgotten (Continue Watching's ✕) is the show's own id at 0: left out
     */
    fun continueWatching(): List<Resume> = progress().mapNotNull { (id, v) -> v.obj()?.let(::resume)?.copy(id = id) }
        .filter { (it.position > 0 && it.fraction < FINISHED) || upNext(it) }.sortedByDescending(::latest)

    /**
     * What Continue Watching goes by: when it was last watched, or when its newest episode came out if that's since. A show
     * with an episode out today comes first, on whichever episode they're up to
     */
    private fun latest(r: Resume): Long {
        val now = clock()
        return maxOf(r.at, episodesOut[r.id]?.filter { it <= now }?.maxOrNull() ?: 0L)
    }

    /** When the latest episodes of the shows in Continue Watching came out, or come out (kept between launches) */
    private val episodesOut = mutableMapOf<String, List<Long>>()
    private val episodesAsked = mutableMapOf<String, Long>()

    /** Asks when the shows in Continue Watching have episodes out, all in one request, each at most every three hours. True when that moved any */
    internal suspend fun lookForEpisodesOut(now: Long): Boolean {
        val before = continueWatching().map { it.id }
        val ids = continueWatching().filter { it.type == "series" && it.id.startsWith("tt") }.map { it.id }.filter { now - (episodesAsked[it] ?: 0L) >= 3 * 3_600_000L }
        if (ids.isEmpty()) return false
        val found = engine.latestEpisodes(ids)
        // (nothing came at all: no connection, most likely, so asked again next time)
        if (found.isEmpty()) return false
        ids.forEach { episodesAsked[it] = now }
        found.forEach { (id, dates) -> episodesOut[id] = dates.filter { it < now + 14 * 86_400_000L }.sorted().takeLast(6) }
        return continueWatching().map { it.id } != before
    }

    private fun upNext(r: Resume) = r.type == "series" && r.position <= 0 && r.video.startsWith("${r.id}:") && r.video.count { it == ':' } == 2 &&
        titles("watched:$viewer")[r.video]?.obj()?.bool("on") != true

    /** When this profile's place in [id] was last changed (whatever state it's in), null if it has none */
    fun placeAt(id: String): Long? = progress()[id]?.obj()?.long("at")

    /** Where a show's place is (its video id), whatever state it's in */
    internal fun placeVideo(id: String): String? = progress()[id]?.obj()?.str("video")

    /** A show moved on to [video], not started yet: Continue Watching's "Up Next" */
    internal fun setUpNext(id: String, video: String, name: String, poster: String?, now: Long) {
        val entry = buildJsonObject {
            put("at", now); put("type", "series"); put("video", video); put("name", name); poster?.let { put("poster", it) }
            put("position", 0); put("duration", 0)
        }
        put("progress:$viewer", JsonObject(progress() + (id to entry)), now)
    }

    fun saveProgress(id: String, type: String, video: String, name: String, poster: String?, position: Double, duration: Double, now: Long) {
        val entry = buildJsonObject {
            put("at", now); put("type", type); put("video", video); put("name", name); poster?.let { put("poster", it) }
            put("position", position.toLong()); put("duration", duration.toLong())
        }
        put("progress:$viewer", JsonObject(progress() + (id to entry)), now)
        // (finished: that film, or that episode, is watched; a show isn't watched because one episode is)
        if (duration > 0 && position / duration >= FINISHED) {
            put("watched:$viewer", JsonObject(titles("watched:$viewer") + (video to buildJsonObject { put("at", now); put("on", true) })), now)
        }
    }

    /** Sends what changed here and takes in what changed elsewhere; false when it couldn't reach the server */
    @Throws(Exception::class)
    suspend fun syncNow(): Boolean {
        if (!signedIn) return false
        // (one at a time: two at once each sent the same changes and took in answers out of order)
        return syncLock.withLock { syncOnce() }
    }

    private val syncLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun syncOnce(): Boolean {
        // (a linked profile's keys go to its own account, never this one)
        val changes = dirty.filter { k -> linked.none { it.id == k.substringAfter(':', "") } }.mapNotNull { values[it] }
        val (now, entries) = runCatching { sync.sync(since, changes) }.getOrElse { return false }
        // (only what went is clean: a key changed again while the answer was on its way stays to be sent, or that change
        // was never sent anywhere)
        for (c in changes) if (values[c.k] === c) dirty.remove(c.k)
        for (e in entries) {
            val mine = values[e.k]
            values[e.k] = if (e.k.substringBefore(':') in MERGED && mine != null) {
                Entry(e.k, maxOf(e.t, mine.t), mergeTitles(mine.v.obj() ?: JsonObject(emptyMap()), e.v.obj() ?: JsonObject(emptyMap())))
            } else if (mine == null || e.t >= mine.t) e else mine
        }
        since = now
        syncLinked()
        if (!viewerChosen) profiles().firstOrNull()?.let { if (profiles().none { p -> p.id == viewer }) viewer = it.id }
        return true
    }

    // ---- What Lumen's screens ask about a title ----

    val phone = Phone(this)

    /** Past races to watch (Sports) */
    val replays = Replays(this)

    /** Live TV for the iPhone and iPad (the TV keeps its own LiveTvStore) */
    val phoneLive = PhoneLive(this)

    /** Where this profile left [id] (null: not started, or finished) */
    fun resumeOf(id: String): Resume? = progress()[id]?.obj()?.let(::resume)?.copy(id = id)?.takeIf { it.position > 0 && it.fraction < FINISHED }

    /** This profile's watched titles and episodes */
    fun watchedIds(): Set<String> = titles("watched:$viewer").filterValues { it.obj()?.bool("on") != false }.keys

    /** When each was marked watched */
    internal fun watchedAt(): Map<String, Long> = titles("watched:$viewer").mapNotNull { (id, e) -> e.obj()?.takeIf { it.bool("on") != false }?.let { id to (it.long("at") ?: 0L) } }.toMap()

    internal fun myListEntries(): List<Pair<String, JsonObject>> = titles("myList:$viewer").mapNotNull { (id, e) -> e.obj()?.takeIf { it.bool("on") != false }?.let { id to it } }
        .sortedByDescending { it.second.long("at") ?: 0 }

    fun inMyList(id: String): Boolean = titles("myList:$viewer")[id]?.obj()?.bool("on") == true

    fun setInMyList(id: String, type: String, name: String, poster: String?, on: Boolean, now: Long) {
        val e = buildJsonObject { put("at", now); put("on", on); put("type", type); put("name", name); poster?.let { put("poster", it) } }
        put("myList:$viewer", JsonObject(titles("myList:$viewer") + (id to e)), now)
    }

    fun setWatched(id: String, on: Boolean, now: Long) {
        if (on) {
            put("watched:$viewer", JsonObject(titles("watched:$viewer") + (id to buildJsonObject { put("at", now); put("on", on) })), now)
            progress()[id]?.let { put("progress:$viewer", JsonObject(progress() - id), now) }
            return
        }
        // Unwatched is a clean slate (Harry's call): the mark goes, a show's episode marks go with it, and the place is
        // put back to 0 (kept as a removal, as Continue Watching's ✕ does, so other devices forget it too)
        val off = buildJsonObject { put("at", now); put("on", false) }
        val showOf = showOf(id)
        val episodes = if (showOf == null) titles("watched:$viewer").keys.filter { it.startsWith("$id:") } else emptyList()
        put("watched:$viewer", JsonObject(titles("watched:$viewer") + (listOf(id) + episodes).associateWith { off }), now)
        val show = showOf ?: id
        val place = progress()[show]?.obj()?.let(::resume)
        if (place != null && (show == id || place.video == id)) forget(show, now)
    }


    /** An episode's show ("tt1:2:5" → "tt1", "kitsu:12:3" → "kitsu:12"), null for a film or a whole show */
    internal fun showOf(id: String): String? {
        val parts = id.split(':')
        if (parts.size < 3) return null
        return if (parts[0].startsWith("tt")) parts[0] else parts.take(2).joinToString(":")
    }

    /** Several watched at once (one save, and so one sync, rather than one for each) */
    fun setWatchedAll(ids: Collection<String>, on: Boolean, now: Long) {
        if (ids.isEmpty()) return
        val marks = ids.associateWith { buildJsonObject { put("at", now); put("on", on) } as kotlinx.serialization.json.JsonElement }
        put("watched:$viewer", JsonObject(titles("watched:$viewer") + marks), now)
        if (on) progress().keys.filter { it in ids }.let { gone -> if (gone.isNotEmpty()) put("progress:$viewer", JsonObject(progress() - gone.toSet()), now) }
    }

    /** Continue Watching's ✕: the place is forgotten (kept as a removal, so other devices forget it too) */
    fun forget(id: String, now: Long) {
        if (progress()[id] == null) return
        put("progress:$viewer", JsonObject(progress() + (id to buildJsonObject { put("at", now); put("video", id); put("position", 0); put("duration", 0) })), now)
    }

    /** Just press Play (Lumen's quickPlay setting) and its quality cap (0: any, else 2160/1080/720) */
    var justPressPlay = true
    /** Prefer IMAX: an IMAX version at the same quality wins the pick */
    var preferImax = false
    /** Preferred addon (part of its name): picked from whenever it has a stream that suits; "" none */
    var preferredAddon = ""
    /** If a stream chosen by hand for a title is gone: false, play the next best; true, show the list */
    var fallbackAsk = false
    var qualityCap = 0
    /**
     * Set by an app whose player shows Dolby Vision Profile 5 green and purple (iPhone and iPad): Dolby Vision only streams
     * go to the bottom of the list and aren't picked while there's anything else (one chosen by hand still is)
     */
    var avoidDolbyVisionOnly = false
    /**
     * Set by an app on a device that can't keep much film ahead (a TV box with 2 GB of memory): the most megabits a second
     * it has been seen to play for hours without stopping, however quick the line. Play picks nothing heavier while there's
     * anything else; one chosen by hand still plays. 0: no limit
     */
    var steadyMbps = 0.0
    /** Play picks Dolby Vision over a better source without it, at the same resolution (and [steadyMbps]) */
    var dolbyVisionFirst = false

    /** The stream chosen for each title, to choose again (Remember my stream choice: for each series) */
    private val choices = mutableMapOf<String, String>()
    fun rememberChoice(metaId: String, memory: String) { choices[metaId] = memory }
    fun rememberedChoice(metaId: String): String? = choices[metaId]
    fun forgetChoice(metaId: String) { choices.remove(metaId) }

    /**
     * The version chosen for each title (Extended, Director's Cut, Encore...; "" for the film as released): Play plays that
     * one. Not chosen: as released, where there is one
     */
    private val versions = mutableMapOf<String, String>()
    fun versionFor(metaId: String): String? = versions[metaId]?.ifEmpty { null }
    /** A version was chosen for [metaId] in Versions (as released counts): its streams list keeps to it */
    fun versionChosen(metaId: String): Boolean = metaId in versions
    fun chooseVersion(metaId: String, edition: String?) { versions[metaId] = edition.orEmpty() }

    // ---- Kept between launches ----

    fun state(): String = buildJsonObject {
        put("since", since)
        put("viewer", viewer)
        put("viewerChosen", viewerChosen)
        put("choices", JsonObject(choices.mapValues { JsonPrimitive(it.value) }))
        // (choices kept since 2026-11-17 are ones made by hand; before, every stream played was kept, pinning titles)
        put("choicesByHand", true)
        put("dirty", kotlinx.serialization.json.JsonArray(dirty.map(::JsonPrimitive)))
        put("linked", JsonArray(linked.map { l -> buildJsonObject {
            put("id", l.id); put("name", l.name); l.colour?.let { put("colour", it) }; put("remote", l.remote)
            put("token", l.token); put("account", l.account); put("since", linkSince[l.id] ?: 0)
        } }))
        put("values", JsonObject(values.mapValues { (_, e) -> buildJsonObject { put("t", e.t); put("v", e.v) } }))
        put("networks", speed.state())
        put("episodesOut", JsonObject(episodesOut.mapValues { (_, dates) -> JsonArray(dates.map(::JsonPrimitive)) }))
    }.toString()

    fun restore(saved: String) {
        val o = runCatching { json.parseToJsonElement(saved).jsonObject }.getOrNull() ?: return
        since = o.long("since") ?: 0
        viewer = o.str("viewer") ?: viewer
        viewerChosen = o.bool("viewerChosen") == true
        if (o.bool("choicesByHand") == true) o["choices"].obj()?.forEach { (k, v) -> (v as? JsonPrimitive)?.content?.let { choices[k] = it } }
        dirty += o.strings("dirty")
        (o["linked"] as? JsonArray)?.mapNotNull { it.obj() }?.forEach { l ->
            val id = l.str("id") ?: return@forEach
            linked += LinkedProfile(id, l.str("name") ?: "Viewer", l.str("colour"), l.str("remote") ?: "main", l.str("token") ?: return@forEach, l.str("account") ?: "")
            linkSince[id] = l.long("since") ?: 0
        }
        o["values"].obj()?.forEach { (k, e) -> e.obj()?.let { values[k] = Entry(k, it.long("t") ?: 0, it["v"] ?: kotlinx.serialization.json.JsonNull) } }
        speed.restore(o["networks"].obj())
        o["episodesOut"].obj()?.forEach { (id, dates) -> episodesOut[id] = dates.arr().mapNotNull { (it as? JsonPrimitive)?.content?.toLongOrNull() } }
    }

    // ----

    /** A synced value as JSON text (Lumen's own keys: taste:<viewer>, homeLayout:<viewer>, ratings:<viewer>…), null if none */
    fun value(key: String): String? = values[key]?.v?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.toString()

    /** Sets a synced value (JSON text of an object) */
    fun setValue(key: String, jsonText: String, now: Long) {
        val v = runCatching { json.parseToJsonElement(jsonText).jsonObject }.getOrNull() ?: return
        put(key, v, now)
    }

    // ---- Live TV / IPTV ----

    /** Creates an [lumos.iptv.IptvRepository] sharing the engine's Ktor [HttpClient]. */
    fun newIptvRepository(): lumos.iptv.IptvRepository = lumos.iptv.IptvRepository(http)

    /** Returns the current connection speed estimate in bits per second (0 when unknown). */
    suspend fun estimatedBandwidthBps(): Long = (speed.get() * 1_000_000.0).toLong().coerceAtLeast(0L)

    /** Fetches curated UK EPG guide JSON in `[fromMs, toMs)` from the sync server. */
    @Throws(Exception::class)
    suspend fun ukEpg(fromMs: Long, toMs: Long): String = sync.ukEpg(fromMs, toMs)

    /** Creates a short-lived phone IPTV setup code (`{ code, path, expires }`). */
    @Throws(Exception::class)
    suspend fun startIptvSetup(): JsonObject = sync.startIptvSetup()

    /** Fetches live & upcoming UK/US sports fixtures with D1 UK TV broadcaster cross-matches. */
    @Throws(Exception::class)
    suspend fun sportsFixtures(sport: String? = null, date: String? = null): List<SportsFixture> =
        sync.sportsFixtures(sport, date)

    @Throws(Exception::class)
    suspend fun sportsMatch(league: String, eventId: String): String = sync.sportsMatch(league, eventId)

    @Throws(Exception::class)
    suspend fun f1Standings(series: String = "f1"): String = sync.f1Standings(series)

    @Throws(Exception::class)
    suspend fun f1Weekend(): String = sync.f1Weekend()

    @Throws(Exception::class)
    suspend fun sportsJson(path: String): String = sync.sportsJson(path)

    @Throws(Exception::class)
    suspend fun sportsTable(league: String): String = sync.sportsTable(league)

    @Throws(Exception::class)
    suspend fun sportsArt(teams: List<String>): String = sync.sportsArt(teams)

    /** Searches UK Football and US pro sports team directories on the sync server. */
    @Throws(Exception::class)
    suspend fun searchSportsTeams(query: String): List<SavedSportsTeam> =
        sync.searchSportsTeams(query)

    /** Fetches live, recent past, and upcoming schedules for saved [teams]. */
    @Throws(Exception::class)
    suspend fun savedTeamsSchedule(teams: List<SavedSportsTeam>): List<TeamScheduleGroup> =
        sync.savedTeamsSchedule(teams)

    /** Enriches a TV guide programme with TMDB 16:9 backdrop and description when missing. */
    @Throws(Exception::class)
    suspend fun enrichEpgProgramme(
        title: String,
        channelId: String? = null,
        category: String? = null,
        description: String? = null,
        imdb: Boolean = false,
    ): EpgEnrichment = sync.enrichEpgProgramme(title, channelId, category, description, imdb)

    /** Reports or checks concurrent IPTV viewer presence for [sourceId]; returns null when offline or signed out. */
    suspend fun iptvPresence(action: String, sourceId: String, channelName: String? = null): String? =
        sync.iptvPresence(action, sourceId, channelName)

    /** Returns synced IPTV sources as a JSON array string, accepting array or `{sources:[...]}` storage. */
    fun iptvSourcesJson(): String? = when (val v = values["iptvSources"]?.v) {
        is JsonArray -> v.toString()
        is JsonObject -> (v["sources"] as? JsonArray)?.toString() ?: v.toString()
        else -> null
    }

    /** Stores synced IPTV sources (array or object JSON) and marks `iptvSources` dirty for sync. */
    fun setIptvSourcesJson(jsonText: String, now: Long) {
        val parsed = runCatching { json.parseToJsonElement(jsonText) }.getOrNull() ?: return
        val obj = when (parsed) {
            is JsonArray -> buildJsonObject { put("sources", parsed) }
            is JsonObject -> parsed
            else -> return
        }
        put("iptvSources", obj, now)
    }

    /** Returns the current viewer's synced IPTV preferences JSON, or null if unset. */
    fun iptvPrefsJson(): String? = value("iptvPrefs:$viewer")

    /** Saves the current viewer's IPTV preferences JSON and marks it dirty for sync. */
    fun setIptvPrefsJson(jsonText: String, now: Long) = setValue("iptvPrefs:$viewer", jsonText, now)

    fun syncedAddons(): List<String> = values["addons"]?.v.arr().mapNotNull { el ->
        when (el) {
            is JsonPrimitive -> el.takeIf { it.isString || it.content != "null" }?.content
            is JsonObject -> el.str("url")
            else -> null
        }?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun setSyncedAddons(urls: List<String>, now: Long) {
        val clean = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        put("addons", JsonArray(clean.map(::JsonPrimitive)), now)
    }

    private fun put(k: String, v: kotlinx.serialization.json.JsonElement, now: Long) { values[k] = Entry(k, now, v); dirty += k }
    private fun titles(k: String): Map<String, kotlinx.serialization.json.JsonElement> = values[k]?.v?.obj() ?: emptyMap()
    private fun progress() = titles("progress:$viewer")

    private fun resume(o: JsonObject): Resume? {
        val video = o.str("video") ?: return null
        return Resume(
            id = video.substringBefore(':'),
            type = o.str("type") ?: "movie",
            video = video,
            name = o.str("name") ?: "",
            poster = o.str("poster"),
            position = o.double("position") ?: 0.0,
            duration = o.double("duration") ?: 0.0,
            at = o.long("at") ?: 0,
        )
    }

    companion object {
        const val FINISHED = 0.92
        private const val SEQUELS_MS = 15_000L
        private val MERGED = setOf("progress", "watched", "myList")
    }
}
