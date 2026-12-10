package com.boumusic.desktop.viewmodel

import com.boumusic.desktop.audio.AudioMetadataHelper
import com.boumusic.desktop.audio.AudioPlayer
import com.boumusic.desktop.audio.AudioTagEditor
import com.boumusic.desktop.data.BackupManager
import com.boumusic.desktop.data.HistoryAndStatsManager
import com.boumusic.desktop.data.MusicRepository
import com.boumusic.desktop.downloader.DestinationType
import com.boumusic.desktop.downloader.DownloadDestination
import com.boumusic.desktop.downloader.DownloadStage
import com.boumusic.desktop.downloader.DownloadTask
import com.boumusic.desktop.downloader.DownloadTrackItem
import com.boumusic.desktop.downloader.SpotifyEmbedResolver
import com.boumusic.desktop.downloader.TrackDownloaderEngine
import com.boumusic.desktop.ftp.FtpManager
import com.boumusic.desktop.model.FtpConfig
import com.boumusic.desktop.model.FtpItem
import com.boumusic.desktop.model.Playlist
import com.boumusic.desktop.model.Song
import com.boumusic.desktop.model.SongSortOrder
import com.boumusic.desktop.sync.NetworkDevice
import com.boumusic.desktop.sync.NetworkSyncManager
import com.boumusic.desktop.system.DiscordRpcManager
import com.boumusic.desktop.system.DiscordRpcStatus
import com.boumusic.desktop.system.ReleaseUpdateInfo
import com.boumusic.desktop.system.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class DesktopSection(val title: String) {
    LIBRARY("Biblioteca"),
    PLAYLISTS("Listas"),
    QUEUE("Cola de reproducción"),
    DOWNLOADER("Descargas"),
    SERVERS("Servidores"),
    BACKUP("Sincronización & Backup"),
    EQUALIZER("Ecualizador"),
    WRAPPED("Boumusic Wrapped"),
    CUSTOMIZATION("Personalización")
}

enum class RepeatMode(val label: String) {
    OFF("Desactivado"),
    ALL("Repetir todo"),
    ONE("Repetir una")
}

enum class LibrarySubTab(val title: String) {
    ALL_SONGS("Canciones"),
    ARTISTS("Artistas"),
    ALBUMS("Álbumes"),
    GENRES("Géneros")
}

enum class SmartPlaylistType(val id: String, val title: String, val subtitle: String) {
    FAVORITES("smart_favorites", "❤️ Favoritas", "Canciones que marcaste con Me gusta"),
    RECENTLY_ADDED("smart_recent", "🆕 Añadidas recientemente", "Últimas canciones en tu biblioteca"),
    MOST_PLAYED("smart_most_played", "🔥 Más escuchadas", "Tus temas más reproducidos"),
    NEVER_PLAYED("smart_never_played", "✨ Nunca escuchadas", "Joyas pendientes de descubrir")
}

class DesktopMusicViewModel(
    val repository: MusicRepository = MusicRepository(),
    val ftpManager: FtpManager = FtpManager(),
    val player: AudioPlayer = AudioPlayer(),
    val historyManager: HistoryAndStatsManager = HistoryAndStatsManager()
) {

    private val scope = CoroutineScope(
        (if (java.awt.GraphicsEnvironment.isHeadless()) Dispatchers.Default else Dispatchers.Main) + SupervisorJob()
    )

    private val _currentSection = MutableStateFlow(DesktopSection.LIBRARY)
    val currentSection: StateFlow<DesktopSection> = _currentSection.asStateFlow()

    fun setSection(section: DesktopSection) {
        _currentSection.value = section
    }

    // SUB-PESTAÑAS DE BIBLIOTECA
    private val _librarySubTab = MutableStateFlow(LibrarySubTab.ALL_SONGS)
    val librarySubTab: StateFlow<LibrarySubTab> = _librarySubTab.asStateFlow()

    fun setLibrarySubTab(tab: LibrarySubTab) {
        _librarySubTab.value = tab
    }

    private val _selectedArtist = MutableStateFlow<String?>(null)
    val selectedArtist: StateFlow<String?> = _selectedArtist.asStateFlow()
    fun selectArtist(artist: String?) { _selectedArtist.value = artist }

    private val _selectedAlbum = MutableStateFlow<String?>(null)
    val selectedAlbum: StateFlow<String?> = _selectedAlbum.asStateFlow()
    fun selectAlbum(album: String?) { _selectedAlbum.value = album }

    private val _selectedGenre = MutableStateFlow<String?>(null)
    val selectedGenre: StateFlow<String?> = _selectedGenre.asStateFlow()
    fun selectGenre(genre: String?) { _selectedGenre.value = genre }

    // BIBLIOTECA LOCAL
    private val _songs = MutableStateFlow<List<Song>>(emptyList())
    val songs: StateFlow<List<Song>> = _songs.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    private val _sortOrder = MutableStateFlow(SongSortOrder.DEFAULT)
    val sortOrder: StateFlow<SongSortOrder> = _sortOrder.asStateFlow()

    fun setSortOrder(order: SongSortOrder) {
        _sortOrder.value = order
    }

    private data class LibraryFilterParams(
        val query: String,
        val sort: SongSortOrder,
        val artist: String?,
        val album: String?,
        val genre: String?
    )

    private val _filterParams = combine(
        _searchQuery,
        _sortOrder,
        _selectedArtist,
        _selectedAlbum,
        _selectedGenre
    ) { query, sort, artist, album, genre ->
        LibraryFilterParams(query, sort, artist, album, genre)
    }

    val filteredSongs: StateFlow<List<Song>> = combine(
        _songs,
        _filterParams
    ) { songList, filters ->
        var list = songList

        // Filtro por artista si hay uno seleccionado
        if (filters.artist != null) {
            list = list.filter { it.artist.equals(filters.artist, ignoreCase = true) }
        }
        // Filtro por álbum si hay uno seleccionado
        if (filters.album != null) {
            list = list.filter { it.album.equals(filters.album, ignoreCase = true) }
        }
        // Filtro por género si hay uno seleccionado
        if (filters.genre != null) {
            list = list.filter { it.genre.equals(filters.genre, ignoreCase = true) }
        }

        val filtered = if (filters.query.isBlank()) {
            list
        } else {
            val q = filters.query.trim()
            list.filter {
                it.title.contains(q, ignoreCase = true) ||
                it.artist.contains(q, ignoreCase = true) ||
                it.album.contains(q, ignoreCase = true)
            }
        }
        when (filters.sort) {
            SongSortOrder.DEFAULT -> filtered
            SongSortOrder.TITLE_ASC -> filtered.sortedBy { it.title.lowercase() }
            SongSortOrder.ARTIST_ASC -> filtered.sortedWith(compareBy({ it.artist.lowercase() }, { it.title.lowercase() }))
            SongSortOrder.DURATION_DESC -> filtered.sortedByDescending { it.duration }
            SongSortOrder.RECENT -> filtered.sortedByDescending { it.id }
        }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val artists: StateFlow<List<Pair<String, Int>>> = _songs.map { list ->
        list.groupBy { it.artist.ifBlank { "Desconocido" } }
            .map { (artist, sList) -> artist to sList.size }
            .sortedBy { it.first.lowercase() }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val albums: StateFlow<List<Pair<String, Int>>> = _songs.map { list ->
        list.groupBy { it.album.ifBlank { "Varios" } }
            .map { (album, sList) -> album to sList.size }
            .sortedBy { it.first.lowercase() }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val genres: StateFlow<List<Pair<String, Int>>> = _songs.map { list ->
        list.groupBy { it.genre.ifBlank { "General" } }
            .map { (genre, sList) -> genre to sList.size }
            .sortedBy { it.first.lowercase() }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    // COLA Y REPRODUCCIÓN
    private val _playbackQueue = MutableStateFlow<List<Song>>(emptyList())
    val playbackQueue: StateFlow<List<Song>> = _playbackQueue.asStateFlow()

    private var currentIndex = 0
    private val _isShuffle = MutableStateFlow(false)
    val isShuffle: StateFlow<Boolean> = _isShuffle.asStateFlow()

    private val _repeatMode = MutableStateFlow(RepeatMode.OFF)
    val repeatMode: StateFlow<RepeatMode> = _repeatMode.asStateFlow()

    // RADIO INFINITA / AUTO-PLAY (#10)
    private val _isAutoPlayEnabled = MutableStateFlow(repository.loadBooleanPref("auto_play", true))
    val isAutoPlayEnabled: StateFlow<Boolean> = _isAutoPlayEnabled.asStateFlow()

    fun toggleAutoPlay() {
        val next = !_isAutoPlayEnabled.value
        _isAutoPlayEnabled.value = next
        scope.launch { repository.saveBooleanPref("auto_play", next) }
    }

    // FAVORITAS Y LISTAS INTELIGENTES (#3)
    private val _favoriteSongIds = MutableStateFlow<Set<Long>>(emptySet())
    val favoriteSongIds: StateFlow<Set<Long>> = _favoriteSongIds.asStateFlow()

    private val _selectedSmartPlaylist = MutableStateFlow<SmartPlaylistType?>(null)
    val selectedSmartPlaylist: StateFlow<SmartPlaylistType?> = _selectedSmartPlaylist.asStateFlow()

    fun selectSmartPlaylist(type: SmartPlaylistType?) {
        _selectedSmartPlaylist.value = type
        if (type != null) _selectedPlaylist.value = null
    }

    fun isFavorite(songId: Long): Boolean = _favoriteSongIds.value.contains(songId)

    fun toggleFavorite(song: Song) {
        val updated = _favoriteSongIds.value.toMutableSet()
        if (!updated.add(song.id)) updated.remove(song.id)
        _favoriteSongIds.value = updated
        scope.launch { repository.saveFavoriteSongIds(updated) }
    }

    fun getSmartPlaylistSongs(type: SmartPlaylistType): List<Song> {
        val all = _songs.value
        return when (type) {
            SmartPlaylistType.FAVORITES -> {
                val favs = _favoriteSongIds.value
                all.filter { it.id in favs }
            }
            SmartPlaylistType.RECENTLY_ADDED -> {
                all.sortedByDescending {
                    val f = File(it.path)
                    if (f.exists()) f.lastModified() else it.id
                }.take(50)
            }
            SmartPlaylistType.MOST_PLAYED -> {
                val topIds = historyManager.getMostPlayedSongIds(50)
                val songMap = all.associateBy { it.id }
                topIds.mapNotNull { songMap[it] }
            }
            SmartPlaylistType.NEVER_PLAYED -> {
                val played = historyManager.getAllPlayedSongIds()
                all.filter { it.id !in played }
            }
        }
    }

    internal fun pickAutoPlayNextSong(reference: Song?, excludeIds: Set<Long>): Song? {
        val library = _songs.value
        if (library.isEmpty()) return null
        val freshPool = library.filter { it.id !in excludeIds && it.id != reference?.id }
        val pool = if (freshPool.isNotEmpty()) freshPool else library.filter { it.id != reference?.id }
        if (pool.isEmpty()) return null
        if (reference == null) return pool.random()

        return pool.maxByOrNull { cand ->
            var score = (0..25).random()
            if (reference.artist.isNotBlank() && cand.artist.equals(reference.artist, ignoreCase = true)) score += 50
            if (reference.genre.isNotBlank() && cand.genre.equals(reference.genre, ignoreCase = true)) score += 30
            if (reference.album.isNotBlank() && cand.album.equals(reference.album, ignoreCase = true)) score += 20
            score
        }
    }

    // DISCORD RICH PRESENCE (#6), VISUALIZADOR (#7) Y ACTUALIZADOR (#5)
    private val _discordClientId = MutableStateFlow(
        repository.loadStringPref("discord_client_id", DiscordRpcManager.DEFAULT_CLIENT_ID)
            .ifBlank { DiscordRpcManager.DEFAULT_CLIENT_ID }
    )
    val discordClientId: StateFlow<String> = _discordClientId.asStateFlow()

    val discordRpc = DiscordRpcManager(initialClientId = _discordClientId.value)
    val discordRpcStatus: StateFlow<DiscordRpcStatus> = discordRpc.status

    private val _isDiscordRpcEnabled = MutableStateFlow(repository.loadBooleanPref("discord_rpc", false))
    val isDiscordRpcEnabled: StateFlow<Boolean> = _isDiscordRpcEnabled.asStateFlow()

    fun setDiscordClientId(newId: String) {
        val cleaned = newId.trim().ifBlank { DiscordRpcManager.DEFAULT_CLIENT_ID }
        _discordClientId.value = cleaned
        discordRpc.setClientId(
            newClientId = cleaned,
            currentSong = player.currentSong.value,
            isPlaying = player.isPlaying.value,
            positionSec = player.currentPositionSec.value,
            durationSec = player.durationSec.value
        )
        scope.launch { repository.saveStringPref("discord_client_id", cleaned) }
    }

    fun setDiscordRpcEnabled(enabled: Boolean) {
        _isDiscordRpcEnabled.value = enabled
        discordRpc.setEnabled(
            enabled = enabled,
            currentSong = player.currentSong.value,
            isPlaying = player.isPlaying.value,
            positionSec = player.currentPositionSec.value,
            durationSec = player.durationSec.value
        )
        scope.launch { repository.saveBooleanPref("discord_rpc", enabled) }
    }

    private val _isVisualizerEnabled = MutableStateFlow(repository.loadBooleanPref("visualizer_enabled", true))
    val isVisualizerEnabled: StateFlow<Boolean> = _isVisualizerEnabled.asStateFlow()

    fun setVisualizerEnabled(enabled: Boolean) {
        _isVisualizerEnabled.value = enabled
        scope.launch { repository.saveBooleanPref("visualizer_enabled", enabled) }
    }

    private val _availableUpdate = MutableStateFlow<ReleaseUpdateInfo?>(null)
    val availableUpdate: StateFlow<ReleaseUpdateInfo?> = _availableUpdate.asStateFlow()

    private val _isCheckingUpdates = MutableStateFlow(false)
    val isCheckingUpdates: StateFlow<Boolean> = _isCheckingUpdates.asStateFlow()

    private val _updateStatusMessage = MutableStateFlow<String?>(null)
    val updateStatusMessage: StateFlow<String?> = _updateStatusMessage.asStateFlow()

    fun dismissUpdateDialog() {
        _availableUpdate.value = null
    }

    fun checkForUpdates(silent: Boolean = false) {
        if (_isCheckingUpdates.value) return
        scope.launch {
            _isCheckingUpdates.value = true
            if (!silent) _updateStatusMessage.value = "Comprobando última versión en GitHub..."
            val res = UpdateChecker.checkForUpdates()
            res.onSuccess { info ->
                if (info != null) {
                    _availableUpdate.value = info
                    if (!silent) _updateStatusMessage.value = "Nueva versión disponible: ${info.versionTag}"
                } else if (!silent) {
                    _updateStatusMessage.value = "Ya tienes la última versión (v${UpdateChecker.CURRENT_VERSION})"
                }
            }.onFailure { err ->
                if (!silent) _updateStatusMessage.value = "No se pudo comprobar: ${err.message}"
            }
            _isCheckingUpdates.value = false
        }
    }

    // Historial secuencial de pistas reproducidas (permite navegación hacia atrás determinista)
    private val playHistory = mutableListOf<Song>()
    private var historyPointer = -1
    private val unplayedShuffleIndices = mutableListOf<Int>()

    val currentHistory: List<Song> get() = playHistory.toList()
    val currentHistoryPointer: Int get() = historyPointer

    private fun resetShufflePool() {
        val q = _playbackQueue.value
        unplayedShuffleIndices.clear()
        if (q.isNotEmpty()) {
            unplayedShuffleIndices.addAll(q.indices.filter { it != currentIndex }.shuffled())
        }
    }

    private fun pushToHistory(song: Song) {
        while (playHistory.size > historyPointer + 1) {
            playHistory.removeLast()
        }
        if (playHistory.isEmpty() || playHistory.last().id != song.id) {
            playHistory.add(song)
        }
        historyPointer = playHistory.size - 1
    }

    fun toggleShuffle() {
        _isShuffle.value = !_isShuffle.value
        if (_isShuffle.value) {
            resetShufflePool()
        }
    }

    fun toggleRepeatMode() {
        _repeatMode.value = when (_repeatMode.value) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
    }

    fun playSong(song: Song, queue: List<Song> = emptyList()) {
        val newQueue = if (queue.isNotEmpty()) queue else _songs.value
        val queueChanged = _playbackQueue.value != newQueue
        _playbackQueue.value = newQueue
        currentIndex = newQueue.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
        if (queueChanged) {
            playHistory.clear()
            historyPointer = -1
            resetShufflePool()
        }
        pushToHistory(song)
        unplayedShuffleIndices.remove(currentIndex)
        playSongInternal(song)
    }

    fun findServerForSong(song: Song): FtpConfig? {
        val current = _activeServer.value
        if (current != null && (current.host.equals(song.remoteHost, ignoreCase = true) || song.remoteHost.isBlank())) {
            return current
        }
        return _savedServers.value.firstOrNull { it.host.equals(song.remoteHost, ignoreCase = true) }
            ?: _savedServers.value.firstOrNull { it.name.equals(song.album, ignoreCase = true) }
            ?: current
            ?: _savedServers.value.firstOrNull()
    }

    fun buildStreamProvider(song: Song): (() -> java.io.InputStream)? {
        if (!song.isRemote) return null
        val config = findServerForSong(song) ?: return null
        return { ftpManager.openStream(config, song.remotePath) }
    }

    fun peekNextSong(): Pair<Song, (() -> java.io.InputStream)?>? {
        val q = _playbackQueue.value
        if (q.isEmpty()) return null

        if (_repeatMode.value == RepeatMode.ONE) {
            val sameSong = q.getOrNull(currentIndex) ?: return null
            return sameSong to buildStreamProvider(sameSong)
        }

        if (historyPointer >= 0 && historyPointer < playHistory.size - 1) {
            val nextSong = playHistory[historyPointer + 1]
            return nextSong to buildStreamProvider(nextSong)
        }

        val nextSong = if (_isShuffle.value) {
            val nextIdx = unplayedShuffleIndices.firstOrNull() ?: return null
            q.getOrNull(nextIdx)
        } else {
            if (currentIndex + 1 < q.size) {
                q[currentIndex + 1]
            } else if (_repeatMode.value == RepeatMode.ALL) {
                q.firstOrNull()
            } else {
                null
            }
        } ?: return null

        return nextSong to buildStreamProvider(nextSong)
    }

    private fun playSongInternal(song: Song) {
        if (song.isRemote) {
            val config = findServerForSong(song)
            if (config != null) {
                player.play(song, startFromSec = 0L) { ftpManager.openStream(config, song.remotePath) }
            }
        } else {
            player.play(song, startFromSec = 0L)
        }
    }

    fun playNext(fromUser: Boolean = false) {
        val q = _playbackQueue.value
        if (q.isEmpty()) return

        if (!fromUser && _repeatMode.value == RepeatMode.ONE) {
            val sameSong = q.getOrNull(currentIndex) ?: return
            playSongInternal(sameSong)
            return
        }

        // 1. Si el usuario había retrocedido (backward), avanzar por el historial existente
        if (historyPointer >= 0 && historyPointer < playHistory.size - 1) {
            historyPointer++
            val nextSongInHistory = playHistory[historyPointer]
            val idx = q.indexOfFirst { it.id == nextSongInHistory.id }
            if (idx != -1) {
                currentIndex = idx
                playSongInternal(q[currentIndex])
                return
            }
        }

        // 2. Si estamos al frente del historial, calcular la siguiente pista
        if (_isShuffle.value) {
            if (unplayedShuffleIndices.isEmpty()) {
                resetShufflePool()
                if (unplayedShuffleIndices.isEmpty()) {
                    if (_repeatMode.value == RepeatMode.OFF && !fromUser) {
                        player.stop()
                        return
                    }
                }
            }

            val nextIdx = if (unplayedShuffleIndices.isNotEmpty()) {
                unplayedShuffleIndices.removeAt(0)
            } else {
                if (q.size > 1) {
                    q.indices.filter { it != currentIndex }.randomOrNull() ?: 0
                } else {
                    0
                }
            }
            currentIndex = nextIdx.coerceIn(0, q.size - 1)
        } else {
            if (currentIndex + 1 >= q.size) {
                if (_repeatMode.value == RepeatMode.ALL || fromUser) {
                    currentIndex = 0
                } else if (_isAutoPlayEnabled.value) {
                    val recentIds = (playHistory.takeLast(15).map { it.id } + q.map { it.id }).toSet()
                    val radioNext = pickAutoPlayNextSong(q.getOrNull(currentIndex), recentIds)
                    if (radioNext != null) {
                        val updatedQueue = q + radioNext
                        _playbackQueue.value = updatedQueue
                        currentIndex = updatedQueue.lastIndex
                        pushToHistory(radioNext)
                        playSongInternal(radioNext)
                        return
                    } else {
                        player.stop()
                        return
                    }
                } else {
                    player.stop()
                    return
                }
            } else {
                currentIndex++
            }
        }

        val nextSong = q.getOrNull(currentIndex) ?: return
        pushToHistory(nextSong)
        unplayedShuffleIndices.remove(currentIndex)
        playSongInternal(nextSong)
    }

    fun playPrevious() {
        val q = _playbackQueue.value
        if (q.isEmpty()) return

        // Si la pista actual lleva sonando más de 3 segundos, reiniciar al principio (0s)
        if (player.currentPositionSec.value > 3L) {
            player.seekTo(0L)
            return
        }

        // Si hay historial previo de pistas reproducidas, retroceder exactamente a la anterior
        if (historyPointer > 0) {
            historyPointer--
            val prevSongInHistory = playHistory[historyPointer]
            val idx = q.indexOfFirst { it.id == prevSongInHistory.id }
            if (idx != -1) {
                currentIndex = idx
                playSongInternal(q[currentIndex])
                return
            } else {
                playSongInternal(prevSongInHistory)
                return
            }
        }

        // Si estamos al principio del historial (sin canciones anteriores registradas):
        if (_isShuffle.value) {
            // En modo aleatorio NO se salta a una pista aleatoria hacia atrás: se reinicia la actual a 00:00
            player.seekTo(0L)
        } else {
            currentIndex = if (currentIndex - 1 < 0) q.size - 1 else currentIndex - 1
            val prevSong = q.getOrNull(currentIndex) ?: return
            pushToHistory(prevSong)
            playSongInternal(prevSong)
        }
    }

    fun playSongAtQueueIndex(index: Int) {
        val q = _playbackQueue.value
        if (index in q.indices) {
            currentIndex = index
            val song = q[index]
            pushToHistory(song)
            unplayedShuffleIndices.remove(index)
            playSongInternal(song)
        }
    }

    fun addToQueue(song: Song) {
        val newIdx = _playbackQueue.value.size
        _playbackQueue.value = _playbackQueue.value + song
        if (_isShuffle.value) {
            unplayedShuffleIndices.add(newIdx)
        }
    }

    fun playNextInQueue(song: Song) {
        val current = _playbackQueue.value.toMutableList()
        val insertIdx = (currentIndex + 1).coerceAtMost(current.size)
        current.add(insertIdx, song)
        _playbackQueue.value = current
        if (_isShuffle.value) {
            for (i in unplayedShuffleIndices.indices) {
                if (unplayedShuffleIndices[i] >= insertIdx) {
                    unplayedShuffleIndices[i] = unplayedShuffleIndices[i] + 1
                }
            }
            unplayedShuffleIndices.add(0, insertIdx)
        }
    }

    fun removeFromQueue(index: Int) {
        val current = _playbackQueue.value.toMutableList()
        if (index !in current.indices) return
        val wasCurrent = (index == currentIndex)
        current.removeAt(index)
        _playbackQueue.value = current

        if (current.isEmpty()) {
            currentIndex = 0
            unplayedShuffleIndices.clear()
            player.stop()
            return
        }

        if (index < currentIndex) {
            currentIndex = (currentIndex - 1).coerceAtLeast(0)
        } else if (wasCurrent) {
            currentIndex = currentIndex.coerceAtMost(current.size - 1)
        }

        if (_isShuffle.value) {
            val shifted = unplayedShuffleIndices.mapNotNull { idx ->
                when {
                    idx == index -> null
                    idx > index -> idx - 1
                    else -> idx
                }
            }.filter { it in current.indices && it != currentIndex }
            unplayedShuffleIndices.clear()
            unplayedShuffleIndices.addAll(shifted)
        }

        if (wasCurrent && player.isPlaying.value) {
            val nextSong = current[currentIndex]
            pushToHistory(nextSong)
            playSongInternal(nextSong)
        }
    }

    fun clearQueue() {
        _playbackQueue.value = emptyList()
        currentIndex = 0
        playHistory.clear()
        historyPointer = -1
        unplayedShuffleIndices.clear()
        player.stop()
    }

    fun seekTo(seconds: Long) {
        player.seekTo(seconds)
        if (_isDiscordRpcEnabled.value) {
            discordRpc.updatePresence(
                song = player.currentSong.value,
                isPlaying = player.isPlaying.value,
                positionSec = seconds,
                durationSec = player.durationSec.value
            )
        }
    }

    // TEMPORIZADOR DE APAGADO (SLEEP TIMER)
    private var sleepTimerJob: Job? = null
    private val _sleepTimerMinutes = MutableStateFlow<Int?>(null)
    val sleepTimerMinutes: StateFlow<Int?> = _sleepTimerMinutes.asStateFlow()

    fun setSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        if (minutes <= 0) {
            _sleepTimerMinutes.value = null
            return
        }
        _sleepTimerMinutes.value = minutes
        sleepTimerJob = scope.launch {
            var rem = minutes
            while (rem > 0) {
                delay(60000L)
                rem--
                _sleepTimerMinutes.value = if (rem > 0) rem else null
            }
            player.pause()
            _sleepTimerMinutes.value = null
        }
    }

    // DIÁLOGOS GLOBALES
    val showSleepTimerDialog = MutableStateFlow(false)
    val showSongDetailsDialog = MutableStateFlow<Song?>(null)
    val showAddToPlaylistDialog = MutableStateFlow<Song?>(null)
    val showDeleteSongDialog = MutableStateFlow<Song?>(null)
    val showTagEditorDialog = MutableStateFlow<Song?>(null)
    val deleteSongError = MutableStateFlow<String?>(null)

    fun editSongTags(
        song: Song,
        newTitle: String,
        newArtist: String,
        newAlbum: String,
        newGenre: String,
        coverUrl: String? = null,
        localCoverFile: File? = null,
        onResult: (Result<Song>) -> Unit
    ) {
        scope.launch(Dispatchers.IO) {
            val wasPlayingCurrent = player.currentSong.value?.path?.equals(song.path, ignoreCase = true) == true
            if (wasPlayingCurrent) {
                player.stop()
            }
            val res = AudioTagEditor.writeTagsToFile(
                ffmpegBinary = downloaderEngine.getFfmpegBinary(),
                song = song,
                newTitle = newTitle,
                newArtist = newArtist,
                newAlbum = newAlbum,
                newGenre = newGenre,
                coverUrl = coverUrl,
                localCoverFile = localCoverFile
            )
            res.onSuccess { updated ->
                repository.upsertCachedSong(updated)
                _songs.update { list -> list.map { if (it.path.equals(updated.path, ignoreCase = true)) updated else it } }
                _playbackQueue.update { q -> q.map { if (it.path.equals(updated.path, ignoreCase = true)) updated else it } }
            }
            onResult(res)
        }
    }

    fun deleteSong(song: Song, onResult: ((Result<Unit>) -> Unit)? = null) {
        scope.launch(Dispatchers.IO) {
            val result = deleteSongNow(song)
            onResult?.invoke(result)
        }
    }

    suspend fun deleteSongNow(song: Song): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            deleteSongError.value = null
            // Detener reproducción primero para liberar cualquier handle abierto (crítico en Windows)
            val isCurrentPlaying = player.currentSong.value?.let { cur ->
                cur.path.equals(song.path, ignoreCase = true) ||
                    (song.isRemote && cur.isRemote && cur.remotePath == song.remotePath && cur.remoteHost == song.remoteHost)
            } == true
            if (isCurrentPlaying) {
                player.stop()
            }

            if (song.isRemote) {
                val config = findServerForSong(song)
                if (config == null) {
                    val err = "No se encontró el servidor remoto para borrar esta canción"
                    deleteSongError.value = err
                    return@withContext Result.failure(Exception(err))
                }
                val res = ftpManager.deleteSong(config, song.remotePath)
                if (res.isFailure) {
                    val err = res.exceptionOrNull()?.message ?: "Error al borrar canción remota"
                    deleteSongError.value = err
                    return@withContext Result.failure(Exception(err))
                }
                // Actualizar explorador remoto si estamos viendo ese servidor
                _serverItems.update { items -> items.filterNot { it.path == song.remotePath } }
            } else {
                val file = File(song.path)
                val deleted = if (!file.exists()) {
                    true
                } else {
                    var ok = file.delete()
                    if (!ok) {
                        // Breve reintento por si Windows aún estaba cerrando el stream de audio
                        Thread.sleep(150)
                        ok = file.delete()
                    }
                    ok
                }
                if (!deleted) {
                    val err = "No se pudo borrar el archivo '${file.name}'. Comprueba que no esté en uso ni protegido."
                    deleteSongError.value = err
                    return@withContext Result.failure(Exception(err))
                }
                val updatedCache = repository.removeCachedSong(song.path)
                _songs.update { list ->
                    val filtered = list.filterNot { it.path.equals(song.path, ignoreCase = true) }
                    if (filtered.isEmpty() && updatedCache.isNotEmpty()) updatedCache else filtered
                }
            }

            // Limpiar de la cola de reproducción y del historial
            val q = _playbackQueue.value
            val matchingIndices = q.indices.filter { idx ->
                val item = q[idx]
                item.path.equals(song.path, ignoreCase = true) ||
                    (song.isRemote && item.isRemote && item.remotePath == song.remotePath && item.remoteHost == song.remoteHost)
            }.sortedDescending()
            for (idx in matchingIndices) {
                removeFromQueue(idx)
            }
            playHistory.removeAll { it.path.equals(song.path, ignoreCase = true) }
            historyPointer = historyPointer.coerceAtMost(playHistory.size - 1)

            // Limpiar de todas las playlists y persistir
            val updatedPlaylists = _playlists.value.map { p ->
                if (song.isRemote) {
                    p.copy(remoteSongs = p.remoteSongs.filterNot {
                        it.remotePath == song.remotePath && it.remoteHost == song.remoteHost
                    })
                } else {
                    p.copy(songIds = p.songIds.filterNot { it == song.id })
                }
            }
            _playlists.value = updatedPlaylists
            repository.savePlaylists(updatedPlaylists)
            _selectedPlaylist.value?.let { sel ->
                _selectedPlaylist.value = updatedPlaylists.firstOrNull { it.id == sel.id }
            }

            Result.success(Unit)
        } catch (t: Throwable) {
            val err = t.message ?: "Error inesperado al borrar la canción"
            deleteSongError.value = err
            Result.failure(t)
        }
    }

    // SERVIDORES REMOTOS (SMB / FTP / WebDAV)
    private val _savedServers = MutableStateFlow<List<FtpConfig>>(emptyList())
    val savedServers: StateFlow<List<FtpConfig>> = _savedServers.asStateFlow()

    private val _activeServer = MutableStateFlow<FtpConfig?>(null)
    val activeServer: StateFlow<FtpConfig?> = _activeServer.asStateFlow()

    private val _serverPath = MutableStateFlow("/")
    val serverPath: StateFlow<String> = _serverPath.asStateFlow()

    private val _serverItems = MutableStateFlow<List<FtpItem>>(emptyList())
    val serverItems: StateFlow<List<FtpItem>> = _serverItems.asStateFlow()

    private val _isServerLoading = MutableStateFlow(false)
    val isServerLoading: StateFlow<Boolean> = _isServerLoading.asStateFlow()

    private val _serverError = MutableStateFlow<String?>(null)
    val serverError: StateFlow<String?> = _serverError.asStateFlow()

    fun connectServer(config: FtpConfig) {
        _activeServer.value = config
        _serverPath.value = "/"
        _serverItems.value = emptyList()
        loadServerDirectory("/")
    }

    fun disconnectServer() {
        _activeServer.value = null
        _serverItems.value = emptyList()
        _serverPath.value = "/"
    }

    fun loadServerDirectory(path: String) {
        val config = _activeServer.value ?: return
        _isServerLoading.value = true
        _serverError.value = null
        scope.launch(Dispatchers.IO) {
            try {
                val result = ftpManager.listDirectory(config, path)
                result.onSuccess { items ->
                    _serverItems.value = items
                    _serverPath.value = path
                    _isServerLoading.value = false
                }.onFailure { err ->
                    _serverError.value = err.message ?: "Error al conectar al servidor"
                    _isServerLoading.value = false
                }
            } catch (t: Throwable) {
                _serverError.value = t.message ?: "Error inesperado al conectar al servidor"
                _isServerLoading.value = false
            }
        }
    }

    private val _isScanningServerAudio = MutableStateFlow(false)
    val isScanningServerAudio: StateFlow<Boolean> = _isScanningServerAudio.asStateFlow()

    private val _serverScanStatus = MutableStateFlow("")
    val serverScanStatus: StateFlow<String> = _serverScanStatus.asStateFlow()

    fun playServerShuffleAll() {
        val config = _activeServer.value ?: return
        scope.launch(Dispatchers.IO) {
            _isScanningServerAudio.value = true
            _serverScanStatus.value = "Buscando todas las canciones en ${config.name}..."
            try {
                val result = ftpManager.listAllAudioRecursive(config)
                result.onSuccess { allItems ->
                    _isScanningServerAudio.value = false
                    if (allItems.isEmpty()) {
                        _serverError.value = "No se encontraron canciones en el servidor ${config.name}."
                        return@onSuccess
                    }

                    val songs = allItems.map { item ->
                        val estimatedMs = if (item.size > 1024L) (item.size * 1000L) / 24000L else 0L
                        val (artist, title) = AudioMetadataHelper.parseFileNameMetadata(
                            fileName = item.name,
                            parentFolderName = item.path.substringBeforeLast("/", "")
                        )
                        Song(
                            id = item.path.hashCode().toLong(),
                            title = title,
                            artist = artist,
                            album = config.name,
                            duration = estimatedMs,
                            path = item.path,
                            isRemote = true,
                            remoteHost = config.host,
                            remotePath = item.path,
                            fileSize = if (item.size > 0L) item.size else 0L
                        )
                    }.shuffled()

                    _isShuffle.value = true
                    _playbackQueue.value = songs
                    currentIndex = 0
                    playHistory.clear()
                    historyPointer = -1
                    pushToHistory(songs[0])
                    resetShufflePool()
                    playSongInternal(songs[0])
                }.onFailure { err ->
                    _isScanningServerAudio.value = false
                    _serverError.value = "Error al escanear servidor: ${err.message}"
                }
            } catch (t: Throwable) {
                _isScanningServerAudio.value = false
                _serverError.value = "Error al escanear servidor: ${t.message}"
            }
        }
    }

    fun playRemoteSong(item: FtpItem) {
        val config = _activeServer.value ?: return
        val audios = _serverItems.value.filter { it.isAudio }.map {
            val estimatedMs = if (it.size > 1024L) (it.size * 1000L) / 24000L else 0L
            val (artist, title) = AudioMetadataHelper.parseFileNameMetadata(
                fileName = it.name,
                parentFolderName = _serverPath.value
            )
            Song(
                id = it.path.hashCode().toLong(),
                title = title,
                artist = artist,
                album = config.name,
                duration = estimatedMs,
                path = it.path,
                isRemote = true,
                remoteHost = config.host,
                remotePath = it.path,
                fileSize = if (it.size > 0L) it.size else 0L
            )
        }
        if (audios.isEmpty()) return
        val song = audios.firstOrNull { it.remotePath == item.path } ?: audios[0]
        val queueChanged = _playbackQueue.value != audios
        _playbackQueue.value = audios
        currentIndex = audios.indexOfFirst { it.remotePath == song.remotePath }.coerceAtLeast(0)
        if (queueChanged) {
            playHistory.clear()
            historyPointer = -1
            resetShufflePool()
        }
        pushToHistory(song)
        unplayedShuffleIndices.remove(currentIndex)
        playSongInternal(song)
    }

    fun playAllRemote(items: List<FtpItem>, shuffle: Boolean = false) {
        val config = _activeServer.value ?: return
        val audioSongs = items.filter { it.isAudio }.map {
            val estimatedMs = if (it.size > 1024L) (it.size * 1000L) / 24000L else 0L
            val (artist, title) = AudioMetadataHelper.parseFileNameMetadata(
                fileName = it.name,
                parentFolderName = _serverPath.value
            )
            Song(
                id = it.path.hashCode().toLong(),
                title = title,
                artist = artist,
                album = config.name,
                duration = estimatedMs,
                path = it.path,
                isRemote = true,
                remoteHost = config.host,
                remotePath = it.path,
                fileSize = if (it.size > 0L) it.size else 0L
            )
        }
        if (audioSongs.isEmpty()) return

        val queue = if (shuffle) audioSongs.shuffled() else audioSongs
        _isShuffle.value = shuffle
        _playbackQueue.value = queue
        currentIndex = 0
        playHistory.clear()
        historyPointer = -1
        pushToHistory(queue[0])
        resetShufflePool()
        playSongInternal(queue[0])
    }

    fun downloadRemoteSong(item: FtpItem, onDone: (File?) -> Unit) {
        val config = _activeServer.value ?: return
        scope.launch(Dispatchers.IO) {
            val destDir = File(repository.defaultMusicDir, "Boumusic")
            val destFile = File(destDir, item.name)
            val result = ftpManager.downloadSong(config, item.path, destFile) {}
            if (result.isSuccess) {
                rescanLibrary()
                onDone(destFile)
            } else {
                onDone(null)
            }
        }
    }

    fun saveServer(config: FtpConfig) {
        scope.launch {
            val list = _savedServers.value.filter { it.id != config.id }.toMutableList()
            list.add(0, config)
            _savedServers.value = list
            repository.saveServers(list)
        }
    }

    fun deleteServer(id: String) {
        scope.launch {
            val list = _savedServers.value.filter { it.id != id }
            _savedServers.value = list
            repository.saveServers(list)
            if (_activeServer.value?.id == id) disconnectServer()
            if (_selectedDestination.value.serverConfig?.id == id) {
                _selectedDestination.value = defaultLocalDestination()
            }
        }
    }

    // LISTAS DE REPRODUCCIÓN
    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _selectedPlaylist = MutableStateFlow<Playlist?>(null)
    val selectedPlaylist: StateFlow<Playlist?> = _selectedPlaylist.asStateFlow()

    fun selectPlaylist(playlist: Playlist?) {
        _selectedPlaylist.value = playlist
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        scope.launch {
            val newP = Playlist(UUID.randomUUID().toString(), name, emptyList())
            val list = _playlists.value + newP
            _playlists.value = list
            repository.savePlaylists(list)
        }
    }

    fun deletePlaylist(id: String) {
        scope.launch {
            val list = _playlists.value.filter { it.id != id }
            _playlists.value = list
            repository.savePlaylists(list)
            if (_selectedPlaylist.value?.id == id) _selectedPlaylist.value = null
        }
    }

    fun addSongToPlaylist(playlist: Playlist, song: Song) {
        scope.launch {
            val currentPlaylist = _playlists.value.firstOrNull { it.id == playlist.id } ?: playlist
            val updated = if (song.isRemote) {
                if (currentPlaylist.remoteSongs.any { it.remotePath == song.remotePath && it.remoteHost == song.remoteHost }) {
                    return@launch
                }
                currentPlaylist.copy(remoteSongs = currentPlaylist.remoteSongs + song)
            } else {
                if (currentPlaylist.songIds.contains(song.id)) {
                    return@launch
                }
                currentPlaylist.copy(songIds = currentPlaylist.songIds + song.id)
            }
            val list = _playlists.value.map { if (it.id == currentPlaylist.id) updated else it }
            _playlists.value = list
            repository.savePlaylists(list)
            if (_selectedPlaylist.value?.id == currentPlaylist.id) _selectedPlaylist.value = updated
        }
    }

    fun removeSongFromPlaylist(playlist: Playlist, song: Song) {
        scope.launch {
            val currentPlaylist = _playlists.value.firstOrNull { it.id == playlist.id } ?: playlist
            val updated = if (song.isRemote) {
                currentPlaylist.copy(remoteSongs = currentPlaylist.remoteSongs.filterNot {
                    it.remotePath == song.remotePath && it.remoteHost == song.remoteHost
                })
            } else {
                currentPlaylist.copy(songIds = currentPlaylist.songIds.filterNot { it == song.id })
            }
            val list = _playlists.value.map { if (it.id == currentPlaylist.id) updated else it }
            _playlists.value = list
            repository.savePlaylists(list)
            if (_selectedPlaylist.value?.id == currentPlaylist.id) _selectedPlaylist.value = updated
        }
    }

    // BACKUP & SYNC
    fun exportBackup(destFile: File): Boolean {
        return try {
            val json = BackupManager.generateBackupJson(
                servers = _savedServers.value,
                playlists = _playlists.value,
                favoriteSongIds = _favoriteSongIds.value
            )
            destFile.writeText(json, Charsets.UTF_8)
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun importBackup(jsonContent: String): Boolean {
        return try {
            val data = BackupManager.parseBackupJson(jsonContent)
            scope.launch {
                val mergedServers = _savedServers.value.toMutableList()
                for (s in data.servers) {
                    mergedServers.removeAll { it.id == s.id || (it.host == s.host && it.port == s.port && it.protocolLabel == s.protocolLabel) }
                    mergedServers.add(s)
                }
                _savedServers.value = mergedServers
                repository.saveServers(mergedServers)

                val current = _playlists.value.toMutableList()
                for (p in data.playlists) {
                    current.removeAll { it.id == p.id || it.name.equals(p.name, ignoreCase = true) }
                    current.add(p)
                }
                _playlists.value = current
                repository.savePlaylists(current)

                if (data.favoriteSongIds.isNotEmpty()) {
                    val mergedFavs = _favoriteSongIds.value + data.favoriteSongIds
                    _favoriteSongIds.value = mergedFavs
                    repository.saveFavoriteSongIds(mergedFavs)
                }
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun rescanLibrary() {
        scope.launch {
            val list = repository.scanLocalSongs()
            _songs.value = list
        }
    }

    // DESCARGADOR SPOTDL & SERVIDORES REMOTOS (SMB / FTP)
    val downloaderEngine = TrackDownloaderEngine(repository, ftpManager, ftpManager.smbManager)

    private val _downloaderQuery = MutableStateFlow("")
    val downloaderQuery: StateFlow<String> = _downloaderQuery.asStateFlow()
    fun setDownloaderQuery(q: String) { _downloaderQuery.value = q }

    private val _isResolvingDownloads = MutableStateFlow(false)
    val isResolvingDownloads: StateFlow<Boolean> = _isResolvingDownloads.asStateFlow()

    private val _resolvedDownloadTracks = MutableStateFlow<List<DownloadTrackItem>>(emptyList())
    val resolvedDownloadTracks: StateFlow<List<DownloadTrackItem>> = _resolvedDownloadTracks.asStateFlow()

    private val _downloadResolutionError = MutableStateFlow<String?>(null)
    val downloadResolutionError: StateFlow<String?> = _downloadResolutionError.asStateFlow()

    private val _downloadTasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val downloadTasks: StateFlow<List<DownloadTask>> = _downloadTasks.asStateFlow()

    // OPCIONES PRO DEL DESCARGADOR (#8)
    private val _downloadEmbedCover = MutableStateFlow(true)
    val downloadEmbedCover: StateFlow<Boolean> = _downloadEmbedCover.asStateFlow()
    fun setDownloadEmbedCover(enabled: Boolean) { _downloadEmbedCover.value = enabled }

    private val _downloadOrganizeByFolder = MutableStateFlow(false)
    val downloadOrganizeByFolder: StateFlow<Boolean> = _downloadOrganizeByFolder.asStateFlow()
    fun setDownloadOrganizeByFolder(enabled: Boolean) { _downloadOrganizeByFolder.value = enabled }

    private val _downloadAutoCreatePlaylist = MutableStateFlow(false)
    val downloadAutoCreatePlaylist: StateFlow<Boolean> = _downloadAutoCreatePlaylist.asStateFlow()
    fun setDownloadAutoCreatePlaylist(enabled: Boolean) { _downloadAutoCreatePlaylist.value = enabled }

    private val downloadSemaphore = Semaphore(3)
    private val activeDownloadJobs = ConcurrentHashMap<String, Job>()
    private var searchResolveJob: Job? = null

    private fun defaultLocalDestination(): DownloadDestination = DownloadDestination(
        type = DestinationType.LOCAL,
        label = "📁 Biblioteca Local (${repository.defaultMusicDir.name})",
        localFolder = repository.defaultMusicDir
    )

    val availableDestinations: StateFlow<List<DownloadDestination>> = _savedServers.map { servers ->
        val list = mutableListOf<DownloadDestination>()
        list.add(defaultLocalDestination())
        servers.filter { !it.isSubsonic }.forEach { s ->
            val tag = if (s.isSmb) "🖥️ [SMB]" else if (s.isWebDav) "☁️ [WebDAV]" else "🌐 [FTP]"
            val displayPath = if (s.isSmb) s.cleanSmbShare else if (s.isWebDav) s.webDavPath else "/"
            // Para SMB ya nos conectamos al share (cleanSmbShare); remoteSubPath "" evita duplicar la carpeta raíz
            val remoteSubPath = if (s.isSmb) "" else if (s.isWebDav) s.webDavPath else "/"
            list.add(
                DownloadDestination(
                    type = if (s.isSmb) DestinationType.SMB else if (s.isWebDav) DestinationType.WEBDAV else DestinationType.FTP,
                    label = "$tag ${s.name} ($displayPath)",
                    serverConfig = s,
                    remoteSubPath = remoteSubPath
                )
            )
        }
        list
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        listOf(defaultLocalDestination())
    )

    private val _selectedDestination = MutableStateFlow(defaultLocalDestination())
    val selectedDestination: StateFlow<DownloadDestination> = _selectedDestination.asStateFlow()
    fun selectDestination(dest: DownloadDestination) { _selectedDestination.value = dest }

    private var currentSearchLimit = 30

    fun searchOrResolveDownloads(query: String? = null, limit: Int = 30, appendMode: Boolean = false) {
        val q = (query ?: _downloaderQuery.value).trim()
        if (q.isBlank()) return
        currentSearchLimit = limit
        searchResolveJob?.cancel()
        searchResolveJob = scope.launch {
            _isResolvingDownloads.value = true
            _downloadResolutionError.value = null
            if (!appendMode) {
                _resolvedDownloadTracks.value = emptyList()
            }
            try {
                val results = SpotifyEmbedResolver.resolve(q, downloaderEngine.binDir, limit = limit)
                if (results.isEmpty()) {
                    _downloadResolutionError.value = "No se encontraron pistas para: '$q'"
                } else {
                    _resolvedDownloadTracks.value = results
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (e: Exception) {
                _downloadResolutionError.value = "Error al resolver enlaces: ${e.message ?: e.toString()}"
            } finally {
                _isResolvingDownloads.value = false
            }
        }
    }

    fun loadMoreSearchResults() {
        val q = _downloaderQuery.value.trim()
        if (q.isBlank() || _isResolvingDownloads.value) return
        currentSearchLimit += 25
        searchOrResolveDownloads(q, limit = currentSearchLimit, appendMode = true)
    }

    private fun isTaskActive(stage: DownloadStage): Boolean =
        stage != DownloadStage.COMPLETED && stage != DownloadStage.ERROR

    fun startDownload(
        track: DownloadTrackItem,
        customDest: DownloadDestination? = null,
        subfolderOverride: String? = null,
        onCompletedFile: ((File?) -> Unit)? = null
    ) {
        val dest = customDest ?: _selectedDestination.value
        val existingActive = _downloadTasks.value.any {
            it.track.id == track.id && isTaskActive(it.stage)
        }
        if (existingActive) return

        val embedCover = _downloadEmbedCover.value
        val effectiveSubfolder = subfolderOverride ?: if (_downloadOrganizeByFolder.value) {
            track.album.takeIf { it.isNotBlank() && !it.equals("YouTube", ignoreCase = true) && !it.equals("YouTube Stream", ignoreCase = true) }
                ?: track.artist.takeIf { it.isNotBlank() && !it.equals("Desconocido", ignoreCase = true) }
        } else null

        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            track = track,
            destination = dest,
            stage = DownloadStage.QUEUED,
            statusMessage = "En cola para descargar..."
        )
        _downloadTasks.update { current ->
            listOf(task) + current.filterNot { it.track.id == track.id && !isTaskActive(it.stage) }
        }

        val job = scope.launch {
            try {
                downloadSemaphore.withPermit {
                    val result = downloaderEngine.executeDownload(
                        task = task,
                        embedCoverArt = embedCover,
                        subfolderName = effectiveSubfolder
                    ) { updated ->
                        _downloadTasks.update { current ->
                            val idx = current.indexOfFirst { it.id == updated.id }
                            if (idx != -1) {
                                current.toMutableList().apply { this[idx] = updated }
                            } else {
                                current
                            }
                        }
                    }
                    if (result.isSuccess && dest.type == DestinationType.LOCAL) {
                        val updatedSongs = withContext(Dispatchers.IO) { repository.loadCachedSongs() }
                        _songs.value = updatedSongs
                        onCompletedFile?.invoke(result.getOrNull())
                    } else {
                        onCompletedFile?.invoke(null)
                    }
                }
            } finally {
                activeDownloadJobs.remove(task.id)
            }
        }
        activeDownloadJobs[task.id] = job
    }

    fun retryDownload(task: DownloadTask) {
        removeDownloadTask(task.id)
        startDownload(task.track, task.destination)
    }

    fun startDownloadAll(tracks: List<DownloadTrackItem>, customDest: DownloadDestination? = null) {
        if (tracks.isEmpty()) return
        val dest = customDest ?: _selectedDestination.value
        val shouldCreatePlaylist = _downloadAutoCreatePlaylist.value && dest.type == DestinationType.LOCAL
        val commonAlbum = tracks.map { it.album }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val batchName = commonAlbum?.takeIf { it.isNotBlank() }
            ?: _downloaderQuery.value.trim().takeIf { it.isNotBlank() && !it.startsWith("http") }
            ?: "Descarga ${java.time.LocalDate.now()}"
        val batchSubfolder = if (_downloadOrganizeByFolder.value) batchName else null

        if (!shouldCreatePlaylist) {
            tracks.forEach { track ->
                startDownload(track, dest, subfolderOverride = batchSubfolder)
            }
            return
        }

        val remaining = java.util.concurrent.atomic.AtomicInteger(tracks.size)
        val downloadedIds = java.util.Collections.synchronizedList(mutableListOf<Long>())
        tracks.forEach { track ->
            startDownload(track, dest, subfolderOverride = batchSubfolder) { file ->
                if (file != null && file.exists()) {
                    downloadedIds.add(file.absolutePath.hashCode().toLong())
                }
                if (remaining.decrementAndGet() == 0 && downloadedIds.isNotEmpty()) {
                    scope.launch {
                        val uniqueIds = synchronized(downloadedIds) { downloadedIds.distinct() }
                        val newPl = Playlist(
                            id = UUID.randomUUID().toString(),
                            name = batchName,
                            songIds = uniqueIds
                        )
                        val list = _playlists.value + newPl
                        _playlists.value = list
                        repository.savePlaylists(list)
                    }
                }
            }
        }
    }

    fun clearCompletedDownloads() {
        _downloadTasks.update { list ->
            list.filter { it.stage != DownloadStage.COMPLETED && it.stage != DownloadStage.ERROR }
        }
    }

    fun removeDownloadTask(taskId: String) {
        activeDownloadJobs.remove(taskId)?.cancel()
        downloaderEngine.cancelTask(taskId)
        _downloadTasks.update { list -> list.filter { it.id != taskId } }
    }

    fun shutdown() {
        searchResolveJob?.cancel()
        activeDownloadJobs.keys.toList().forEach { id ->
            activeDownloadJobs.remove(id)?.cancel()
            downloaderEngine.cancelTask(id)
        }
        sleepTimerJob?.cancel()
        discordRpc.shutdown()
        player.stop()
        syncManager.stop()
    }

    // SINCRONIZACIÓN AUTOMÁTICA EN RED LOCAL (UDP / HTTP)
    val syncManager = NetworkSyncManager(
        deviceName = "PC (" + (System.getenv("COMPUTERNAME") ?: System.getProperty("user.name") ?: "Desktop") + ")",
        serverProvider = { _savedServers.value },
        playlistProvider = { _playlists.value },
        statsProvider = { historyManager.exportSyncData() },
        onDataReceived = { newServers, newPlaylists, statsJson ->
            scope.launch {
                val currentServers = _savedServers.value.toMutableList()
                for (s in newServers) {
                    currentServers.removeAll { it.id == s.id || (it.host == s.host && it.port == s.port && it.protocolLabel == s.protocolLabel) }
                    currentServers.add(s)
                }
                _savedServers.value = currentServers
                repository.saveServers(currentServers)

                val currentPlaylists = _playlists.value.toMutableList()
                for (p in newPlaylists) {
                    currentPlaylists.removeAll { it.id == p.id || it.name.equals(p.name, ignoreCase = true) }
                    currentPlaylists.add(p)
                }
                _playlists.value = currentPlaylists
                repository.savePlaylists(currentPlaylists)

                if (statsJson != null) {
                    historyManager.mergeSyncData(statsJson)
                }
            }
        }
    )

    val discoveredDevices: StateFlow<List<NetworkDevice>> = syncManager.discoveredDevices
    val autoSyncDeviceIds: StateFlow<Set<String>> = syncManager.autoSyncDeviceIds
    val syncStatus: StateFlow<String?> = syncManager.syncStatus
    val isScanning: StateFlow<Boolean> = syncManager.isScanning
    val localIp: String? get() = syncManager.localIp
    val httpPort: Int get() = syncManager.actualHttpPort

    fun toggleAutoSync(deviceId: String) = syncManager.toggleAutoSync(deviceId)
    fun syncWithDevice(device: NetworkDevice) = syncManager.syncWithDevice(device)
    fun scanSubnet() = syncManager.scanSubnet()
    fun connectDirectly(ip: String, onDone: (Boolean, String) -> Unit) = syncManager.connectDirectly(ip, onDone = onDone)

    init {
        player.onSongFinished = { playNext(fromUser = false) }
        player.nextTrackProvider = { peekNextSong() }
        player.onTrackTransitioned = { transitionedSong ->
            val q = _playbackQueue.value
            val idx = q.indexOfFirst { it.id == transitionedSong.id }
            if (idx != -1) {
                currentIndex = idx
            }
            if (_isShuffle.value && unplayedShuffleIndices.isNotEmpty()) {
                unplayedShuffleIndices.remove(idx)
            }
            pushToHistory(transitionedSong)
        }
        player.onSongPlaybackLogged = { song, durationMs ->
            historyManager.recordPlayback(song, durationMs)
        }
        player.onMetadataUpdated = { updatedSong ->
            val curQueue = _playbackQueue.value.toMutableList()
            val idx = curQueue.indexOfFirst {
                it.id == updatedSong.id || (it.isRemote && it.remotePath == updatedSong.remotePath)
            }
            if (idx != -1) {
                curQueue[idx] = updatedSong
                _playbackQueue.value = curQueue
            }
        }
        // Carga ultra-rápida desde caché local para arranque instantáneo (< 2ms)
        val cached = repository.loadCachedSongs()
        _songs.value = cached

        scope.launch {
            _savedServers.value = repository.loadSavedServers()
            _playlists.value = repository.loadPlaylists()
            val loadedFavs = repository.loadFavoriteSongIds()
            _favoriteSongIds.update { it + loadedFavs }
            if (cached.isEmpty()) {
                _songs.value = repository.scanLocalSongs()
            }
            if (_isDiscordRpcEnabled.value) {
                discordRpc.setEnabled(true)
            }
            syncManager.start()
            if (!java.awt.GraphicsEnvironment.isHeadless()) {
                checkForUpdates(silent = true)
            }
        }

        // Mantener Discord Rich Presence sincronizado con la reproducción actual (canción, play/pause y duración detectada)
        scope.launch {
            combine(player.currentSong, player.isPlaying, player.durationSec) { song, playing, dur ->
                Triple(song, playing, dur)
            }.collect { (song, playing, dur) ->
                if (_isDiscordRpcEnabled.value) {
                    discordRpc.updatePresence(
                        song = song,
                        isPlaying = playing,
                        positionSec = player.currentPositionSec.value,
                        durationSec = dur
                    )
                }
            }
        }
    }
}
