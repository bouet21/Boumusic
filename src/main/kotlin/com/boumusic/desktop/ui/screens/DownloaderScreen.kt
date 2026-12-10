package com.boumusic.desktop.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.boumusic.desktop.downloader.DestinationType
import com.boumusic.desktop.downloader.DownloadDestination
import com.boumusic.desktop.downloader.DownloadStage
import com.boumusic.desktop.downloader.DownloadTask
import com.boumusic.desktop.downloader.DownloadTrackItem
import com.boumusic.desktop.ui.components.AsyncCoverImage
import com.boumusic.desktop.ui.theme.DarkBackground
import com.boumusic.desktop.ui.theme.DarkCardBorder
import com.boumusic.desktop.ui.theme.DarkSurface
import com.boumusic.desktop.ui.theme.DarkSurfaceVariant
import com.boumusic.desktop.ui.theme.ElectricPurple
import com.boumusic.desktop.ui.theme.NeonCyan
import com.boumusic.desktop.ui.theme.TextMuted
import com.boumusic.desktop.ui.theme.TextPrimary
import com.boumusic.desktop.ui.theme.TextSecondary
import com.boumusic.desktop.viewmodel.DesktopMusicViewModel
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

@Composable
fun DownloaderScreen(
    viewModel: DesktopMusicViewModel,
    modifier: Modifier = Modifier
) {
    val query by viewModel.downloaderQuery.collectAsState()
    val isResolving by viewModel.isResolvingDownloads.collectAsState()
    val resolvedTracks by viewModel.resolvedDownloadTracks.collectAsState()
    val resolutionError by viewModel.downloadResolutionError.collectAsState()
    val tasks by viewModel.downloadTasks.collectAsState()
    val availableDests by viewModel.availableDestinations.collectAsState()
    val selectedDest by viewModel.selectedDestination.collectAsState()
    val embedCover by viewModel.downloadEmbedCover.collectAsState()
    val organizeByFolder by viewModel.downloadOrganizeByFolder.collectAsState()
    val autoCreatePlaylist by viewModel.downloadAutoCreatePlaylist.collectAsState()

    var destinationDropdownExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(DarkBackground)
            .padding(horizontal = 24.dp, vertical = 20.dp)
    ) {
        // Encabezado
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(NeonCyan.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDownload,
                        contentDescription = null,
                        tint = NeonCyan,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column {
                    Text(
                        text = "Descargas",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        ),
                        color = TextPrimary
                    )
                    Text(
                        text = "Descarga de canciones directamente a tu Biblioteca Local o Servidores Remotos",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Barra de Búsqueda y Selección de Destino
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(DarkSurface)
                .border(1.dp, DarkCardBorder, RoundedCornerShape(14.dp))
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { viewModel.setDownloaderQuery(it) },
                    placeholder = {
                        Text(
                            "Pega enlace de Spotify/YouTube (track, album, playlist) o escribe artista y canción...",
                            color = TextMuted,
                            fontSize = 13.sp
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(20.dp))
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.setDownloaderQuery("") }) {
                                Icon(Icons.Default.Close, contentDescription = "Limpiar", tint = TextMuted, modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { viewModel.searchOrResolveDownloads() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonCyan,
                        unfocusedBorderColor = DarkCardBorder,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = NeonCyan
                    ),
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(10.dp))

                // Botón Pegar del portapapeles
                IconButton(
                    onClick = {
                        try {
                            val clip = Toolkit.getDefaultToolkit().systemClipboard
                            val text = clip.getData(DataFlavor.stringFlavor) as? String
                            if (!text.isNullOrBlank()) {
                                viewModel.setDownloaderQuery(text.trim())
                                viewModel.searchOrResolveDownloads(text.trim())
                            }
                        } catch (_: Exception) {}
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DarkSurfaceVariant)
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentPaste,
                        contentDescription = "Pegar",
                        tint = NeonCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                // Botón Buscar / Resolver
                Button(
                    onClick = { viewModel.searchOrResolveDownloads() },
                    enabled = !isResolving && query.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonCyan,
                        contentColor = DarkBackground,
                        disabledContainerColor = NeonCyan.copy(alpha = 0.3f),
                        disabledContentColor = TextMuted
                    ),
                    modifier = Modifier.height(48.dp)
                ) {
                    if (isResolving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = DarkBackground,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Buscar", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Selector de Destino de Guardado
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Guardar directamente en:",
                        color = TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.width(10.dp))

                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(DarkBackground)
                                .border(1.dp, NeonCyan.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                                .clickable { destinationDropdownExpanded = true }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = selectedDest.label,
                                color = TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                Icons.Default.ArrowDropDown,
                                contentDescription = null,
                                tint = NeonCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = destinationDropdownExpanded,
                            onDismissRequest = { destinationDropdownExpanded = false },
                            modifier = Modifier.background(DarkSurface).border(1.dp, DarkCardBorder, RoundedCornerShape(8.dp))
                        ) {
                            availableDests.forEach { dest ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(
                                                text = dest.label,
                                                color = if (dest == selectedDest) NeonCyan else TextPrimary,
                                                fontWeight = if (dest == selectedDest) FontWeight.Bold else FontWeight.Normal,
                                                fontSize = 13.sp
                                            )
                                            if (dest.type != DestinationType.LOCAL && dest.serverConfig != null) {
                                                Text(
                                                    text = "${dest.serverConfig.host}:${dest.serverConfig.port}",
                                                    color = TextMuted,
                                                    fontSize = 10.sp
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        viewModel.selectDestination(dest)
                                        destinationDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }

                if (resolvedTracks.isNotEmpty()) {
                    Button(
                        onClick = { viewModel.startDownloadAll(resolvedTracks) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricPurple,
                            contentColor = TextPrimary
                        ),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Descargar todas (${resolvedTracks.size})",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Opciones Pro del Descargador (#8)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = embedCover,
                    onClick = { viewModel.setDownloadEmbedCover(!embedCover) },
                    label = { Text("🖼️ Carátula HD", fontSize = 11.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = NeonCyan.copy(alpha = 0.2f),
                        selectedLabelColor = NeonCyan,
                        containerColor = DarkBackground,
                        labelColor = TextSecondary
                    )
                )
                FilterChip(
                    selected = organizeByFolder,
                    onClick = { viewModel.setDownloadOrganizeByFolder(!organizeByFolder) },
                    label = { Text("📁 Subcarpeta álbum/playlist", fontSize = 11.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = NeonCyan.copy(alpha = 0.2f),
                        selectedLabelColor = NeonCyan,
                        containerColor = DarkBackground,
                        labelColor = TextSecondary
                    )
                )
                FilterChip(
                    selected = autoCreatePlaylist,
                    onClick = { viewModel.setDownloadAutoCreatePlaylist(!autoCreatePlaylist) },
                    label = { Text("🎵 Auto-crear playlist", fontSize = 11.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ElectricPurple.copy(alpha = 0.25f),
                        selectedLabelColor = TextPrimary,
                        containerColor = DarkBackground,
                        labelColor = TextSecondary
                    )
                )
            }
        }

        // Mensaje de Error
        resolutionError?.let { err ->
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF3B1818))
                    .border(1.dp, Color(0xFFFF5252).copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = Color(0xFFFF5252), modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(10.dp))
                Text(text = err, color = Color(0xFFFF8A80), fontSize = 13.sp, modifier = Modifier.weight(1f))
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Contenido Principal: Cola activa y Resultados de Búsqueda
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // SECCIÓN: COLA DE DESCARGAS ACTIVAS
            if (tasks.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Cola de Descargas",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(NeonCyan.copy(alpha = 0.2f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "${tasks.size}",
                                    color = NeonCyan,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { viewModel.clearCompletedDownloads() }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.ClearAll, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Limpiar finalizadas", color = TextMuted, fontSize = 11.sp)
                        }
                    }
                }

                items(tasks, key = { it.id }) { task ->
                    DownloadTaskCard(
                        task = task,
                        onRetry = { viewModel.retryDownload(task) },
                        onCancel = { viewModel.removeDownloadTask(task.id) }
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }

            // SECCIÓN: RESULTADOS DE BÚSQUEDA
            if (resolvedTracks.isNotEmpty()) {
                item {
                    Text(
                        text = "Canciones Encontradas (${resolvedTracks.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }

                itemsIndexed(resolvedTracks, key = { idx, track -> "${track.id}_$idx" }) { _, track ->
                    val matchingTask = tasks.firstOrNull { it.track.id == track.id }
                    ResolvedTrackCard(
                        track = track,
                        task = matchingTask,
                        destination = selectedDest,
                        onDownload = { viewModel.startDownload(track) }
                    )
                }

                item {
                    val isDirectUrl = query.contains("spotify.com", ignoreCase = true) ||
                        query.startsWith("spotify:", ignoreCase = true) ||
                        query.contains("youtube.com", ignoreCase = true) ||
                        query.contains("youtu.be", ignoreCase = true)
                    if (!isDirectUrl) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Button(
                                onClick = { viewModel.loadMoreSearchResults() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = DarkSurfaceVariant,
                                    contentColor = NeonCyan
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                if (isResolving) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = NeonCyan,
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Buscando más canciones...", fontSize = 12.sp)
                                } else {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Cargar más canciones (+25)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            } else if (!isResolving && tasks.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(280.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(DarkSurfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    tint = TextMuted,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = "Introduce una canción, álbum o enlace de Spotify",
                                color = TextSecondary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Las canciones se descargarán y guardarán directamente en tu biblioteca local o servidores remotos",
                                color = TextMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ResolvedTrackCard(
    track: DownloadTrackItem,
    task: DownloadTask?,
    destination: DownloadDestination,
    onDownload: () -> Unit
) {
    val isActive = task != null && task.stage != DownloadStage.COMPLETED && task.stage != DownloadStage.ERROR
    val isCompleted = task?.stage == DownloadStage.COMPLETED
    val isError = task?.stage == DownloadStage.ERROR

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DarkSurface)
            .border(
                1.dp,
                when {
                    isCompleted -> Color(0xFF4CAF50).copy(alpha = 0.45f)
                    isError -> Color(0xFFFF5252).copy(alpha = 0.45f)
                    isActive -> NeonCyan.copy(alpha = 0.45f)
                    else -> DarkCardBorder
                },
                RoundedCornerShape(10.dp)
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Carátula
        AsyncCoverImage(
            url = track.coverUrl,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
        )

        Spacer(modifier = Modifier.width(12.dp))

        // Info de la pista
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = track.displaySubtitle,
                color = TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Duración
        Text(
            text = track.formattedDuration,
            color = TextMuted,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.width(12.dp))

        // Botón Descargar / Estado en vivo
        Button(
            onClick = onDownload,
            enabled = !isActive,
            colors = ButtonDefaults.buttonColors(
                containerColor = when {
                    isCompleted -> Color(0xFF4CAF50).copy(alpha = 0.18f)
                    isError -> Color(0xFFFF5252).copy(alpha = 0.18f)
                    else -> NeonCyan.copy(alpha = 0.15f)
                },
                contentColor = when {
                    isCompleted -> Color(0xFF81C784)
                    isError -> Color(0xFFFF8A80)
                    else -> NeonCyan
                },
                disabledContainerColor = NeonCyan.copy(alpha = 0.12f),
                disabledContentColor = NeonCyan
            ),
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
        ) {
            when {
                isActive -> {
                    CircularProgressIndicator(
                        progress = { (task?.progress ?: 0f).coerceIn(0.05f, 1f) },
                        modifier = Modifier.size(15.dp),
                        color = NeonCyan,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("${((task?.progress ?: 0f) * 100).toInt()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                isCompleted -> {
                    Icon(Icons.Default.CheckCircle, contentDescription = "Descargada", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Listo", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                isError -> {
                    Icon(Icons.Default.Refresh, contentDescription = "Reintentar", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Reintentar", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                else -> {
                    Icon(Icons.Default.Download, contentDescription = "Descargar", modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Descargar", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val isError = task.stage == DownloadStage.ERROR
    val isCompleted = task.stage == DownloadStage.COMPLETED
    val borderColor = when {
        isError -> Color(0xFFFF5252).copy(alpha = 0.5f)
        isCompleted -> Color(0xFF4CAF50).copy(alpha = 0.5f)
        else -> NeonCyan.copy(alpha = 0.4f)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DarkSurface)
            .border(1.dp, borderColor, RoundedCornerShape(10.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Icono de estado
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            isError -> Color(0xFFFF5252).copy(alpha = 0.15f)
                            isCompleted -> Color(0xFF4CAF50).copy(alpha = 0.15f)
                            else -> NeonCyan.copy(alpha = 0.15f)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isError -> Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = Color(0xFFFF5252), modifier = Modifier.size(18.dp))
                    isCompleted -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF4CAF50), modifier = Modifier.size(18.dp))
                    else -> CircularProgressIndicator(
                        progress = { task.progress },
                        modifier = Modifier.size(18.dp),
                        color = NeonCyan,
                        strokeWidth = 2.dp
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = task.track.title,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "• ${task.track.artist}",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val displayMessage = when {
                        isError -> task.error?.takeIf { it.isNotBlank() } ?: task.statusMessage.ifBlank { "Error en la descarga" }
                        isCompleted -> task.statusMessage.ifBlank { task.stage.label }
                        else -> task.statusMessage.ifBlank { task.stage.label }
                    }
                    Text(
                        text = displayMessage,
                        color = if (isError) Color(0xFFFF8A80) else if (isCompleted) Color(0xFF81C784) else NeonCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "→ ${task.destination.label}",
                        color = TextMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (isError) {
                IconButton(onClick = onRetry, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reintentar descarga", tint = NeonCyan, modifier = Modifier.size(16.dp))
                }
            }

            IconButton(onClick = onCancel, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Cancelar o eliminar", tint = TextMuted, modifier = Modifier.size(16.dp))
            }
        }

        if (!isCompleted && !isError) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { task.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = NeonCyan,
                trackColor = DarkSurfaceVariant
            )
        }
    }
}
