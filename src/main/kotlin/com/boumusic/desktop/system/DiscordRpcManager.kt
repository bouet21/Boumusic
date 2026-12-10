package com.boumusic.desktop.system

import com.boumusic.desktop.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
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

sealed class DiscordRpcStatus {
    object Disabled : DiscordRpcStatus()
    object NeedsClientId : DiscordRpcStatus()
    object WaitingForDiscord : DiscordRpcStatus()
    data class Connected(val username: String?) : DiscordRpcStatus()
    data class Error(val message: String) : DiscordRpcStatus()
}

/**
 * Cliente nativo de Discord Rich Presence vía IPC local (Windows Named Pipe / Linux Unix Domain Socket).
 * - Usa timestamps en milisegundos (especificación Discord IPC para Activity Type 2 = Listening).
 * - Valida la respuesta READY / ERROR / CLOSE de Discord y expone estado en tiempo real.
 * - Reconecta automáticamente si Discord se abre después de Boumusic.
 */
class DiscordRpcManager(
    initialClientId: String = DEFAULT_CLIENT_ID
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val lock = Any()

    @Volatile
    var isEnabled: Boolean = false
        private set

    @Volatile
    var clientId: String = initialClientId.trim()
        private set

    private val _status = MutableStateFlow<DiscordRpcStatus>(DiscordRpcStatus.Disabled)
    val status: StateFlow<DiscordRpcStatus> = _status.asStateFlow()

    private var connection: IpcChannel? = null
    private var reconnectJob: Job? = null

    @Volatile
    private var lastSong: Song? = null
    @Volatile
    private var lastPlaying: Boolean = false
    @Volatile
    private var lastPositionSec: Long = 0L
    @Volatile
    private var lastDurationSec: Long = 0L

    private data class IpcFrame(val opcode: Int, val body: String)

    private interface IpcChannel : Closeable {
        fun write(bytes: ByteArray)
        fun readFrame(): IpcFrame?
    }

    private class WindowsPipeChannel(private val raf: RandomAccessFile) : IpcChannel {
        override fun write(bytes: ByteArray) {
            raf.write(bytes)
        }
        override fun readFrame(): IpcFrame? {
            return try {
                val header = ByteArray(8)
                raf.readFully(header)
                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val opcode = bb.int
                val len = bb.int
                if (len < 0 || len > 1024 * 1024) return null
                val body = ByteArray(len)
                if (len > 0) raf.readFully(body)
                IpcFrame(opcode, String(body, Charsets.UTF_8))
            } catch (_: Exception) {
                null
            }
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
        override fun readFrame(): IpcFrame? {
            return try {
                val header = ByteBuffer.allocate(8)
                while (header.hasRemaining()) {
                    val n = ch.read(header)
                    if (n <= 0) return null
                }
                header.flip()
                header.order(ByteOrder.LITTLE_ENDIAN)
                val opcode = header.int
                val len = header.int
                if (len < 0 || len > 1024 * 1024) return null
                val body = ByteBuffer.allocate(len)
                while (body.hasRemaining()) {
                    val n = ch.read(body)
                    if (n <= 0) break
                }
                IpcFrame(opcode, String(body.array(), 0, body.position(), Charsets.UTF_8))
            } catch (_: Exception) {
                null
            }
        }
        override fun close() {
            try { ch.close() } catch (_: Exception) {}
        }
    }

    fun setClientId(
        newClientId: String,
        currentSong: Song? = lastSong,
        isPlaying: Boolean = lastPlaying,
        positionSec: Long = lastPositionSec,
        durationSec: Long = lastDurationSec
    ) {
        val cleaned = newClientId.trim()
        val changed = cleaned != clientId
        clientId = cleaned
        if (changed) {
            scope.launch {
                synchronized(lock) {
                    closeConnection()
                }
                if (isEnabled) {
                    connectAndSync(currentSong, isPlaying, positionSec, durationSec)
                }
            }
        } else if (isEnabled) {
            updatePresence(currentSong, isPlaying, positionSec, durationSec)
        }
    }

    fun setEnabled(
        enabled: Boolean,
        currentSong: Song? = lastSong,
        isPlaying: Boolean = lastPlaying,
        positionSec: Long = lastPositionSec,
        durationSec: Long = lastDurationSec
    ) {
        isEnabled = enabled
        lastSong = currentSong
        lastPlaying = isPlaying
        lastPositionSec = positionSec
        lastDurationSec = durationSec

        if (!enabled) {
            reconnectJob?.cancel()
            reconnectJob = null
            _status.value = DiscordRpcStatus.Disabled
            scope.launch { clearAndDisconnect() }
        } else {
            if (!isValidClientId(clientId)) {
                _status.value = DiscordRpcStatus.NeedsClientId
                return
            }
            scope.launch {
                connectAndSync(currentSong, isPlaying, positionSec, durationSec)
            }
            startReconnectLoop()
        }
    }

    private fun startReconnectLoop() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            while (isActive && isEnabled) {
                delay(8000L)
                if (!isEnabled || !isValidClientId(clientId)) continue
                val needsConnect = synchronized(lock) { connection == null }
                if (needsConnect) {
                    connectAndSync(lastSong, lastPlaying, lastPositionSec, lastDurationSec)
                }
            }
        }
    }

    fun updatePresence(song: Song?, isPlaying: Boolean, positionSec: Long, durationSec: Long) {
        lastSong = song
        lastPlaying = isPlaying
        lastPositionSec = positionSec
        lastDurationSec = durationSec
        if (!isEnabled) return
        if (!isValidClientId(clientId)) {
            _status.value = DiscordRpcStatus.NeedsClientId
            return
        }
        scope.launch {
            connectAndSync(song, isPlaying, positionSec, durationSec)
        }
    }

    private fun connectAndSync(song: Song?, isPlaying: Boolean, positionSec: Long, durationSec: Long) {
        synchronized(lock) {
            if (!isEnabled) return
            if (!isValidClientId(clientId)) {
                _status.value = DiscordRpcStatus.NeedsClientId
                return
            }
            val ch = ensureConnected() ?: return
            if (song == null) {
                sendClearActivityInternal(ch)
                return
            }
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
                val reply = ch.readFrame()
                if (reply == null || reply.opcode == 2) {
                    val errMsg = parseDiscordError(reply?.body) ?: "Discord cerró la conexión"
                    _status.value = DiscordRpcStatus.Error(errMsg)
                    closeConnection()
                } else {
                    val json = runCatching { JSONObject(reply.body) }.getOrNull()
                    if (json?.optString("evt") == "ERROR") {
                        val msg = json.optJSONObject("data")?.optString("message")?.ifBlank { "Error al enviar actividad" }
                            ?: "Error al enviar actividad"
                        _status.value = DiscordRpcStatus.Error(msg)
                    }
                }
            } catch (e: Exception) {
                _status.value = DiscordRpcStatus.WaitingForDiscord
                closeConnection()
            }
        }
    }

    internal fun buildActivityJson(
        song: Song,
        isPlaying: Boolean,
        positionSec: Long,
        durationSec: Long,
        nowMs: Long = System.currentTimeMillis()
    ): JSONObject {
        val rawTitle = song.title.trim().ifBlank { "Sin título" }
        val safeDetails = ensureMinLength(rawTitle).take(128)

        val rawState = buildString {
            append(song.artist.trim().ifBlank { "Artista desconocido" })
            if (song.album.isNotBlank() && !song.album.equals("Varios", ignoreCase = true)) {
                append(" — ")
                append(song.album.trim())
            }
            if (!isPlaying) append(" (En pausa)")
        }
        val safeState = ensureMinLength(rawState).take(128)

        return JSONObject().apply {
            put("type", 2) // LISTENING
            put("details", safeDetails)
            put("state", safeState)
            val assets = JSONObject().apply {
                put("large_text", ensureMinLength(song.album.ifBlank { "Boumusic Desktop" }).take(128))
            }
            put("assets", assets)
            if (isPlaying) {
                // Discord IPC requiere timestamps en MILISEGUNDOS (Unix epoch ms)
                val startMs = (nowMs - positionSec.coerceAtLeast(0L) * 1000L).coerceAtLeast(0L)
                val ts = JSONObject().apply {
                    put("start", startMs)
                    if (durationSec > positionSec && durationSec > 0L) {
                        put("end", startMs + durationSec * 1000L)
                    }
                }
                put("timestamps", ts)
            }
        }
    }

    fun shutdown() {
        isEnabled = false
        reconnectJob?.cancel()
        reconnectJob = null
        synchronized(lock) {
            connection?.let { sendClearActivityInternal(it) }
            closeConnection()
        }
        _status.value = DiscordRpcStatus.Disabled
    }

    private fun clearAndDisconnect() {
        synchronized(lock) {
            connection?.let { sendClearActivityInternal(it) }
            closeConnection()
        }
    }

    private fun sendClearActivityInternal(ch: IpcChannel) {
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
            ch.readFrame()
        } catch (_: Exception) {
            closeConnection()
        }
    }

    private fun ensureConnected(): IpcChannel? {
        connection?.let { return it }
        if (!isValidClientId(clientId)) {
            _status.value = DiscordRpcStatus.NeedsClientId
            return null
        }

        val isWindows = System.getProperty("os.name", "").lowercase().contains("windows")
        val opened = if (isWindows) openWindowsPipe() else openUnixSocket()
        if (opened == null) {
            _status.value = DiscordRpcStatus.WaitingForDiscord
            return null
        }

        try {
            val handshake = JSONObject().apply {
                put("v", 1)
                put("client_id", clientId)
            }
            opened.write(encodeFrame(0, handshake.toString()))
            val reply = opened.readFrame()
            if (reply == null) {
                opened.close()
                _status.value = DiscordRpcStatus.WaitingForDiscord
                return null
            }
            if (reply.opcode == 2) {
                val errMsg = parseDiscordError(reply.body) ?: "Client ID rechazado por Discord"
                opened.close()
                _status.value = DiscordRpcStatus.Error(errMsg)
                return null
            }

            val json = runCatching { JSONObject(reply.body) }.getOrNull()
            if (json?.optString("evt") == "ERROR") {
                val errMsg = json.optJSONObject("data")?.optString("message") ?: "Error en handshake con Discord"
                opened.close()
                _status.value = DiscordRpcStatus.Error(errMsg)
                return null
            }

            val username = json
                ?.optJSONObject("data")
                ?.optJSONObject("user")
                ?.let { u -> u.optString("global_name").ifBlank { u.optString("username") } }
                ?.takeIf { it.isNotBlank() }

            connection = opened
            _status.value = DiscordRpcStatus.Connected(username)
            return opened
        } catch (e: Exception) {
            opened.close()
            _status.value = DiscordRpcStatus.Error(e.message ?: "No se pudo conectar con Discord")
            return null
        }
    }

    private fun parseDiscordError(body: String?): String? {
        if (body.isNullOrBlank()) return null
        return try {
            val json = JSONObject(body)
            val msg = json.optString("message").ifBlank {
                json.optJSONObject("data")?.optString("message") ?: ""
            }
            val code = json.optInt("code", -1)
            when {
                msg.isNotBlank() && code > 0 -> "$msg (código $code)"
                msg.isNotBlank() -> msg
                else -> null
            }
        } catch (_: Exception) {
            null
        }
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

    companion object {
        const val DEFAULT_CLIENT_ID = "1580709355861442592"

        fun isValidClientId(id: String): Boolean {
            val clean = id.trim()
            return clean.length in 17..22 && clean.all { it.isDigit() }
        }

        private fun ensureMinLength(text: String): String =
            if (text.length >= 2) text else "$text "
    }
}
