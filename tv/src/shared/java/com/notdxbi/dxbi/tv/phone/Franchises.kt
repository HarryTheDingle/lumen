package com.notdxbi.dxbi.tv.phone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Discover's Franchises, for the TV and the phones (iOS: Franchises.swift). The app carries a list of its own
 * (assets/franchises.json, the iOS app's list: every title in it was found at Cinemeta under its name and year).
 * The franchises this profile has started or saved come first, and a started one's next film goes in
 * Complete the Collection.
 */
data class ListedTitle(val id: String, val name: String, val year: Int) {
    fun title(type: String) = Title(id = id, type = type, name = name, year = year.toString())
}

data class Franchise(val id: String, val name: String, val art: String, val films: List<ListedTitle>, val series: List<ListedTitle>) {
    val picture: String get() = "https://images.metahub.space/background/medium/$art/img"
    val bigPicture: String get() = "https://images.metahub.space/background/large/$art/img"
}

object Franchises {
    @Volatile private var loaded: List<Franchise>? = null

    fun all(context: Context): List<Franchise> = loaded ?: synchronized(this) {
        loaded ?: runCatching {
            val root = JSONObject(context.assets.open("franchises.json").bufferedReader().use { it.readText() })
            val list = root.getJSONArray("franchises")
            fun titles(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.map { ListedTitle(it.getString("id"), it.getString("name"), it.optInt("year")) }
            (0 until list.length()).map { list.getJSONObject(it) }.map { Franchise(it.getString("id"), it.getString("name"), it.optString("art"), titles(it.optJSONArray("films")), titles(it.optJSONArray("series"))) }
        }.getOrDefault(emptyList()).also { loaded = it }
    }

    fun find(context: Context, id: String) = all(context).firstOrNull { it.id == id }

    /** How far through a franchise this profile is: "8 films", "3 of 8 watched", "All 8 watched" */
    fun note(f: Franchise, watched: Set<String>): String? {
        if (f.films.isEmpty()) return null
        val seen = f.films.count { it.id in watched }
        return when (seen) {
            0 -> "${f.films.size} films"
            f.films.size -> "All $seen watched"
            else -> "$seen of ${f.films.size} watched"
        }
    }

    /** The page's line under the name: "8 films · 3 watched" */
    fun facts(f: Franchise, watched: Set<String>): String? {
        if (f.films.isEmpty()) return null
        val seen = f.films.count { it.id in watched }
        val count = if (f.films.size == 1) "1 film" else "${f.films.size} films"
        return when (seen) {
            0 -> count
            f.films.size -> "$count · all watched"
            else -> "$count · $seen watched"
        }
    }

    /** The list with the most of this profile's films ([mine]: watched, saved or being watched) first; the rest as written */
    fun ordered(list: List<Franchise>, mine: Set<String>): List<Franchise> =
        list.withIndex().sortedWith(compareByDescending<IndexedValue<Franchise>> { (_, f) -> f.films.count { it.id in mine } }.thenBy { it.index }).map { it.value }

    /** Started franchises' next film: the one after the last watched (else the first not watched), out already; up to 15 */
    fun next(list: List<Franchise>, watched: Set<String>): List<Pair<Franchise, Title>> {
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val out = ArrayList<Pair<Franchise, Title>>()
        for (f in list) {
            if (f.films.isEmpty()) continue
            val seen = f.films.map { it.id in watched }
            if (true !in seen || false !in seen) continue
            val last = seen.lastIndexOf(true)
            val i = (last until seen.size).firstOrNull { !seen[it] } ?: seen.indexOf(false)
            val film = f.films[i]
            if (film.year > year) continue
            if (out.none { it.second.id == film.id }) out += f to film.title("movie")
        }
        return out.take(15)
    }
}
