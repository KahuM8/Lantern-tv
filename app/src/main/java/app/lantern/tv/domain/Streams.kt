package app.lantern.tv.domain

/**
 * What we want to watch, expressed in the addon protocol's terms.
 * Both lists are ordered by preference; each addon answers the first combination it supports.
 */
data class StreamRequest(
    val types: List<String>,
    val ids: List<String>,
    /** The title's own name, so language detection can ignore it. */
    val title: String? = null,
)

enum class Quality(val label: String, val rank: Int) {
    UHD("4K", 5),
    QHD("1440p", 4),
    FHD("1080p", 3),
    HD("720p", 2),
    SD("SD", 1),
    UNKNOWN("Auto", 0);

    companion object {
        private val patterns = listOf(
            UHD to Regex("""(?<![a-z0-9])(2160p?|4k|uhd)(?![a-z0-9])""", RegexOption.IGNORE_CASE),
            QHD to Regex("""(?<![a-z0-9])(1440p?|2k|qhd)(?![a-z0-9])""", RegexOption.IGNORE_CASE),
            FHD to Regex("""(?<![a-z0-9])(1080[pi]?|fhd|full ?hd)(?![a-z0-9])""", RegexOption.IGNORE_CASE),
            HD to Regex("""(?<![a-z0-9])(720p?|hd)(?![a-z0-9])""", RegexOption.IGNORE_CASE),
            SD to Regex("""(?<![a-z0-9])(576p?|540p?|480p?|360p?|sd)(?![a-z0-9])""", RegexOption.IGNORE_CASE),
        )

        /** Finds the first resolution tag in free text such as "Server 2 | 1080p WEB". */
        fun detect(vararg texts: String?): Quality {
            for (text in texts) {
                if (text.isNullOrBlank()) continue
                patterns.firstOrNull { (_, regex) -> regex.containsMatchIn(text) }?.let { return it.first }
            }
            return UNKNOWN
        }
    }
}

data class SubtitleSource(val url: String, val language: String? = null, val label: String? = null)

data class StreamSource(
    val provider: String,
    val title: String,
    val detail: String? = null,
    val url: String,
    val quality: Quality = Quality.UNKNOWN,
    val subtitles: List<SubtitleSource> = emptyList(),
    /** Extra HTTP headers the host requires, sent with every media request. */
    val headers: Map<String, String> = emptyMap(),
    /** Which section of the stream picker it belongs in. */
    val audio: AudioLanguage.Group = AudioLanguage.Group.UNLABELLED,
)

enum class SubtitleFormat {
    SRT, VTT;

    companion object {
        fun fromUrl(url: String): SubtitleFormat? {
            val path = url.substringBefore('#').substringBefore('?').lowercase()
            return when {
                path.endsWith(".vtt") || path.endsWith(".webvtt") -> VTT
                path.endsWith(".srt") -> SRT
                else -> null
            }
        }

        private val srtCue = Regex("""\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}\s*-->\s*\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}""")

        /** Identifies a subtitle file by its contents, or returns null if it isn't one. */
        fun sniff(text: String): SubtitleFormat? {
            val body = text.removePrefix("\uFEFF").trimStart()
            return when {
                body.startsWith("WEBVTT") -> VTT
                srtCue.containsMatchIn(body.take(4096)) -> SRT
                else -> null
            }
        }
    }
}

enum class StreamFormat {
    HLS, DASH, PROGRESSIVE;

    companion object {
        /** Returns null when the URL gives no hint and the player should work it out. */
        fun fromUrl(url: String): StreamFormat? {
            val path = url.substringBefore('#').substringBefore('?').lowercase()
            return when {
                path.endsWith(".m3u8") || path.endsWith(".m3u") -> HLS
                path.endsWith(".mpd") -> DASH
                listOf(".mp4", ".m4v", ".mkv", ".webm", ".mov", ".ts").any(path::endsWith) -> PROGRESSIVE
                else -> null
            }
        }
    }
}

/** The movie or episode the user picked, with everything history and the player need. */
data class PlayTarget(val item: CatalogItem, val episode: Episode?, val streamIds: List<String>) {
    val videoKey: String get() = videoKey(item.ref, episode?.season, episode?.number)

    val request: StreamRequest
        get() = StreamRequest(
            types = buildList {
                add(item.ref.kind.path)
                if (item.ref.source == CatalogSource.JIKAN) add("anime")
            },
            ids = streamIds,
            title = item.title,
        )
}

fun videoKey(ref: TitleRef, season: Int?, episode: Int?): String =
    if (episode == null) ref.key else "${ref.key}/s${season ?: 1}e$episode"
