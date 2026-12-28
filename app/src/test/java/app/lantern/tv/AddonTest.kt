package app.lantern.tv

import app.lantern.tv.data.addon.AddonClient
import app.lantern.tv.data.addon.AddonOutcome
import app.lantern.tv.data.addon.AddonProtocol
import app.lantern.tv.data.addon.AddonUrl
import app.lantern.tv.data.addon.InstalledAddon
import app.lantern.tv.data.addon.StreamResolver
import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.HttpStatusException
import app.lantern.tv.domain.Quality
import app.lantern.tv.domain.StreamRequest
import app.lantern.tv.domain.StreamSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonUrlTest {
    @Test
    fun `different spellings of one address normalise to the same addon`() {
        val expected = AddonUrl("https://example.com/addon")
        listOf(
            "https://example.com/addon",
            "https://example.com/addon/",
            "  https://EXAMPLE.com/addon/manifest.json ",
            "stremio://example.com/addon/manifest.json",
            "example.com/addon",
        ).forEach { assertEquals(it, expected, AddonUrl.parse(it)) }
    }

    @Test
    fun `bare local addresses default to http`() {
        assertEquals("http://192.168.1.20:7000/manifest.json", AddonUrl.parse("192.168.1.20:7000").manifest)
        assertEquals("http://localhost:7000", AddonUrl.parse("localhost:7000").base)
        assertEquals("http://nas.local/x", AddonUrl.parse("nas.local/x").base)
    }

    @Test
    fun `config paths and tokens survive and are applied to stream requests`() {
        val url = AddonUrl.parse("https://h.io/key%3Dabc%7Cx/manifest.json?token=1")
        assertEquals("https://h.io/key%3Dabc%7Cx/stream/series/tt1:2:3.json?token=1", url.stream("series", "tt1:2:3"))
        assertEquals(url, AddonUrl.parse(url.stored))
    }

    @Test
    fun `ids are escaped so they cannot change the path`() {
        assertEquals("https://h.io/stream/movie/a%2Fb%3Fc%20d.json", AddonUrl.parse("h.io").stream("movie", "a/b?c d"))
    }

    @Test
    fun `unusable input is rejected with a message`() {
        listOf("", "   ", "ftp://example.com", "https://", "http://exa mple.com").forEach { input ->
            assertThrows(input, IllegalArgumentException::class.java) { AddonUrl.parse(input) }
        }
    }
}

class AddonProtocolTest {
    @Test
    fun `manifest resources may be strings or objects`() {
        val simple = AddonProtocol.parseManifest(
            """{"id":"a","name":"A","resources":["catalog","stream"],"types":["movie"],"idPrefixes":["tt"]}""",
        )
        assertEquals(listOf("movie"), simple.streams?.types)
        assertEquals(listOf("tt"), simple.streams?.idPrefixes)

        val detailed = AddonProtocol.parseManifest(
            """{"name":"B","types":["movie"],"idPrefixes":["x"],
               "resources":[{"name":"stream","types":["series"],"idPrefixes":["mal:"]}]}""",
        )
        assertEquals(listOf("series"), detailed.streams?.types)
        assertEquals(listOf("mal:"), detailed.streams?.idPrefixes)
    }

    @Test
    fun `manifest without stream support is recognised`() {
        assertNull(AddonProtocol.parseManifest("""{"name":"C","resources":["catalog"]}""").streams)
        assertThrows(IllegalArgumentException::class.java) { AddonProtocol.parseManifest("{}") }
    }

    @Test
    fun `match picks the first supported type and id`() {
        val manifest = AddonProtocol.parseManifest(
            """{"name":"D","resources":["stream"],"types":["anime"],"idPrefixes":["mal:"]}""",
        )
        assertEquals("anime" to "mal:1:2", manifest.match(StreamRequest(listOf("series", "anime"), listOf("tt1", "mal:1:2"))))
        assertNull(manifest.match(StreamRequest(listOf("movie"), listOf("mal:1"))))
        assertNull(manifest.match(StreamRequest(listOf("anime"), listOf("tt1"))))
    }

    @Test
    fun `streams keep good entries and count the rest`() {
        val parsed = AddonProtocol.parseStreams(
            """{"streams":[
                {"name":"Srv\n1080p","title":"Movie\n2 GB","url":"https://a/x.mkv",
                 "subtitles":[{"url":"https://a/en.srt","lang":"en"},"https://a/b.vtt",{"lang":"fr"}],
                 "behaviorHints":{"proxyHeaders":{"request":{"Referer":"https://a","Range":"x","Bad":"a\nb"}}}},
                {"infoHash":"abc"},
                {"url":"file:///etc/passwd"},
                {"url":null},
                "nonsense",
                {"title":"Plain","quality":"720p","url":"http://b/y.mp4"}
            ]}""",
            "Addon",
        )
        assertEquals(4, parsed.unsupported)
        val (first, second) = parsed.streams
        assertEquals("Srv  ·  1080p", first.title)
        assertEquals("Movie  ·  2 GB", first.detail)
        assertEquals(Quality.FHD, first.quality)
        assertEquals(listOf("https://a/en.srt", "https://a/b.vtt"), first.subtitles.map { it.url })
        assertEquals(mapOf("Referer" to "https://a"), first.headers)
        assertEquals("Plain", second.title)
        assertNull(second.detail)
        assertEquals(Quality.HD, second.quality)
    }

    @Test
    fun `empty or missing stream list is not an error`() {
        assertTrue(AddonProtocol.parseStreams("""{"streams":[]}""", "A").streams.isEmpty())
        assertTrue(AddonProtocol.parseStreams("""{}""", "A").streams.isEmpty())
    }
}

class StreamResolverTest {
    private fun addon(host: String, enabled: Boolean = true) = InstalledAddon(
        AddonUrl.parse("https://$host"),
        AddonProtocol.parseManifest("""{"name":"$host","resources":["stream"]}"""),
        enabled,
    )

    private val request = StreamRequest(listOf("movie"), listOf("tt1"))

    @Test
    fun `slow, broken and disabled addons do not affect the others`() = runBlocking {
        val http = HttpFetcher { url, _ ->
            when {
                "slow" in url -> { delay(10_000); "{}" }
                "broken" in url -> throw HttpStatusException(500, "broken")
                "garbage" in url -> "<html>"
                "off" in url -> error("disabled addon was queried")
                else -> """{"streams":[{"name":"480p","url":"https://v/1"},{"name":"4K","url":"https://v/2"}]}"""
            }
        }
        val outcomes = StreamResolver(AddonClient(http), timeoutMs = 200)
            .resolve(request, listOf(addon("slow"), addon("broken"), addon("good"), addon("garbage"), addon("off", false)))
            .toList()

        assertEquals(4, outcomes.size)
        val good = outcomes.filterIsInstance<AddonOutcome.Found>().single()
        assertEquals("good", good.provider)
        assertEquals("best quality first", listOf(Quality.UHD, Quality.SD), good.streams.map { it.quality })
        assertEquals(
            setOf("slow", "broken", "garbage"),
            outcomes.filterIsInstance<AddonOutcome.Failed>().map { it.provider }.toSet(),
        )
        assertEquals("slowest answer arrives last", "slow", outcomes.last().provider)
    }

    @Test
    fun `built-in streams come first`() = runBlocking {
        val resolver = StreamResolver(
            AddonClient { _, _ -> "{}" },
            builtIn = { listOf(StreamSource("Built-in", "t", url = "https://x")) },
        )
        assertEquals(listOf(-1, 0), resolver.resolve(request, listOf(addon("a"))).toList().map { it.order })
    }

    @Test
    fun `manifest without streams cannot be added`() {
        val client = AddonClient { _, _ -> """{"name":"Catalog only","resources":["catalog"]}""" }
        val error = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { client.fetchManifest(AddonUrl.parse("a.com")) }
        }
        assertTrue(error.message!!.contains("Catalog only"))
    }
}
