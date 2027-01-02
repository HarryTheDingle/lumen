# What's in which app

Lumen's features across the three apps: TV (Android TV), Phone (Android phones, Fold, tablets), and iOS (iPhone,
iPad). ✓ means it's there, ✗ means it isn't yet, and – means it doesn't apply. Keep this current with each feature
(see CLAUDE.md). Last checked 2026-12-08, from the code and PORTING.md notes; the gaps below need porting.

| Feature | TV | Phone | iOS | Notes |
|---|---|---|---|---|
| Settings: Playback, Audio & Subtitles, Player & Episodes | ✓ | ✓ | ✓ | One list in the engine (SettingDefs.kt) |
| Subtitle style and size | ✓ | ✓ | ✓ | The six looks come from the engine (LumenSettingDefs.subtitleLook) |
| Skips Dolby Vision only streams (no HDR named) when picking; lists them last | – | – | ✓ | iPhone and iPad only: their player shows Profile 5 green and purple. TV and phones play them properly. One chosen by hand still plays |
| Match frame rate: the TV changes to the film's own rate (MKV and MP4, measured when the file doesn't say) | ✓ | – | – | TV only: phones and tablets set their own screen's rate |
| Clock in the player | ✓ | ✓ | – | iOS always shows the time |
| Seek bar previews | ✓ | ✓ | – | iOS always shows them |
| Lumen login: email and password, create an account, wait to be approved | ✓ | ✓ | ✓ | Server: sync/accounts.js. New accounts wait until the owner approves them, once. Old Stremio details open the account they always did. TV: one QR code to the server's /signin page, or typed with the remote |
| Set Up Streams from a TorBox key | ✓ | ✓ | ✓ | The server copies the owner's AIOStreams template with the person's own key and adds it to their addons. The owner's debrid and Easynews logins aren't copied. TV: QR to the /torbox page |
| Manage Accounts: approve, block, new password, share my own streams, the AIOStreams template | – | ✓ | ✓ | The owner's login only (server secret LUMOS_OWNER). Not on the TV: it's all typing, and Harry runs it from a phone. People are listed by email; one from Stremio has its Stremio email once an app has synced with Stremio |
| Addons, Preferred addon and Stremio import: the owner's login only | ✓ | ✓ | ✓ | Friends just have Set Up Streams |
| Account: login, streams, sign in a device, Sign Out | ✓ | ✓ | ✓ | Phones and iOS: a row for each part with what it does, words from engine AccountGuide.kt. TV: Settings → Account, with its own words for the remote |
| Rate Movies & Series, and the rate star on title pages | ✓ | ✓ | ✓ | Titles from Cinemeta: RateTitles.kt (Android), DiscoverFeed (iOS). TV: Settings → Home |
| Library calendar | ✓ | ✓ | ✓ | Phone: the calendar button in the Library (CalendarPage.kt) |
| Franchises, Complete the Collection | ✓ | ✓ | ✓ | Android: the app's own list (franchises.json) and its order are shared (phone/Franchises.kt). iOS also adds TMDB's collections with a key |
| Genius Browse | ✓ | ✓ | ✓ | Android: the moods and their titles are shared (phone/Genius.kt) |
| Play only when there's something to play | ✓ | ✓ | ✓ | Play turns while the addons answer. Not out (a film not anywhere yet or only in cinemas, a show with no episode out): Add to Library and the dates (engine Release.kt for films on the phones). Nothing found: the TV shows Look Again; the phones show the free UK app that has it, else Add to Library |
| Free UK apps | ✓ | ✓ | ✓ | When no addon has a title. Shared list: phone/FreeUkApps.kt. The TV opens the installed app; the phones open its web link. |
| Filmmaker and cast pages | ✓ | ✓ | ✓ | Phone: check it has filmmaker pages |
| Reviews | ✓ | ✓ | ✓ | |
| Ask AI search | ✓ | ✓ | ✓ | |
| Hold OK on the TV's remote (LG, over HDMI) | ✓ | – | – | The LG sends a held OK as taps; CecHold.kt makes it one press again, from the LG's key stream (webos/remote). TV-only: phones and iPads have touch |
| Your Stats | ✓ | ✓ | ✓ | |
| Downloads | – | ✓ | ✓ | |
| Download chosen episodes: a button on each episode card, and Download… beside the season | – | ✓ | ✓ | No downloads on TV. One picker for a season (tick episodes, one size), queued one after another. Ring while downloading, ✓ when on the device. iOS built, not yet seen on screen |
| Live TV, Guide | ✓ | ✓ | ✓ | Phones and tablets (2026-12-31): Now, Guide and Sports named over one big picture, then rows to swipe (LiveTab.kt, TVView.swift). Colours and which sport a match is: engine LivePages.kt |
| Guide stretched sideways to read the names | – | ✓ | ✓ | A pinch, like a video editor's timeline; the width is kept. Touch only |
| Back in time in the guide: past days, played from the start | ✓ | ✓ | ✓ | As far back as the provider keeps programmes (a week at most), marked ↺; the others are dimmed. A day not in the guide yet is fetched when it's chosen |
| US TV as a group of channels | ✓ | ✓ | ✓ | Engine ChannelNormalizer.kt; local stations stay out. TV gets it with its next release |
| Show channels from other countries | ✓ | ✓ | ✗ | Live TV settings. iOS has no switch yet |
| Live TV hidden from the menu until a provider is added | ✓ | – | – | TV only (Harry's TV list, 2026-12-19). Added from Settings → Live TV → Add a TV provider. The phones' TV tab still shows, with its Add a Provider note |
| Back puts Skip Intro away | ✓ | – | – | TV only (Harry's TV list, 2026-12-19); with the controls up too. Phones close Skip by touch |
| Changing stream keeps the film's own sound | ✓ | ✓ | ✗ | The Android player checks the new file's sound again (a dub it starts on is moved off). iOS not checked |
| Streams that aren't cached: never picked, hidden while anything else is there | ✓ | ✓ | ✓ | Engine Describe.mark() reads every style of cached mark (AIOStreams' too). Listed as NOT CACHED when nothing is ready |
| Play gets a head start: the pick checked, and its subtitles and Skip Intro times fetched, while the title's page is up | ✓ | ✓ | ✓ | Engine Phone.subtitlesAhead() (kept half an hour). Phones: not on mobile data |
| Play gets a head start: the file's beginning, index and the place to start from read ahead | ✓ | ✓ | – | HeadStart.kt, a few MB in memory, for Android's player. iOS plays with mpv, which reads for itself. Not on a box short of memory, nor on mobile data |
| Moves on from a stream that doesn't answer, and from sizes that can't be right | ✓ | ✓ | ✓ | Two seconds a server, checked before playing; three silent ones and the best of them is played anyway. A season's size on one episode is picked only when there's nothing else (engine Phone.unlikely). One chosen by hand is always tried. The log names each stream's server and cached mark |
| No foreign dubs | ✓ | ✓ | ✓ | Engine: a title made in English lists no foreign-language streams; one made in another language keeps English and its own. Language from Cinemeta's country. TV's audio menu also hides other languages' dubs for an English film |
| A film's connection that slows is replaced with a fresh one, then the rest read over eight at once | ✓ | ✓ | – | LineWatch.kt and SplitRead.kt, in the Android player. iOS plays through its own players, which read for themselves |
| MP4s read straight through, their subtitles as the file passes them | ✓ | ✓ | – | StraightMp4Extractor.java: Media3's own reader dropped the connection three or four times for each line spoken, which froze a 65 Mbps film on a 230 Mbps line |
| A finished show with a new season or episode comes back to Continue Watching | ✓ | ✓ | ✓ | Engine Phone.backWithNewEpisodes: shows finished, with an episode out in the last 120 days. Looked for at most every 12 hours; one removed from the row stays out |
| A show with an episode just out goes to the front of Continue Watching, on the episode they're up to | ✓ | ✓ | ✓ | Engine Lumos.lookForEpisodesOut: release dates for the whole row in one request, every three hours at most, kept between launches |
| A new film in a series they've watched leads Home's big picture once it's out to stream | ✓ | ✓ | ✓ | sync/sequels.js (TMDB's collections), sent with the picks as newFilms; for its first three weeks |
| Play on a box with little memory: the heaviest film it's known to play steadily, Dolby Vision first | ✓ | – | – | TV only: SmallBox.STEADY_MBPS, from the Mi Box tests of 2027-01-01. A heavier one chosen by hand still plays |
| Connection slowed: offer a lighter stream | ✓ | ✗ | ✗ | TV only (Harry's TV list). Two stalls in 3 minutes, or one of 6 s, offers the best stream under the line's speed; OK plays it, Back puts it away |
| Search finds studios and people | ✓ | ✓ | ✓ | One search in the engine (Studios.kt, TMDB with each app's key): chips beside the results open a studio's page (Popular, Newest, Best Loved, Series) or a person's |
| Live TV providers: add, switch off, remove | ✓ | ✓ | ✓ | The account's list (`iptvSources`), synced. TV: QR to the phone page, Settings → Live TV. Phones: the TV tab's gear, paste the login message (engine ProviderForm.kt reads and checks it) |
| Mark up to here as watched (earlier seasons too) | ✓ | ✓ | ✓ | Engine Phone.markWatchedUpTo; fetches the show if it isn't the open title |
| Mark one episode as unwatched, finished or part-way through | ✓ | ✓ | ✓ | Hold on the episode. Engine Phone.markUnwatched: Up Next goes back to it when the show had only moved on to the one after |
| Sync: every 10 min, back on screen, leaving, and each minute while playing | ✓ | ✓ | ✓ | Same rules in the engine for all (Lumos.syncNow, one at a time); TV gets the screen hook with its next release |
| Sports | ✓ | ✓ | ✓ | Phones and tablets: For You, then a page a sport (Football, Motorsport with its series and weekends, NFL, NBA…). Line-ups and stats in a match's sheet are Android's only |
| Match reminders | ✓ | ✓ | ✓ | iOS: MatchReminders.swift, a notification before the start |
| Sports: race replays (F1, IndyCar, NASCAR, MotoGP and more) | ✓ | ✓ | ✓ | Engine Replays.kt: the lists of the Nuvio Live Sports and SeriousSportSync addons, only races found to have a video, asked one at a time while the page is up. Its own places, not in Continue Watching. Football and other sports' replays still to do |
| Live TV plays along with another app's music (Spotify), silent or at a chosen TV volume | ✓ | – | – | TV only, as Harry asked (2026-12-31). OtherSound.kt; the volume button shows in the player's controls and Options while music plays |
| Live TV rewind (catch-up channels) | ✓ | ✓ | ✓ | Tried on phones and iPads with a test provider, not yet on a real one |
| Tags on cards (New Episode, New Season, In Cinemas…), Continue Watching included | ✓ | – | – | Labels.kt, from sync/labels.js; the phone apps have no card tags yet |
| Self-updating | ✓ | ✓ | – | iOS updates through SideStore |
| Smooth straight after an update | ✓ | ✓ | – | Updates.kt installs the release's compile profile (`lumen-tv-31.dm` and the like, from `release-files.sh`) with the APK, Android 9 and newer. Lumen closes while it updates and can't open itself again. iOS apps come compiled |
| New version told | ✓ | ✓ | ✓ | Android: the in-app Update panel. iOS: reads the SideStore source (ios-source/source.json); an alert when open, a notification from iOS's background app refresh (Updates.swift) |
| Adaptive / app icon | ✓ | ✓ | ✓ | TV launchers show banner.png |
| Versions: What's Different? (what each cut is, runtime, what it comes in) | ✓ | ✓ | ✓ | Engine Editions.kt + Phone.versions(). Another cut's runtime only where its streams state one, else "Not listed". TV: Versions → What's Different?; phones: the ⓘ by each version; iOS: Version → What's Different? |
| Choose a Stream keeps to the chosen version | ✓ | ✓ | ✓ | Engine Phone.streams(), with an "Extended only" line over the list |
| Problem reports: freezes and crashes | ✓ | ✓ | ✗ | TV: offered after a crash, and from Settings → About. Android phones and tablets: sent by themselves after a freeze, a crash, or a run closed on Who's watching? (FreezeReports.kt). iOS not done. Read with sync/logs.mjs |
| Notice when the TV app is opened on a touchscreen | ✓ | — | — | TV only by nature: it points phones and tablets to lumen-phone.apk (TouchNotice.kt) |
