package com.boumusic.desktop.audio

import com.boumusic.desktop.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.FloatControl
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.UnsupportedAudioFileException
import kotlin.math.log10

class AudioPlayer {

    private val scope = CoroutineScope(Dispatchers.IO)
    private val lock = Any()

    @Volatile
    private var currentGeneration = 0L

    @Volatile
    private var activeLine: SourceDataLine? = null

    @Volatile
    private var activeStream: InputStream? = null

    @Volatile
    private var activeFfmpegProcess: Process? = null

    @Volatile
    private var isPaused = false

    private var activeStreamProvider: (() -> InputStream)? = null

    private val _currentSong = MutableStateFlow<Song?>(null)
    val currentSong: StateFlow<Song?> = _currentSong.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _currentPositionSec = MutableStateFlow(0L)
    val currentPositionSec: StateFlow<Long> = _currentPositionSec.asStateFlow()

    private val _durationSec = MutableStateFlow(0L)
    val durationSec: StateFlow<Long> = _durationSec.asStateFlow()

    private val _volume = MutableStateFlow(0.85f)
    val volume: StateFlow<Float> = _volume.asStateFlow()

    private val _spectrumLevels = MutableStateFlow(FloatArray(16))
    val spectrumLevels: StateFlow<FloatArray> = _spectrumLevels.asStateFlow()
    private val smoothedBands = FloatArray(16)
    private val pcmRing = FloatArray(1024)
    private var pcmRingPos = 0
    private var pcmRingFilled = false
    private val hannWindow = FloatArray(1024) { i ->
        (0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / 1023.0))).toFloat()
    }
    private var lastSpectrumEmitMs = 0L

    val equalizer = DesktopEqualizer()

    @Volatile
    private var softwareVolume: Float = 0.85f

    var isGaplessEnabled: Boolean = true
    var isReplayGainEnabled: Boolean = true
    var nextTrackProvider: (() -> Pair<Song, (() -> InputStream)?>?)? = null
    var onTrackTransitioned: ((Song) -> Unit)? = null

    @Volatile
    var currentReplayGainDb: Float? = null
        private set

    var onSongFinished: (() -> Unit)? = null
    var onSongPlaybackLogged: ((Song, Long) -> Unit)? = null
    var onMetadataUpdated: ((Song) -> Unit)? = null

    fun play(song: Song, startFromSec: Long = 0L, streamProvider: (() -> InputStream)? = null) {
        val previousSong = _currentSong.value
        val playedSec = _currentPositionSec.value
        if (previousSong != null && playedSec >= 5L) {
            onSongPlaybackLogged?.invoke(previousSong, playedSec * 1000L)
        }

        val generation: Long
        synchronized(lock) {
            generation = ++currentGeneration
            activeStreamProvider = streamProvider
            stopActiveLineAndStream()
        }

        _currentSong.value = song
        val initSec = if (song.duration in 1..86400000) song.duration / 1000L else 0L
        _durationSec.value = initSec
        _currentPositionSec.value = startFromSec
        isPaused = false

        scope.launch {
            startPlaybackWorker(generation, song, streamProvider, startFromSec)
        }
    }

    private fun startPlaybackWorker(
        generation: Long,
        song: Song,
        streamProvider: (() -> InputStream)?,
        startFromSec: Long
    ) {
        var rawStream: InputStream? = null
        var inStream: AudioInputStream? = null
        var decodedStream: AudioInputStream? = null
        var line: SourceDataLine? = null
        var ffmpegProc: Process? = null
        var triggerFinished = false

        try {
            if (generation != currentGeneration) return

            rawStream = if (streamProvider != null) {
                streamProvider()
            } else {
                val f = File(song.path)
                if (!f.exists()) {
                    _isPlaying.value = false
                    return
                }
                FileInputStream(f)
            }

            synchronized(lock) {
                if (generation != currentGeneration) {
                    try { rawStream.close() } catch (ignored: Exception) {}
                    return
                }
                activeStream = rawStream
            }

            val buffered = BufferedInputStream(rawStream, 256 * 1024)

            // Detección precisa de metadatos (ID3v2, FLAC Vorbis, duración) desde la cabecera
            val effectiveFileSize = if (!song.isRemote) {
                File(song.path).takeIf { it.exists() }?.length() ?: 0L
            } else {
                song.fileSize
            }
            val meta = AudioMetadataHelper.extractMetadata(buffered, effectiveFileSize)
            var detectedDurationSec = meta.durationSec

            var usedFfmpegFallback = false
            var alreadySeekedByFfmpeg = false
            val sampleRate: Float
            val channels: Int
            val decodedFormat: AudioFormat

            val nativeStream = try {
                AudioSystem.getAudioInputStream(buffered)
            } catch (uafe: UnsupportedAudioFileException) {
                null
            }

            if (nativeStream != null) {
                inStream = nativeStream
                val baseFormat = inStream.format

                if (detectedDurationSec <= 0L) {
                    if (inStream.frameLength > 0 && baseFormat.frameRate > 0) {
                        detectedDurationSec = (inStream.frameLength / baseFormat.frameRate).toLong()
                    }
                }

                sampleRate = if (baseFormat.sampleRate > 0) baseFormat.sampleRate else 44100.0f
                channels = if (baseFormat.channels > 0) baseFormat.channels else 2
                decodedFormat = AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    sampleRate,
                    16,
                    channels,
                    channels * 2,
                    sampleRate,
                    false
                )
                decodedStream = AudioSystem.getAudioInputStream(decodedFormat, inStream)
            } else {
                // Fallback a FFmpeg para formatos no soportados nativamente por Java Sound (M4A/AAC/Opus/WebM/WMA)
                val ffmpegBin = findFfmpegBinary()
                if (ffmpegBin == null) {
                    _isPlaying.value = false
                    return
                }
                usedFfmpegFallback = true
                sampleRate = 44100.0f
                channels = 2
                decodedFormat = AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    sampleRate,
                    16,
                    channels,
                    channels * 2,
                    sampleRate,
                    false
                )

                val proc = if (!song.isRemote && File(song.path).exists()) {
                    try { rawStream.close() } catch (_: Exception) {}
                    rawStream = null
                    val cmd = mutableListOf(ffmpegBin.absolutePath, "-v", "error")
                    if (startFromSec > 0L) {
                        cmd.addAll(listOf("-ss", startFromSec.toString()))
                        alreadySeekedByFfmpeg = true
                    }
                    cmd.addAll(listOf("-i", song.path, "-vn", "-f", "s16le", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", "pipe:1"))
                    ProcessBuilder(cmd).start()
                } else {
                    try { rawStream.close() } catch (_: Exception) {}
                    rawStream = streamProvider?.invoke()
                    if (rawStream == null) {
                        _isPlaying.value = false
                        return
                    }
                    val pipeSource = rawStream
                    val cmd = listOf(ffmpegBin.absolutePath, "-v", "error", "-i", "pipe:0", "-vn", "-f", "s16le", "-acodec", "pcm_s16le", "-ar", "44100", "-ac", "2", "pipe:1")
                    val p = ProcessBuilder(cmd).start()
                    scope.launch {
                        try {
                            pipeSource.use { src ->
                                p.outputStream.use { dst ->
                                    val buf = ByteArray(32 * 1024)
                                    while (generation == currentGeneration) {
                                        val r = src.read(buf)
                                        if (r == -1) break
                                        dst.write(buf, 0, r)
                                    }
                                }
                            }
                        } catch (_: Exception) {}
                    }
                    p
                }
                ffmpegProc = proc
                synchronized(lock) {
                    if (generation != currentGeneration) {
                        try { proc.destroyForcibly() } catch (_: Exception) {}
                        return
                    }
                    activeFfmpegProcess = proc
                    activeStream = rawStream
                }
                decodedStream = AudioInputStream(proc.inputStream, decodedFormat, AudioSystem.NOT_SPECIFIED.toLong())
            }

            if (detectedDurationSec <= 0L && song.duration in 1..86400000) {
                detectedDurationSec = song.duration / 1000L
            }

            if (detectedDurationSec > 0L) {
                _durationSec.value = detectedDurationSec
            }
            currentReplayGainDb = meta.replayGainTrackDb

            // Enriquecer la canción actual con título, artista, álbum y duración reales
            val cur = _currentSong.value
            if (cur != null && cur.id == song.id) {
                val newDuration = if (detectedDurationSec > 0L) detectedDurationSec * 1000L else cur.duration
                val newTitle = meta.title?.takeIf { it.isNotBlank() } ?: cur.title
                val newArtist = meta.artist?.takeIf { it.isNotBlank() } ?: cur.artist
                val newAlbum = meta.album?.takeIf { it.isNotBlank() } ?: cur.album
                if (newDuration != cur.duration || newTitle != cur.title || newArtist != cur.artist || newAlbum != cur.album) {
                    val updated = cur.copy(
                        duration = newDuration,
                        title = newTitle,
                        artist = newArtist,
                        album = newAlbum
                    )
                    _currentSong.value = updated
                    onMetadataUpdated?.invoke(updated)
                }
            }

            val info = DataLine.Info(SourceDataLine::class.java, decodedFormat)
            if (!AudioSystem.isLineSupported(info)) {
                _isPlaying.value = false
                return
            }

            line = AudioSystem.getLine(info) as SourceDataLine

            equalizer.setSampleRate(sampleRate)

            // Búfer ultrarrápido (~80ms de audio) para respuesta instantánea de volumen y ecualizador sin cortes
            val lineBufferSize = (sampleRate * channels * 2 * 0.08).toInt().coerceIn(8192, 16384)
            line.open(decodedFormat, lineBufferSize)
            line.start()

            // Fijar ganancia de hardware a 0 dB para que no haya atenuación doble
            try {
                if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                    val gainControl = line.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl
                    gainControl.value = 0f.coerceIn(gainControl.minimum, gainControl.maximum)
                }
            } catch (ignored: Exception) {}

            synchronized(lock) {
                if (generation != currentGeneration) {
                    try {
                        line.stop()
                        line.close()
                    } catch (ignored: Exception) {}
                    return
                }
                activeLine = line
            }

            _isPlaying.value = true

            val bytesPerSecond = (sampleRate * channels * 2).toLong()

            // Posicionamiento de búsqueda rápido y seguro (Seek)
            // IMPORTANTE: Nunca usar decodedStream.skip() porque en decodificadores Java Sound (MP3SPI)
            // skip() interpreta los bytes como tamaño comprimido o marcos MP3, saltando más allá del fin de archivo.
            if (startFromSec > 0 && bytesPerSecond > 0 && !alreadySeekedByFfmpeg) {
                var remainingToSkip = startFromSec * bytesPerSecond
                val skipBuf = ByteArray(65536)
                while (remainingToSkip > 0 && generation == currentGeneration) {
                    val toRead = remainingToSkip.coerceAtMost(skipBuf.size.toLong()).toInt()
                    val r = try { decodedStream.read(skipBuf, 0, toRead) } catch (_: Exception) { -1 }
                    if (r <= 0) break
                    remainingToSkip -= r
                }
            }

            val buffer = ByteArray(4096)
            var bytesRead: Int
            var totalBytesRead = if (startFromSec > 0) startFromSec * bytesPerSecond else 0L
            var naturalEof = false

            while (generation == currentGeneration && line.isOpen) {
                if (isPaused) {
                    Thread.sleep(50)
                    continue
                }

                bytesRead = decodedStream?.read(buffer, 0, buffer.size) ?: -1
                if (bytesRead == -1) {
                    if (isGaplessEnabled && !usedFfmpegFallback && generation == currentGeneration) {
                        val nextTrackData = nextTrackProvider?.invoke()
                        if (nextTrackData != null) {
                            val (nextSong, nextStreamProvider) = nextTrackData
                            var nextRaw: InputStream? = null
                            var nextIn: AudioInputStream? = null
                            var nextDecoded: AudioInputStream? = null
                            try {
                                nextRaw = if (nextStreamProvider != null) {
                                    nextStreamProvider()
                                } else {
                                    val f = File(nextSong.path)
                                    if (f.exists()) FileInputStream(f) else null
                                }
                                if (nextRaw != null) {
                                    val nextBuffered = BufferedInputStream(nextRaw, 256 * 1024)
                                    val nextMeta = AudioMetadataHelper.extractMetadata(nextBuffered, if (!nextSong.isRemote) File(nextSong.path).length() else nextSong.fileSize)
                                    nextIn = AudioSystem.getAudioInputStream(nextBuffered)
                                    val nextBaseFormat = nextIn.format
                                    val nextSampleRate = if (nextBaseFormat.sampleRate > 0) nextBaseFormat.sampleRate else 44100.0f
                                    val nextChannels = if (nextBaseFormat.channels > 0) nextBaseFormat.channels else 2

                                    if (nextSampleRate == sampleRate && nextChannels == channels) {
                                        nextDecoded = AudioSystem.getAudioInputStream(decodedFormat, nextIn)

                                        val finishedSong = _currentSong.value
                                        val playedSec = _currentPositionSec.value
                                        if (finishedSong != null && playedSec >= 5L) {
                                            onSongPlaybackLogged?.invoke(finishedSong, playedSec * 1000L)
                                        }

                                        try { decodedStream?.close() } catch (_: Exception) {}
                                        try { inStream?.close() } catch (_: Exception) {}
                                        try { rawStream?.close() } catch (_: Exception) {}

                                        rawStream = nextRaw
                                        inStream = nextIn
                                        decodedStream = nextDecoded
                                        synchronized(lock) {
                                            activeStream = nextRaw
                                        }

                                        _currentSong.value = nextSong
                                        _currentPositionSec.value = 0L
                                        val nextDur = if (nextMeta.durationSec > 0) nextMeta.durationSec else (nextSong.duration / 1000L).coerceAtLeast(1L)
                                        _durationSec.value = nextDur
                                        currentReplayGainDb = nextMeta.replayGainTrackDb
                                        totalBytesRead = 0L
                                        naturalEof = false
                                        onTrackTransitioned?.invoke(nextSong)
                                        continue
                                    } else {
                                        try { nextDecoded?.close() } catch (_: Exception) {}
                                        try { nextIn.close() } catch (_: Exception) {}
                                        try { nextRaw.close() } catch (_: Exception) {}
                                    }
                                }
                            } catch (_: Exception) {
                                try { nextDecoded?.close() } catch (_: Exception) {}
                                try { nextIn?.close() } catch (_: Exception) {}
                                try { nextRaw?.close() } catch (_: Exception) {}
                            }
                        }
                    }
                    naturalEof = true
                    break
                }

                // Calcular espectro ANTES de aplicar el volumen del slider para que reaccione igual a cualquier volumen
                updateSpectrumFromPcm(buffer, bytesRead, channels, sampleRate)

                // Procesamiento instantáneo de ecualizador, volumen y ReplayGain en PCM
                val gainDb = if (isReplayGainEnabled) currentReplayGainDb else null
                val replayGainMultiplier = if (gainDb != null) {
                    Math.pow(10.0, gainDb.toDouble() / 20.0).toFloat().coerceIn(0.15f, 2.5f)
                } else {
                    1.0f
                }
                val effectiveVol = (softwareVolume * replayGainMultiplier).coerceIn(0f, 1.25f)
                equalizer.processPcmBuffer(buffer, bytesRead, channels, effectiveVol)

                line.write(buffer, 0, bytesRead)
                totalBytesRead += bytesRead

                if (bytesPerSecond > 0) {
                    val currentSec = totalBytesRead / bytesPerSecond
                    if (currentSec != _currentPositionSec.value) {
                        _currentPositionSec.value = currentSec
                    }
                }
            }

            if (generation == currentGeneration && naturalEof && !isPaused) {
                try { line.drain() } catch (ignored: Exception) {}
                _isPlaying.value = false
                triggerFinished = true
            }
        } catch (e: Exception) {
            // Manejo de finalización de pista o cancelación intencional
            if (generation == currentGeneration) {
                val nearEnd = _durationSec.value > 0 && _currentPositionSec.value >= (_durationSec.value - 3)
                if (nearEnd || e is java.io.EOFException) {
                    triggerFinished = true
                } else {
                    e.printStackTrace()
                    _isPlaying.value = false
                }
            }
        } finally {
            try { ffmpegProc?.destroyForcibly() } catch (ignored: Exception) {}
            try { line?.stop() } catch (ignored: Exception) {}
            try { line?.close() } catch (ignored: Exception) {}
            try { decodedStream?.close() } catch (ignored: Exception) {}
            try { inStream?.close() } catch (ignored: Exception) {}
            try { rawStream?.close() } catch (ignored: Exception) {}

            synchronized(lock) {
                if (generation == currentGeneration) {
                    activeLine = null
                    activeStream = null
                    activeFfmpegProcess = null
                }
            }
        }

        // Se invoca el paso a la siguiente canción DESPUÉS de haber liberado todos los recursos (línea de audio y sockets)
        if (triggerFinished && generation == currentGeneration) {
            val finishedSong = _currentSong.value
            val playedSec = _currentPositionSec.value
            if (finishedSong != null && playedSec >= 5L) {
                onSongPlaybackLogged?.invoke(finishedSong, playedSec * 1000L)
            }
            scope.launch {
                delay(120)
                if (generation == currentGeneration) {
                    onSongFinished?.invoke()
                }
            }
        }
    }

    fun pause() {
        if (_isPlaying.value) {
            isPaused = true
            _isPlaying.value = false
            resetSpectrum()
            try {
                activeLine?.stop()
            } catch (ignored: Exception) {}
        }
    }

    fun resume() {
        if (isPaused && activeLine != null) {
            isPaused = false
            _isPlaying.value = true
            try {
                activeLine?.start()
            } catch (ignored: Exception) {}
        }
    }

    fun togglePlayPause() {
        if (_isPlaying.value) {
            pause()
        } else if (isPaused) {
            resume()
        } else {
            _currentSong.value?.let { play(it, startFromSec = 0L, streamProvider = activeStreamProvider) }
        }
    }

    fun stop() {
        synchronized(lock) {
            currentGeneration++
            isPaused = false
            stopActiveLineAndStream()
        }
        _isPlaying.value = false
        _currentPositionSec.value = 0L
        resetSpectrum()
    }

    private fun resetSpectrum() {
        for (i in smoothedBands.indices) smoothedBands[i] = 0f
        for (i in pcmRing.indices) pcmRing[i] = 0f
        pcmRingPos = 0
        pcmRingFilled = false
        _spectrumLevels.value = FloatArray(16)
    }

    /**
     * Analizador de espectro PCM en tiempo real (16 bandas logarítmicas de 55 Hz a 14 kHz):
     * - Ventana Hann de 1024 muestras (~23ms a 44.1 kHz) para resolver graves profundos y agudos.
     * - Escala perceptiva en dB + compensación de pendiente (pink-noise tilt) + suavizado rápido/lento.
     */
    internal fun updateSpectrumFromPcm(pcm: ByteArray, length: Int, channels: Int, sampleRate: Float = 44100f) {
        val frameBytes = (channels * 2).coerceAtLeast(2)
        val totalFrames = length / frameBytes
        if (totalFrames <= 0) return

        // Acumular mezcla mono en ring-buffer de 1024 muestras
        for (i in 0 until totalFrames) {
            val base = i * frameBytes
            val loL = pcm[base].toInt() and 0xFF
            val hiL = pcm[base + 1].toInt()
            var mono = ((hiL shl 8) or loL) / 32768f
            if (channels >= 2 && base + 3 < length) {
                val loR = pcm[base + 2].toInt() and 0xFF
                val hiR = pcm[base + 3].toInt()
                val right = ((hiR shl 8) or loR) / 32768f
                mono = (mono + right) * 0.5f
            }
            pcmRing[pcmRingPos] = mono
            pcmRingPos++
            if (pcmRingPos >= pcmRing.size) {
                pcmRingPos = 0
                pcmRingFilled = true
            }
        }

        val now = System.currentTimeMillis()
        if (now - lastSpectrumEmitMs < 33L) return // ~30 FPS
        lastSpectrumEmitMs = now

        val n = if (pcmRingFilled) pcmRing.size else pcmRingPos
        if (n < 128) return

        val sr = sampleRate.coerceIn(22050f, 192000f).toDouble()
        val startIdx = if (pcmRingFilled) pcmRingPos else 0
        val bandFreqsHz = doubleArrayOf(
            55.0, 82.0, 120.0, 175.0,
            250.0, 360.0, 520.0, 750.0,
            1080.0, 1550.0, 2250.0, 3200.0,
            4600.0, 6600.0, 9500.0, 13500.0
        )

        val out = FloatArray(16)
        // Recorremos con paso 2 en frecuencias altas para ahorrar CPU manteniendo precisión total
        for (b in 0 until 16) {
            val freq = bandFreqsHz[b].coerceAtMost(sr * 0.45)
            val omega = 2.0 * Math.PI * freq / sr
            val coeff = 2.0 * Math.cos(omega)
            var s1 = 0.0
            var s2 = 0.0
            for (i in 0 until n) {
                val ringIdx = (startIdx + i) and 1023
                val sample = pcmRing[ringIdx].toDouble() * hannWindow[i].toDouble()
                val s0 = sample + coeff * s1 - s2
                s2 = s1
                s1 = s0
            }
            val power = (s1 * s1 + s2 * s2 - coeff * s1 * s2).coerceAtLeast(0.0)
            val mag = (Math.sqrt(power) / (n * 0.25)) * (1.0 + b * 0.28)
            val db = 20.0 * Math.log10(mag + 1e-6)
            val normalized = ((db + 50.0) / 44.0).toFloat().coerceIn(0f, 1f)

            val prev = smoothedBands[b]
            val smooth = if (normalized > prev) {
                prev * 0.28f + normalized * 0.72f // ataque rápido
            } else {
                prev * 0.78f + normalized * 0.22f // caída suave
            }
            smoothedBands[b] = smooth
            out[b] = smooth
        }
        _spectrumLevels.value = out
    }

    fun seekTo(seconds: Long) {
        val song = _currentSong.value ?: return
        val maxDuration = _durationSec.value
        val clampedSec = if (maxDuration > 0L) {
            seconds.coerceIn(0L, (maxDuration - 1).coerceAtLeast(0L))
        } else {
            seconds.coerceAtLeast(0L)
        }
        _currentPositionSec.value = clampedSec
        play(song, startFromSec = clampedSec, streamProvider = activeStreamProvider)
    }

    fun setVolume(vol: Float) {
        val clamped = vol.coerceIn(0f, 1f)
        _volume.value = clamped
        softwareVolume = clamped
    }

    private fun stopActiveLineAndStream() {
        try {
            activeFfmpegProcess?.destroyForcibly()
        } catch (ignored: Exception) {}
        activeFfmpegProcess = null

        try {
            activeLine?.stop()
            activeLine?.flush()
            activeLine?.close()
        } catch (ignored: Exception) {}
        activeLine = null

        try {
            activeStream?.close()
        } catch (ignored: Exception) {}
        activeStream = null
    }

    private fun findFfmpegBinary(): File? {
        val isWindows = System.getProperty("os.name", "").lowercase().contains("windows")
        val ffmpegName = if (isWindows) "ffmpeg.exe" else "ffmpeg"
        val userHome = System.getProperty("user.home") ?: "."
        val userDir = File(System.getProperty("user.dir", "."))
        val resDir = System.getProperty("compose.application.resources.dir")?.let { File(it) }
        val appDir = try {
            val loc = AudioPlayer::class.java.protectionDomain?.codeSource?.location?.toURI()?.let { File(it) }
            if (loc?.isFile == true) loc.parentFile?.parentFile else loc?.parentFile
        } catch (_: Exception) {
            null
        }
        val candidates = listOfNotNull(
            appDir?.let { File(it, "bin/$ffmpegName") },
            appDir?.let { File(it, "app/bin/$ffmpegName") },
            appDir?.let { File(it, "resources/bin/$ffmpegName") },
            appDir?.let { File(it, "app/resources/bin/$ffmpegName") },
            resDir?.let { File(it, "bin/$ffmpegName") },
            File(userDir, "bin/$ffmpegName"),
            File(userDir, "resources/bin/$ffmpegName"),
            File(userHome, ".boumusic/bin/$ffmpegName")
        )
        for (c in candidates) {
            if (c.exists() && c.length() > 1024 && (isWindows || c.canExecute())) return c
        }
        val pathDirs = System.getenv("PATH")?.split(File.pathSeparator) ?: emptyList()
        for (dir in pathDirs) {
            val f = File(dir, ffmpegName)
            if (f.exists() && f.length() > 1024 && (isWindows || f.canExecute())) return f
        }
        return null
    }

    private fun applyVolumeToLine(line: SourceDataLine, vol: Float) {
        try {
            if (line.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                val gainControl = line.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl
                val min = gainControl.minimum
                val max = gainControl.maximum
                val dB = if (vol <= 0.0001f) min else (20f * log10(vol)).coerceIn(min, max)
                gainControl.value = dB
            }
        } catch (e: Exception) {
            // Ignorado si el controlador de hardware no soporta control de ganancia directo
        }
    }
}
