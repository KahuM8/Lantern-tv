package app.lantern.tv.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import app.lantern.tv.PlaybackRequest
import app.lantern.tv.data.db.WatchHistory
import app.lantern.tv.data.net.HttpFetcher
import app.lantern.tv.data.net.get
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.domain.AudioLanguage
import app.lantern.tv.domain.CatalogSource
import app.lantern.tv.domain.StreamFormat
import app.lantern.tv.domain.SubtitleFormat
import app.lantern.tv.domain.SubtitleSource
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

const val SEEK_STEP_MS = 10_000L
private const val SAVE_INTERVAL_MS = 10_000L

/** One selectable audio or subtitle track. The indices point into the player's current tracks. */
data class TrackOption(val group: Int, val track: Int, val label: String, val selected: Boolean)

data class PlayerUiState(
    val title: String,
    val subtitle: String?,
    val playWhenReady: Boolean = true,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val canSeek: Boolean = false,
    val ended: Boolean = false,
    val audio: List<TrackOption> = emptyList(),
    val subtitles: List<TrackOption> = emptyList(),
    val subtitleStatus: String? = null,
    val error: String? = null,
)

private data class ExternalSubtitle(val id: String, val source: SubtitleSource, val format: SubtitleFormat)

@OptIn(UnstableApi::class)
class PlayerViewModel(
    context: Context,
    okHttp: OkHttpClient,
    private val request: PlaybackRequest,
    private val history: WatchHistory,
    private val http: HttpFetcher,
    private val appScope: CoroutineScope,
) : ViewModel() {

    private val target = request.target
    private val stream = request.stream

    private val _state = MutableStateFlow(
        PlayerUiState(
            title = target.item.title,
            subtitle = target.episode?.let { "${it.code}  ·  ${it.title}" },
        ),
    )
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    // No cache is attached to the data source, so nothing streamed is ever written to disk.
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(OkHttpDataSource.Factory(okHttp).setDefaultRequestProperties(stream.headers)),
        )
        .setRenderersFactory(DefaultRenderersFactory(context).setEnableDecoderFallback(true))
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    // Lets the system, voice assistant and remote media keys control playback.
    private val session = MediaSession.Builder(context, player).setId(UUID.randomUUID().toString()).build()

    private var externalSubtitles = stream.subtitles.mapIndexed { index, source ->
        // Addons commonly serve SRT from URLs without a file extension.
        ExternalSubtitle("ext-$index", source, SubtitleFormat.fromUrl(source.url) ?: SubtitleFormat.SRT)
    }

    /** Set after a subtitle is loaded by hand, and applied once its track shows up. */
    private var subtitleToSelect: String? = null
    private var forceHls = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            _state.update {
                it.copy(
                    playWhenReady = player.playWhenReady,
                    isPlaying = player.isPlaying,
                    isBuffering = player.playbackState == Player.STATE_BUFFERING,
                    canSeek = player.isCurrentMediaItemSeekable,
                    ended = player.playbackState == Player.STATE_ENDED,
                )
            }
            if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) && !player.playWhenReady) saveProgress()
            if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
                player.playbackState == Player.STATE_ENDED
            ) {
                saveProgress()
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (applyPendingSubtitle(tracks)) return
            _state.update {
                it.copy(audio = tracks.options(C.TRACK_TYPE_AUDIO), subtitles = tracks.options(C.TRACK_TYPE_TEXT))
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            // Some hosts serve playlists from URLs with no extension, which look like broken files.
            val unrecognised = error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
            if (unrecognised && !forceHls && StreamFormat.fromUrl(stream.url) == null) {
                forceHls = true
                load(player.currentPosition.takeIf { it > 0 } ?: request.startPositionMs)
                return
            }
            _state.update { it.copy(error = error.describe()) }
        }
    }

    init {
        // Files with several audio tracks (often tagged "MULTI") start in English, or English then
        // Japanese for anime, instead of whichever track the file lists first.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguages(
                *AudioLanguage.preferredTracks(target.item.ref.source == CatalogSource.JIKAN).toTypedArray(),
            )
            .build()
        player.addListener(listener)
        load(request.startPositionMs)
        player.playWhenReady = true
        viewModelScope.launch {
            while (isActive) {
                delay(SAVE_INTERVAL_MS)
                if (player.isPlaying) saveProgress()
            }
        }
    }

    private fun load(positionMs: Long) {
        val mimeType = when (if (forceHls) StreamFormat.HLS else StreamFormat.fromUrl(stream.url)) {
            StreamFormat.HLS -> MimeTypes.APPLICATION_M3U8
            StreamFormat.DASH -> MimeTypes.APPLICATION_MPD
            StreamFormat.PROGRESSIVE, null -> null
        }
        val item = MediaItem.Builder()
            .setUri(stream.url)
            .setMimeType(mimeType)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(target.item.title)
                    .setSubtitle(target.episode?.title)
                    .setArtworkUri(target.item.posterUrl?.let(Uri::parse))
                    .build(),
            )
            .setSubtitleConfigurations(externalSubtitles.map { it.toConfiguration() })
            .build()
        player.setMediaItem(item, positionMs)
        player.prepare()
    }

    private fun ExternalSubtitle.toConfiguration() =
        MediaItem.SubtitleConfiguration.Builder(Uri.parse(source.url))
            .setId(id)
            .setMimeType(if (format == SubtitleFormat.VTT) MimeTypes.TEXT_VTT else MimeTypes.APPLICATION_SUBRIP)
            .setLanguage(source.language)
            .setLabel(source.label)
            .build()

    // --- Controls ---

    fun togglePlay() {
        player.playWhenReady = !player.playWhenReady
    }

    fun setPlaying(playing: Boolean) {
        player.playWhenReady = playing
    }

    fun seekBy(deltaMs: Long) {
        if (!player.isCurrentMediaItemSeekable) return
        val end = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + deltaMs).coerceIn(0, end))
    }

    /** Jumps to a point in the video, given as a fraction of its length. */
    fun seekToFraction(fraction: Float) {
        val duration = player.duration
        if (!player.isCurrentMediaItemSeekable || duration == C.TIME_UNSET) return
        player.seekTo((duration * fraction.coerceIn(0f, 1f)).toLong())
    }

    fun retry() {
        _state.update { it.copy(error = null) }
        load(player.currentPosition.takeIf { it > 0 } ?: request.startPositionMs)
        player.playWhenReady = true
    }

    fun onBackground() {
        saveProgress()
        player.pause()
    }

    // --- Tracks ---

    fun selectTrack(option: TrackOption) {
        val group = player.currentTracks.groups.getOrNull(option.group) ?: return
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(group.type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.track))
            .build()
    }

    fun turnSubtitlesOff() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }

    /**
     * Loads an SRT or VTT file by URL. It is fetched once up front to confirm it really is a
     * subtitle file, because the player drops unreadable subtitles without saying why.
     */
    fun loadSubtitle(input: String) {
        val url = input.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            _state.update { it.copy(subtitleStatus = "Enter a full address starting with http:// or https://") }
            return
        }
        _state.update { it.copy(subtitleStatus = "Loading subtitles…") }
        viewModelScope.launch {
            val status = try {
                val format = SubtitleFormat.sniff(http.get(url))
                if (format == null) {
                    "That file isn't SRT or VTT."
                } else {
                    addSubtitle(url, format)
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

    private fun addSubtitle(url: String, format: SubtitleFormat) {
        val name = url.substringBefore('?').substringAfterLast('/').ifEmpty { "External file" }
        val id = "ext-${externalSubtitles.size}"
        externalSubtitles = externalSubtitles + ExternalSubtitle(id, SubtitleSource(url, label = name), format)
        subtitleToSelect = id
        // Side-loaded tracks are part of the media item, so it has to be set again.
        load(player.currentPosition)
    }

    private fun applyPendingSubtitle(tracks: Tracks): Boolean {
        val id = subtitleToSelect ?: return false
        val index = tracks.groups.indexOfFirst { group ->
            // Merged sources prefix track ids with the source index, as in "1:ext-0".
            group.type == C.TRACK_TYPE_TEXT && group.getTrackFormat(0).id?.substringAfterLast(':') == id
        }
        if (index < 0) return false
        subtitleToSelect = null
        // Changing the selection triggers another onTracksChanged, which refreshes the UI state.
        selectTrack(TrackOption(index, 0, "", selected = true))
        return true
    }

    private fun Tracks.options(type: Int): List<TrackOption> = buildList {
        groups.forEachIndexed { groupIndex, group ->
            if (group.type != type) return@forEachIndexed
            for (track in 0 until group.length) {
                if (!group.isTrackSupported(track)) continue
                val format = group.getTrackFormat(track)
                val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
                    ?.let { Locale.forLanguageTag(it).displayLanguage }
                    ?.takeIf { it.isNotBlank() }
                val channels = when (format.channelCount) {
                    1 -> "Mono"
                    2 -> "Stereo"
                    6 -> "5.1"
                    8 -> "7.1"
                    else -> null
                }
                val label = listOfNotNull(language, format.label?.takeIf { it != language }, channels)
                    .joinToString("  ·  ")
                    .ifEmpty { "Track ${size + 1}" }
                add(TrackOption(groupIndex, track, label, group.isTrackSelected(track)))
            }
        }
    }

    // --- Progress ---

    private fun saveProgress() {
        val duration = player.duration
        // Live streams have no meaningful resume point.
        if (duration == C.TIME_UNSET || duration <= 0 || player.isCurrentMediaItemLive) return
        val position = player.currentPosition
        appScope.launch { history.save(target, position, duration) }
    }

    override fun onCleared() {
        saveProgress()
        player.removeListener(listener)
        session.release()
        player.release()
    }

    private fun PlaybackException.describe(): String = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        -> "The stream's server couldn't be reached. Check your connection or pick another stream."
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        -> "The server refused this stream. The link may have expired, so try another one."
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        -> "This device can't play the stream's format. Try a lower quality."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
        -> "The link didn't return a video this player can read. Pick another stream."
        else -> "Playback stopped unexpectedly ($errorCodeName)."
    }
}
