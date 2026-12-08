package com.notdxbi.dxbi.tv.phone

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Titles for Rate Movies & Series (iOS QuickRateView, through its DiscoverFeed): Cinemeta's popular films and series
 * taken in turn, a search of both, and a title found by its IMDb id (a rated title that isn't in the library).
 * The TV and the phones share it.
 */
object RateTitles {
    private const val CINEMETA = "https://v3-cinemeta.strem.io"
    private val lists = ConcurrentHashMap<String, Pair<Long, List<Title>>>()
    private val titles = ConcurrentHashMap<String, Title>()

    /** Popular films and series, one of each in turn */
    suspend fun popular(): List<Title> = coroutineScope {
        val m = async { list("$CINEMETA/catalog/movie/top.json", 6 * 3_600_000L) }
        val s = async { list("$CINEMETA/catalog/series/top.json", 6 * 3_600_000L) }
        alternate(m.await(), s.await())
    }

    /** Films and series by name, one of each in turn */
    suspend fun search(query: String): List<Title> = coroutineScope {
        val q = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "%20")
        if (q.isEmpty()) return@coroutineScope emptyList()
        val m = async { list("$CINEMETA/catalog/movie/top/search=$q.json", 600_000L) }
        val s = async { list("$CINEMETA/catalog/series/top/search=$q.json", 600_000L) }
        alternate(m.await(), s.await())
    }

    /**
     * A title by its id: tried as a series, then as a film. (Series first: Cinemeta's film lookup answers a series' id
     * with some other film, Shōgun's with "Who Killed Cock Robin?", while its series lookup finds nothing for a film.)
     */
    suspend fun title(id: String): Title? {
        titles[id]?.let { return it }
        for (type in listOf("series", "movie")) {
            val meta = fetch("$CINEMETA/meta/$type/$id.json")?.let { runCatching { JSONObject(it).optJSONObject("meta") }.getOrNull() } ?: continue
            if (meta.optString("name").isEmpty()) continue
            return Title.from(meta).also { titles[id] = it }
        }
        return null
    }

    /** Many titles by id, six looked up at a time (a long Rated list doesn't wait on one lookup after another); each as it's found */
    suspend fun titles(ids: List<String>, found: (Title) -> Unit) = coroutineScope {
        val gate = kotlinx.coroutines.sync.Semaphore(6)
        ids.forEach { id -> launch { gate.withPermit { title(id) }?.let(found) } }
    }

    private fun alternate(a: List<Title>, b: List<Title>): List<Title> {
        val seen = HashSet<String>()
        val out = ArrayList<Title>()
        for (i in 0 until maxOf(a.size, b.size)) {
            a.getOrNull(i)?.let { if (seen.add(it.id)) out += it }
            b.getOrNull(i)?.let { if (seen.add(it.id)) out += it }
        }
        out.forEach { titles.putIfAbsent(it.id, it) }
        return out
    }

    private suspend fun list(url: String, keep: Long): List<Title> {
        lists[url]?.let { (at, items) -> if (System.currentTimeMillis() - at < keep) return items }
        val items = fetch(url)?.let { body -> runCatching { JSONObject(body).optJSONArray("metas").objects().map(Title::from) }.getOrNull() }
            ?.filter { it.type == "movie" || it.type == "series" } ?: return lists[url]?.second.orEmpty()
        lists[url] = System.currentTimeMillis() to items
        return items
    }

    private suspend fun fetch(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 12_000
            c.readTimeout = 15_000
            try {
                if (c.responseCode !in 200..299) null else c.inputStream.bufferedReader().use { it.readText() }
            } finally { c.disconnect() }
        }.getOrNull()
    }
}
