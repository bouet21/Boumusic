package com.boumusic.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import com.boumusic.desktop.system.MediaKeyManager
import com.boumusic.desktop.ui.components.AddToPlaylistDialog
import com.boumusic.desktop.ui.components.PlayerBar
import com.boumusic.desktop.ui.components.Sidebar
import com.boumusic.desktop.ui.components.SleepTimerDialog
import com.boumusic.desktop.ui.components.SongDetailsDialog
import com.boumusic.desktop.ui.components.TagEditorDialog
import com.boumusic.desktop.ui.screens.BackupScreen
import com.boumusic.desktop.ui.screens.CustomizationScreen
import com.boumusic.desktop.ui.screens.DownloaderScreen
import com.boumusic.desktop.ui.screens.EqualizerScreen
import com.boumusic.desktop.ui.screens.LibraryScreen
import com.boumusic.desktop.ui.screens.PlaylistsScreen
import com.boumusic.desktop.ui.screens.QueueScreen
import com.boumusic.desktop.ui.screens.ServersScreen
import com.boumusic.desktop.ui.screens.WrappedScreen
import com.boumusic.desktop.ui.theme.BoumusicDesktopTheme
import com.boumusic.desktop.ui.util.WindowsDarkThemeHelper
import com.boumusic.desktop.viewmodel.DesktopMusicViewModel
import com.boumusic.desktop.viewmodel.DesktopSection
import java.awt.Desktop
import java.io.File
import java.net.URI

fun main() {
    com.boumusic.desktop.ui.theme.DesktopThemeManager.init()
    application {
        val windowState = rememberWindowState(width = 1140.dp, height = 760.dp)
    val viewModel = remember { DesktopMusicViewModel() }
    val mediaKeyManager = remember {
        MediaKeyManager(
            onPlayPause = { viewModel.player.togglePlayPause() },
            onNext = { viewModel.playNext() },
            onPrevious = { viewModel.playPrevious() }
        ).apply { start() }
    }
    val currentSection by viewModel.currentSection.collectAsState()

    val showSleepTimer by viewModel.showSleepTimerDialog.collectAsState()
    val songDetails by viewModel.showSongDetailsDialog.collectAsState()
    val songToAddToPlaylist by viewModel.showAddToPlaylistDialog.collectAsState()
    val songToDelete by viewModel.showDeleteSongDialog.collectAsState()
    val deleteSongError by viewModel.deleteSongError.collectAsState()
    val songToEditTags by viewModel.showTagEditorDialog.collectAsState()
    val availableUpdate by viewModel.availableUpdate.collectAsState()

    val currentSong by viewModel.player.currentSong.collectAsState()
    val isPlaying by viewModel.player.isPlaying.collectAsState()

    val windowTitle = remember(currentSong, isPlaying) {
        val song = currentSong
        if (song != null) {
            val track = if (song.artist.isNotBlank() && !song.artist.equals("Desconocido", ignoreCase = true)) {
                "${song.title} - ${song.artist}"
            } else {
                song.title
            }
            if (isPlaying) "Boumusic — ▶ $track" else "Boumusic — $track"
        } else {
            "Boumusic"
        }
    }

    val appIcon = remember {
        try {
            val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("icons/icon.png")
                ?: File("src/main/resources/icons/icon.png").takeIf { it.exists() }?.inputStream()
            stream?.use {
                loadImageBitmap(it)
            }?.let {
                BitmapPainter(it)
            }
        } catch (_: Throwable) {
            null
        }
    }

    if (appIcon != null && isTraySupported) {
        val currentTrack = currentSong?.let { "${it.title} - ${it.artist}" } ?: "Boumusic Desktop"
        val isPlaying by viewModel.player.isPlaying.collectAsState()
        Tray(
            icon = appIcon,
            tooltip = currentTrack,
            menu = {
                Item(
                    text = if (isPlaying) "Pausar" else "Reproducir",
                    onClick = { viewModel.player.togglePlayPause() }
                )
                Item(
                    text = "Siguiente",
                    onClick = { viewModel.playNext() }
                )
                Item(
                    text = "Anterior",
                    onClick = { viewModel.playPrevious() }
                )
                Separator()
                Item(
                    text = "Salir",
                    onClick = {
                        mediaKeyManager.stop()
                        viewModel.shutdown()
                        exitApplication()
                    }
                )
            }
        )
    }

    Window(
        onCloseRequest = {
            mediaKeyManager.stop()
            viewModel.shutdown()
            exitApplication()
        },
        title = windowTitle,
        state = windowState,
        icon = appIcon
    ) {
        // Aplica barra de título nativa oscura (DWM) y color de fondo nativo de inmediato
        WindowsDarkThemeHelper.applyDarkTitleBar(window)
        LaunchedEffect(window) {
            WindowsDarkThemeHelper.applyDarkTitleBar(window)
        }

        BoumusicDesktopTheme {
            Scaffold(
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                bottomBar = {
                    PlayerBar(viewModel = viewModel)
                }
            ) { paddingValues ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                ) {
                    Sidebar(
                        viewModel = viewModel,
                        currentSection = currentSection
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        when (currentSection) {
                            DesktopSection.LIBRARY -> LibraryScreen(viewModel = viewModel)
                            DesktopSection.PLAYLISTS -> PlaylistsScreen(viewModel = viewModel)
                            DesktopSection.QUEUE -> QueueScreen(viewModel = viewModel)
                            DesktopSection.DOWNLOADER -> DownloaderScreen(viewModel = viewModel)
                            DesktopSection.SERVERS -> ServersScreen(viewModel = viewModel)
                            DesktopSection.BACKUP -> BackupScreen(viewModel = viewModel)
                            DesktopSection.EQUALIZER -> EqualizerScreen(viewModel = viewModel)
                            DesktopSection.WRAPPED -> WrappedScreen(viewModel = viewModel)
                            DesktopSection.CUSTOMIZATION -> CustomizationScreen(viewModel = viewModel)
                        }
                    }
                }

                // Diálogos modales globales
                if (showSleepTimer) {
                    SleepTimerDialog(
                        viewModel = viewModel,
                        onDismiss = { viewModel.showSleepTimerDialog.value = false }
                    )
                }

                songDetails?.let { s ->
                    SongDetailsDialog(
                        song = s,
                        onDismiss = { viewModel.showSongDetailsDialog.value = null }
                    )
                }

                songToAddToPlaylist?.let { s ->
                    AddToPlaylistDialog(
                        song = s,
                        viewModel = viewModel,
                        onDismiss = { viewModel.showAddToPlaylistDialog.value = null }
                    )
                }

                songToEditTags?.let { s ->
                    TagEditorDialog(
                        song = s,
                        viewModel = viewModel,
                        onDismiss = { viewModel.showTagEditorDialog.value = null }
                    )
                }

                availableUpdate?.let { upd ->
                    AlertDialog(
                        onDismissRequest = { viewModel.dismissUpdateDialog() },
                        containerColor = com.boumusic.desktop.ui.theme.DarkSurface,
                        shape = RoundedCornerShape(18.dp),
                        title = {
                            Text(
                                text = "🚀 Nueva versión disponible (${upd.versionTag})",
                                color = com.boumusic.desktop.ui.theme.NeonCyan,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Column {
                                Text(
                                    text = upd.title,
                                    color = com.boumusic.desktop.ui.theme.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                                if (upd.notes.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = upd.notes.take(450) + if (upd.notes.length > 450) "..." else "",
                                        color = com.boumusic.desktop.ui.theme.TextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    try {
                                        val url = upd.directDownloadUrl ?: upd.releasePageUrl
                                        if (Desktop.isDesktopSupported()) {
                                            Desktop.getDesktop().browse(URI(url))
                                        }
                                    } catch (_: Exception) {}
                                    viewModel.dismissUpdateDialog()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = com.boumusic.desktop.ui.theme.NeonCyan)
                            ) {
                                Text("Descargar actualización", color = com.boumusic.desktop.ui.theme.DarkBackground, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.dismissUpdateDialog() }) {
                                Text("Más tarde", color = com.boumusic.desktop.ui.theme.TextSecondary)
                            }
                        }
                    )
                }

                songToDelete?.let { s ->
                    AlertDialog(
                        onDismissRequest = { viewModel.showDeleteSongDialog.value = null },
                        containerColor = com.boumusic.desktop.ui.theme.DarkSurface,
                        shape = RoundedCornerShape(18.dp),
                        title = {
                            Text(
                                text = "¿Borrar canción?",
                                color = com.boumusic.desktop.ui.theme.TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Column {
                                Text(
                                    text = "${s.title} — ${s.artist}",
                                    color = com.boumusic.desktop.ui.theme.TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = if (s.isRemote) {
                                        "Se eliminará permanentemente el archivo del servidor remoto (${s.remotePath}). Esta acción no se puede deshacer."
                                    } else {
                                        "Se eliminará permanentemente el archivo de tu equipo (${s.path}). Esta acción no se puede deshacer."
                                    },
                                    color = com.boumusic.desktop.ui.theme.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    viewModel.deleteSong(s)
                                    viewModel.showDeleteSongDialog.value = null
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5252))
                            ) {
                                Text("Borrar", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { viewModel.showDeleteSongDialog.value = null }) {
                                Text("Cancelar", color = com.boumusic.desktop.ui.theme.TextSecondary)
                            }
                        }
                    )
                }

                deleteSongError?.let { errMsg ->
                    AlertDialog(
                        onDismissRequest = { viewModel.deleteSongError.value = null },
                        containerColor = com.boumusic.desktop.ui.theme.DarkSurface,
                        shape = RoundedCornerShape(18.dp),
                        title = {
                            Text(
                                text = "No se pudo borrar la canción",
                                color = Color(0xFFFF5252),
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Text(
                                text = errMsg,
                                color = com.boumusic.desktop.ui.theme.TextSecondary,
                                fontSize = 13.sp
                            )
                        },
                        confirmButton = {
                            Button(
                                onClick = { viewModel.deleteSongError.value = null },
                                colors = ButtonDefaults.buttonColors(containerColor = com.boumusic.desktop.ui.theme.NeonCyan)
                            ) {
                                Text("Entendido", color = com.boumusic.desktop.ui.theme.DarkBackground, fontWeight = FontWeight.Bold)
                            }
                        }
                    )
                }
            }
        }
    }
}
}
