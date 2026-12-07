package com.notdxbi.dxbi.tv.lumen

import android.content.Context
import androidx.compose.runtime.Composable
import com.notdxbi.dxbi.tv.lumenphone.LumenPhoneTheme
import lumos.iptv.SportsFixture

// The phone's answers to what the TV's shared code (tv/src/main, tv/src/shared) asks of the TV's own screens
// (tv/src/lumen), which the phone doesn't have. Tmdb.kt beside this is the TV's own file, linked in.

/** The TV home screen's Live Sports row: no such row on a phone */
object SportsRowJob {
    fun schedule(context: Context) {}
}

/** The TV home screen's Watch Next row: none on a phone */
object WatchNextSync {
    @Suppress("UNUSED_PARAMETER")
    suspend fun syncSports(
        context: Context,
        fixtures: List<SportsFixture>,
        favouriteTeamIds: Set<String> = emptySet(),
        artFetch: (suspend (List<String>) -> Map<String, org.json.JSONObject>)? = null,
    ) {}
}

/** Lumen's theme, where the shared code draws over the player: the phone's */
@Composable
fun LumenTheme(content: @Composable () -> Unit) = LumenPhoneTheme(content)
