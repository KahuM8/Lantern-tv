package app.lantern.tv

import app.lantern.tv.data.demo.DemoRepository
import app.lantern.tv.data.jikan.JikanAnime
import app.lantern.tv.data.jikan.JikanApi
import app.lantern.tv.data.jikan.JikanEpisode
import app.lantern.tv.data.jikan.JikanRepository
import app.lantern.tv.data.jikan.episodeRanges
import app.lantern.tv.data.jikan.mergeEpisodes
import app.lantern.tv.data.jikan.parseDuration
import app.lantern.tv.data.jikan.toItems
import app.lantern.tv.data.net.RateLimiter
import app.lantern.tv.data.net.TtlCache
import app.lantern.tv.data.tmdb.TmdbEpisode
import app.lantern.tv.data.tmdb.TmdbExternalIds
import app.lantern.tv.data.tmdb.TmdbSeasonSummary
import app.lantern.tv.data.tmdb.TmdbTitle
import app.lantern.tv.data.tmdb.toDetail
import app.lantern.tv.data.tmdb.toEpisode
import app.lantern.tv.domain.CatalogSource
import app.lantern.tv.domain.Episode
import app.lantern.tv.domain.EpisodeGroup
import app.lantern.tv.domain.MediaKind
import app.lantern.tv.domain.PlayTarget
import app.lantern.tv.domain.Quality
import app.lantern.tv.domain.Section
import app.lantern.tv.domain.StreamFormat
import app.lantern.tv.domain.SubtitleFormat
import app.lantern.tv.domain.TitleRef
import app.lantern.tv.domain.WatchEntry
import app.lantern.tv.domain.WatchRules
import app.lantern.tv.domain.containing
import app.lantern.tv.domain.formatTime
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchRulesTest {
    private fun entry(id: String, at: Long, position: Long = 60_000, episode: Int? = null, finished: Boolean = false) =
        WatchEntry(
            "$id/$episode", TitleRef(CatalogSource.TMDB, MediaKind.SERIES, id), id, null, null,
            episode?.let { 1 }, episode, null, position, 1_000_000, finished, at,
        )

    private val episodes = (1..3).map { Episode(number = it, season = 1, title = "E$it") }

    @Test
    fun `continue watching shows the latest unfinished video once per title`() {
        val result = WatchRules.continueWatching(
            listOf(
                entry("a", at = 1, episode = 1), entry("a", at = 5, episode = 2),
                entry("b", at = 9),
                entry("c", at = 3), entry("c", at = 4, episode = 9, finished = true),
                entry("d", at = 10, position = 2_000),
            ),
        )
        assertEquals(listOf("b/null", "a/2"), result.map { it.videoKey })
    }

    @Test
    fun `next up resumes, advances, or starts from the beginning`() {
        fun next(vararg history: WatchEntry) = WatchRules.nextUp(episodes, history.toList())?.number
        assertEquals(1, next())
        assertEquals(2, next(entry("a", 1, episode = 2)))
        assertEquals(3, next(entry("a", 1, episode = 2, finished = true)))
        assertEquals("last episode stays selected", 3, next(entry("a", 1, episode = 3, finished = true)))
        assertEquals("history from another season", 1, next(entry("a", 1, episode = 40)))
        assertNull(WatchRules.nextUp(emptyList(), emptyList()))
    }

    @Test
    fun `resume ignores finished and barely started videos`() {
        assertEquals(0L, WatchRules.resumePosition(null))
        assertEquals(0L, WatchRules.resumePosition(entry("a", 1, position = 9_000)))
        assertEquals(0L, WatchRules.resumePosition(entry("a", 1, finished = true)))
        assertEquals(60_000L, WatchRules.resumePosition(entry("a", 1)))
        assertTrue(WatchRules.isFinished(96, 100))
        assertTrue(!WatchRules.isFinished(90, 100))
        assertTrue(!WatchRules.isFinished(0, 0))
    }

    @Test
    fun `time formatting`() {
        assertEquals("0:00", formatTime(-5))
        assertEquals("9:05", formatTime(545_000))
        assertEquals("1:02:03", formatTime(3_723_000))
    }
}

class DetectionTest {
    @Test
    fun `quality tags`() {
        assertEquals(Quality.UHD, Quality.detect("Movie.2160p.WEB"))
        assertEquals(Quality.FHD, Quality.detect(null, "", "Server | 1080p"))
        assertEquals(Quality.SD, Quality.detect("480p"))
        assertEquals(Quality.HD, Quality.detect("HD"))
        assertEquals("FHD is not HD", Quality.FHD, Quality.detect("FHD"))
        assertEquals("numbers inside words don't count", Quality.UNKNOWN, Quality.detect("x10805 HDR"))
    }

    @Test
    fun `stream and subtitle formats`() {
        assertEquals(StreamFormat.HLS, StreamFormat.fromUrl("https://a/b.M3U8?x=.mpd"))
        assertEquals(StreamFormat.DASH, StreamFormat.fromUrl("https://a/b.mpd#t"))
        assertEquals(StreamFormat.PROGRESSIVE, StreamFormat.fromUrl("https://a/b.mkv"))
        assertNull(StreamFormat.fromUrl("https://a/play?id=1"))
        assertEquals(SubtitleFormat.VTT, SubtitleFormat.sniff("\uFEFFWEBVTT\n\n"))
        assertEquals(SubtitleFormat.SRT, SubtitleFormat.sniff("1\r\n00:00:01,000 --> 00:00:02,000\r\nHi"))
        assertNull(SubtitleFormat.sniff("<html>nope</html>"))
    }

    @Test
    fun `title keys round-trip`() {
        val ref = TitleRef(CatalogSource.JIKAN, MediaKind.SERIES, "a:b")
        assertEquals(ref, TitleRef.parse(ref.key))
        listOf("", "x", "tmdb:movie:", "nope:movie:1").forEach { assertNull(TitleRef.parse(it)) }
    }
}

class JikanMappingTest {
    @Test
    fun `duplicates and non-episodic extras are dropped`() {
        val items = listOf(
            JikanAnime(1, "A", type = "TV"), JikanAnime(1, "A", type = "TV"),
            JikanAnime(2, "B", titleEnglish = "Bee", type = "Movie"), JikanAnime(3, "C", type = "Music"),
        ).toItems()
        assertEquals(listOf("A", "Bee"), items.map { it.title })
        assertEquals(MediaKind.MOVIE, items[1].ref.kind)
    }

    @Test
    fun `long shows split into ranges that find any episode`() {
        val ranges = episodeRanges(episodeCount = 220, lastPage = 3)
        assertEquals(listOf("1–100", "101–200", "201–220"), ranges.map { it.label })
        assertEquals(2, ranges.containing(null, 150)?.id)
        assertEquals("count unknown", 12, episodeRanges(null, 12).size)
        assertEquals("Episodes", episodeRanges(12, 1).single().label)
    }

    @Test
    fun `unlisted episodes are filled in up to the known count`() {
        val group = episodeRanges(3, 1).single()
        val merged = mergeEpisodes(listOf(JikanEpisode(2, "Second", filler = true)), group, 3, "77")
        assertEquals(listOf("Episode 1", "Second", "Episode 3"), merged.map { it.title })
        assertEquals(listOf("mal:77:2"), merged[1].streamIds)
        assertTrue(mergeEpisodes(emptyList(), group, null, "77").isEmpty())
    }

    @Test
    fun durations() {
        assertEquals(24, parseDuration("24 min per ep"))
        assertEquals(112, parseDuration("1 hr 52 min"))
        assertNull(parseDuration("Unknown"))
    }
}

/** Decodes responses shaped like the live service's, including fields the app doesn't use. */
class AnimeApiTest {
    private val requested = mutableListOf<String>()
    private val api = JikanApi(
        { url, _ ->
            requested += url
            if ("/episodes" in url) {
                """{"pagination":{"last_visible_page":1,"has_next_page":false},"data":[
                    {"mal_id":1,"title":"First","aired":"2026-10-02","duration":1440,"score":3.92,"filler":true},
                    {"mal_id":2,"title":null,"aired":null,"filler":false}]}"""
            } else {
                """{"pagination":{"last_visible_page":6,"items":{"count":1}},"data":[
                    {"mal_id":61987,"title":"Kusuriya","title_english":"Apothecary","type":"TV","episodes":12,
                     "images":{"jpg":{"image_url":"https://i/s.jpg","large_image_url":"https://i/l.jpg"},"webp":{}},
                     "trailer":{"youtube_id":"x","images":{"maximum_image_url":null}},"score":8.39,"year":null,
                     "aired":{"from":"2026-10-02","to":null},"genres":[{"mal_id":8,"name":"Drama"}],
                     "rating":"PG-13","synopsis":null}]}"""
            }
        },
        limiter = RateLimiter(0, 100),
    )

    @Test
    fun `lists and episodes decode`() = runBlocking {
        val item = JikanRepository(api).rows(Section.HOME).first().load().single()
        assertEquals("Apothecary", item.title)
        assertEquals("https://i/l.jpg", item.posterUrl)
        assertEquals("year falls back to the air date", 2026, item.year)
        assertEquals("", item.overview)
        assertTrue(requested.single().startsWith("https://api.tenrai.org/v1/seasons/now"))

        val episodes = api.episodes("61987", 1)
        assertEquals(1, episodes.pagination?.lastVisiblePage)
        assertEquals(listOf(true, false), episodes.data.map { it.filler })
        assertNull(episodes.data[1].title)
    }
}

class TmdbMappingTest {
    @Test
    fun `episodes are requested by imdb id first, then tmdb id`() {
        val detail = TmdbTitle(
            1399, name = "Show", externalIds = TmdbExternalIds("tt0944947"),
            seasons = listOf(TmdbSeasonSummary(0, 3), TmdbSeasonSummary(1, 10), TmdbSeasonSummary(2, 0)),
        ).toDetail(MediaKind.SERIES)
        assertEquals(listOf("Season 1", "Specials"), detail.episodeGroups.map { it.label })
        val episode = TmdbEpisode(2, 1, "Kingsroad").toEpisode(detail.streamIds)
        val target = PlayTarget(detail.item, episode, episode.streamIds)
        assertEquals(listOf("tt0944947:1:2", "tmdb:1399:1:2"), target.request.ids)
        assertEquals("tmdb:series:1399/s1e2", target.videoKey)
    }
}

class DemoTest {
    @Test
    fun `every bundled title and episode has a stream`() = runBlocking {
        val demo = DemoRepository()
        demo.rows(Section.HOME).flatMap { it.load() }.forEach { item ->
            val detail = demo.detail(item.ref)
            val targets = if (detail.episodeGroups.isEmpty()) {
                listOf(PlayTarget(item, null, detail.streamIds))
            } else {
                demo.episodes(detail, EpisodeGroup(1, "")).map { PlayTarget(item, it, it.streamIds) }
            }
            targets.forEach { assertTrue(it.videoKey, DemoRepository.streamsFor(it.request).isNotEmpty()) }
        }
    }
}

class NetTest {
    @Test
    fun `rate limiter spaces concurrent calls and honours the window`() = runBlocking {
        val limiter = RateLimiter(minSpacingMs = 20, maxPerWindow = 3, windowMs = 200)
        val start = System.nanoTime()
        val times = (1..4).map { async { limiter.acquire(); (System.nanoTime() - start) / 1_000_000 } }.awaitAll().sorted()
        assertTrue("$times", times[1] - times[0] >= 18 && times[2] - times[1] >= 18)
        assertTrue("fourth call waits for the window: $times", times[3] - times[0] >= 195)
    }

    @Test
    fun `cache expires and evicts`() = runBlocking {
        var now = 0L
        var loads = 0
        val cache = TtlCache<String, Int>(ttlMs = 100, maxEntries = 2, now = { now })
        suspend fun get(key: String) = cache.getOrLoad(key) { ++loads }
        get("a"); get("a")
        assertEquals(1, loads)
        now = 100; get("a")
        assertEquals("expired", 2, loads)
        get("b"); get("c"); get("a")
        assertEquals("evicted", 5, loads)
    }
}
