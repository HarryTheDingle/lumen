package com.notdxbi.dxbi.tv.phone

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Apple TV's Genius Browse, for the TV and the phones (iOS: GeniusBrowseView.swift): the moods Home offers, and each
 * mood's titles. A mood is a Cinemeta genre's popular and best-rated titles that are also of one of its other genres
 * (no TMDB key needed). [top] and [bottom] are its colours, 0xRRGGBB.
 */
data class Mood(val name: String, val genre: String, val with: Set<String>, val top: Long, val bottom: Long, val shows: Boolean = true, val films: Boolean = true)

object Genius {
    val moods = listOf(
        Mood("Secrets, Lies & Spies", "Thriller", setOf("Action", "Crime", "Mystery"), 0x8E2DE2, 0x3A1C71),
        Mood("Mind-Bending Mysteries", "Mystery", setOf("Sci-Fi", "Thriller", "Fantasy"), 0x4A3AFF, 0x1B1464),
        Mood("Charming Romcoms", "Romance", setOf("Comedy"), 0x13C2B3, 0x0B5E6B),
        Mood("Good for a Night In", "Comedy", setOf("Drama", "Romance"), 0x2BD96B, 0x0B6B3A),
        Mood("Gripping Crime", "Crime", setOf("Thriller", "Action"), 0x3A6BFF, 0x0F1F66),
        Mood("Epic Adventures", "Adventure", setOf("Fantasy", "Action"), 0x1FA2FF, 0x0B3B66),
        Mood("Into the Future", "Sci-Fi", setOf("Drama", "Action", "Thriller"), 0x6A5CFF, 0x16124A),
        Mood("Things That Go Bump", "Horror", setOf("Mystery", "Thriller", "Fantasy"), 0xE2335E, 0x4A0F24),
        Mood("Family Movie Night", "Family", setOf("Comedy", "Adventure", "Animation"), 0xFFA62B, 0x8A3B0B, shows = false),
        Mood("True Stories", "Biography", setOf("Drama", "History", "Sport"), 0xB8A15A, 0x3D3415),
        Mood("Laugh-Out-Loud Shows", "Comedy", emptySet(), 0xFFD43B, 0x8A6A0B, films = false),
        Mood("War & Heroes", "War", setOf("Drama", "History", "Action"), 0x7A8B5A, 0x232B14),
    )

    /** The page's first choice: 0 both, 1 TV Shows, 2 Movies */
    val kinds = listOf("TV Shows & Movies", "TV Shows", "Movies")

    /** The genres the second choice offers (Cinemeta's own names) */
    val genres = listOf("Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama", "Family", "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Thriller", "War")

    fun mood(name: String) = moods.firstOrNull { it.name == name }

    /** Shows and films taken in turn, as Apple TV's rows mix them */
    private fun weave(lists: List<List<Title>>): List<Title> {
        val out = ArrayList<Title>()
        for (i in 0 until (lists.maxOfOrNull { it.size } ?: 0)) lists.forEach { l -> l.getOrNull(i)?.let(out::add) }
        return out.distinctBy { it.id }
    }

    /**
     * A mood's titles, up to 30: its genre's popular and best rated ([catalog]: a type's popular and best-rated titles of
     * a genre), shows and films in turn, those also of one of its other genres. A chosen [genre] keeps those of it, and
     * when that leaves few, the genre's own catalogs make it up.
     */
    suspend fun titles(mood: Mood, kind: Int, genre: String?, catalog: suspend (type: String, genre: String) -> List<Title>): List<Title> = coroutineScope {
        // (a kind chosen on the page wins over what the mood usually is)
        val types = when (kind) {
            1 -> listOf("series")
            2 -> listOf("movie")
            else -> listOfNotNull("series".takeIf { mood.shows }, "movie".takeIf { mood.films })
        }
        val lists = types.map { type ->
            async { runCatching { catalog(type, mood.genre) }.getOrDefault(emptyList()).distinctBy { it.id }.filter { t -> mood.with.isEmpty() || t.genres.any { it in mood.with } } }
        }.awaitAll()
        val base = weave(lists).take(30)
        if (genre == null) return@coroutineScope base
        val hit = base.filter { genre in it.genres }
        if (hit.size >= 12) return@coroutineScope hit
        val all = when (kind) { 1 -> listOf("series"); 2 -> listOf("movie"); else -> listOf("series", "movie") }
        val own = all.map { type -> async { runCatching { catalog(type, genre) }.getOrDefault(emptyList()).distinctBy { it.id } } }.awaitAll()
        (hit + weave(own)).distinctBy { it.id }.take(30)
    }
}
