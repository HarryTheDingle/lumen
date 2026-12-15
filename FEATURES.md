# What's in which app

Lumen's features across the three apps: TV (Android TV), Phone (Android phones, Fold, tablets), and iOS (iPhone,
iPad). ✓ means it's there, ✗ means it isn't yet, and – means it doesn't apply. Keep this current with each feature
(see CLAUDE.md). Last checked 2026-12-08, from the code and PORTING.md notes; the gaps below need porting.

| Feature | TV | Phone | iOS | Notes |
|---|---|---|---|---|
| Settings: Playback, Audio & Subtitles, Player & Episodes | ✓ | ✓ | ✓ | One list in the engine (SettingDefs.kt) |
| Subtitle style and size | ✓ | ✓ | ✓ | The six looks come from the engine (LumenSettingDefs.subtitleLook) |
| Clock in the player | ✓ | ✓ | – | iOS always shows the time |
| Seek bar previews | ✓ | ✓ | – | iOS always shows them |
| Account: TorBox, addons, sign in a device, Stremio import | ✓ | ✓ | ✓ | |
| Rate Movies & Series, and the rate star on title pages | ✓ | ✓ | ✓ | Titles from Cinemeta: RateTitles.kt (Android), DiscoverFeed (iOS). TV: Settings → Home |
| Library calendar | ✓ | ✓ | ✓ | Phone: the calendar button in the Library (CalendarPage.kt) |
| Franchises, Complete the Collection | ✓ | ✓ | ✓ | Android: the app's own list (franchises.json) and its order are shared (phone/Franchises.kt). iOS also adds TMDB's collections with a key |
| Genius Browse | ✓ | ✓ | ✓ | Android: the moods and their titles are shared (phone/Genius.kt) |
| Play only when there's something to play | ✓ | ✓ | ✓ | Play turns while the addons answer. Not out (a film not anywhere yet or only in cinemas, a show with no episode out): Add to Library and the dates (engine Release.kt for films on the phones). Nothing found: the TV shows Look Again; the phones show the free UK app that has it, else Add to Library |
| Free UK apps | ✓ | ✓ | ✓ | When no addon has a title. Shared list: phone/FreeUkApps.kt. The TV opens the installed app; the phones open its web link. |
| Filmmaker and cast pages | ✓ | ✓ | ✓ | Phone: check it has filmmaker pages |
| Reviews | ✓ | ✓ | ✓ | |
| Ask AI search | ✓ | ✓ | ✓ | |
| Listen through the TV's remote (LG) | ✓ | – | – | A box on Harry's rooted LG: Search's mic and Ask AI listen through the Magic Remote when the box's settings have lumen_tv_voice (TvMic.kt, webos/voice). Phones and iPads have their own microphone |
| Hold OK on the TV's remote (LG, over HDMI) | ✓ | – | – | The LG sends a held OK as taps; CecHold.kt makes it a hold again (OK from the TV waits ~0.5 s to see if more come). TV-only: phones and iPads have touch |
| Your Stats | ✓ | ✓ | ✓ | |
| Downloads | – | ✓ | ✓ | |
| Live TV, Guide | ✓ | ✓ | ✓ | |
| Live TV providers: add, switch off, remove | ✓ | ✓ | ✓ | The account's list (`iptvSources`), synced. TV: QR to the phone page, Settings → Live TV. Phones: the TV tab's gear, paste the login message (engine ProviderForm.kt reads and checks it) |
| Mark up to here as watched (earlier seasons too) | ✓ | ✓ | ✓ | Engine Phone.markWatchedUpTo; fetches the show if it isn't the open title |
| Sync: every 10 min, back on screen, leaving, and each minute while playing | ✓ | ✓ | ✓ | Same rules in the engine for all (Lumos.syncNow, one at a time); TV gets the screen hook with its next release |
| Sports | ✓ | ✓ | ✓ | iOS's is simpler: port Android's |
| Live TV rewind (catch-up channels) | ✓ | ✓ | ✓ | Not yet tried on a real stream on the phone or iOS |
| Self-updating | ✓ | ✓ | – | iOS updates through SideStore |
| Adaptive / app icon | ✓ | ✓ | ✓ | TV launchers show banner.png |
