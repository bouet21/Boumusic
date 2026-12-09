package com.boumusic.desktop.downloader

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

data class DirectStreamResult(
    val streamUrl: String,
    val fallbackUrl: String,
    val title: String,
    val artist: String,
    val album: String,
    val coverUrl: String,
    val extension: String = "m4a"
)

object HighFidelityAudioResolver {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val desKey = SecretKeySpec("38346591".toByteArray(Charsets.UTF_8), "DES")

    fun resolveDirectStream(query: String): DirectStreamResult? {
        val clean = query.trim()
        if (clean.contains(" - ")) {
            val parts = clean.split(" - ", limit = 2)
            val first = parts[0].trim()
            val second = parts[1].trim()
            return resolveDirectStream(first, second) ?: resolveDirectStream(second, first)
        }
        return resolveDirectStream("", clean)
    }

    internal fun normalizeForMatch(text: String): String {
        val unescaped = text
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
        return Normalizer.normalize(unescaped, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase()
            .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    internal fun isTrackMatch(
        requestedArtist: String,
        requestedTitle: String,
        candidateArtist: String,
        candidateTitle: String
    ): Boolean {
        val reqTitleNorm = normalizeForMatch(requestedTitle)
        val candTitleNorm = normalizeForMatch(candidateTitle)
        if (reqTitleNorm.isBlank() || candTitleNorm.isBlank()) return false

        val titleTokens = reqTitleNorm.split(" ").filter { it.length >= 2 }
        val candTitleTokens = candTitleNorm.split(" ").filter { it.length >= 2 }.toSet()
        val titleMatches = if (titleTokens.isEmpty()) {
            candTitleNorm.contains(reqTitleNorm) || reqTitleNorm.contains(candTitleNorm)
        } else {
            val matched = titleTokens.count { it in candTitleTokens }
            (matched.toDouble() / titleTokens.size) >= 0.7 ||
                candTitleNorm.contains(reqTitleNorm) ||
                reqTitleNorm.contains(candTitleNorm)
        }
        if (!titleMatches) return false

        val reqArtistNorm = normalizeForMatch(requestedArtist)
        if (reqArtistNorm.isBlank() || reqArtistNorm == "desconocido" || reqArtistNorm == "artista") {
            return true
        }
        val candArtistNorm = normalizeForMatch(candidateArtist)
        if (candArtistNorm.isBlank()) return false

        val artistTokens = reqArtistNorm.split(" ").filter { it.length >= 2 }
        val candArtistTokens = candArtistNorm.split(" ").filter { it.length >= 2 }.toSet()
        if (artistTokens.isEmpty()) {
            return candArtistNorm.contains(reqArtistNorm) || reqArtistNorm.contains(candArtistNorm)
        }
        val artistMatched = artistTokens.count { it in candArtistTokens }
        return artistMatched >= 1 && (
            (artistMatched.toDouble() / artistTokens.size) >= 0.5 ||
                candArtistNorm.contains(reqArtistNorm) ||
                reqArtistNorm.contains(candArtistNorm)
            )
    }

    /**
     * Resuelve un stream de audio directo de alta fidelidad (320kbps / 160kbps) verificando coincidencia real.
     */
    fun resolveDirectStream(artist: String, title: String): DirectStreamResult? {
        val cleanArtist = normalizeForMatch(artist)
        val cleanTitle = normalizeForMatch(title)
        val query = "$cleanTitle $cleanArtist".trim()
        if (query.isBlank()) return null

        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val searchUrl = "https://www.jiosaavn.com/api.php?__call=autocomplete.get&_format=json&_marker=0&cc=in&includeMetaTags=1&query=$encoded"
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .build()

            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) return null
                resp.body!!.string()
            }

            val json = JSONObject(body)
            val songsData = json.optJSONObject("songs")?.optJSONArray("data")
            if (songsData == null || songsData.length() == 0) return null

            // Seleccionar solo un candidato que realmente coincida con el título y artista solicitados
            var matchedPid: String? = null
            for (i in 0 until songsData.length()) {
                val cand = songsData.optJSONObject(i) ?: continue
                val pid = cand.optString("id", "")
                if (pid.isBlank()) continue
                val candTitle = cand.optString("title", "")
                val candMoreInfo = cand.optJSONObject("more_info")
                val candArtist = candMoreInfo?.optString("primary_artists", "")
                    ?.ifBlank { candMoreInfo.optString("singers", "") }
                    ?.ifBlank { cand.optString("description", "") }
                    ?: cand.optString("description", "")

                if (isTrackMatch(artist, title, candArtist, candTitle)) {
                    matchedPid = pid
                    break
                }
            }
            val songPid = matchedPid ?: return null

            // 2. Detalles de la canción y URL cifrada
            val detailsUrl = "https://www.jiosaavn.com/api.php?__call=song.getDetails&cc=in&_marker=0&_format=json&pids=$songPid"
            val detailsReq = Request.Builder()
                .url(detailsUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .build()

            val detailsBody = client.newCall(detailsReq).execute().use { detailsResp ->
                if (!detailsResp.isSuccessful || detailsResp.body == null) return null
                detailsResp.body!!.string()
            }

            val detailsJson = JSONObject(detailsBody)
            val songObj = detailsJson.optJSONObject(songPid) ?: return null

            val songTitle = songObj.optString("song", title)
            val songArtist = songObj.optString("primary_artists", artist)
            if (!isTrackMatch(artist, title, songArtist, songTitle)) {
                return null
            }

            val encMediaUrl = songObj.optString("encrypted_media_url", "")
            if (encMediaUrl.isBlank()) return null

            // 3. Descifrado DES ECB
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, desKey)
            val decodedBytes = Base64.getDecoder().decode(encMediaUrl)
            val decryptedBytes = cipher.doFinal(decodedBytes)
            val rawUrl = String(decryptedBytes, Charsets.UTF_8).trim()
            if (!rawUrl.startsWith("http")) return null

            // 4. Mejorar calidad a 320kbps solo si el track la soporta (o 160kbps como alternativa)
            val has320 = songObj.optString("320kbps", "false").equals("true", ignoreCase = true)
            val highQualityUrl = when {
                has320 && rawUrl.contains("_96.") -> rawUrl.replace("_96.", "_320.")
                has320 && rawUrl.contains("_160.") -> rawUrl.replace("_160.", "_320.")
                rawUrl.contains("_96.") -> rawUrl.replace("_96.", "_160.")
                else -> rawUrl
            }

            val songAlbum = songObj.optString("album", "")
            val songImage = songObj.optString("image", "").replace("150x150", "500x500")

            return DirectStreamResult(
                streamUrl = highQualityUrl,
                fallbackUrl = rawUrl,
                title = songTitle,
                artist = songArtist,
                album = songAlbum,
                coverUrl = songImage,
                extension = "m4a"
            )
        } catch (_: Exception) {
            return null
        }
    }
}
