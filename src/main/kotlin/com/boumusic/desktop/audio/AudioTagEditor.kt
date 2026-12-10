package com.boumusic.desktop.audio

import com.boumusic.desktop.downloader.SpotifyEmbedResolver
import com.boumusic.desktop.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class OnlineMetadataSuggestion(
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String?
)

object AudioTagEditor {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun searchOnlineSuggestions(query: String): List<OnlineMetadataSuggestion> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        try {
            SpotifyEmbedResolver.resolve(query, limit = 8).map {
                OnlineMetadataSuggestion(
                    title = it.title,
                    artist = it.artist,
                    album = it.album,
                    coverUrl = it.coverUrl
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Edita los metadatos (título, artista, álbum, género) e incrusta opcionalmente una carátula HD
     * sin recodificar el audio (-c:a copy) usando FFmpeg.
     */
    suspend fun writeTagsToFile(
        ffmpegBinary: File?,
        song: Song,
        newTitle: String,
        newArtist: String,
        newAlbum: String,
        newGenre: String,
        coverUrl: String? = null,
        localCoverFile: File? = null
    ): Result<Song> = withContext(Dispatchers.IO) {
        val audioFile = File(song.path)
        if (!audioFile.exists()) {
            return@withContext Result.failure(Exception("El archivo de audio no existe en disco"))
        }

        val ext = audioFile.extension.lowercase()
        val updatedSong = song.copy(
            title = newTitle.trim().ifBlank { song.title },
            artist = newArtist.trim().ifBlank { song.artist },
            album = newAlbum.trim().ifBlank { song.album },
            genre = newGenre.trim().ifBlank { song.genre }
        )

        val hasFfmpeg = ffmpegBinary != null && ffmpegBinary.exists() && ffmpegBinary.length() > 1024
        if (!hasFfmpeg) {
            // Si FFmpeg aún no está disponible, al menos persistimos los metadatos actualizados en el caché de Boumusic
            return@withContext Result.success(updatedSong)
        }

        val tempDir = File(System.getProperty("java.io.tmpdir"), "boumusic_tag_edit_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            var coverFile: File? = localCoverFile?.takeIf { it.exists() && it.length() > 256 }
            if (coverFile == null && !coverUrl.isNullOrBlank() && coverUrl.startsWith("http")) {
                coverFile = downloadCoverImage(coverUrl, File(tempDir, "cover.jpg"))
            }

            val outTemp = File(tempDir, "tagged_${audioFile.name}")
            val cmd = mutableListOf(
                ffmpegBinary!!.absolutePath,
                "-y",
                "-i", audioFile.absolutePath
            )

            val supportsCoverEmbed = ext in setOf("mp3", "m4a", "mp4", "flac")
            if (coverFile != null && supportsCoverEmbed) {
                cmd.addAll(listOf("-i", coverFile.absolutePath))
                cmd.addAll(listOf("-map", "0:a:0", "-map", "1:v:0", "-c:a", "copy", "-c:v", "mjpeg", "-disposition:v:0", "attached_pic"))
            } else {
                cmd.addAll(listOf("-map", "0", "-c", "copy"))
            }

            if (ext == "mp3") {
                cmd.addAll(listOf("-id3v2_version", "3"))
            }
            cmd.addAll(
                listOf(
                    "-metadata", "title=${updatedSong.title}",
                    "-metadata", "artist=${updatedSong.artist}",
                    "-metadata", "album=${updatedSong.album}",
                    "-metadata", "genre=${updatedSong.genre}",
                    outTemp.absolutePath
                )
            )

            val pb = ProcessBuilder(cmd)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader().use { it.readText() }
            val finished = proc.waitFor(60, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@withContext Result.failure(Exception("Tiempo de espera agotado al guardar etiquetas"))
            }

            if (proc.exitValue() == 0 && outTemp.exists() && outTemp.length() > 1024) {
                // Reemplazo seguro (con breve reintento en Windows si el archivo acaba de liberarse)
                var replaced = false
                for (attempt in 0..2) {
                    try {
                        outTemp.copyTo(audioFile, overwrite = true)
                        replaced = true
                        break
                    } catch (_: Exception) {
                        Thread.sleep(150)
                    }
                }
                if (!replaced) {
                    return@withContext Result.failure(Exception("No se pudo sobrescribir el archivo (puede estar en uso)"))
                }
                Result.success(updatedSong.copy(fileSize = audioFile.length()))
            } else {
                val tail = output.lines().lastOrNull { it.isNotBlank() } ?: "código ${proc.exitValue()}"
                Result.failure(Exception("FFmpeg no pudo actualizar las etiquetas: $tail"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            try { tempDir.deleteRecursively() } catch (_: Exception) {}
        }
    }

    internal fun downloadCoverImage(url: String, destFile: File): File? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) return null
                resp.body!!.byteStream().use { inp ->
                    FileOutputStream(destFile).use { out -> inp.copyTo(out) }
                }
                if (destFile.exists() && destFile.length() > 256) destFile else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
