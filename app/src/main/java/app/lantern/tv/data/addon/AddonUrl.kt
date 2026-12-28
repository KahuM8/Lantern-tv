package app.lantern.tv.data.addon

import app.lantern.tv.data.net.urlEncode
import java.net.URI

/**
 * An addon's location, normalised so the same addon can't be added twice under different spellings.
 * [base] never ends in a slash. [query] keeps any configuration token, including its leading `?`.
 */
data class AddonUrl(val base: String, val query: String = "") {
    val manifest: String get() = "$base/manifest.json$query"

    /** Stable text form for storage. [parse] accepts it unchanged. */
    val stored: String get() = manifest

    val host: String get() = URI(base).host.orEmpty()

    /** `{addonUrl}/stream/{type}/{id}.json` */
    fun stream(type: String, id: String): String =
        "$base/stream/${segment(type)}/${segment(id)}.json$query"

    /** `{addonUrl}/catalog/{type}/{id}.json` */
    fun catalog(type: String, id: String): String =
        "$base/catalog/${segment(type)}/${segment(id)}.json$query"

    companion object {
        // A colon is legal inside a path segment, and simple static hosts expect it unescaped.
        private fun segment(value: String) = urlEncode(value).replace("%3A", ":")

        /** @throws IllegalArgumentException with a message suitable for showing to the user. */
        fun parse(input: String): AddonUrl {
            val trimmed = input.trim()
            require(trimmed.isNotEmpty()) { "Enter an addon URL." }
            val withScheme = when {
                trimmed.startsWith("stremio://", ignoreCase = true) -> "https://" + trimmed.substring(10)
                "://" in trimmed -> trimmed
                isLocalHost(trimmed.substringBefore('/').substringBefore(':')) -> "http://$trimmed"
                else -> "https://$trimmed"
            }
            val uri = runCatching { URI(withScheme) }.getOrNull()
            requireNotNull(uri) { "That doesn't look like a web address." }
            val scheme = uri.scheme?.lowercase()
            require(scheme == "http" || scheme == "https") { "Addon URLs must start with http:// or https://" }
            val host = uri.host
            require(!host.isNullOrBlank()) { "That doesn't look like a web address." }

            val port = if (uri.port == -1) "" else ":${uri.port}"
            val userInfo = uri.rawUserInfo?.let { "$it@" }.orEmpty()
            val path = uri.rawPath.orEmpty().removeSuffix("/manifest.json").trimEnd('/')
            return AddonUrl(
                base = "$scheme://$userInfo${host.lowercase()}$port$path",
                query = uri.rawQuery?.let { "?$it" }.orEmpty(),
            )
        }

        private fun isLocalHost(host: String): Boolean =
            host.equals("localhost", ignoreCase = true) ||
                host.endsWith(".local", ignoreCase = true) ||
                Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host)
    }
}
