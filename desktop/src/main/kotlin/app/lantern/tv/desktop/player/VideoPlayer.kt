package app.lantern.tv.desktop.player

import app.lantern.tv.data.db.WatchHistory
import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.get
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.desktop.PlaybackRequest
import app.lantern.tv.domain.AudioLanguage
import app.lantern.tv.domain.CatalogSource
import app.lantern.tv.domain.SubtitleFormat
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseMotionAdapter
import javax.swing.Timer
import kotlinx.coroutines.CancellationException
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
import uk.co.caprica.vlcj.media.MediaSlaveType
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import uk.co.caprica.vlcj.player.base.TrackType
import uk.co.caprica.vlcj.player.component.EmbeddedMediaPlayerComponent

const val SEEK_STEP_MS = 10_000L
private const val SAVE_INTERVAL_MS = 10_000L

/** One audio or subtitle track as VLC lists it. [id] -1 means "off" for subtitles. */
data class TrackOption(val id: Int, val label: String, val selected: Boolean)

data class PlayerUiState(
    val title: String,
    val subtitle: String?,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val canSeek: Boolean = false,
    val ended: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Int = 100,
    val muted: Boolean = false,
    val audio: List<TrackOption> = emptyList(),
    val subtitles: List<TrackOption> = emptyList(),
    val subtitleStatus: String? = null,
    val error: String? = null,
)

/**
 * Plays one stream with libVLC into a Swing component that the player screen embeds.
 * The desktop counterpart of the Android PlayerViewModel: same progress rules, same track
 * preferences, same subtitle checks.
 */
class VideoPlayer(
    private val request: PlaybackRequest,
    private val history: WatchHistory,
    private val http: HttpFetcher,
    private val appScope: CoroutineScope,
    onVideoClick: () -> Unit,
    onVideoDoubleClick: () -> Unit,
    onMouseMoved: () -> Unit,
) {
    private val target = request.target
    private val stream = request.stream
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(
        PlayerUiState(
            title = target.item.title,
            subtitle = target.episode?.let { "${it.code}  ·  ${it.title}" },
        ),
    )
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    val component = EmbeddedMediaPlayerComponent()
    private val player = component.mediaPlayer()

    private var released = false

    init {
        // Let Lantern, not VLC, handle the keyboard and mouse, so shortcuts work over the video.
        player.input().enableKeyInputHandling(false)
        player.input().enableMouseInputHandling(false)
        val surface = component.videoSurfaceComponent()
        surface.isFocusable = false
        component.isFocusable = false
        // A single click pauses, but only once it's clear it wasn't the start of a double-click.
        val singleClick = Timer(250) { onVideoClick() }.apply { isRepeats = false }
        surface.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                when (e.clickCount) {
                    1 -> singleClick.restart()
                    2 -> {
                        singleClick.stop()
                        onVideoDoubleClick()
                    }
                }
            }
        })
        surface.addMouseMotionListener(object : MouseMotionAdapter() {
            override fun mouseMoved(e: MouseEvent) = onMouseMoved()
        })

        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) =
                _state.update { it.copy(isPlaying = true, isBuffering = false, ended = false, error = null) }

            override fun paused(mediaPlayer: MediaPlayer) {
                _state.update { it.copy(isPlaying = false) }
                mediaPlayer.submit { saveProgress() }
            }

            override fun buffering(mediaPlayer: MediaPlayer, newCache: Float) =
                _state.update { it.copy(isBuffering = newCache < 100f) }

            override fun finished(mediaPlayer: MediaPlayer) {
                mediaPlayer.submit { saveProgress(atEnd = true) }
                _state.update { it.copy(isPlaying = false, ended = true) }
            }

            override fun error(mediaPlayer: MediaPlayer) = _state.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    error = "This stream couldn't be played. The link may have expired, or the server refused it. " +
                        "Try again, or pick another stream.",
                )
            }

            // Calls back into VLC have to leave VLC's own event thread.
            override fun elementaryStreamAdded(mediaPlayer: MediaPlayer, type: TrackType, id: Int) =
                refreshTracksLater()

            override fun elementaryStreamDeleted(mediaPlayer: MediaPlayer, type: TrackType, id: Int) =
                refreshTracksLater()

            override fun elementaryStreamSelected(mediaPlayer: MediaPlayer, type: TrackType, id: Int) =
                refreshTracksLater()
        })
    }

    /** Starts playback. Called once the component is on screen, because VLC needs a window to draw into. */
    fun start() {
        load(request.startPositionMs)
        scope.launch {
            var sinceSave = 0L
            while (isActive) {
                delay(500)
                if (released) break
                val status = player.status()
                val length = status.length()
                _state.update {
                    it.copy(
                        positionMs = status.time().coerceAtLeast(0),
                        durationMs = length.coerceAtLeast(0),
                        canSeek = status.isSeekable,
                        volume = player.audio().volume().coerceAtLeast(0),
                        muted = player.audio().isMute,
                    )
                }
                sinceSave += 500
                if (sinceSave >= SAVE_INTERVAL_MS) {
                    sinceSave = 0
                    if (status.isPlaying) saveProgress()
                }
            }
        }
    }

    private fun load(positionMs: Long) {
        val options = buildList {
            add(":network-caching=1500")
            if (positionMs > 0) add(":start-time=${positionMs / 1000.0}")
            Vlc.languageOption(AudioLanguage.preferredTracks(target.item.ref.source == CatalogSource.JIKAN))?.let(::add)
            addAll(Vlc.headerOptions(stream.headers))
        }
        _state.update { it.copy(isBuffering = true, error = null, ended = false) }
        player.media().prepare(stream.url, *options.toTypedArray())
        stream.subtitles.forEach { player.media().addSlave(MediaSlaveType.SUBTITLE, it.url, false) }
        player.controls().play()
    }

    // --- Controls ---

    fun togglePlay() {
        val s = _state.value
        when {
            s.ended -> load(0)
            s.error != null -> retry()
            else -> player.controls().pause() // VLC's pause toggles.
        }
    }

    fun seekBy(deltaMs: Long) {
        if (!player.status().isSeekable) return
        val length = player.status().length().takeIf { it > 0 } ?: Long.MAX_VALUE
        player.controls().setTime((player.status().time() + deltaMs).coerceIn(0, length))
    }

    fun seekToFraction(fraction: Float) {
        if (!player.status().isSeekable) return
        player.controls().setPosition(fraction.coerceIn(0f, 1f))
    }

    fun setVolume(volume: Int) {
        player.audio().setVolume(volume.coerceIn(0, 150))
        if (player.audio().isMute) player.audio().setMute(false)
    }

    fun toggleMute() = player.audio().mute()

    fun retry() {
        val resumeAt = _state.value.positionMs.takeIf { it > 0 } ?: request.startPositionMs
        load(resumeAt)
    }

    // --- Tracks ---

    private fun refreshTracksLater() {
        player.submit {
            if (released) return@submit
            val audioId = player.audio().track()
            val subId = player.subpictures().track()
            val audio = player.audio().trackDescriptions()
                .filter { it.id() >= 0 }
                .map { TrackOption(it.id(), it.description().ifBlank { "Track ${it.id()}" }, it.id() == audioId) }
            val subtitles = player.subpictures().trackDescriptions()
                .map {
                    val label = if (it.id() < 0) "Off" else it.description().ifBlank { "Subtitles ${it.id()}" }
                    TrackOption(it.id(), label, it.id() == subId)
                }
            _state.update { it.copy(audio = audio, subtitles = subtitles) }
        }
    }

    fun selectAudio(option: TrackOption) {
        player.audio().setTrack(option.id)
        refreshTracksLater()
    }

    fun selectSubtitle(option: TrackOption) {
        player.subpictures().setTrack(option.id)
        refreshTracksLater()
    }

    /**
     * Loads an SRT or VTT file by URL. It's fetched once first to check it really is a subtitle file,
     * because VLC drops unreadable subtitles without saying why.
     */
    fun loadSubtitle(input: String) {
        val url = input.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            _state.update { it.copy(subtitleStatus = "Enter a full address starting with http:// or https://") }
            return
        }
        _state.update { it.copy(subtitleStatus = "Loading subtitles…") }
        scope.launch {
            val status = try {
                if (SubtitleFormat.sniff(http.get(url)) == null) {
                    "That file isn't SRT or VTT."
                } else {
                    player.media().addSlave(MediaSlaveType.SUBTITLE, url, true)
                    "Subtitles loaded."
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.userMessage()
            }
            _state.update { it.copy(subtitleStatus = status) }
        }
    }

    // --- Progress ---

    private fun saveProgress(atEnd: Boolean = false) {
        if (released) return
        val duration = player.status().length()
        if (duration <= 0) return // Live streams have no meaningful resume point.
        val position = if (atEnd) duration else player.status().time()
        appScope.launch { history.save(target, position, duration) }
    }

    fun release() {
        if (released) return
        saveProgress()
        released = true
        scope.cancel()
        component.release()
    }
}
