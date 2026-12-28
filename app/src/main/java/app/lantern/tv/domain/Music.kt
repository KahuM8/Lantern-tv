package app.lantern.tv.domain

import kotlin.random.Random

/** The addon protocol's `{type}` for live music. Kept apart from [MediaKind] so films never see it. */
const val MUSIC_TYPE = "music"

/** One recorded concert, as listed in a music addon's catalog. */
data class Show(
    /** The addon's own id, passed back unchanged to `/stream/music/{id}.json`. */
    val id: String,
    val artist: String,
    val title: String,
    val venue: String? = null,
    val date: String? = null,
    val artworkUrl: String? = null,
    val description: String = "",
    /** Which addon listed it, so streams are asked of the same addon. */
    val addonKey: String,
) {
    /** "Venue · Date", or whichever of the two exists. */
    val where: String? get() = listOfNotNull(venue, date).joinToString("  ·  ").ifEmpty { null }
}

/** A row on the Music tab: one catalog from one addon. */
data class MusicRow(val addonKey: String, val catalogId: String, val title: String, val shows: List<Show>)

/** One song in the queue. [location] says where the audio comes from. */
data class Track(
    val title: String,
    val show: Show,
    val location: TrackLocation,
    val number: Int? = null,
)

sealed interface TrackLocation {
    /** An ordinary HTTP(S) file or stream. */
    data class Direct(val url: String, val headers: Map<String, String> = emptyMap()) : TrackLocation

    /** File [fileIndex] inside torrent [infoHash]. Only ever produced for music. */
    data class TorrentFile(val infoHash: String, val trackers: List<String>, val fileIndex: Int) : TrackLocation
}

/** What a music addon answered for one show, before any torrent is opened. */
sealed interface MusicSource {
    val label: String

    /** Tracks with direct links, in setlist order. */
    data class Tracks(override val label: String, val tracks: List<DirectTrack>) : MusicSource

    /**
     * A torrent holding the show. [fileIndex] picks one file; null means "every audio file, in order",
     * which is how most concert torrents are laid out.
     */
    data class Torrent(
        override val label: String,
        val infoHash: String,
        val trackers: List<String>,
        val fileIndex: Int?,
    ) : MusicSource

    data class DirectTrack(val title: String, val url: String, val headers: Map<String, String>)
}

/**
 * Decides which files inside a torrent may be played. Only audio is ever selected, so the torrent
 * engine can't be used as a general video downloader.
 */
object AudioFiles {
    private val audioExtensions = setOf(
        "flac", "mp3", "ogg", "oga", "opus", "m4a", "aac", "wav", "shn", "ape", "wv", "alac", "aiff", "aif",
    )

    // Players can't handle these without extra decoders; they're skipped rather than failing mid-show.
    private val unplayable = setOf("shn", "ape", "wv")

    fun isAudio(path: String): Boolean = extension(path) in audioExtensions

    fun isPlayable(path: String): Boolean = isAudio(path) && extension(path) !in unplayable

    /**
     * Returns the indices of playable audio files in setlist order. Concert torrents name tracks like
     * "gd77-05-08d1t03.flac" or "03 - Scarlet Begonias.mp3", so a natural sort keeps the running order.
     */
    fun setlist(paths: List<String>): List<Int> =
        paths.indices
            .filter { isPlayable(paths[it]) && !isJunk(paths[it]) }
            .sortedWith { a, b -> naturalCompare(paths[a], paths[b]) }

    /** A readable track title from a file path. */
    fun titleOf(path: String): String {
        val name = path.substringAfterLast('/').substringBeforeLast('.')
        return name
            .replace(Regex("""^\s*\d{1,3}\s*[-._)]\s*"""), "") // "03 - Song" → "Song"
            .replace('_', ' ')
            .trim()
            .ifEmpty { name }
    }

    private fun extension(path: String) = path.substringAfterLast('.', "").lowercase()

    // macOS resource forks and sample clips sit beside real tracks in many uploads.
    private fun isJunk(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name.startsWith("._") || path.split('/').any { it.equals("__MACOSX", ignoreCase = true) }
    }

    internal fun naturalCompare(a: String, b: String): Int {
        val chunk = Regex("""\d+|\D+""")
        val left = chunk.findAll(a.lowercase()).map { it.value }.toList()
        val right = chunk.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i]
            val y = right[i]
            val result = if (x[0].isDigit() && y[0].isDigit()) {
                x.trimStart('0').length.compareTo(y.trimStart('0').length).takeIf { it != 0 }
                    ?: x.trimStart('0').compareTo(y.trimStart('0'))
            } else {
                x.compareTo(y)
            }
            if (result != 0) return result
        }
        return left.size.compareTo(right.size)
    }
}

/** Builds play queues. Pure, so the party features can be tested without a player. */
object MusicQueue {

    /** A whole show in order, which the player plays gaplessly. */
    fun setlist(show: Show, source: MusicSource.Tracks): List<Track> =
        source.tracks.mapIndexed { index, track ->
            Track(track.title, show, TrackLocation.Direct(track.url, track.headers), number = index + 1)
        }

    /**
     * A party mix: random tracks drawn across many shows, never two from the same show in a row
     * when that can be avoided, so the room hears variety.
     */
    fun shuffleAcross(setlists: List<List<Track>>, size: Int, random: Random = Random.Default): List<Track> {
        val pools = setlists.filter { it.isNotEmpty() }.map { it.shuffled(random).toMutableList() }.toMutableList()
        val mix = mutableListOf<Track>()
        var lastShow: String? = null
        while (mix.size < size && pools.isNotEmpty()) {
            val candidates = pools.filter { it.first().show.id != lastShow }.ifEmpty { pools }
            // Drawing from the fullest shows first keeps them from being the only ones left at the end,
            // which would force the same show to play twice in a row.
            val most = candidates.maxOf { it.size }
            val pool = candidates.filter { it.size == most }.random(random)
            val track = pool.removeAt(0)
            if (pool.isEmpty()) pools.remove(pool)
            mix += track
            lastShow = track.show.id
        }
        return mix
    }
}
