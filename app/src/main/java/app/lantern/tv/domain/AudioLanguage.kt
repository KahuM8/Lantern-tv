package app.lantern.tv.domain

/**
 * Guesses a stream's audio language from its name and description, so the picker can group streams.
 * Addons have no standard field for this, so it reads the tags release names carry ("ITA",
 * "Hindi", "🇫🇷", "Dual Audio").
 */
object AudioLanguage {

    /** [MULTI] means "several audio tracks", from tags like "Multi" or "Dual Audio" that don't say which. */
    enum class Language { ENGLISH, JAPANESE, KOREAN, OTHER, MULTI }

    /** Sections of the stream picker, in the order they're shown. */
    enum class Group(val label: String) {
        ENGLISH("English"),
        JAPANESE("Japanese"),
        KOREAN("Korean"),
        UNLABELLED("Language not listed"),
        /** English alongside another language, or "Multi" files. Often Hindi dual-audio releases. */
        MIXED("Several languages"),
        OTHER("Other languages"),
    }

    /**
     * The English, Japanese and Korean sections are strict: a stream that also mentions any other language,
     * or says "Multi" or "Dual Audio", goes to [Group.MIXED] instead, so "Hindi + English" can never
     * appear under English. For anime, "Dual Audio" means Japanese and English, which still count.
     * [titleToIgnore] is the title's own name, so "The Italian Job" isn't read as Italian.
     */
    fun group(stream: StreamSource, titleToIgnore: String? = null, isAnime: Boolean = false): Group {
        val found = detect(stream.title, stream.detail, ignore = titleToIgnore, isAnime = isAnime)
        val mixed = Language.OTHER in found || Language.MULTI in found
        return when {
            found.isEmpty() -> Group.UNLABELLED
            mixed && (Language.ENGLISH in found || Language.MULTI in found) -> Group.MIXED
            mixed -> Group.OTHER
            Language.ENGLISH in found -> Group.ENGLISH
            Language.JAPANESE in found -> Group.JAPANESE
            else -> Group.KOREAN
        }
    }

    /**
     * Track languages for the player to prefer in files with several audio tracks, best first:
     * English for films and series, Japanese for anime.
     */
    fun preferredTracks(isAnime: Boolean): List<String> = if (isAnime) listOf("ja", "en") else listOf("en")

    fun detect(vararg texts: String?, ignore: String? = null, isAnime: Boolean = false): Set<Language> {
        var text = texts.filterNotNull().joinToString(" ").lowercase()
        if (!ignore.isNullOrBlank()) text = text.replace(ignore.lowercase(), " ")
        if (text.isBlank()) return emptySet()
        val found = mutableSetOf<Language>()

        // Flags are checked before words, because they sit next to each other without spaces.
        englishFlags.forEach { if (it in text) found += Language.ENGLISH }
        japaneseFlags.forEach { if (it in text) found += Language.JAPANESE }
        koreanFlags.forEach { if (it in text) found += Language.KOREAN }
        otherFlags.forEach { if (it in text) found += Language.OTHER }

        // Subtitle tags such as "SUB ITA" or "VOSTFR" say nothing about the audio, so they're removed first.
        val words = subtitleTags.fold(text) { acc, tag -> tag.replace(acc, " ") }
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.isNotEmpty() }
            .toSet()

        if (words.any { it in englishWords }) found += Language.ENGLISH
        if (words.any { it in japaneseWords }) found += Language.JAPANESE
        if (words.any { it in koreanWords }) found += Language.KOREAN
        if (words.any { it in otherWords }) found += Language.OTHER
        // A bare "Dub" means an English dub, but "Hindi Dub" or "Korean Dub" doesn't.
        if (found.all { it == Language.ENGLISH } && words.any { it in dubWords }) found += Language.ENGLISH
        // "Dual audio" anime is Japanese plus English almost without exception. Elsewhere it usually means
        // Hindi plus English, so it's treated as several unnamed languages.
        val severalTracks = "multi" in words || "multiaudio" in words || "dual" in words && "audio" in words ||
            "dualaudio" in words
        if (severalTracks) {
            if (isAnime && Language.OTHER !in found) {
                found += Language.ENGLISH
                found += Language.JAPANESE
            } else {
                found += Language.MULTI
            }
        }
        return found
    }

    private val englishWords = setOf("english", "eng", "engdub")
    private val dubWords = setOf("dub", "dubbed")
    private val japaneseWords = setOf("japanese", "jpn", "jap", "jp")
    private val koreanWords = setOf("korean", "kor")

    // Language names and the three-letter tags release groups use. "Multi" is handled separately.
    private val otherWords = setOf(
        "french", "francais", "français", "fre", "fra", "vf", "vff", "vfq", "truefrench",
        "italian", "italiano", "ita",
        "spanish", "español", "espanol", "castellano", "latino", "spa", "esp",
        "german", "deutsch", "ger", "deu",
        "portuguese", "português", "portugues", "por", "dublado", "ptbr",
        "russian", "rus", "ukrainian", "ukr", "polish", "pol", "lektor", "czech", "cze", "hungarian", "hun",
        // Short tags that are also everyday words or names ("dan", "nor", "fin", "mal") are left out.
        "dutch", "dut", "nld", "swedish", "swe", "norwegian", "danish", "finnish",
        "greek", "gre", "turkish", "tur", "arabic", "ara", "hebrew", "heb", "persian", "farsi",
        "hindi", "hin", "hind", "hindustani", "tamil", "tam", "telugu", "tel", "malayalam", "kannada", "bengali",
        "marathi", "punjabi", "urdu",
        "chinese", "chi", "mandarin", "cantonese", "thai", "tha", "vietnamese", "vie",
        "indonesian", "malay", "filipino", "tagalog",
    )

    private val subtitleTags = listOf(
        Regex("""\bsub(s|bed|titled|titles)?[\s._-]*(ita|eng|fre|fra|spa|esp|ger|por|rus|ara|multi)\b"""),
        Regex("""\b(ita|eng|fre|fra|spa|esp|ger|por|rus|ara)[\s._-]*sub(s|bed|titled|titles)?\b"""),
        Regex("""\b(vostfr|vost|esub|esubs|hardsub|softsub)\b"""),
    )

    private val englishFlags = listOf("🇬🇧", "🇺🇸", "🇦🇺", "🇨🇦", "🇳🇿", "🇮🇪")
    private val japaneseFlags = listOf("🇯🇵")
    private val koreanFlags = listOf("🇰🇷")
    private val otherFlags = listOf(
        "🇫🇷", "🇮🇹", "🇪🇸", "🇲🇽", "🇦🇷", "🇩🇪", "🇵🇹", "🇧🇷", "🇷🇺", "🇺🇦", "🇵🇱", "🇨🇿", "🇭🇺", "🇳🇱",
        "🇸🇪", "🇳🇴", "🇩🇰", "🇫🇮", "🇬🇷", "🇹🇷", "🇸🇦", "🇮🇱", "🇮🇷", "🇮🇳", "🇨🇳", "🇹🇼", "🇭🇰",
        "🇹🇭", "🇻🇳", "🇮🇩", "🇲🇾", "🇵🇭",
    )
}
