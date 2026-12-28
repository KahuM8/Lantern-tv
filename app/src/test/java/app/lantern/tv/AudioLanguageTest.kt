package app.lantern.tv

import app.lantern.tv.domain.AudioLanguage
import app.lantern.tv.domain.AudioLanguage.Language.ENGLISH
import app.lantern.tv.domain.AudioLanguage.Language.JAPANESE
import app.lantern.tv.domain.AudioLanguage.Language.OTHER
import app.lantern.tv.domain.StreamRequest
import app.lantern.tv.domain.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioLanguageTest {
    private val film = StreamRequest(listOf("movie"), listOf("tt1"))
    private val anime = StreamRequest(listOf("series", "anime"), listOf("mal:1:1"))

    private fun stream(title: String, detail: String? = null) =
        StreamSource(provider = "A", title = title, detail = detail, url = "https://x/v.mp4")

    private fun keeps(request: StreamRequest, title: String, detail: String? = null, name: String? = null) =
        AudioLanguage.isAllowed(stream(title, detail), AudioLanguage.allowedFor(request), name)

    @Test
    fun `untagged streams are kept`() {
        assertTrue(keeps(film, "Server 1 | 1080p WEB-DL"))
    }

    @Test
    fun `films keep English and drop other languages`() {
        assertTrue(keeps(film, "1080p English"))
        assertTrue(keeps(film, "1080p", "🇬🇧 5.1"))
        assertFalse(keeps(film, "1080p ITA"))
        assertFalse(keeps(film, "720p Hindi Dubbed"))
        assertFalse(keeps(film, "1080p", "🇫🇷 TrueFrench"))
    }

    @Test
    fun `a stream with English alongside another language is kept`() {
        assertTrue(keeps(film, "1080p ITA ENG"))
    }

    @Test
    fun `subtitle tags don't count as audio`() {
        assertTrue(keeps(film, "1080p SUB ITA"))
        assertTrue(keeps(film, "720p ESub"))
    }

    @Test
    fun `anime keeps Japanese, English and dual audio`() {
        assertTrue(keeps(anime, "1080p Japanese"))
        assertTrue(keeps(anime, "Dual Audio 1080p"))
        assertTrue(keeps(anime, "1080p Dub"))
        assertFalse(keeps(anime, "1080p Latino"))
        assertFalse(keeps(film, "1080p Japanese"))
    }

    @Test
    fun `the title's own name isn't read as a language`() {
        assertTrue(keeps(film, "The Italian Job 1080p", name = "The Italian Job"))
    }

    @Test
    fun `common words aren't mistaken for language tags`() {
        assertEquals(emptySet<AudioLanguage.Language>(), AudioLanguage.detect("Dan Da Dan S01E01 nor fin"))
    }

    @Test
    fun `detection reports every language it sees`() {
        assertEquals(setOf(ENGLISH, JAPANESE, OTHER), AudioLanguage.detect("Multi: English Japanese Spanish"))
    }
}
