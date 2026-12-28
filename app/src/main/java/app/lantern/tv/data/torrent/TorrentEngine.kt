package app.lantern.tv.data.torrent

import android.content.Context
import app.lantern.tv.domain.AudioFiles
import app.lantern.tv.domain.MusicSource
import app.lantern.tv.domain.Show
import app.lantern.tv.domain.Track
import app.lantern.tv.domain.TrackLocation
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo

/**
 * Streams audio out of music torrents. It is deliberately narrow:
 * - only the music player calls it; film and series streams never reach it
 * - only audio files are ever downloaded ([AudioFiles]); every other file is set to "skip"
 * - files live in the app's cache folder and are deleted when the queue stops
 */
class TorrentEngine(context: Context) {

    private val downloads = File(context.cacheDir, "music-torrents")
    private val metadata = File(context.cacheDir, "music-torrent-metadata")

    private val session: SessionManager by lazy {
        SessionManager(false).apply {
            val settings = SettingsPack()
                .connectionsLimit(60)
                .activeDownloads(2)
                .activeSeeds(2)
                // Seeding is limited so a party host doesn't saturate their upload while streaming.
                .uploadRateLimit(MAX_UPLOAD_BYTES_PER_SECOND)
            start(SessionParams(settings))
        }
    }

    private val open = ConcurrentHashMap<String, OpenTorrent>()

    internal class OpenTorrent(val handle: TorrentHandle, val info: TorrentInfo, val saveDir: File)

    /**
     * Fetches the torrent's file list, picks its audio files in setlist order and starts downloading
     * just those, first track first.
     */
    suspend fun openShow(source: MusicSource.Torrent, show: Show): List<Track> = withContext(Dispatchers.IO) {
        val torrent = open[source.infoHash] ?: start(source)
        val files = torrent.info.files()
        val paths = (0 until files.numFiles()).map(files::filePath)

        val chosen = when (val index = source.fileIndex) {
            null -> AudioFiles.setlist(paths)
            else -> listOf(index).filter { it in paths.indices && AudioFiles.isPlayable(paths[it]) }
        }
        if (chosen.isEmpty()) {
            stop(source.infoHash)
            throw IOException("That torrent has no audio Lantern can play, so it was skipped.")
        }

        torrent.handle.prioritizeFiles(
            Array(paths.size) { if (it in chosen) Priority.DEFAULT else Priority.IGNORE },
        )
        chosen.mapIndexed { position, fileIndex ->
            Track(
                title = AudioFiles.titleOf(paths[fileIndex]),
                show = show,
                location = TrackLocation.TorrentFile(source.infoHash, source.trackers, fileIndex),
                number = position + 1,
            )
        }
    }

    private fun start(source: MusicSource.Torrent): OpenTorrent {
        metadata.mkdirs()
        val bytes = session.fetchMagnet(magnet(source), METADATA_TIMEOUT_SECONDS, metadata)
            ?: throw IOException("Couldn't find anyone sharing that show. Try again later or pick another source.")
        val info = TorrentInfo(bytes)
        val saveDir = File(downloads, source.infoHash).apply { mkdirs() }

        // Everything starts as "skip"; openShow turns on only the audio files.
        val priorities = Array(info.numFiles()) { Priority.IGNORE }
        session.download(info, saveDir, null, priorities, null, TorrentFlags.SEQUENTIAL_DOWNLOAD)
        val handle = session.find(info.infoHash())
            ?: throw IOException("The torrent couldn't be started.")
        return OpenTorrent(handle, info, saveDir).also { open[source.infoHash] = it }
    }

    internal fun find(infoHash: String): OpenTorrent? = open[infoHash]

    /** Stops one torrent and deletes what it downloaded. */
    fun stop(infoHash: String) {
        open.remove(infoHash)?.let { session.remove(it.handle, SessionHandle.DELETE_FILES) }
        File(downloads, infoHash).deleteRecursively()
    }

    /** Called when the music player closes, so nothing stays on the device. */
    fun stopAll() {
        open.keys.toList().forEach(::stop)
        downloads.deleteRecursively()
        metadata.deleteRecursively()
    }

    private fun magnet(source: MusicSource.Torrent): String = buildString {
        append("magnet:?xt=urn:btih:").append(source.infoHash)
        source.trackers.forEach { append("&tr=").append(java.net.URLEncoder.encode(it, "UTF-8")) }
    }

    companion object {
        private const val METADATA_TIMEOUT_SECONDS = 45
        private const val MAX_UPLOAD_BYTES_PER_SECOND = 200 * 1024
    }
}
