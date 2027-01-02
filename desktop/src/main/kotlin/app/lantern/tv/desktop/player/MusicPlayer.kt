package app.lantern.tv.desktop.player

import app.lantern.tv.domain.MusicQueue
import app.lantern.tv.domain.MusicSource
import app.lantern.tv.domain.Track
import app.lantern.tv.domain.TrackLocation
import app.lantern.tv.player.MusicPlayRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter

data class MusicPlayerState(
    val heading: String = "",
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val error: String? = null,
) {
    val current: Track? get() = queue.getOrNull(index)
    val upNext: List<Track> get() = queue.drop(index + 1).take(3)
}

/**
 * Plays a show or a party mix with libVLC, one track after another. Direct links only: the Windows
 * app doesn't include the torrent engine, so torrent-only shows explain that instead of playing.
 */
class MusicPlayer(request: MusicPlayRequest) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val factory = MediaPlayerFactory("--no-video")
    private val player = factory.mediaPlayers().newMediaPlayer()
    private var released = false

    private val _state = MutableStateFlow(MusicPlayerState())
    val state: StateFlow<MusicPlayerState> = _state.asStateFlow()

    init {
        val (heading, queue, error) = when (request) {
            is MusicPlayRequest.Mix -> Triple(request.name, request.tracks, null)
            is MusicPlayRequest.FullShow -> when (val source = request.source) {
                is MusicSource.Tracks -> Triple(request.show.title, MusicQueue.setlist(request.show, source), null)
                is MusicSource.Torrent -> Triple(
                    request.show.title,
                    emptyList(),
                    "This show is only available as a torrent, and the Windows app plays direct links only. " +
                        "Play it on the TV or phone app instead.",
                )
            }
        }
        _state.value = MusicPlayerState(heading = heading, queue = queue, error = error)

        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) = _state.update { it.copy(isPlaying = true, isBuffering = false) }
            override fun paused(mediaPlayer: MediaPlayer) = _state.update { it.copy(isPlaying = false) }
            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) =
                _state.update { it.copy(isBuffering = newCache < 100f) }

            // Moving on has to happen off VLC's own event thread.
            override fun finished(mediaPlayer: MediaPlayer) = mediaPlayer.submit { skip(1, fromEnd = true) }
            override fun error(mediaPlayer: MediaPlayer) = mediaPlayer.submit { skip(1, fromEnd = true) }
        })

        if (queue.isNotEmpty()) playIndex(0)

        scope.launch {
            while (isActive) {
                delay(500)
                if (released) break
                val status = player.status()
                _state.update {
                    it.copy(positionMs = status.time().coerceAtLeast(0), durationMs = status.length().coerceAtLeast(0))
                }
            }
        }
    }

    private fun playIndex(index: Int) {
        if (released) return
        val track = _state.value.queue.getOrNull(index) ?: return
        _state.update { it.copy(index = index, isBuffering = true, positionMs = 0, durationMs = 0) }
        when (val location = track.location) {
            is TrackLocation.Direct ->
                player.media().play(location.url, *Vlc.headerOptions(location.headers).toTypedArray())
            // Mixes and setlists built from direct links never contain these, but skip one if it appears.
            is TrackLocation.TorrentFile -> skip(1, fromEnd = true)
        }
    }

    fun togglePlay() = player.controls().pause()

    /** [fromEnd] is set when a track ended by itself, so the queue stops at the last track. */
    fun skip(delta: Int, fromEnd: Boolean = false) {
        val s = _state.value
        val next = s.index + delta
        when {
            next in s.queue.indices -> playIndex(next)
            fromEnd -> _state.update { it.copy(isPlaying = false) }
            else -> playIndex(s.index.coerceIn(0, (s.queue.size - 1).coerceAtLeast(0)))
        }
    }

    fun jumpTo(index: Int) = playIndex(index)

    fun seekToFraction(fraction: Float) {
        if (player.status().isSeekable) player.controls().setPosition(fraction.coerceIn(0f, 1f))
    }

    fun release() {
        if (released) return
        released = true
        scope.cancel()
        player.controls().stop()
        player.release()
        factory.release()
    }
}
