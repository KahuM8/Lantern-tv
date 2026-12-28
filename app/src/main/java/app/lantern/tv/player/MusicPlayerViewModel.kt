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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import app.lantern.tv.data.net.userMessage
import app.lantern.tv.data.torrent.TorrentDataSource
import app.lantern.tv.data.torrent.TorrentEngine
import app.lantern.tv.domain.MusicSource
import app.lantern.tv.domain.Show
import app.lantern.tv.domain.Track
import app.lantern.tv.domain.TrackLocation
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** What the Music tab hands the player. */
sealed interface MusicPlayRequest {
    /** Play one show from start to finish. */
    data class FullShow(val show: Show, val source: MusicSource) : MusicPlayRequest

    /** A party mix that's already been put together. */
    data class Mix(val name: String, val tracks: List<Track>) : MusicPlayRequest
}

data class MusicPlayerState(
    val heading: String = "",
    val queue: List<Track> = emptyList(),
    val index: Int = 0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val shuffle: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    /** Shown while a torrent's file list is fetched, which can take a while. */
    val preparing: String? = null,
    val error: String? = null,
) {
    val current: Track? get() = queue.getOrNull(index)
    val upNext: List<Track> get() = queue.drop(index + 1).take(3)
}

@OptIn(UnstableApi::class)
class MusicPlayerViewModel(
    context: Context,
    okHttp: OkHttpClient,
    private val request: MusicPlayRequest,
    private val torrents: TorrentEngine,
) : ViewModel() {

    private val _state = MutableStateFlow(MusicPlayerState())
    val state: StateFlow<MusicPlayerState> = _state.asStateFlow()

    private val httpSource = OkHttpDataSource.Factory(okHttp).setDefaultRequestProperties(firstHeaders())

    // A playlist (rather than one item at a time) is what makes ExoPlayer play tracks gaplessly.
    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(RoutingDataSource.Factory(httpSource, torrents)))
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    private val session = MediaSession.Builder(context, player).setId(UUID.randomUUID().toString()).build()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()

        override fun onPlayerError(error: PlaybackException) {
            // One bad track shouldn't end the party: note it and move on.
            if (player.hasNextMediaItem()) {
                player.seekToNextMediaItem()
                player.prepare()
                player.play()
            } else {
                _state.update { it.copy(error = error.cause?.userMessage() ?: "This track couldn't be played.") }
            }
        }
    }

    init {
        player.addListener(listener)
        viewModelScope.launch { start() }
        viewModelScope.launch {
            while (isActive) {
                delay(500)
                refresh()
            }
        }
    }

    private suspend fun start() {
        val (heading, tracks) = try {
            when (request) {
                is MusicPlayRequest.Mix -> request.name to request.tracks
                is MusicPlayRequest.FullShow -> request.show.artist to tracksFor(request.show, request.source)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(preparing = null, error = e.userMessage()) }
            return
        }
        _state.update { it.copy(heading = heading, queue = tracks, preparing = null) }
        player.setMediaItems(tracks.map(::toMediaItem))
        player.prepare()
        player.play()
    }

    private suspend fun tracksFor(show: Show, source: MusicSource): List<Track> = when (source) {
        is MusicSource.Tracks -> app.lantern.tv.domain.MusicQueue.setlist(show, source)
        is MusicSource.Torrent -> {
            _state.update { it.copy(preparing = "Finding people sharing this show…") }
            torrents.openShow(source, show)
        }
    }

    private fun toMediaItem(track: Track): MediaItem {
        val uri = when (val location = track.location) {
            is TrackLocation.Direct -> Uri.parse(location.url)
            is TrackLocation.TorrentFile -> TorrentDataSource.uriFor(location.infoHash, location.fileIndex)
        }
        return MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.show.artist)
                    .setAlbumTitle(track.show.title)
                    .setTrackNumber(track.number)
                    .setArtworkUri(track.show.artworkUrl?.let(Uri::parse))
                    .build(),
            )
            .build()
    }

    private fun refresh() {
        _state.update {
            it.copy(
                index = player.currentMediaItemIndex,
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING,
                shuffle = player.shuffleModeEnabled,
                positionMs = player.currentPosition,
                durationMs = player.duration.takeIf { d -> d != C.TIME_UNSET } ?: 0,
            )
        }
    }

    // --- Controls ---

    fun togglePlay() {
        player.playWhenReady = !player.playWhenReady
    }

    fun next() = player.seekToNextMediaItem()

    fun previous() = player.seekToPrevious()

    fun jumpTo(index: Int) {
        player.seekTo(index, 0)
        player.play()
    }

    /** Shuffles within the current queue; the mix itself is already shuffled across shows. */
    fun toggleShuffle() {
        player.shuffleModeEnabled = !player.shuffleModeEnabled
    }

    fun retry() {
        _state.update { it.copy(error = null) }
        if (player.mediaItemCount == 0) {
            viewModelScope.launch { start() }
        } else {
            player.prepare()
            player.play()
        }
    }

    private fun firstHeaders(): Map<String, String> {
        val source = (request as? MusicPlayRequest.FullShow)?.source as? MusicSource.Tracks
        return source?.tracks?.firstOrNull()?.headers.orEmpty()
    }

    override fun onCleared() {
        player.removeListener(listener)
        session.release()
        player.release()
        // Deletes any downloaded audio, keeping the "no media on disk" promise once the music stops.
        torrents.stopAll()
    }
}

/** Sends torrent addresses to [TorrentDataSource] and everything else over HTTP. */
@OptIn(UnstableApi::class)
private class RoutingDataSource(
    private val http: DataSource,
    private val torrent: DataSource,
) : DataSource {
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        http.addTransferListener(transferListener)
        torrent.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val target = if (dataSpec.uri.scheme == TorrentDataSource.SCHEME) torrent else http
        active = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        requireNotNull(active) { "Not open" }.read(buffer, offset, length)

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()

    override fun close() {
        active?.close()
        active = null
    }

    class Factory(private val http: DataSource.Factory, private val engine: TorrentEngine) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            RoutingDataSource(http.createDataSource(), TorrentDataSource(engine))
    }
}
