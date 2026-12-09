package lumos.iptv

import kotlin.random.Random

/**
 * Adding an IPTV provider on a phone (Android and iPhone/iPad): the form's fields, filled from the login message a
 * provider sends when it's pasted in, and checked as the sync server's setup page checks them (sync/iptv-setup.js), so a
 * provider added on a phone is the same as one added from the TV's QR code. Providers are the account's, synced as
 * `iptvSources`: every device signed in to it gets them.
 *
 * Fields: type (xtream, m3u or stalker), name, server, username, password, playlist, guide, portal, mac, connections.
 */
object ProviderForm {
    val TYPES = listOf("xtream", "m3u", "stalker")

    /** The fields a pasted login message gives (only those it has) */
    fun read(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val urls = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE).findAll(text).map { it.value.trimEnd('.', ',', ')') }.toList()
        val getPhp = urls.firstOrNull { it.contains("get.php?", true) && it.contains("username=", true) }
        val mac = Regex("""\b([0-9A-F]{2}(?::[0-9A-F]{2}){5})\b""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1).orEmpty()
        var user = pick(text, "user(?:name)?|login|user id")
        var pass = pick(text, "pass(?:word)?|pwd")
        var server = pick(text, "server(?: url)?|host|url|dns|portal(?: url)?|xtream(?: url)?|domain")
        if (server.isNotEmpty() && !server.startsWith("http", true)) server = if (Regex("""^[\w.-]+(:\d+)?$""").matches(server)) "http://$server" else ""
        if (server.isEmpty()) server = urls.firstOrNull { !Regex("""\.(m3u8?|xml|gz)(\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(it) }.orEmpty()
        if (getPhp != null) {
            val query = getPhp.substringAfter('?').split('&').associate { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
            user = user.ifEmpty { query["username"].orEmpty() }
            pass = pass.ifEmpty { query["password"].orEmpty() }
            server = origin(getPhp) ?: server
        }
        pick(text, "max(?:imum)? connections?|connections?|screens?").takeIf { Regex("""^\d{1,2}$""").matches(it) }?.let { out["connections"] = it }
        when {
            mac.isNotEmpty() && server.isNotEmpty() -> { out["type"] = "stalker"; out["portal"] = server; out["mac"] = mac.uppercase() }
            user.isNotEmpty() && pass.isNotEmpty() && server.isNotEmpty() -> {
                out["type"] = "xtream"; out["server"] = server.trimEnd('/'); out["username"] = user; out["password"] = pass
            }
            else -> urls.firstOrNull { Regex("""\.m3u8?(\?|$)|m3u|playlist""", RegexOption.IGNORE_CASE).containsMatchIn(it) }?.let {
                out["type"] = "m3u"; out["playlist"] = it
            }
        }
        urls.firstOrNull { Regex("""\.xml(\.gz)?(\?|$)|epg""", RegexOption.IGNORE_CASE).containsMatchIn(it) }?.let { out["guide"] = it }
        return out
    }

    /** Whether the form has what its type needs (the Add button is on only then) */
    fun ready(f: Map<String, String>): Boolean = when (f["type"]) {
        "xtream" -> !f["server"].isNullOrBlank() && !f["username"].isNullOrBlank() && !f["password"].isNullOrBlank()
        "m3u" -> !f["playlist"].isNullOrBlank()
        "stalker" -> !f["portal"].isNullOrBlank() && !f["mac"].isNullOrBlank()
        else -> false
    }

    /** The form as a provider ([id]: a new one's, or the one it replaces), or what's wrong with it */
    fun build(f: Map<String, String>, id: String = newId()): Result {
        fun t(k: String) = f[k]?.trim().orEmpty()
        val name = t("name").take(80)
        val conns = (t("connections").toIntOrNull() ?: 1).coerceIn(1, 20)
        return when (f["type"]) {
            "xtream" -> {
                val server = url(t("server"))?.trimEnd('/') ?: return Result.Problem("The server has to be a link starting http:// or https://.")
                val user = t("username").take(200)
                val pass = f["password"].orEmpty().trim().take(200)
                if (user.isEmpty() || pass.isEmpty()) return Result.Problem("Fill in the username and password.")
                Result.Made(IptvSource.Xtream(id = id, name = name.ifEmpty { host(server) ?: "Xtream" }, maxConnections = conns, serverUrl = server, username = user, password = pass))
            }
            "m3u" -> {
                val list = url(t("playlist")) ?: return Result.Problem("The playlist has to be a link starting http:// or https://.")
                val guide = t("guide").takeIf { it.isNotEmpty() }?.let { url(it) ?: return Result.Problem("The guide has to be a link starting http:// or https://.") }
                Result.Made(IptvSource.M3u(id = id, name = name.ifEmpty { host(list) ?: "Playlist" }, maxConnections = conns, epgUrl = guide, url = list))
            }
            "stalker" -> {
                val portal = url(t("portal"))?.trimEnd('/') ?: return Result.Problem("The portal has to be a link starting http:// or https://.")
                val mac = mac(t("mac")) ?: return Result.Problem("The MAC address should look like 00:1A:79:12:34:56.")
                Result.Made(IptvSource.Stalker(id = id, name = name.ifEmpty { host(portal) ?: "Portal" }, maxConnections = conns, portalUrl = portal, macAddress = mac))
            }
            else -> Result.Problem("Choose Xtream, M3U or Stalker.")
        }
    }

    sealed interface Result {
        data class Made(val source: IptvSource) : Result
        data class Problem(val message: String) : Result
    }

    /** The same provider login (as the sync server tells them apart): adding it again replaces it, rather than a second */
    fun same(a: IptvSource, b: IptvSource): Boolean = identity(a) == identity(b)

    private fun identity(s: IptvSource) = when (s) {
        is IptvSource.Xtream -> "xtream|${s.serverUrl.lowercase()}|${s.username}"
        is IptvSource.M3u -> "m3u|${s.url}"
        is IptvSource.Stalker -> "stalker|${s.portalUrl.lowercase()}|${s.macAddress.uppercase()}"
    }

    /** What a list shows under a provider's name: its kind and where (never its password) */
    fun describe(s: IptvSource): String = when (s) {
        is IptvSource.Xtream -> listOfNotNull("Xtream", host(s.serverUrl), s.username).joinToString(" · ")
        is IptvSource.M3u -> listOfNotNull("M3U", s.url?.let(::host)).joinToString(" · ")
        is IptvSource.Stalker -> listOfNotNull("Stalker", host(s.portalUrl), s.macAddress).joinToString(" · ")
    }

    fun type(s: IptvSource) = when (s) { is IptvSource.Xtream -> "xtream"; is IptvSource.M3u -> "m3u"; is IptvSource.Stalker -> "stalker" }

    fun withEnabled(s: IptvSource, on: Boolean): IptvSource = when (s) {
        is IptvSource.Xtream -> s.copy(enabled = on)
        is IptvSource.M3u -> s.copy(enabled = on)
        is IptvSource.Stalker -> s.copy(enabled = on)
    }

    /** As the sync server makes them: iptv_ and 16 hex */
    fun newId(): String = "iptv_" + (1..8).joinToString("") { Random.nextInt(256).toString(16).padStart(2, '0') }

    private fun pick(text: String, keys: String): String =
        Regex("""(?:^|\n|\s)(?:$keys)\s*[:=\-–]\s*(\S+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.trim().orEmpty()

    private fun url(raw: String): String? {
        val s = raw.trim()
        if (s.length > 2000 || !Regex("""^https?://[^\s/?#]+.*$""", RegexOption.IGNORE_CASE).matches(s)) return null
        return s
    }

    private fun origin(u: String): String? = Regex("""^(https?://[^/?#]+)""", RegexOption.IGNORE_CASE).find(u)?.groupValues?.get(1)

    private fun host(u: String): String? = Regex("""^https?://(?:[^@/]*@)?([^:/?#]+)""", RegexOption.IGNORE_CASE).find(u)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() }

    private fun mac(raw: String): String? {
        val hex = raw.replace(Regex("""[:\-\s]"""), "").uppercase()
        if (!Regex("""^[0-9A-F]{12}$""").matches(hex)) return null
        return hex.chunked(2).joinToString(":")
    }
}
