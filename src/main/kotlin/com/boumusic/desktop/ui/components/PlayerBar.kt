package com.boumusic.desktop.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeMute
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.boumusic.desktop.ui.theme.AppThemeState
import com.boumusic.desktop.ui.theme.DarkBackground
import com.boumusic.desktop.ui.theme.DarkCardBorder
import com.boumusic.desktop.ui.theme.DarkSurface
import com.boumusic.desktop.ui.theme.ElectricPurple
import com.boumusic.desktop.ui.theme.NeonCyan
import com.boumusic.desktop.ui.theme.TextMuted
import com.boumusic.desktop.ui.theme.TextPrimary
import com.boumusic.desktop.ui.theme.TextSecondary
import com.boumusic.desktop.viewmodel.DesktopMusicViewModel
import com.boumusic.desktop.viewmodel.DesktopSection
import com.boumusic.desktop.viewmodel.RepeatMode

@Composable
fun PlayerBar(
    viewModel: DesktopMusicViewModel,
    modifier: Modifier = Modifier
) {
    val currentSong by viewModel.player.currentSong.collectAsState()
    val isPlaying by viewModel.player.isPlaying.collectAsState()
    val positionSec by viewModel.player.currentPositionSec.collectAsState()
    val durationSec by viewModel.player.durationSec.collectAsState()
    val volume by viewModel.player.volume.collectAsState()
    val isShuffle by viewModel.isShuffle.collectAsState()
    val repeatMode by viewModel.repeatMode.collectAsState()
    val currentSection by viewModel.currentSection.collectAsState()
    val sleepTimer by viewModel.sleepTimerMinutes.collectAsState()
    val favoriteIds by viewModel.favoriteSongIds.collectAsState()
    val isAutoPlay by viewModel.isAutoPlayEnabled.collectAsState()
    val isVisualizerEnabled by viewModel.isVisualizerEnabled.collectAsState()
    val spectrumLevels by viewModel.player.spectrumLevels.collectAsState()

    val isCurrentFav = currentSong != null && favoriteIds.contains(currentSong!!.id)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(DarkSurface)
    ) {
        // Visualizador de espectro de audio en tiempo real (#7)
        if (isVisualizerEnabled) {
            AudioSpectrumStrip(
                levels = spectrumLevels,
                isPlaying = isPlaying,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(86.dp)
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
        // Izquierda: Información de la pista + Favorito
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(DarkBackground),
                contentAlignment = Alignment.Center
            ) {
                Text("🎵", fontSize = 20.sp)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = currentSong?.title ?: "No hay canción seleccionada",
                    color = TextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = currentSong?.let {
                        "${it.artist} • ${it.album}"
                    } ?: "Toca una pista para reproducir",
                    color = if (currentSong?.isRemote == true) NeonCyan else TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            currentSong?.let { song ->
                IconButton(
                    onClick = { viewModel.toggleFavorite(song) },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (isCurrentFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = if (isCurrentFav) "Quitar de favoritas" else "Añadir a favoritas",
                        tint = if (isCurrentFav) Color(0xFFFF4081) else TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Centro: Controles de reproducción, repetición y barra de progreso interactiva
        Column(
            modifier = Modifier.weight(2f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Aleatorio
                IconButton(onClick = { viewModel.toggleShuffle() }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.Shuffle,
                        contentDescription = "Aleatorio",
                        tint = if (isShuffle) NeonCyan else TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Anterior
                IconButton(onClick = { viewModel.playPrevious() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Anterior", tint = TextPrimary, modifier = Modifier.size(22.dp))
                }

                // Play / Pause
                IconButton(
                    onClick = { viewModel.player.togglePlayPause() },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(NeonCyan)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                        tint = DarkBackground,
                        modifier = Modifier.size(24.dp)
                    )
                }

                // Siguiente
                IconButton(onClick = { viewModel.playNext(fromUser = true) }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Siguiente", tint = TextPrimary, modifier = Modifier.size(22.dp))
                }

                // Repetición (OFF, ALL, ONE)
                IconButton(onClick = { viewModel.toggleRepeatMode() }, modifier = Modifier.size(34.dp)) {
                    val repeatIcon = if (repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat
                    val repeatTint = if (repeatMode != RepeatMode.OFF) NeonCyan else TextMuted
                    Icon(
                        repeatIcon,
                        contentDescription = repeatMode.label,
                        tint = repeatTint,
                        modifier = Modifier.size(18.dp)
                    )
                }

                // Radio infinita / Auto-play (#10)
                IconButton(onClick = { viewModel.toggleAutoPlay() }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Default.AllInclusive,
                        contentDescription = if (isAutoPlay) "Auto-play activo" else "Auto-play desactivado",
                        tint = if (isAutoPlay) ElectricPurple else TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            var isDraggingProgress by remember { mutableStateOf(false) }
            var dragProgressSec by remember { mutableStateOf(0f) }

            // Barra de progreso interactiva con búsqueda (Seek)
            Row(
                modifier = Modifier.fillMaxWidth(0.92f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val currentDisplayPos = if (isDraggingProgress) dragProgressSec.toLong() else positionSec
                Text(
                    text = formatPos(currentDisplayPos, durationSec),
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.width(8.dp))
                val maxRange = if (durationSec > 0) durationSec.toFloat() else 1f
                val currentProgress = if (isDraggingProgress) {
                    dragProgressSec.coerceIn(0f, maxRange)
                } else {
                    positionSec.toFloat().coerceIn(0f, maxRange)
                }

                Slider(
                    value = currentProgress,
                    onValueChange = { newSec ->
                        isDraggingProgress = true
                        dragProgressSec = newSec
                    },
                    onValueChangeFinished = {
                        if (durationSec > 0) {
                            viewModel.seekTo(dragProgressSec.toLong())
                        }
                        isDraggingProgress = false
                    },
                    valueRange = 0f..maxRange,
                    enabled = durationSec > 0,
                    modifier = Modifier.weight(1f).height(12.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = NeonCyan,
                        activeTrackColor = NeonCyan,
                        inactiveTrackColor = DarkCardBorder,
                        disabledThumbColor = TextMuted,
                        disabledActiveTrackColor = DarkCardBorder,
                        disabledInactiveTrackColor = DarkCardBorder
                    )
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formatDuration(durationSec),
                    color = TextSecondary,
                    fontSize = 11.sp
                )
            }
        }

        // Derecha: Temporizador, Cola y Volumen
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Temporizador de apagado
            IconButton(
                onClick = { viewModel.showSleepTimerDialog.value = true },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.Default.Bedtime,
                    contentDescription = "Temporizador de apagado",
                    tint = if (sleepTimer != null) ElectricPurple else TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }

            // Botón de Cola de reproducción
            IconButton(
                onClick = {
                    if (currentSection == DesktopSection.QUEUE) {
                        viewModel.setSection(DesktopSection.LIBRARY)
                    } else {
                        viewModel.setSection(DesktopSection.QUEUE)
                    }
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.QueueMusic,
                    contentDescription = "Cola de reproducción",
                    tint = if (currentSection == DesktopSection.QUEUE) NeonCyan else TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            // Botón de Ecualizador
            IconButton(
                onClick = {
                    if (currentSection == DesktopSection.EQUALIZER) {
                        viewModel.setSection(DesktopSection.LIBRARY)
                    } else {
                        viewModel.setSection(DesktopSection.EQUALIZER)
                    }
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.Default.GraphicEq,
                    contentDescription = "Ecualizador",
                    tint = if (currentSection == DesktopSection.EQUALIZER) NeonCyan else TextMuted,
                    modifier = Modifier.size(19.dp)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            // Control de volumen estilizado con respuesta instantánea y porcentaje
            val volIcon = when {
                volume <= 0.01f -> Icons.AutoMirrored.Filled.VolumeMute
                volume < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                else -> Icons.AutoMirrored.Filled.VolumeUp
            }

            var lastNonZeroVol by remember { mutableStateOf(0.85f) }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(DarkBackground.copy(alpha = 0.7f))
                    .border(1.dp, if (volume > 0.01f) NeonCyan.copy(alpha = 0.25f) else DarkCardBorder, RoundedCornerShape(20.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                IconButton(
                    onClick = {
                        if (volume > 0.01f) {
                            lastNonZeroVol = volume
                            viewModel.player.setVolume(0f)
                        } else {
                            viewModel.player.setVolume(if (lastNonZeroVol > 0.05f) lastNonZeroVol else 0.85f)
                        }
                    },
                    modifier = Modifier.size(28.dp)
                ) {
                    Icon(
                        volIcon,
                        contentDescription = "Volumen",
                        tint = if (volume > 0.01f) NeonCyan else TextMuted,
                        modifier = Modifier.size(17.dp)
                    )
                }

                Slider(
                    value = volume,
                    onValueChange = { newVol ->
                        if (newVol > 0.01f) lastNonZeroVol = newVol
                        viewModel.player.setVolume(newVol)
                    },
                    valueRange = 0f..1f,
                    modifier = Modifier.width(92.dp).height(12.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = NeonCyan,
                        activeTrackColor = NeonCyan,
                        inactiveTrackColor = DarkCardBorder
                    )
                )

                Text(
                    text = "${(volume * 100).toInt()}%",
                    color = if (volume > 0.01f) TextPrimary else TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.width(36.dp).padding(start = 4.dp)
                )
            }
        }
        }
    }
}

@Composable
private fun AudioSpectrumStrip(
    levels: FloatArray,
    isPlaying: Boolean,
    modifier: Modifier = Modifier
) {
    val peakCaps = remember { FloatArray(32) }
    val barBrush = Brush.verticalGradient(listOf(NeonCyan, ElectricPurple))
    val glowBrush = Brush.verticalGradient(listOf(NeonCyan.copy(alpha = 0.25f), Color.Transparent))

    Canvas(modifier = modifier.background(DarkBackground.copy(alpha = 0.85f))) {
        val count = levels.size.coerceAtLeast(1)
        val totalBars = count * 2 // espejo estéreo: graves potentes en el centro y agudos hacia los extremos
        val gap = 4f
        val barWidth = ((size.width - gap * (totalBars + 1)) / totalBars).coerceAtLeast(4f)
        val maxH = (size.height - 4f).coerceAtLeast(4f)

        // Línea base sutil
        drawLine(
            color = DarkCardBorder,
            start = Offset(0f, size.height - 1f),
            end = Offset(size.width, size.height - 1f),
            strokeWidth = 1f
        )

        for (i in 0 until totalBars) {
            // Graves en el centro (simétrico) para un aspecto visual equilibrado y vivo
            val distFromCenter = if (i < count) (count - 1 - i) else (i - count)
            val bandIdx = distFromCenter.coerceIn(0, count - 1)
            val raw = if (isPlaying) levels[bandIdx].coerceIn(0f, 1f) else 0f

            // Peak-hold suave
            val prevPeak = peakCaps[i.coerceAtMost(peakCaps.lastIndex)]
            val newPeak = if (raw >= prevPeak) raw else (prevPeak - 0.025f).coerceAtLeast(raw)
            peakCaps[i.coerceAtMost(peakCaps.lastIndex)] = newPeak

            val h = if (isPlaying) {
                (maxH * (0.08f + raw * 0.92f)).coerceIn(3f, maxH)
            } else {
                3f
            }
            val x = gap + i * (barWidth + gap)
            val topY = size.height - h - 1f

            if (isPlaying && raw > 0.05f) {
                drawRoundRect(
                    brush = glowBrush,
                    topLeft = Offset(x - 1f, (topY - 3f).coerceAtLeast(0f)),
                    size = Size(barWidth + 2f, (h + 3f).coerceAtMost(size.height)),
                    cornerRadius = CornerRadius(3f, 3f)
                )
            }

            drawRoundRect(
                brush = barBrush,
                topLeft = Offset(x, topY),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(3f, 3f),
                alpha = if (isPlaying) 0.92f else 0.25f
            )

            // Punto de pico superior (peak-hold cap)
            if (isPlaying && newPeak > 0.12f) {
                val peakY = (size.height - (maxH * (0.08f + newPeak * 0.92f)) - 3f).coerceAtLeast(1f)
                drawRoundRect(
                    color = NeonCyan,
                    topLeft = Offset(x, peakY),
                    size = Size(barWidth, 2.2f),
                    cornerRadius = CornerRadius(1.5f, 1.5f),
                    alpha = 0.95f
                )
            }
        }
    }
}

private fun formatDuration(sec: Long): String {
    if (sec <= 0) return "--:--"
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) {
        String.format("%02d:%02d:%02d", h, m, s)
    } else {
        String.format("%02d:%02d", m, s)
    }
}

private fun formatPos(sec: Long, totalSec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (totalSec >= 3600 || h > 0) {
        String.format("%02d:%02d:%02d", h, m, s)
    } else {
        String.format("%02d:%02d", m, s)
    }
}
