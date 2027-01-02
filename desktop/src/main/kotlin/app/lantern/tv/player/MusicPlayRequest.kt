package app.lantern.tv.player

import app.lantern.tv.domain.MusicSource
import app.lantern.tv.domain.Show
import app.lantern.tv.domain.Track

// The same hand-off the Android music player uses, so the shared MusicViewModel compiles unchanged.
sealed interface MusicPlayRequest {
    /** Play one show from start to finish. */
    data class FullShow(val show: Show, val source: MusicSource) : MusicPlayRequest

    /** A party mix that's already been put together. */
    data class Mix(val name: String, val tracks: List<Track>) : MusicPlayRequest
}
