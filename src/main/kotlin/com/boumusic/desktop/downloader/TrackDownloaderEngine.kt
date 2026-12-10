package com.boumusic.desktop.downloader

import com.boumusic.desktop.data.MusicRepository
import com.boumusic.desktop.ftp.FtpManager
import com.boumusic.desktop.model.Song
import com.boumusic.desktop.smb.SmbManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import java.util.zip.GZIPInputStream

class TrackDownloaderEngine(
    private val repository: MusicRepository,
    private val ftpManager: FtpManager,
    private val smbManager: SmbManager
) {
    private val userHome = System.getProperty("user.home") ?: "."
    val binDir = File(userHome, ".boumusic/bin").apply { if (!exists()) mkdirs() }
    val tempDir = File(userHome, ".boumusic/temp_downloads").apply { if (!exists()) mkdirs() }

    private val isWindows = System.getProperty("os.name", "").lowercase().contains("windows")
    private val ytdlpName = if (isWindows) "yt-dlp.exe" else "yt-dlp"
    private val ffmpegName = if (isWindows) "ffmpeg.exe" else "ffmpeg"

    private val activeProcesses = ConcurrentHashMap<String, Process>()
    private val binaryInstallLock = Any()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun cancelTask(taskId: String) {
        activeProcesses.remove(taskId)?.let { proc ->
            try {
                proc.destroyForcibly()
            } catch (_: Exception) {}
        }
    }

    private fun getAppDirectory(): File? {
        return try {
            val codeSource = TrackDownloaderEngine::class.java.protectionDomain?.codeSource
            val location = codeSource?.location?.toURI()?.let { File(it) }
            val dir = if (location?.isFile == true) location.parentFile?.parentFile else location?.parentFile
            dir?.takeIf { it.exists() }
        } catch (_: Exception) {
            null
        }
    }

    fun getYtDlpBinary(): File {
        val appDir = getAppDirectory()
        val userDir = File(System.getProperty("user.dir", "."))
        val resDir = System.getProperty("compose.application.resources.dir")?.let { File(it) }
        val candidates = listOfNotNull(
            appDir?.let { File(it, "bin/$ytdlpName") },
            appDir?.let { File(it, "app/bin/$ytdlpName") },
            appDir?.let { File(it, "resources/bin/$ytdlpName") },
            appDir?.let { File(it, "app/resources/bin/$ytdlpName") },
            resDir?.let { File(it, "bin/$ytdlpName") },
            appDir?.let { File(it, ytdlpName) },
            File(userDir, "bin/$ytdlpName"),
            File(userDir, "resources/bin/$ytdlpName"),
            File(binDir, ytdlpName)
        )
        for (c in candidates) {
            if (c.exists() && c.length() > 1024 && (isWindows || c.canExecute())) return c
        }
        val pathDirs = System.getenv("PATH")?.split(File.pathSeparator) ?: emptyList()
        for (dir in pathDirs) {
            val f = File(dir, ytdlpName)
            if (f.exists() && f.length() > 1024 && (isWindows || f.canExecute())) return f
        }
        return File(binDir, ytdlpName)
    }

    fun getFfmpegBinary(): File {
        val appDir = getAppDirectory()
        val userDir = File(System.getProperty("user.dir", "."))
        val resDir = System.getProperty("compose.application.resources.dir")?.let { File(it) }
        val candidates = listOfNotNull(
            appDir?.let { File(it, "bin/$ffmpegName") },
            appDir?.let { File(it, "app/bin/$ffmpegName") },
            appDir?.let { File(it, "resources/bin/$ffmpegName") },
            appDir?.let { File(it, "app/resources/bin/$ffmpegName") },
            resDir?.let { File(it, "bin/$ffmpegName") },
            appDir?.let { File(it, ffmpegName) },
            File(userDir, "bin/$ffmpegName"),
            File(userDir, "resources/bin/$ffmpegName"),
            File(binDir, ffmpegName)
        )
        for (c in candidates) {
            if (c.exists() && c.length() > 1024 && (isWindows || c.canExecute())) return c
        }
        val pathDirs = System.getenv("PATH")?.split(File.pathSeparator) ?: emptyList()
        for (dir in pathDirs) {
            val f = File(dir, ffmpegName)
            if (f.exists() && f.length() > 1024 && (isWindows || f.canExecute())) return f
        }
        return File(binDir, ffmpegName)
    }

    internal fun sanitizeFilename(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', ' ')
        return cleaned.take(120).trimEnd('.', ' ').ifBlank { "track_${System.currentTimeMillis()}" }
    }

    private val progressPattern = Pattern.compile("\\[download\\]\\s+([0-9.]+)%\\s+of")

    /**
     * Descarga la pista y la guarda directamente en el destino (Local, SMB, FTP o WebDAV).
     */
    suspend fun executeDownload(
        task: DownloadTask,
        embedCoverArt: Boolean = true,
        subfolderName: String? = null,
        onUpdate: (DownloadTask) -> Unit
    ): Result<File?> = withContext(Dispatchers.IO) {
        val track = task.track
        val sanitizedBaseName = sanitizeFilename("${track.title} - ${track.artist}")
        // Directorio temporal aislado por tarea para evitar colisiones entre descargas paralelas
        val taskTempDir = File(tempDir, task.id.replace(Regex("[^a-zA-Z0-9_-]"), "_")).apply { mkdirs() }
        var ffmpeg = getFfmpegBinary()
        if (!ffmpeg.exists() || ffmpeg.length() <= 1024) {
            onUpdate(task.copy(stage = DownloadStage.SEARCHING_STREAM, statusMessage = "Preparando motor FFmpeg (solo la primera vez)..."))
            ffmpeg = autoDownloadFfmpeg() ?: getFfmpegBinary()
        }
        val hasFfmpeg = ffmpeg.exists() && ffmpeg.length() > 1024

        try {
            onUpdate(task.copy(stage = DownloadStage.SEARCHING_STREAM, statusMessage = "Buscando mejor fuente de audio..."))

            // =========================================================================
            // 1. INTENTO DE DESCARGA DIRECTA DE ALTA FIDELIDAD (verificada por coincidencia)
            // Solo si NO es un enlace directo de YouTube
            // =========================================================================
            val isDirectYouTube = track.spotifyUrl.contains("youtube.com", ignoreCase = true) ||
                track.spotifyUrl.contains("youtu.be", ignoreCase = true)

            if (!isDirectYouTube) {
                try {
                    val directStream = HighFidelityAudioResolver.resolveDirectStream(track.artist, track.title)
                    if (directStream != null) {
                        onUpdate(task.copy(stage = DownloadStage.DOWNLOADING, statusMessage = "Descargando audio de alta fidelidad...", progress = 0.05f))
                        val targetExt = if (directStream.streamUrl.endsWith(".mp4") || directStream.streamUrl.endsWith(".m4a")) "m4a" else "mp3"
                        val rawOutFile = File(taskTempDir, "$sanitizedBaseName.$targetExt")

                        val downloaded = downloadHttpStream(directStream.streamUrl, directStream.fallbackUrl, rawOutFile) { progress ->
                            onUpdate(
                                task.copy(
                                    stage = DownloadStage.DOWNLOADING,
                                    progress = 0.05f + (progress * 0.85f),
                                    statusMessage = "Descargando: ${(progress * 100).toInt()}%"
                                )
                            )
                        }

                        if (downloaded && rawOutFile.exists() && rawOutFile.length() > 1024) {
                            val coverFile = if (embedCoverArt && hasFfmpeg && !track.coverUrl.isNullOrBlank()) {
                                com.boumusic.desktop.audio.AudioTagEditor.downloadCoverImage(track.coverUrl, File(taskTempDir, "cover.jpg"))
                            } else null
                            val playableFile = if (hasFfmpeg && (!rawOutFile.extension.equals("mp3", ignoreCase = true) || coverFile != null)) {
                                onUpdate(task.copy(stage = DownloadStage.CONVERTING, progress = 0.92f, statusMessage = "Convirtiendo a MP3 (320kbps) con carátula..."))
                                convertToMp3WithMetadata(task.id, ffmpeg, rawOutFile, File(taskTempDir, "$sanitizedBaseName.mp3"), track, coverFile) ?: rawOutFile
                            } else {
                                rawOutFile
                            }
                            return@withContext finalizeDownload(task, playableFile, subfolderName, onUpdate)
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {}
            }

            // =========================================================================
            // 2. FALLBACK A MOTOR YT-DLP (YouTube Music / YouTube)
            // =========================================================================
            var ytdlp = getYtDlpBinary()
            if (!ytdlp.exists() || ytdlp.length() <= 1024) {
                onUpdate(task.copy(stage = DownloadStage.SEARCHING_STREAM, statusMessage = "Descargando motor yt-dlp..."))
                ytdlp = autoDownloadYtDlp() ?: getYtDlpBinary()
                if (!ytdlp.exists() || ytdlp.length() <= 1024) {
                    val err = "Motor yt-dlp no encontrado en ${ytdlp.absolutePath}"
                    onUpdate(task.copy(stage = DownloadStage.ERROR, error = err, statusMessage = err))
                    return@withContext Result.failure(Exception(err))
                }
            }

            val outTemplate = "${taskTempDir.absolutePath}${File.separator}$sanitizedBaseName.%(ext)s"
            onUpdate(task.copy(stage = DownloadStage.SEARCHING_STREAM, statusMessage = "Localizando stream en YouTube..."))

            val cleanArtist = Normalizer.normalize(track.artist, Normalizer.Form.NFD)
                .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            val cleanTitle = Normalizer.normalize(track.title, Normalizer.Form.NFD)
                .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")

            val targetQuery = if (isDirectYouTube && track.spotifyUrl.startsWith("http")) {
                track.spotifyUrl
            } else {
                val queryText = if (cleanArtist.equals("Desconocido", ignoreCase = true) || cleanArtist.isBlank()) {
                    "$cleanTitle audio"
                } else {
                    "$cleanArtist - $cleanTitle audio"
                }
                "ytsearch1:$queryText"
            }

            // Intentar primero con clientes por defecto de yt-dlp y, si falla, reintentar con ios,web
            val attemptArgs = listOf(
                emptyList(),
                listOf("--extractor-args", "youtube:player_client=ios,web")
            )

            var lastError = "Error desconocido en yt-dlp"
            var generatedFile: File? = null

            for ((attemptIdx, extraArgs) in attemptArgs.withIndex()) {
                if (attemptIdx > 0) {
                    taskTempDir.listFiles()?.forEach { it.delete() }
                    onUpdate(task.copy(stage = DownloadStage.SEARCHING_STREAM, progress = 0.05f, statusMessage = "Reintentando extracción de audio..."))
                }

                val cmd = mutableListOf(
                    ytdlp.absolutePath,
                    "--no-playlist",
                    "--force-overwrites",
                    "--no-continue",
                    "--no-cache-dir",
                    "--socket-timeout", "20",
                    "--retries", "2",
                    "--output", outTemplate
                )
                cmd.addAll(extraArgs)

                if (hasFfmpeg) {
                    cmd.addAll(listOf("--add-metadata", "--extract-audio", "--audio-format", "mp3", "--audio-quality", "0"))
                    cmd.add("--ffmpeg-location")
                    cmd.add(ffmpeg.parentFile?.absolutePath ?: ffmpeg.absolutePath)
                } else {
                    cmd.addAll(listOf("-f", "ba[ext=m4a]/ba/b"))
                }
                cmd.add(targetQuery)

                val result = runYtDlpAttempt(task, cmd, onUpdate)
                if (result.first == 0) {
                    generatedFile = findGeneratedAudioFile(taskTempDir, sanitizedBaseName)
                    if (generatedFile != null && generatedFile.exists() && generatedFile.length() > 1024) {
                        break
                    } else {
                        lastError = "No se generó el archivo de audio"
                    }
                } else {
                    lastError = result.second
                }
            }

            if (generatedFile == null || !generatedFile.exists() || generatedFile.length() < 1024) {
                val err = "Error en extractor de audio: $lastError"
                onUpdate(task.copy(stage = DownloadStage.ERROR, error = err, statusMessage = err))
                return@withContext Result.failure(Exception(err))
            }

            // Incrustar carátula HD + etiquetas ID3v2 limpias en el MP3 descargado
            val finalAudioFile = if (embedCoverArt && hasFfmpeg && !track.coverUrl.isNullOrBlank() &&
                generatedFile.extension.equals("mp3", ignoreCase = true)
            ) {
                val coverFile = com.boumusic.desktop.audio.AudioTagEditor.downloadCoverImage(track.coverUrl, File(taskTempDir, "cover.jpg"))
                if (coverFile != null) {
                    onUpdate(task.copy(stage = DownloadStage.CONVERTING, progress = 0.95f, statusMessage = "Incrustando carátula HD y metadatos..."))
                    embedCoverIntoMp3(task.id, ffmpeg, generatedFile, File(taskTempDir, "${sanitizedBaseName}_tagged.mp3"), track, coverFile)
                        ?: generatedFile
                } else {
                    generatedFile
                }
            } else {
                generatedFile
            }

            return@withContext finalizeDownload(task, finalAudioFile, subfolderName, onUpdate)
        } catch (ce: CancellationException) {
            cancelTask(task.id)
            throw ce
        } catch (t: Throwable) {
            val err = "Excepción en descarga: ${t.message}"
            onUpdate(task.copy(stage = DownloadStage.ERROR, error = err, statusMessage = err))
            return@withContext Result.failure(t)
        } finally {
            activeProcesses.remove(task.id)
            try { taskTempDir.deleteRecursively() } catch (_: Exception) {}
        }
    }

    private fun findGeneratedAudioFile(dir: File, sanitizedBaseName: String): File? {
        val preferredExts = listOf("mp3", "m4a", "mp4", "ogg", "opus", "webm", "flac", "wav")
        for (ext in preferredExts) {
            val exact = File(dir, "$sanitizedBaseName.$ext")
            if (exact.exists() && exact.length() > 1024) return exact
        }
        return dir.listFiles()?.firstOrNull {
            it.isFile && it.extension.lowercase() in preferredExts && it.length() > 1024
        }
    }

    private fun runYtDlpAttempt(
        task: DownloadTask,
        cmd: List<String>,
        onUpdate: (DownloadTask) -> Unit
    ): Pair<Int, String> {
        val pb = ProcessBuilder(cmd)
        pb.redirectErrorStream(true)
        val proc = pb.start()
        activeProcesses[task.id] = proc

        onUpdate(task.copy(stage = DownloadStage.DOWNLOADING, statusMessage = "Descargando stream de audio..."))

        val outputBuffer = ArrayDeque<String>(40)
        try {
            proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val l = line ?: break
                    if (outputBuffer.size >= 40) outputBuffer.removeFirst()
                    outputBuffer.addLast(l)

                    val m = progressPattern.matcher(l)
                    if (m.find()) {
                        val pct = m.group(1).toFloatOrNull() ?: 0f
                        val normalized = (pct / 100f).coerceIn(0f, 0.94f)
                        onUpdate(
                            task.copy(
                                stage = DownloadStage.DOWNLOADING,
                                progress = normalized,
                                statusMessage = "Descargando: %.1f%%".format(pct)
                            )
                        )
                    } else if (l.contains("[ExtractAudio]", ignoreCase = true) ||
                        l.contains("[Metadata]", ignoreCase = true) ||
                        l.contains("[ffmpeg]", ignoreCase = true)
                    ) {
                        onUpdate(
                            task.copy(
                                stage = DownloadStage.CONVERTING,
                                progress = 0.95f,
                                statusMessage = "Convirtiendo a MP3..."
                            )
                        )
                    }
                }
            }

            val finished = proc.waitFor(180, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return -1 to "Tiempo de espera agotado (timeout 180s)"
            }
            val exitCode = proc.exitValue()
            if (exitCode == 0) return 0 to ""

            val errorDetail = outputBuffer.findLast { it.contains("ERROR:", ignoreCase = true) }
                ?: outputBuffer.lastOrNull { it.isNotBlank() }
                ?: "código $exitCode"
            return exitCode to errorDetail
        } finally {
            activeProcesses.remove(task.id)
            if (proc.isAlive) {
                try { proc.destroyForcibly() } catch (_: Exception) {}
            }
        }
    }

    private fun convertToMp3WithMetadata(
        taskId: String,
        ffmpeg: File,
        inputFile: File,
        outputFile: File,
        track: DownloadTrackItem,
        coverFile: File? = null
    ): File? {
        return try {
            val cmd = mutableListOf(
                ffmpeg.absolutePath,
                "-y",
                "-i", inputFile.absolutePath
            )
            if (coverFile != null && coverFile.exists()) {
                cmd.addAll(listOf("-i", coverFile.absolutePath, "-map", "0:a:0", "-map", "1:v:0", "-c:v", "mjpeg", "-disposition:v:0", "attached_pic"))
            } else {
                cmd.add("-vn")
            }
            cmd.addAll(
                listOf(
                    "-codec:a", "libmp3lame",
                    "-b:a", "320k",
                    "-id3v2_version", "3",
                    "-metadata", "title=${track.title}",
                    "-metadata", "artist=${track.artist}"
                )
            )
            if (track.album.isNotBlank()) {
                cmd.addAll(listOf("-metadata", "album=${track.album}"))
            }
            cmd.add(outputFile.absolutePath)

            val pb = ProcessBuilder(cmd)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            activeProcesses[taskId] = proc
            proc.inputStream.bufferedReader().use { it.readText() }
            val finished = proc.waitFor(120, TimeUnit.SECONDS)
            activeProcesses.remove(taskId)
            if (!finished) {
                proc.destroyForcibly()
                return null
            }
            if (proc.exitValue() == 0 && outputFile.exists() && outputFile.length() > 1024) {
                inputFile.delete()
                outputFile
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun embedCoverIntoMp3(
        taskId: String,
        ffmpeg: File,
        inputFile: File,
        outputFile: File,
        track: DownloadTrackItem,
        coverFile: File
    ): File? {
        return try {
            val cmd = mutableListOf(
                ffmpeg.absolutePath,
                "-y",
                "-i", inputFile.absolutePath,
                "-i", coverFile.absolutePath,
                "-map", "0:a:0",
                "-map", "1:v:0",
                "-c:a", "copy",
                "-c:v", "mjpeg",
                "-disposition:v:0", "attached_pic",
                "-id3v2_version", "3",
                "-metadata", "title=${track.title}",
                "-metadata", "artist=${track.artist}"
            )
            if (track.album.isNotBlank()) {
                cmd.addAll(listOf("-metadata", "album=${track.album}"))
            }
            cmd.add(outputFile.absolutePath)

            val pb = ProcessBuilder(cmd)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            activeProcesses[taskId] = proc
            proc.inputStream.bufferedReader().use { it.readText() }
            val finished = proc.waitFor(60, TimeUnit.SECONDS)
            activeProcesses.remove(taskId)
            if (!finished) {
                proc.destroyForcibly()
                return null
            }
            if (proc.exitValue() == 0 && outputFile.exists() && outputFile.length() > 1024) {
                // Conservar el nombre de archivo original limpio
                val finalNamed = File(inputFile.parentFile, inputFile.name)
                if (outputFile.canonicalPath != finalNamed.canonicalPath) {
                    outputFile.copyTo(finalNamed, overwrite = true)
                    outputFile.delete()
                }
                finalNamed
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun finalizeDownload(
        task: DownloadTask,
        generatedFile: File,
        subfolderName: String?,
        onUpdate: (DownloadTask) -> Unit
    ): Result<File?> = withContext(Dispatchers.IO) {
        val track = task.track
        val cleanSubfolder = subfolderName?.takeIf { it.isNotBlank() }?.let { sanitizeFilename(it) }
        onUpdate(task.copy(stage = DownloadStage.CONVERTING, progress = 0.96f, statusMessage = "Guardando archivo..."))

        // 1. Destino LOCAL
        if (task.destination.type == DestinationType.LOCAL) {
            val baseDir = task.destination.localFolder ?: repository.defaultMusicDir
            val targetDir = if (cleanSubfolder != null) File(baseDir, cleanSubfolder) else baseDir
            if (!targetDir.exists()) targetDir.mkdirs()
            val destFile = File(targetDir, generatedFile.name)

            if (destFile.canonicalPath != generatedFile.canonicalPath) {
                generatedFile.copyTo(destFile, overwrite = true)
            }

            val newSong = Song(
                id = destFile.absolutePath.hashCode().toLong(),
                title = track.title,
                artist = track.artist,
                album = track.album.ifBlank { targetDir.name },
                duration = if (track.durationMs > 0) track.durationMs else 180000L,
                path = destFile.absolutePath,
                isRemote = false,
                fileSize = destFile.length()
            )

            repository.upsertCachedSong(newSong)

            onUpdate(
                task.copy(
                    stage = DownloadStage.COMPLETED,
                    progress = 1.0f,
                    statusMessage = "Guardado en biblioteca local",
                    outputFile = destFile
                )
            )
            return@withContext Result.success(destFile)
        }

        // 2. Destino REMOTO (SMB, FTP o WebDAV)
        val serverConfig = task.destination.serverConfig
        if (serverConfig == null) {
            val err = "Servidor remoto no configurado"
            onUpdate(task.copy(stage = DownloadStage.ERROR, error = err, statusMessage = err))
            return@withContext Result.failure(Exception(err))
        }
        if (serverConfig.isSubsonic) {
            val err = "Subsonic/Navidrome es de solo lectura y no admite subidas directas"
            onUpdate(task.copy(stage = DownloadStage.ERROR, error = err, statusMessage = err))
            return@withContext Result.failure(Exception(err))
        }

        onUpdate(task.copy(stage = DownloadStage.UPLOADING, progress = 0.97f, statusMessage = "Subiendo a ${serverConfig.name}..."))

        val baseRemoteDir = if (serverConfig.isSmb) {
            task.destination.remoteSubPath
        } else {
            task.destination.remoteSubPath.ifBlank { "/" }
        }
        val remoteDir = if (cleanSubfolder != null) {
            val trimmedBase = baseRemoteDir.trimEnd('/', '\\')
            if (trimmedBase.isBlank()) cleanSubfolder else "$trimmedBase/$cleanSubfolder"
        } else {
            baseRemoteDir
        }

        val uploadRes = if (serverConfig.isSmb) {
            smbManager.uploadFile(serverConfig, remoteDir, generatedFile) { p ->
                onUpdate(task.copy(stage = DownloadStage.UPLOADING, progress = 0.97f + (p * 0.03f), statusMessage = "Subiendo a SMB: ${(p * 100).toInt()}%"))
            }
        } else {
            val proto = if (serverConfig.isWebDav) "WebDAV" else "FTP"
            ftpManager.uploadSong(serverConfig, remoteDir, generatedFile) { p ->
                onUpdate(task.copy(stage = DownloadStage.UPLOADING, progress = 0.97f + (p * 0.03f), statusMessage = "Subiendo a $proto: ${(p * 100).toInt()}%"))
            }
        }

        if (uploadRes.isSuccess) {
            val shownPath = if (serverConfig.isSmb) "\\\\${serverConfig.host}\\${serverConfig.cleanSmbShare}" else remoteDir
            onUpdate(
                task.copy(
                    stage = DownloadStage.COMPLETED,
                    progress = 1.0f,
                    statusMessage = "Subido con éxito a ${serverConfig.name} ($shownPath)"
                )
            )
            return@withContext Result.success(null)
        } else {
            val err = "Error al subir a servidor: ${uploadRes.exceptionOrNull()?.message}"
            onUpdate(task.copy(stage = DownloadStage.ERROR, error = err, statusMessage = err))
            return@withContext Result.failure(Exception(err))
        }
    }

    private fun downloadHttpStream(
        primaryUrl: String,
        fallbackUrl: String,
        destFile: File,
        onProgress: (Float) -> Unit
    ): Boolean {
        val urls = listOf(primaryUrl, fallbackUrl).filter { it.isNotBlank() }.distinct()
        for (u in urls) {
            try {
                val req = Request.Builder()
                    .url(u)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful && resp.body != null) {
                        val body = resp.body!!
                        val total = body.contentLength()
                        body.byteStream().use { inp ->
                            FileOutputStream(destFile).use { outp ->
                                val buf = ByteArray(32 * 1024)
                                var read: Int
                                var written = 0L
                                while (inp.read(buf).also { read = it } != -1) {
                                    outp.write(buf, 0, read)
                                    written += read
                                    if (total > 0) {
                                        onProgress(written.toFloat() / total)
                                    }
                                }
                            }
                        }
                        if (destFile.exists() && destFile.length() > 1024) return true
                    }
                }
            } catch (_: Exception) {
                try { destFile.delete() } catch (_: Exception) {}
            }
        }
        return false
    }

    private fun autoDownloadYtDlp(): File? = synchronized(binaryInstallLock) {
        val existing = getYtDlpBinary()
        if (existing.exists() && existing.length() > 1024 && (isWindows || existing.canExecute())) {
            return existing
        }
        try {
            val downloadUrl = if (isWindows) {
                "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp.exe"
            } else {
                "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp"
            }
            val req = Request.Builder().url(downloadUrl).build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful && resp.body != null) {
                    val target = File(binDir, ytdlpName)
                    val tmpTarget = File(binDir, "$ytdlpName.tmp")
                    target.parentFile?.mkdirs()
                    resp.body!!.byteStream().use { input ->
                        tmpTarget.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (tmpTarget.length() > 1024) {
                        if (target.exists()) target.delete()
                        tmpTarget.renameTo(target)
                        target.setExecutable(true)
                        if (!isWindows) {
                            try {
                                Runtime.getRuntime().exec(arrayOf("chmod", "+x", target.absolutePath)).waitFor()
                            } catch (_: Exception) {}
                        }
                        return target
                    } else {
                        tmpTarget.delete()
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }

    private fun autoDownloadFfmpeg(): File? = synchronized(binaryInstallLock) {
        val existing = getFfmpegBinary()
        if (existing.exists() && existing.length() > 1024 && (isWindows || existing.canExecute())) {
            return existing
        }
        try {
            val arch = System.getProperty("os.arch", "").lowercase()
            val assetName = when {
                isWindows -> "ffmpeg-win32-x64.gz"
                arch.contains("aarch64") || arch.contains("arm64") -> "ffmpeg-linux-arm64.gz"
                else -> "ffmpeg-linux-x64.gz"
            }
            val downloadUrl = "https://github.com/eugeneware/ffmpeg-static/releases/latest/download/$assetName"
            val req = Request.Builder().url(downloadUrl).build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful && resp.body != null) {
                    val target = File(binDir, ffmpegName)
                    val tmpTarget = File(binDir, "$ffmpegName.tmp")
                    target.parentFile?.mkdirs()
                    GZIPInputStream(resp.body!!.byteStream()).use { gzipIn ->
                        tmpTarget.outputStream().use { output ->
                            gzipIn.copyTo(output)
                        }
                    }
                    if (tmpTarget.length() > 1024 * 1024) {
                        if (target.exists()) target.delete()
                        tmpTarget.renameTo(target)
                        target.setExecutable(true)
                        if (!isWindows) {
                            try {
                                Runtime.getRuntime().exec(arrayOf("chmod", "+x", target.absolutePath)).waitFor()
                            } catch (_: Exception) {}
                        }
                        return target
                    } else {
                        tmpTarget.delete()
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return null
    }
}
