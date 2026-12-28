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
    private fun group(title: String, detail: String? = null, name: String? = null, anime: Boolean = false) =
        AudioLanguage.group(
            StreamSource(provider = "A", title = title, detail = detail, url = "https://x/v.mp4"), name, anime,
        )

    @Test
    fun `sections are ordered English, Japanese, Korean, unlabelled, other`() {
        assertEquals(
            listOf(Group.ENGLISH, Group.JAPANESE, Group.KOREAN, Group.UNLABELLED, Group.MIXED, Group.OTHER),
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
    fun `Hindi never reaches the English section`() {
        listOf(
            "1080p Hindi English",
            "Movie (2024) [Hindi + English] 1080p",
            "1080p HIN-ENG DD5.1",
            "Dual Audio 1080p",
            "1080p [Multi Audio] ENG",
            "MULTI 1080p",
        ).forEach { assertEquals(it, Group.MIXED, group(it)) }
        assertEquals(Group.MIXED, group("1080p English", "🇮🇳 🇬🇧"))
        assertEquals(Group.OTHER, group("720p Hindi"))
    }

    @Test
    fun `English with any other language is mixed`() {
        assertEquals(Group.MIXED, group("1080p ITA ENG"))
    }

    @Test
    fun `anime dual audio still counts as English`() {
        assertEquals(Group.ENGLISH, group("Dual Audio 1080p", anime = true))
        assertEquals(Group.MIXED, group("Dual Audio Hindi 1080p", anime = true))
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
        assertEquals(
            setOf(ENGLISH, JAPANESE, KOREAN, OTHER, AudioLanguage.Language.MULTI),
            AudioLanguage.detect("Multi: English Japanese Korean Spanish"),
        )
    }

    @Test
    fun `anime defaults to Japanese audio, everything else to English`() {
        assertEquals(listOf("ja", "en"), AudioLanguage.preferredTracks(isAnime = true))
        assertEquals(listOf("en"), AudioLanguage.preferredTracks(isAnime = false))
    }
}
