package lumos.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncTest {
    @Test fun mergesTitleByTitle() {
        val mine = buildJsonObject { putJsonObject("tt1") { put("at", 10) ; put("position", 1) }; putJsonObject("tt2") { put("at", 50) } }
        val theirs = buildJsonObject { putJsonObject("tt1") { put("at", 20); put("position", 2) }; putJsonObject("tt2") { put("at", 40) } }
        val m = mergeTitles(mine, theirs)
        assertEquals(2, m["tt1"].obj()!!.int("position"))
        assertEquals(50L, m["tt2"].obj()!!.long("at"))
    }

    /** Lumen and Stremio keep a show whose episode was finished as its next episode at 0: Continue Watching's Up Next */
    @Test fun upNextFromLumenStaysInContinueWatching() {
        val l = Lumos("http://localhost")
        l.saveProgress("tt21906238", "series", "tt21906238:2:10", "Rivals", null, 0.0, 3319.0, 1000)
        l.saveProgress("tt1", "movie", "tt1", "A Film", null, 0.0, 6000.0, 900)
        l.saveProgress("tt2", "series", "tt2:1:3", "Half Way", null, 600.0, 3000.0, 800)
        l.saveProgress("tt3", "series", "tt3:1:1", "Finished", null, 2990.0, 3000.0, 700)
        val cw = l.continueWatching().map { it.id to it.video }
        assertEquals(listOf("tt21906238" to "tt21906238:2:10", "tt2" to "tt2:1:3"), cw)
        // (finishing an episode marks that episode watched, never the whole show)
        assertTrue("tt3:1:1" in l.watchedIds())
        assertTrue("tt3" !in l.watchedIds())
        // (Continue Watching's ✕ takes an Up Next away too)
        l.forget("tt21906238", 2000)
        assertTrue(l.continueWatching().none { it.id == "tt21906238" })
    }

    /** One episode put back to unwatched: its own mark and place only, whatever kind of id its show has */
    @Test fun unwatchingOneEpisodeLeavesTheRest() {
        val l = Lumos("http://localhost")
        l.setWatchedAll(listOf("tt1:1:1", "tt1:1:2", "kitsu:7:1", "kitsu:7:2"), true, 10)
        l.saveProgress("kitsu:7", "series", "kitsu:7:3", "Anime", null, 300.0, 1400.0, 20)
        l.phone.markUnwatched("tt1:1:2", 30)
        assertEquals(setOf("tt1:1:1", "kitsu:7:1", "kitsu:7:2"), l.watchedIds())
        // (part-way through: back to the start)
        l.phone.markUnwatched("kitsu:7:3", 40)
        assertTrue(l.continueWatching().isEmpty())
        assertEquals(setOf("tt1:1:1", "kitsu:7:1", "kitsu:7:2"), l.watchedIds())
        // (the whole show: all its episodes)
        l.setWatched("kitsu:7", false, 50)
        assertEquals(setOf("tt1:1:1"), l.watchedIds())
    }

    @Test fun manageAccountsNamesPeopleByEmail() {
        val day = 86_400_000L
        val a = ManagedAccount("a", "sam@example.com", "Sam", "ok", 10 * day, owner = false, shared = false, login = true)
        assertEquals("sam@example.com", a.title)
        assertEquals("Sam · Used 3 days ago", a.note(13 * day))
        assertEquals("Email not known yet", a.copy(email = null, name = "").title)
    }

    @Test fun syncedAddonsRoundTripAndRestore() {
        val l = Lumos("http://localhost")
        assertEquals(emptyList(), l.syncedAddons())

        l.setSyncedAddons(
            listOf(
                "  https://addon-a.example/manifest.json  ",
                "",
                "https://addon-b.example/manifest.json",
                "https://addon-a.example/manifest.json",
            ),
            now = 1000L,
        )
        assertEquals(
            listOf("https://addon-a.example/manifest.json", "https://addon-b.example/manifest.json"),
            l.syncedAddons(),
        )

        val restored = Lumos("http://localhost")
        restored.restore(l.state())
        assertEquals(
            listOf("https://addon-a.example/manifest.json", "https://addon-b.example/manifest.json"),
            restored.syncedAddons(),
        )

        // Legacy object entries with "url"
        val legacy = Lumos("http://localhost")
        legacy.values["addons"] = Entry(
            "addons",
            2000L,
            kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject { put("url", "  https://legacy.example/manifest.json ") })
                add(kotlinx.serialization.json.JsonPrimitive("https://plain.example/manifest.json"))
                add(kotlinx.serialization.json.JsonNull)
            },
        )
        assertEquals(
            listOf("https://legacy.example/manifest.json", "https://plain.example/manifest.json"),
            legacy.syncedAddons(),
        )
    }

    /** Against the real Worker on this computer (node sync/serve.mjs). Run with -Dsync=http://localhost:8787 */
    @Test fun signsInATvAndSyncs() {
        val server = System.getProperty("sync")?.takeIf { it.startsWith("http") } ?: return
        runBlocking {
            val http = Engine.defaultHttp()
            val ipad = Sync(server, http)
            ipad.createAccount("local-setup-phrase", "iPad")

            val tv = Sync(server, http)
            val pending = tv.startSignIn("Living room TV")
            assertNull(tv.poll(pending))
            assertEquals("Living room TV", ipad.approve(pending.code))
            val session = assertNotNull(tv.poll(pending))
            assertEquals(ipad.session!!.account, session.account)

            val progress = buildJsonObject { putJsonObject("tt0944947") { put("at", System.currentTimeMillis()); put("video", "tt0944947:1:2"); put("position", 600) } }
            val (now, _) = ipad.sync(0, listOf(Entry("progress:main", System.currentTimeMillis(), progress)))
            assertTrue(now > 0)
            val (_, got) = tv.sync(0, emptyList())
            assertEquals(600, got.single { it.k == "progress:main" }.v.obj()!!["tt0944947"].obj()!!.int("position"))
            assertEquals(2, ipad.devices().size)
            println("Signed the TV in with ${pending.code}; resume point synced")
        }
    }

    /** Asking for an account and signing in to it: it isn't signed in until it's approved */
    @Test fun aNewAccountWaits() {
        val server = System.getProperty("sync")?.takeIf { it.startsWith("http") } ?: return
        runBlocking {
            val phone = Sync(server, Engine.defaultHttp())
            val email = "test${System.nanoTime()}@example.com"
            val asked = phone.askForAccount("Sam", email, "a good password", "Pixel")
            assertTrue(asked.waiting)
            assertNull(phone.session)
            assertEquals("waiting", phone.statusOf(asked))
            assertEquals("gone", phone.statusOf(asked.copy(token = "0".repeat(64))))
            assertTrue(phone.signIn(email, "a good password", "Pixel").waiting)
            assertEquals(401, runCatching { phone.signIn(email, "wrong password", "Pixel") }.exceptionOrNull().let { (it as SyncError).status })
        }
    }

    /** A TV signed in to one account with a profile linked from another: its watching goes to that other account only */
    @Test fun linkedProfileKeepsItsWatchingOnItsOwnAccount() {
        val server = System.getProperty("sync")?.takeIf { it.startsWith("http") } ?: return
        runBlocking {
            val http = Engine.defaultHttp()
            val dad = Sync(server, http); dad.createAccount("local-setup-phrase", "Dad's TV")
            val harry = Sync(server, http); harry.createAccount("local-setup-phrase", "Harry's phone")
            harry.sync(0, listOf(Entry("viewers", 1000, buildJsonObject {
                put("current", "main")
                putJsonArray("list") { add(buildJsonObject { put("id", "main"); put("name", "Harry"); put("colour", "#2f80ff") }) }
            })))

            val tv = Lumos(server)
            tv.clock = { System.currentTimeMillis() }
            tv.useSession(dad.session!!.token, dad.session!!.account)
            tv.syncNow()
            val offer = LinkOffer(harry.session!!, listOf(Profile("main", "Harry", "#2f80ff", false)))
            val id = tv.addLinkedProfile(offer, offer.profiles[0], System.currentTimeMillis())
            assertTrue(tv.profiles().any { it.id == id && it.name == "Harry" })
            // (it survives the app closing)
            val again = Lumos(server).apply { restore(tv.state()); useSession(dad.session!!.token, dad.session!!.account) }
            assertTrue(again.isLinked(id))

            again.chooseProfile(id)
            again.saveProgress("tt0944947", "series", "tt0944947:1:2", "Thrones", null, 600.0, 3000.0, System.currentTimeMillis())
            again.syncNow()
            val onHarry = harry.sync(0, emptyList()).second
            assertEquals(600, onHarry.single { it.k == "progress:main" }.v.obj()!!["tt0944947"].obj()!!.int("position"))
            val onDad = dad.sync(0, emptyList()).second
            assertTrue(onDad.none { it.k.startsWith("progress") }, "nothing of the linked profile on the TV's own account")
            assertTrue(onDad.none { it.k == "viewers" && it.v.toString().contains("Harry") })

            // what Harry watches elsewhere comes to the TV
            harry.sync(0, listOf(Entry("progress:main", System.currentTimeMillis() + 10, buildJsonObject {
                putJsonObject("tt1160419") { put("at", System.currentTimeMillis() + 10); put("video", "tt1160419"); put("type", "movie"); put("name", "Dune"); put("position", 900); put("duration", 9000) }
            })))
            again.syncNow()
            assertNotNull(again.resumeOf("tt1160419"))
            again.removeLinkedProfile(id)
            assertTrue(again.profiles().none { it.id == id })
        }
    }
}
