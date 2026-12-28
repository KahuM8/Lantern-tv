package app.lantern.tv

import app.lantern.tv.domain.AudioLanguage
import app.lantern.tv.domain.AudioLanguage.Group
import app.lantern.tv.domain.AudioLanguage.Language.ENGLISH
import app.lantern.tv.domain.AudioLanguage.Language.JAPANESE
import app.lantern.tv.domain.AudioLanguage.Language.KOREAN
import app.lantern.tv.domain.AudioLanguage.Language.OTHER
import app.lantern.tv.domain.StreamSource
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioLanguageTest {
    private fun group(title: String, detail: String? = null, name: String? = null) =
        AudioLanguage.group(StreamSource(provider = "A", title = title, detail = detail, url = "https://x/v.mp4"), name)

    @Test
    fun `sections are ordered English, Japanese, Korean, unlabelled, other`() {
        assertEquals(
            listOf(Group.ENGLISH, Group.JAPANESE, Group.KOREAN, Group.UNLABELLED, Group.OTHER),
            Group.entries.sortedBy { it.ordinal },
        )
    }

    @Test
    fun `streams land in the right section`() {
        assertEquals(Group.ENGLISH, group("1080p English"))
        assertEquals(Group.ENGLISH, group("1080p", "🇬🇧 5.1"))
        assertEquals(Group.JAPANESE, group("1080p Japanese"))
        assertEquals(Group.KOREAN, group("1080p", "🇰🇷 KOR"))
        assertEquals(Group.UNLABELLED, group("Server 1 | 1080p WEB-DL"))
        assertEquals(Group.OTHER, group("1080p ITA"))
        assertEquals(Group.OTHER, group("720p Hindi Dubbed"))
    }

    @Test
    fun `a stream with English alongside another language counts as English`() {
        assertEquals(Group.ENGLISH, group("1080p ITA ENG"))
        assertEquals(Group.ENGLISH, group("Dual Audio 1080p"))
    }

    @Test
    fun `dubs only count as English when no other language is named`() {
        assertEquals(Group.ENGLISH, group("1080p Dub"))
        assertEquals(Group.KOREAN, group("Korean Dub 1080p"))
    }

    @Test
    fun `subtitle tags don't count as audio`() {
        assertEquals(Group.UNLABELLED, group("1080p SUB ITA"))
        assertEquals(Group.UNLABELLED, group("720p ESub"))
    }

    @Test
    fun `the title's own name isn't read as a language`() {
        assertEquals(Group.UNLABELLED, group("The Italian Job 1080p", name = "The Italian Job"))
    }

    @Test
    fun `common words aren't mistaken for language tags`() {
        assertEquals(emptySet<AudioLanguage.Language>(), AudioLanguage.detect("Dan Da Dan S01E01 nor fin"))
    }

    @Test
    fun `detection reports every language it sees`() {
        assertEquals(setOf(ENGLISH, JAPANESE, KOREAN, OTHER), AudioLanguage.detect("Multi: English Japanese Korean Spanish"))
    }

    @Test
    fun `anime defaults to Japanese audio, everything else to English`() {
        assertEquals(listOf("ja", "en"), AudioLanguage.preferredTracks(isAnime = true))
        assertEquals(listOf("en"), AudioLanguage.preferredTracks(isAnime = false))
    }
}
