package com.boumusic.desktop.system

import com.boumusic.desktop.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.Closeable
import java.io.RandomAccessFile
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * Cliente ligero de Discord Rich Presence vía IPC local (Windows Named Pipe / Linux Unix Domain Socket).
 * Sin dependencias externas ni bibliotecas JNI; falla silenciosamente si Discord no está abierto.
 */
class DiscordRpcManager(
    private val clientId: String = "1352354021912936468"
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lock = Any()

    @Volatile
    var isEnabled: Boolean = false
        private set

    private var connection: IpcChannel? = null

    private interface IpcChannel : Closeable {
        fun write(bytes: ByteArray)
        fun readAvailable(): ByteArray
    }

    private class WindowsPipeChannel(private val raf: RandomAccessFile) : IpcChannel {
        override fun write(bytes: ByteArray) {
            raf.write(bytes)
        }
        override fun readAvailable(): ByteArray {
            val header = ByteArray(8)
            val r = raf.read(header)
            if (r < 8) return ByteArray(0)
            val len = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (len <= 0 || len > 1024 * 1024) return ByteArray(0)
            val body = ByteArray(len)
            raf.readFully(body)
            return body
        }
        override fun close() {
            try { raf.close() } catch (_: Exception) {}
        }
    }

    private class UnixSocketChannelWrapper(private val ch: SocketChannel) : IpcChannel {
        override fun write(bytes: ByteArray) {
            val buf = ByteBuffer.wrap(bytes)
            while (buf.hasRemaining()) ch.write(buf)
        }
        override fun readAvailable(): ByteArray {
            val header = ByteBuffer.allocate(8)
            var total = 0
            while (total < 8) {
                val n = ch.read(header)
                if (n <= 0) return ByteArray(0)
                total += n
            }
            header.flip()
            header.order(ByteOrder.LITTLE_ENDIAN)
            header.int // opcode
            val len = header.int
            if (len <= 0 || len > 1024 * 1024) return ByteArray(0)
            val body = ByteBuffer.allocate(len)
            while (body.hasRemaining()) {
                val n = ch.read(body)
                if (n <= 0) break
            }
            return body.array()
        }
        override fun close() {
            try { ch.close() } catch (_: Exception) {}
        }
    }

    fun setEnabled(enabled: Boolean, currentSong: Song? = null, isPlaying: Boolean = false, positionSec: Long = 0L, durationSec: Long = 0L) {
        isEnabled = enabled
        if (!enabled) {
            scope.launch { clearAndDisconnect() }
        } else if (currentSong != null) {
            updatePresence(currentSong, isPlaying, positionSec, durationSec)
        }
    }

    fun updatePresence(song: Song?, isPlaying: Boolean, positionSec: Long, durationSec: Long) {
        if (!isEnabled) return
        scope.launch {
            synchronized(lock) {
                if (!isEnabled) return@synchronized
                if (song == null) {
                    sendClearActivity()
                    return@synchronized
                }
                val ch = ensureConnected() ?: return@synchronized
                try {
                    val activity = buildActivityJson(song, isPlaying, positionSec, durationSec)
                    val payload = JSONObject().apply {
                        put("cmd", "SET_ACTIVITY")
                        put("args", JSONObject().apply {
                            put("pid", ProcessHandle.current().pid())
                            put("activity", activity)
                        })
                        put("nonce", UUID.randomUUID().toString())
                    }
                    ch.write(encodeFrame(1, payload.toString()))
                } catch (_: Exception) {
                    closeConnection()
                }
            }
        }
    }

    internal fun buildActivityJson(song: Song, isPlaying: Boolean, positionSec: Long, durationSec: Long): JSONObject {
        val nowSec = System.currentTimeMillis() / 1000L
        return JSONObject().apply {
            put("type", 2) // LISTENING
            put("details", song.title.ifBlank { "Sin título" }.take(128))
            val artistAlbum = buildString {
                append(song.artist.ifBlank { "Artista desconocido" })
                if (song.album.isNotBlank()) {
                    append(" — ")
                    append(song.album)
                }
                if (!isPlaying) append(" (En pausa)")
            }
            put("state", artistAlbum.take(128))
            if (isPlaying) {
                val startEpoch = (nowSec - positionSec.coerceAtLeast(0L)).coerceAtLeast(0L)
                val ts = JSONObject().apply {
                    put("start", startEpoch)
                    if (durationSec > positionSec && durationSec > 0L) {
                        put("end", startEpoch + durationSec)
                    }
                }
                put("timestamps", ts)
            }
        }
    }

    fun shutdown() {
        isEnabled = false
        synchronized(lock) {
            sendClearActivity()
            closeConnection()
        }
    }

    private fun clearAndDisconnect() {
        synchronized(lock) {
            sendClearActivity()
            closeConnection()
        }
    }

    private fun sendClearActivity() {
        val ch = connection ?: return
        try {
            val payload = JSONObject().apply {
                put("cmd", "SET_ACTIVITY")
                put("args", JSONObject().apply {
                    put("pid", ProcessHandle.current().pid())
                    put("activity", JSONObject.NULL)
                })
                put("nonce", UUID.randomUUID().toString())
            }
            ch.write(encodeFrame(1, payload.toString()))
        } catch (_: Exception) {
            closeConnection()
        }
    }

    private fun ensureConnected(): IpcChannel? {
        connection?.let { return it }
        val isWindows = System.getProperty("os.name", "").lowercase().contains("windows")
        val opened = if (isWindows) openWindowsPipe() else openUnixSocket()
        if (opened != null) {
            try {
                val handshake = JSONObject().apply {
                    put("v", 1)
                    put("client_id", clientId)
                }
                opened.write(encodeFrame(0, handshake.toString()))
                opened.readAvailable()
                connection = opened
                return opened
            } catch (_: Exception) {
                opened.close()
            }
        }
        return null
    }

    private fun openWindowsPipe(): IpcChannel? {
        for (i in 0..9) {
            try {
                val raf = RandomAccessFile("\\\\.\\pipe\\discord-ipc-$i", "rw")
                return WindowsPipeChannel(raf)
            } catch (_: Exception) {}
        }
        return null
    }

    private fun openUnixSocket(): IpcChannel? {
        val bases = listOfNotNull(
            System.getenv("XDG_RUNTIME_DIR"),
            System.getenv("TMPDIR"),
            System.getenv("TMP"),
            "/tmp"
        ).distinct()

        for (base in bases) {
            val dirs = listOf(base, "$base/app/com.discordapp.Discord", "$base/snap.discord")
            for (d in dirs) {
                for (i in 0..9) {
                    val p = Path.of(d, "discord-ipc-$i")
                    if (Files.exists(p)) {
                        try {
                            val ch = SocketChannel.open(StandardProtocolFamily.UNIX)
                            ch.connect(UnixDomainSocketAddress.of(p))
                            return UnixSocketChannelWrapper(ch)
                        } catch (_: Exception) {}
                    }
                }
            }
        }
        return null
    }

    private fun closeConnection() {
        try { connection?.close() } catch (_: Exception) {}
        connection = null
    }

    internal fun encodeFrame(opcode: Int, jsonPayload: String): ByteArray {
        val data = jsonPayload.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(8 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(opcode)
        buf.putInt(data.size)
        buf.put(data)
        return buf.array()
    }
}
