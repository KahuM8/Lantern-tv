package app.lantern.tv.data.torrent

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

/**
 * Lets ExoPlayer read a track while it is still downloading. Reads block until the pieces covering
 * them have arrived, and every read asks libtorrent to fetch the next few pieces urgently.
 *
 * Addresses look like `lantern-torrent://{infoHash}/{fileIndex}`; see [uriFor].
 */
@OptIn(UnstableApi::class)
class TorrentDataSource(private val engine: TorrentEngine) : BaseDataSource(/* isNetwork = */ true) {

    private var uri: Uri? = null
    private var torrent: TorrentEngine.OpenTorrent? = null
    private var file: RandomAccessFile? = null
    private var fileIndex = 0
    private var fileStart = 0L // the file's offset within the whole torrent
    private var position = 0L // within the file
    private var remaining = 0L

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val infoHash = dataSpec.uri.host ?: throw IOException("Bad torrent address")
        fileIndex = dataSpec.uri.lastPathSegment?.toIntOrNull() ?: throw IOException("Bad torrent address")
        val open = engine.find(infoHash) ?: throw IOException("That show's torrent was closed.")
        torrent = open

        val files = open.info.files()
        val size = files.fileSize(fileIndex)
        fileStart = files.fileOffset(fileIndex)
        position = dataSpec.position
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) size - position else dataSpec.length
        if (position > size) throw IOException("Read past the end of the track")

        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val open = torrent ?: throw IOException("Not open")
        val pieceLength = open.info.pieceLength().toLong()

        val piece = ((fileStart + position) / pieceLength).toInt()
        awaitPiece(open, piece)

        // Never read across into a piece that may not have arrived yet.
        val pieceEnd = (piece + 1) * pieceLength - fileStart
        val toRead = minOf(length.toLong(), remaining, pieceEnd - position).toInt()
        val reader = file ?: openFile(open).also { file = it }
        reader.seek(position)
        val read = reader.read(buffer, offset, toRead)
        if (read == -1) return C.RESULT_END_OF_INPUT

        position += read
        remaining -= read
        bytesTransferred(read)
        return read
    }

    private fun awaitPiece(open: TorrentEngine.OpenTorrent, piece: Int) {
        val lastPiece = open.info.numPieces() - 1
        // Ask for this piece now and the next few soon after, so playback stays ahead of the download.
        for (ahead in 0..READ_AHEAD_PIECES) {
            val target = piece + ahead
            if (target > lastPiece) break
            if (!open.handle.havePiece(target)) open.handle.setPieceDeadline(target, ahead * 1_000)
        }
        val deadline = System.currentTimeMillis() + PIECE_TIMEOUT_MS
        while (!open.handle.havePiece(piece)) {
            if (System.currentTimeMillis() > deadline) {
                throw IOException("Nobody is sharing the next part of this track right now.")
            }
            try {
                Thread.sleep(POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException()
            }
        }
    }

    private fun openFile(open: TorrentEngine.OpenTorrent): RandomAccessFile =
        RandomAccessFile(File(open.saveDir, open.info.files().filePath(fileIndex)), "r")

    override fun getUri(): Uri? = uri

    override fun close() {
        file?.close()
        file = null
        torrent = null
        if (uri != null) {
            uri = null
            transferEnded()
        }
    }

    class Factory(private val engine: TorrentEngine) : DataSource.Factory {
        override fun createDataSource(): DataSource = TorrentDataSource(engine)
    }

    companion object {
        const val SCHEME = "lantern-torrent"
        private const val READ_AHEAD_PIECES = 8
        private const val PIECE_TIMEOUT_MS = 60_000L
        private const val POLL_MS = 100L

        fun uriFor(infoHash: String, fileIndex: Int): Uri = Uri.parse("$SCHEME://$infoHash/$fileIndex")
    }
}
