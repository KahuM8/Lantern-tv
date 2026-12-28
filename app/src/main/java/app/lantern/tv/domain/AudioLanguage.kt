package app.lantern.tv.domain

/**
 * Guesses a stream's audio language from its name and description, and decides whether to show it.
 * Addons have no standard field for this, so it reads the tags release names carry ("ITA",
 * "Hindi", "🇫🇷", "Dual Audio"). Streams with no language tag are kept: most English releases
 * don't say they're English.
 */
object AudioLanguage {

    enum class Language { ENGLISH, JAPANESE, OTHER }

    /** Films and series keep English. Anime keeps English and Japanese. */
    fun allowedFor(request: StreamRequest): Set<Language> =
        if ("anime" in request.types) setOf(Language.ENGLISH, Language.JAPANESE) else setOf(Language.ENGLISH)

    /** Track languages for the player to prefer, as ISO 639 codes, best first. */
    fun preferredTracks(isAnime: Boolean): List<String> = if (isAnime) listOf("en", "ja") else listOf("en")

    /** [titleToIgnore] is the film or show's own name, so "The Italian Job" isn't read as Italian. */
    fun isAllowed(stream: StreamSource, allowed: Set<Language>, titleToIgnore: String? = null): Boolean {
        val found = detect(stream.title, stream.detail, ignore = titleToIgnore)
        return found.isEmpty() || found.any { it in allowed }
    }

    fun detect(vararg texts: String?, ignore: String? = null): Set<Language> {
        var text = texts.filterNotNull().joinToString(" ").lowercase()
        if (!ignore.isNullOrBlank()) text = text.replace(ignore.lowercase(), " ")
        if (text.isBlank()) return emptySet()
        val found = mutableSetOf<Language>()

        // Flags are checked before words, because they sit next to each other without spaces.
        englishFlags.forEach { if (it in text) found += Language.ENGLISH }
        japaneseFlags.forEach { if (it in text) found += Language.JAPANESE }
        otherFlags.forEach { if (it in text) found += Language.OTHER }

        // Subtitle tags such as "SUB ITA" or "VOSTFR" say nothing about the audio, so they're removed first.
        val words = subtitleTags.fold(text) { acc, tag -> tag.replace(acc, " ") }
            .split(Regex("""[^\p{L}\p{N}]+"""))
            .filter { it.isNotEmpty() }
            .toSet()

        if (words.any { it in englishWords }) found += Language.ENGLISH
        if (words.any { it in japaneseWords }) found += Language.JAPANESE
        if (words.any { it in otherWords }) found += Language.OTHER
        // A bare "Dub" means an English dub, but "Hindi Dub" doesn't.
        if (Language.OTHER !in found && words.any { it in dubWords }) found += Language.ENGLISH
        // "Dual audio" anime releases are Japanese plus English almost without exception.
        if ("dual" in words && "audio" in words) {
            found += Language.ENGLISH
            found += Language.JAPANESE
        }
        return found
    }

    private val englishWords = setOf("english", "eng", "engdub")
    private val dubWords = setOf("dub", "dubbed")
    private val japaneseWords = setOf("japanese", "jpn", "jap", "jp")

    // Language names and the three-letter tags release groups use. "multi" is left out on purpose:
    // those files usually include the original audio, and the player picks English from them.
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
        "hindi", "hin", "tamil", "tam", "telugu", "tel", "malayalam", "kannada", "bengali",
        "marathi", "punjabi", "urdu",
        "korean", "kor", "chinese", "chi", "mandarin", "cantonese", "thai", "tha", "vietnamese", "vie",
        "indonesian", "malay", "filipino", "tagalog",
    )

    private val subtitleTags = listOf(
        Regex("""\bsub(s|bed|titled|titles)?[\s._-]*(ita|eng|fre|fra|spa|esp|ger|por|rus|ara|multi)\b"""),
        Regex("""\b(ita|eng|fre|fra|spa|esp|ger|por|rus|ara)[\s._-]*sub(s|bed|titled|titles)?\b"""),
        Regex("""\b(vostfr|vost|esub|esubs|hardsub|softsub)\b"""),
    )

    private val englishFlags = listOf("🇬🇧", "🇺🇸", "🇦🇺", "🇨🇦", "🇳🇿", "🇮🇪")
    private val japaneseFlags = listOf("🇯🇵")
    private val otherFlags = listOf(
        "🇫🇷", "🇮🇹", "🇪🇸", "🇲🇽", "🇦🇷", "🇩🇪", "🇵🇹", "🇧🇷", "🇷🇺", "🇺🇦", "🇵🇱", "🇨🇿", "🇭🇺", "🇳🇱",
        "🇸🇪", "🇳🇴", "🇩🇰", "🇫🇮", "🇬🇷", "🇹🇷", "🇸🇦", "🇮🇱", "🇮🇷", "🇮🇳", "🇰🇷", "🇨🇳", "🇹🇼", "🇭🇰",
        "🇹🇭", "🇻🇳", "🇮🇩", "🇲🇾", "🇵🇭",
    )
}
