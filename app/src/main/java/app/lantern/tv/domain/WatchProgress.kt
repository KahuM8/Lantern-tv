package app.lantern.tv.domain

data class WatchEntry(
    val videoKey: String,
    val ref: TitleRef,
    val title: String,
    val posterUrl: String?,
    val backdropUrl: String?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val positionMs: Long,
    val durationMs: Long,
    val finished: Boolean,
    val updatedAt: Long,
) {
    val fraction: Float
        get() = if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
}

object WatchRules {
    private const val FINISHED_FRACTION = 0.95
    private const val MIN_RESUME_MS = 10_000L

    fun isFinished(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && positionMs >= durationMs * FINISHED_FRACTION

    /** Where playback should start: 0 for barely-started or already-finished videos. */
    fun resumePosition(entry: WatchEntry?): Long =
        if (entry == null || entry.finished || entry.positionMs < MIN_RESUME_MS) 0L else entry.positionMs

    /** One card per title, showing its most recent video, and only if that video is part-watched. */
    fun continueWatching(entries: List<WatchEntry>): List<WatchEntry> =
        entries.groupBy { it.ref.key }
            .map { (_, sameTitle) -> sameTitle.maxBy { it.updatedAt } }
            .filter { resumePosition(it) > 0 }
            .sortedByDescending { it.updatedAt }

    /**
     * Picks the episode the main Play button should offer: the one in progress, else the one after
     * the last finished episode, else the first in the list.
     */
    fun nextUp(episodes: List<Episode>, history: List<WatchEntry>): Episode? {
        val last = history.filter { it.episode != null }.maxByOrNull { it.updatedAt }
            ?: return episodes.firstOrNull()
        val index = episodes.indexOfFirst {
            it.number == last.episode && (it.season ?: 1) == (last.season ?: 1)
        }
        if (index < 0) return episodes.firstOrNull()
        return if (last.finished) episodes.getOrElse(index + 1) { episodes[index] } else episodes[index]
    }
}

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = (total % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$seconds" else "$minutes:$seconds"
}
