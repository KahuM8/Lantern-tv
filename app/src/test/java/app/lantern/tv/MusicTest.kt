package app.lantern.tv

import app.lantern.tv.data.addon.AddonProtocol
import app.lantern.tv.data.addon.MusicProtocol
import app.lantern.tv.domain.AudioFiles
import app.lantern.tv.domain.MusicQueue
import app.lantern.tv.domain.MusicSource
import app.lantern.tv.domain.Show
import app.lantern.tv.domain.StreamRequest
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicProtocolTest {
    private val manifest = """
        {"id":"m","name":"Music","resources":["catalog","stream"],"types":["music"],
         "catalogs":[{"type":"music","id":"shows","name":"Shows"},{"type":"movie","id":"films"}]}
    """

    @Test
    fun `music catalogs are read and film catalogs ignored`() {
        val parsed = AddonProtocol.parseManifest(manifest)
        assertTrue(parsed.providesMusic)
        assertEquals(listOf("shows"), parsed.musicCatalogs.map { it.id })
    }

    @Test
    fun `a music-only addon is never asked about films`() {
        val parsed = AddonProtocol.parseManifest(manifest)
        assertNull(parsed.match(StreamRequest(listOf("movie"), listOf("tt1254207"))))
    }

    @Test
    fun `film streams still hide torrents`() {
        val json = """{"streams":[{"infoHash":"${"a".repeat(40)}"},{"url":"https://x/v.mp4"}]}"""
        val parsed = AddonProtocol.parseStreams(json, "Addon")
        assertEquals(1, parsed.streams.size)
        assertEquals(1, parsed.unsupported)
    }

    @Test
    fun `catalog entries become shows`() {
        val json = """{"metas":[{"id":"s1","name":"Live in Sydney","artist":"Band","venue":"Hall","date":"2026"},
            {"name":"no id"}]}"""
        val shows = MusicProtocol.parseCatalog(json, "addon")
        assertEquals(1, shows.size)
        assertEquals("Band", shows[0].artist)
        assertEquals("Hall  ·  2026", shows[0].where)
    }

    @Test
    fun `setlists, single tracks and torrents are all understood`() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        val json = """{"streams":[
            {"name":"Set","tracks":[{"title":"One","url":"https://x/1.flac"},{"url":"ftp://bad"}]},
            {"title":"Single","url":"https://x/2.mp3"},
            {"title":"Torrent","infoHash":"${hash.uppercase()}","sources":["tracker:udp://t.example:80","dht:$hash"]},
            {"title":"Broken","infoHash":"nothex"}
        ]}"""
        val sources = MusicProtocol.parseSources(json, "Addon")
        assertEquals(3, sources.size)
        assertEquals(1, (sources[0] as MusicSource.Tracks).tracks.size)
        val torrent = sources[2] as MusicSource.Torrent
        assertEquals(hash, torrent.infoHash)
        assertEquals(listOf("udp://t.example:80"), torrent.trackers)
        assertNull(torrent.fileIndex)
    }
}

class AudioFilesTest {
    @Test
    fun `only playable audio is picked, in running order`() {
        val paths = listOf(
            "Show/gd77-05-08d1t10.flac",
            "Show/gd77-05-08d1t02.flac",
            "Show/info.txt",
            "Show/concert-film.mkv",
            "Show/cover.jpg",
            "Show/._gd77-05-08d1t01.flac",
            "Show/d1t05.shn",
        )
        assertEquals(listOf(1, 0), AudioFiles.setlist(paths))
    }

    @Test
    fun `videos are never treated as audio`() {
        listOf("a.mkv", "a.mp4", "a.avi", "a.m4v").forEach { assertFalse(it, AudioFiles.isAudio(it)) }
    }

    @Test
    fun `titles drop track numbers and underscores`() {
        assertEquals("Scarlet Begonias", AudioFiles.titleOf("Show/03 - Scarlet_Begonias.mp3"))
        assertEquals("gd77-05-08d1t03", AudioFiles.titleOf("gd77-05-08d1t03.flac"))
    }
}

class MusicQueueTest {
    private fun show(id: String) = Show(id, "Artist $id", "Show $id", addonKey = "a")

    private fun setlist(id: String, size: Int) = MusicQueue.setlist(
        show(id),
        MusicSource.Tracks("x", (1..size).map { MusicSource.DirectTrack("T$it", "https://x/$id/$it", emptyMap()) }),
    )

    @Test
    fun `setlists keep their order and numbering`() {
        assertEquals(listOf(1, 2, 3), setlist("a", 3).map { it.number })
    }

    @Test
    fun `a mix avoids the same show twice in a row when it can`() {
        val mix = MusicQueue.shuffleAcross(listOf(setlist("a", 5), setlist("b", 5), setlist("c", 5)), 12, Random(7))
        assertEquals(12, mix.size)
        assertTrue(mix.zipWithNext().none { (x, y) -> x.show.id == y.show.id })
        assertEquals(12, mix.distinct().size)
    }

    @Test
    fun `a mix stops when tracks run out`() {
        assertEquals(3, MusicQueue.shuffleAcross(listOf(setlist("a", 2), setlist("b", 1)), 10).size)
    }
}
