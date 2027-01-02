package lumos.engine

import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import lumos.iptv.EpgEnrichment
import lumos.iptv.IptvCodec
import lumos.iptv.SavedSportsTeam
import lumos.iptv.SportsFixture
import lumos.iptv.TeamScheduleGroup

/** Something the sync server said no to, in words fit to show */
class SyncError(val status: Int, message: String) : Exception(message)

/** A signed-in device: keep [token] in the Keychain / encrypted storage, never in synced data */
data class Session(val token: String, val account: String, val waiting: Boolean = false)

/** The signed-in account: [owner] has Manage Accounts and the advanced settings; [email] null: no Lumen login of its own yet */
data class AccountInfo(val email: String?, val owner: Boolean, val streams: Boolean, val streamsReady: Boolean)

/**
 * One account on Manage Accounts; [shared]: they have the owner's own streams; [status]: "waiting", "ok" or "blocked";
 * [email]: their Lumen login's, else their Stremio account's, null when the server hasn't heard it yet; [login]: they have
 * a Lumen password (one that can be reset)
 */
data class ManagedAccount(
    val account: String, val email: String?, val name: String, val status: String,
    val seen: Long, val owner: Boolean, val shared: Boolean, val login: Boolean,
) {
    /** Whose it is: their email, never one of their devices */
    val title: String get() = email ?: name.ifBlank { null } ?: "Email not known yet"

    /** Their name, and when they last used Lumen */
    fun note(now: Long): String = listOfNotNull(name.ifBlank { null }?.takeIf { it != title }, lastUsed(now)).joinToString(" · ")

    private fun lastUsed(now: Long): String? {
        if (seen <= 0 || status == "waiting") return null
        return when (val days = (now - seen) / 86_400_000) {
            in Long.MIN_VALUE..0 -> "Used in the last day"
            1L -> "Used yesterday"
            else -> "Used $days days ago"
        }
    }
}

/** The AIOStreams configuration everyone's streams are copied from (its password never comes back) */
data class StreamsTemplate(val set: Boolean, val url: String, val uuid: String)

/** A device waiting to be let in: show [code] on screen, and [Sync.poll] with [poll] until it's approved */
data class PendingSignIn(val code: String, val poll: String, val expires: Long)

/** A page to open on a phone, its code, and when it runs out */
data class WebCode(val code: String, val url: String, val expires: Long)

data class Device(val id: String, val name: String, val seen: Long, val current: Boolean)

/** One synced value: [t] is when this device changed it */
data class Entry(val k: String, val t: Long, val v: JsonElement)

/**
 * Lumos's own sync server (sync/worker.js): accounts, signing in a TV with a code, and keeping
 * profiles, resume points, watched and My List the same everywhere.
 */
class Sync(private val server: String, private val http: HttpClient, var session: Session? = null) {

    /** The first device: makes the account (needs the server's setup phrase) */
    @Throws(Exception::class)
    suspend fun createAccount(setup: String, deviceName: String): Session =
        call("/account", buildJsonObject { put("setup", setup); put("name", deviceName) }).let(::session).also { session = it }

    // ---- Lumen's own accounts (sync/accounts.js) ----

    /** Asks for an account: the session does nothing until the owner lets it in ([Session.waiting]). Not kept as [session] */
    @Throws(Exception::class)
    suspend fun askForAccount(name: String, email: String, password: String, deviceName: String): Session =
        call("/account/create", buildJsonObject { put("name", name); put("email", email); put("password", password); put("device", deviceName) }).let(::session)

    /** Lumen's email and password (the first people's Stremio ones open their own account too). May be [Session.waiting] */
    @Throws(Exception::class)
    suspend fun signIn(email: String, password: String, deviceName: String): Session =
        call("/account/signin", buildJsonObject { put("email", email); put("password", password); put("device", deviceName) }).let(::session)

    /** Whether a waiting account is in yet: "waiting", "ok", "blocked", or "gone" (declined) */
    @Throws(Exception::class)
    suspend fun statusOf(waiting: Session): String = try {
        Sync(server, http, waiting).call("/account/me", JsonObject(emptyMap()), signed = true).str("status") ?: "waiting"
    } catch (e: SyncError) {
        if (e.status == 401) "gone" else throw e
    }

    @Throws(Exception::class)
    suspend fun me(): AccountInfo = call("/account/me", JsonObject(emptyMap()), signed = true).let {
        AccountInfo(it.str("email"), it.bool("owner") == true, it.bool("streams") == true, it.bool("streamsReady") == true)
    }

    @Throws(Exception::class)
    suspend fun changePassword(old: String, new: String) { call("/account/password", buildJsonObject { put("old", old); put("new", new) }, signed = true) }

    /** A Lumen login for an account from Stremio that has none */
    @Throws(Exception::class)
    suspend fun setLogin(email: String, password: String) { call("/account/password", buildJsonObject { put("email", email); put("new", password) }, signed = true) }

    /** Streams from a TorBox key alone: the server puts the addon in the account's addons (sync next to get it) */
    @Throws(Exception::class)
    suspend fun setUpStreams(torBoxKey: String) { call("/streams/setup", buildJsonObject { put("key", torBoxKey) }, signed = true) }

    /** The same with the key typed on a phone: the page to show as a QR code, and its code */
    @Throws(Exception::class)
    suspend fun startStreamsSetup(): WebCode = call("/streams/start", JsonObject(emptyMap()), signed = true).let {
        WebCode(it.str("code")!!, server.trimEnd('/') + it.str("path")!!, it.long("expires") ?: 0)
    }

    /** Whether the page for [code] has been used (true too if it ran out and was cleared: get a new one after [WebCode.expires]) */
    @Throws(Exception::class)
    suspend fun streamsSetupDone(code: String): Boolean = call("/streams/done", buildJsonObject { put("code", code) }, signed = true).bool("done") == true

    /** The page that signs in the device showing [code] */
    fun signInPage(code: String): String = server.trimEnd('/') + "/signin?code=" + code

    @Throws(Exception::class)
    suspend fun accounts(): List<ManagedAccount> = call("/admin/accounts", JsonObject(emptyMap()), signed = true)["accounts"].arr().mapNotNull { it.obj() }.map { a ->
        ManagedAccount(a.str("account") ?: "", a.str("email"), a.str("name") ?: "", a.str("status") ?: "ok", a.long("seen") ?: 0, a.bool("owner") == true, a.bool("shared") == true, a.bool("login") ?: (a.str("email") != null))
    }

    /** [status]: "ok" (approve, or turn back on), "blocked", or "declined" (a new request only) */
    @Throws(Exception::class)
    suspend fun setAccount(account: String, status: String) { call("/admin/accounts/set", buildJsonObject { put("account", account); put("status", status) }, signed = true) }

    /** A new password for someone who forgot theirs, to tell them */
    @Throws(Exception::class)
    suspend fun resetPassword(account: String): String = call("/admin/accounts/reset", buildJsonObject { put("account", account) }, signed = true).str("password") ?: ""

    /** The owner's own AIOStreams link put in their addons, or taken out again */
    @Throws(Exception::class)
    suspend fun shareStreams(account: String, on: Boolean) { call("/admin/accounts/share", buildJsonObject { put("account", account); put("on", on) }, signed = true) }

    @Throws(Exception::class)
    suspend fun streamsTemplate(): StreamsTemplate = template(call("/admin/streams", JsonObject(emptyMap()), signed = true))

    /** Checked by the server before it's kept; an empty [password] or [accessKey] leaves the one it has */
    @Throws(Exception::class)
    suspend fun setStreamsTemplate(url: String, uuid: String, password: String, accessKey: String): StreamsTemplate =
        template(call("/admin/streams", buildJsonObject { put("url", url); put("uuid", uuid); put("password", password); put("accessKey", accessKey) }, signed = true))

    private fun template(o: JsonObject) = StreamsTemplate(o.bool("set") == true, o.str("url") ?: "", o.str("uuid") ?: "")

    /** A new device asks to be let in */
    @Throws(Exception::class)
    suspend fun startSignIn(deviceName: String): PendingSignIn {
        val o = call("/link/start", buildJsonObject { put("name", deviceName) })
        return PendingSignIn(o.str("code")!!, o.str("poll")!!, o.long("expires") ?: 0)
    }

    /** Null while it's waiting for approval; throws (410) once the code has run out */
    @Throws(Exception::class)
    suspend fun poll(pending: PendingSignIn): Session? {
        val o = call("/link/poll", buildJsonObject { put("poll", pending.poll) })
        if (o.bool("waiting") == true) return null
        // (an account still waiting to be approved isn't signed in yet)
        return session(o).also { if (!it.waiting) session = it }
    }

    /**
     * Sign in with Stremio: the Lumos account of the Stremio account [stremioAuthKey] belongs to (made for it, with its
     * Lumen profiles and history, when it used Lumen and has none yet). 403 when it never used Lumen
     */
    @Throws(Exception::class)
    suspend fun signInWithStremio(stremioAuthKey: String, deviceName: String): Session =
        call("/signin/stremio", buildJsonObject { put("authKey", stremioAuthKey); put("name", deviceName) }).let(::session).also { session = it }

    /** On a signed-in device: let the device showing [code] in. Answers that device's name */
    @Throws(Exception::class)
    suspend fun approve(code: String): String = call("/link/approve", buildJsonObject { put("code", code) }, signed = true).str("name") ?: "Device"

    @Throws(Exception::class)
    suspend fun devices(): List<Device> = call("/devices", JsonObject(emptyMap()), signed = true)["devices"].arr().mapNotNull { it.obj() }.map {
        Device(it.str("id") ?: "", it.str("name") ?: "Device", it.long("seen") ?: 0, it.bool("current") == true)
    }

    @Throws(Exception::class)
    suspend fun signOut(device: Device) { call("/devices/remove", buildJsonObject { put("id", device.id) }, signed = true) }

    /**
     * Sends what changed here since the last sync and gets back what changed elsewhere since [since]
     * (the `now` of the last answer). Resume points, watched and My List come back merged, title by title.
     */
    @Throws(Exception::class)
    suspend fun sync(since: Long, changes: List<Entry>): Pair<Long, List<Entry>> {
        val o = call("/sync", buildJsonObject {
            put("since", since)
            put("entries", buildJsonArray { changes.forEach { e -> add(buildJsonObject { put("k", e.k); put("t", e.t); put("v", e.v) }) } })
        }, signed = true)
        val entries = o["entries"].arr().mapNotNull { it.obj() }.mapNotNull { e ->
            Entry(e.str("k") ?: return@mapNotNull null, e.long("t") ?: 0, e["v"] ?: JsonNull)
        }
        return (o.long("now") ?: 0) to entries
    }

    /**
     * Lumos's own Home lists (sync/lists.js: Top 10 Today, New to Stream, Popular on each service, IMDb's Top 250…),
     * made on the server every 15 minutes: [{id, name, numbered, service, future, at, items: [title]}]
     */
    @Throws(Exception::class)
    suspend fun lists(): List<JsonObject> = call("/lists", JsonObject(emptyMap()), signed = true)["lists"].arr().mapNotNull { it.obj() }

    /**
     * Checked TMDB pictures by IMDb id (sync/art.js): {art: {tt: {poster, background, logo} | null}, pending: [tt]}.
     * null: none checked (keep the addon's); [pending]: not looked up yet, ask again.
     */
    @Throws(Exception::class)
    suspend fun art(ids: List<String>): String = call("/art", buildJsonObject { put("ids", buildJsonArray { ids.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }) }, signed = true).toString()

    /** A title's review scores (sync/scores.js, from MDBList): {scores: [{source, name, value, votes, url}], scoresFrom} */
    @Throws(Exception::class)
    suspend fun scores(id: String, type: String): String = call("/scores", buildJsonObject { put("id", id); put("type", type) }, signed = true).toString()

    /** Cards' labels (sync/labels.js): {labels: {tt: "In Cinemas" | null}, pending: [tt]} */
    @Throws(Exception::class)
    suspend fun labels(ids: List<String>, facts: Boolean = false): String = call("/labels", buildJsonObject {
        put("ids", buildJsonArray { ids.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }); if (facts) put("facts", true)
    }, signed = true).toString()

    /** A title's pictures said to be wrong: never used for it again; answers the next best, as [art] does */
    @Throws(Exception::class)
    suspend fun wrongArt(id: String): String = call("/art/wrong", buildJsonObject { put("id", id) }, signed = true).toString()

    /**
     * A problem report: [gz] is the device's recent log, gzipped then base64 (secrets already taken out). Answers the short
     * reference to tell Harry
     */
    @Throws(Exception::class)
    suspend fun sendLogs(gz: String, device: String, version: String, note: String?, crash: Boolean): String =
        call("/logs", buildJsonObject {
            put("gz", gz); put("device", device); put("version", version); note?.let { put("note", it) }; put("crash", crash)
        }, signed = true).str("id") ?: throw SyncError(500, "No reference came back")

    /**
     * Top Picks and Because you watched for a profile (sync/picks.js), as JSON text: {rows: [{name, items}], partial?}.
     * partial: the server ran out of lookups before the end; ask again for the rest
     */
    @Throws(Exception::class)
    suspend fun picks(viewer: String): String = call("/picks", buildJsonObject { put("viewer", viewer) }, signed = true).toString()

    /** New films in series this profile has watched (sync/sequels.js): {films: [title], partial?}. partial: ask again for the rest */
    internal suspend fun sequels(viewer: String): JsonObject = call("/sequels", buildJsonObject { put("viewer", viewer) }, signed = true)

    /** AI search for a profile (sync/picks.js): {titles: [{id, type, name, poster}]} */
    @Throws(Exception::class)
    suspend fun ask(viewer: String, prompt: String): String = call("/ask", buildJsonObject { put("viewer", viewer); put("prompt", prompt) }, signed = true).toString()

    /** Once: Lumen's profiles and Stremio's watch history, from a Stremio session key */
    @Throws(Exception::class)
    suspend fun importStremio(stremioAuthKey: String): Int =
        call("/import/stremio", buildJsonObject { put("authKey", stremioAuthKey) }, signed = true).int("titles") ?: 0

    /** Stremio's session key for an email and password (for [importStremio]; neither is kept) */
    @Throws(Exception::class)
    suspend fun stremioLogin(email: String, password: String): String {
        val r = http.post("https://api.strem.io/api/login") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("type", "Login"); put("email", email); put("password", password); put("facebook", false) }.toString())
        }
        val o = runCatching { json.parseToJsonElement(r.bodyAsText()).obj() }.getOrNull()
        return o?.get("result").obj()?.str("authKey")
            ?: throw SyncError(401, o?.get("error").obj()?.str("message") ?: "Stremio didn't accept that email and password.")
    }

    /** The stream addons on a Stremio account (their manifest links), for Lumos to use the same ones */
    @Throws(Exception::class)
    suspend fun stremioStreamAddons(authKey: String): List<String> {
        val r = http.post("https://api.strem.io/api/addonCollectionGet") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("type", "AddonCollectionGet"); put("authKey", authKey); put("update", true) }.toString())
        }
        val addons = runCatching { json.parseToJsonElement(r.bodyAsText()).obj() }.getOrNull()?.get("result").obj()?.get("addons").arr()
        return addons.mapNotNull { it.obj() }.filter { a ->
            a["manifest"].obj()?.get("resources").arr().any { res ->
                (res as? kotlinx.serialization.json.JsonPrimitive)?.content == "stream" || res.obj()?.str("name") == "stream"
            }
        }.mapNotNull { it.str("transportUrl") }.filter { it.startsWith("https://") }
    }

    /** Fetches UK TV guide listings within `[fromMs, toMs)` from the sync server as JSON text. */
    @Throws(Exception::class)
    suspend fun ukEpg(fromMs: Long, toMs: Long): String =
        call("/epg/uk", buildJsonObject { put("fromMs", fromMs); put("toMs", toMs) }, signed = true).toString()

    /** Starts a phone IPTV pairing session and returns `{ code, path, expires }`. */
    @Throws(Exception::class)
    suspend fun startIptvSetup(): JsonObject =
        call("/iptv/setup/start", JsonObject(emptyMap()), signed = true)

    /** Fetches live & upcoming UK/US sports fixtures with D1 UK TV broadcaster cross-matches. */
    @Throws(Exception::class)
    suspend fun sportsFixtures(sport: String? = null, date: String? = null): List<SportsFixture> {
        val body = buildJsonObject {
            sport?.takeIf { it.isNotBlank() }?.let { put("sport", it) }
            date?.takeIf { it.isNotBlank() }?.let { put("date", it) }
        }
        return IptvCodec.decodeSportsFixtures(call("/iptv/sports/fixtures", body, signed = true).toString())
    }

    /** One match's score, stats, goals and cards, and line-ups (ESPN), as JSON: `{"match": {...}}` */
    @Throws(Exception::class)
    suspend fun sportsMatch(league: String, eventId: String): String =
        call("/iptv/sports/match", buildJsonObject { put("league", league); put("eventId", eventId) }, signed = true).toString()

    /** Formula 1's drivers' and constructors' standings (ESPN), as JSON */
    @Throws(Exception::class)
    suspend fun f1Standings(series: String = "f1"): String = call("/iptv/sports/f1/standings", buildJsonObject { put("series", series) }, signed = true).toString()

    /** One of the sports pages' data from the Worker (/iptv/sports/ufc, /tennis, /golf), as JSON */
    @Throws(Exception::class)
    suspend fun sportsJson(path: String): String {
        require(path.startsWith("/iptv/sports/"))
        return call(path, buildJsonObject { }, signed = true).toString()
    }

    /** Formula 1's next race weekend: sessions, circuit (with its drawn outline), last year's winner, artwork; as JSON */
    @Throws(Exception::class)
    suspend fun f1Weekend(): String = call("/iptv/sports/f1/weekend", buildJsonObject { }, signed = true).toString()

    /** A football league's table (ESPN), as JSON: `{league, leagueName, rows: [...]}` */
    @Throws(Exception::class)
    suspend fun sportsTable(league: String): String = call("/iptv/sports/table", buildJsonObject { put("league", league) }, signed = true).toString()

    /** Billboard pictures for teams (TheSportsDB fan art and badges), as JSON: `{teams: {name: {fanart, badge, banner}}}` */
    @Throws(Exception::class)
    suspend fun sportsArt(teams: List<String>): String =
        call("/iptv/sports/art", buildJsonObject { put("teams", kotlinx.serialization.json.JsonArray(teams.map { kotlinx.serialization.json.JsonPrimitive(it) })) }, signed = true).toString()

    /** Searches UK Football and US pro sports team directories on the sync server. */
    @Throws(Exception::class)
    suspend fun searchSportsTeams(query: String): List<SavedSportsTeam> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val res = call("/iptv/sports/teams/search", buildJsonObject { put("query", q) }, signed = true)
        return IptvCodec.decodeSportsTeams(res.toString())
    }

    /** Fetches live, recent past, and upcoming schedules for saved [teams]. */
    @Throws(Exception::class)
    suspend fun savedTeamsSchedule(teams: List<SavedSportsTeam>): List<TeamScheduleGroup> {
        if (teams.isEmpty()) return emptyList()
        val body = buildJsonObject {
            put("teams", json.encodeToJsonElement(teams))
        }
        val res = call("/iptv/sports/teams/schedule", body, signed = true)
        return IptvCodec.decodeTeamSchedules(res.toString())
    }

    /** Enriches a TV guide programme with TMDB 16:9 backdrop and description when missing. */
    @Throws(Exception::class)
    suspend fun enrichEpgProgramme(
        title: String,
        channelId: String? = null,
        category: String? = null,
        description: String? = null,
        imdb: Boolean = false,
    ): EpgEnrichment {
        val clean = title.trim()
        if (clean.isEmpty()) return EpgEnrichment()
        val body = buildJsonObject {
            put("title", clean)
            channelId?.takeIf { it.isNotBlank() }?.let { put("channelId", it) }
            category?.takeIf { it.isNotBlank() }?.let { put("category", it) }
            description?.takeIf { it.isNotBlank() }?.let { put("description", it.take(400)) }
            if (imdb) put("imdb", true)
        }
        return IptvCodec.decodeEpgEnrichment(call("/epg/enrich", body, signed = true).toString())
    }

    /** Reports or checks concurrent IPTV viewer presence on `/iptv/presence`; returns null on error or offline. */
    suspend fun iptvPresence(action: String, sourceId: String, channelName: String? = null): String? {
        val cleanAction = action.trim()
        val cleanSourceId = sourceId.trim()
        if (cleanAction.isEmpty() || cleanSourceId.isEmpty()) return null
        val body = buildJsonObject {
            put("action", cleanAction)
            put("sourceId", cleanSourceId)
            channelName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("channelName", it) }
        }
        return runCatching { call("/iptv/presence", body, signed = true).toString() }.getOrNull()
    }

    private fun session(o: JsonObject) = Session(o.str("token") ?: throw SyncError(500, "No sign-in came back"), o.str("account") ?: "", o.str("status") == "waiting")

    private suspend fun call(path: String, body: JsonObject, signed: Boolean = false): JsonObject {
        val r = http.post(server.trimEnd('/') + path) {
            contentType(ContentType.Application.Json)
            if (signed) bearerAuth(session?.token ?: throw SyncError(401, "Sign in to Lumen."))
            setBody(body.toString())
        }
        val o = runCatching { json.parseToJsonElement(r.bodyAsText()).obj() }.getOrNull()
        if (r.status.value !in 200..299 || o == null) throw SyncError(r.status.value, o?.str("error") ?: "The sync server didn't answer (${r.status.value}).")
        return o
    }
}

/**
 * The per-title merge the server does, for applying an answer locally: the most recent `at` of each
 * title wins
 */
fun mergeTitles(mine: JsonObject, theirs: JsonObject): JsonObject {
    val out = mine.toMutableMap()
    for ((id, e) in theirs) {
        val old = out[id]?.obj()?.long("at") ?: Long.MIN_VALUE
        if ((e.obj()?.long("at") ?: 0) >= old) out[id] = e
    }
    return JsonObject(out)
}
