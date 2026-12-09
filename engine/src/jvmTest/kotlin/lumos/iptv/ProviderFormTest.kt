package lumos.iptv

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ProviderFormTest {
    @Test
    fun readsAnXtreamLoginMessage() {
        val f = ProviderForm.read("Your line is ready!\nUsername: harry\nPassword: s3cret\nServer: http://line.example.com:8080/\nMax connections: 2")
        assertEquals("xtream", f["type"])
        assertEquals("http://line.example.com:8080", f["server"])
        assertEquals("harry", f["username"])
        assertEquals("s3cret", f["password"])
        assertEquals("2", f["connections"])
        assertTrue(ProviderForm.ready(f))
    }

    @Test
    fun readsAGetPhpLink() {
        val f = ProviderForm.read("http://tv.example.net:80/get.php?username=a1&password=b2&type=m3u_plus&output=ts")
        assertEquals("xtream", f["type"])
        assertEquals("http://tv.example.net:80", f["server"])
        assertEquals("a1", f["username"])
    }

    @Test
    fun buildsAndChecksAsTheServerDoes() {
        val made = assertIs<ProviderForm.Result.Made>(ProviderForm.build(mapOf("type" to "stalker", "portal" to "http://portal.example.com/c/", "mac" to "00-1a-79-12-34-56")))
        val s = assertIs<IptvSource.Stalker>(made.source)
        assertEquals("00:1A:79:12:34:56", s.macAddress)
        assertEquals("portal.example.com", s.name)
        assertTrue(s.id.startsWith("iptv_"))
        assertIs<ProviderForm.Result.Problem>(ProviderForm.build(mapOf("type" to "m3u", "playlist" to "ftp://nope")))
        val a = (ProviderForm.build(mapOf("type" to "xtream", "server" to "http://X.com", "username" to "u", "password" to "p")) as ProviderForm.Result.Made).source
        val b = (ProviderForm.build(mapOf("type" to "xtream", "server" to "http://x.com/", "username" to "u", "password" to "q")) as ProviderForm.Result.Made).source
        assertTrue(ProviderForm.same(a, b))
    }
}
