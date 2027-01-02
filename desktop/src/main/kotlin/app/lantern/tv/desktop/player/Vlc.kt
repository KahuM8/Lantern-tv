package app.lantern.tv.desktop.player

import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery

/**
 * Lantern plays video with VLC's engine (libVLC), which reads almost any format, including the MKV,
 * HEVC, AC3 and DTS files a browser-style player can't. It uses the VLC that's installed on the PC.
 */
object Vlc {
    /** True once libVLC has been found. Checked once, on first use. */
    val available: Boolean by lazy { runCatching { NativeDiscovery().discover() }.getOrDefault(false) }

    const val DOWNLOAD_URL = "https://www.videolan.org/vlc/"

    const val MISSING_MESSAGE =
        "Lantern plays video with VLC, which isn't installed on this PC. Install the 64-bit VLC from " +
            "videolan.org, then restart Lantern."

    /**
     * libVLC can't send arbitrary HTTP headers, but it can send the two that hosts check most often.
     * Returns the media options for them.
     */
    fun headerOptions(headers: Map<String, String>): List<String> = buildList {
        headers.forEach { (name, value) ->
            when (name.lowercase()) {
                "referer", "referrer" -> add(":http-referrer=$value")
                "user-agent" -> add(":http-user-agent=$value")
            }
        }
    }

    /** Maps the two-letter codes the Android player prefers to the codes VLC's option expects. */
    fun languageOption(codes: List<String>): String? {
        val vlcCodes = codes.map {
            when (it) {
                "en" -> "eng"
                "ja" -> "jpn"
                "ko" -> "kor"
                else -> it
            }
        }
        return if (vlcCodes.isEmpty()) null else ":audio-language=${vlcCodes.joinToString(",")}"
    }
}
