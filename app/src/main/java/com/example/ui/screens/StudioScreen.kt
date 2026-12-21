package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.audio.PlaybackState
import com.example.audio.RecorderTelemetry
import com.example.audio.VoicePreset
import com.example.audio.VoicePresets
import com.example.ui.PreviewTrack
import com.example.ui.VoxModViewModel
import com.example.ui.VoxUiState
import com.example.ui.components.PresetChipCard
import com.example.ui.components.RecordHardwareButton
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioWaveform
import com.example.ui.components.formatDurationMs
import com.example.ui.theme.InkOnAccent
import com.example.ui.theme.SignalCoral

@Composable
fun StudioScreen(
    uiState: VoxUiState,
    telemetry: RecorderTelemetry,
    playback: PlaybackState,
    hasMicPermission: Boolean,
    showPermissionRationale: Boolean,
    onRequestMicPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRecordClick: () -> Unit,
    onImportClick: () -> Unit,
    onSelectPreset: (VoicePreset) -> Unit,
    onOpenTune: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
    onToggleLoop: () -> Unit,
    onSetPreviewTrack: (PreviewTrack) -> Unit,
    onSaveClick: () -> Unit,
    onShareClick: () -> Unit,
    onExportClick: () -> Unit,
    onDiscardClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activePreset = uiState.selectedPreset
    val accent = activePreset.accentColor
    val isStudioPlaying = playback.isPlaying && playback.activeTag == VoxModViewModel.STUDIO_PLAYBACK_TAG
    val isStudioActiveTag = playback.activeTag == VoxModViewModel.STUDIO_PLAYBACK_TAG

    val displayBars = when {
        telemetry.isRecording -> telemetry.liveBars
        uiState.hasTake && uiState.previewTrack == PreviewTrack.ORIGINAL -> uiState.originalPeaks
        uiState.hasTake -> uiState.morphedPeaks.ifEmpty { uiState.originalPeaks }
        else -> emptyList()
    }

    val displayedDurationMs = when {
        telemetry.isRecording -> telemetry.elapsedMs
        isStudioActiveTag && playback.durationMs > 0L -> {
            if (isStudioPlaying) playback.positionMs else playback.durationMs
        }
        uiState.hasTake && uiState.previewTrack == PreviewTrack.ORIGINAL -> uiState.originalDurationMs
        uiState.hasTake -> uiState.takeDurationMs.takeIf { it > 0L } ?: uiState.originalDurationMs
        else -> 0L
    }

    val statusText = when {
        telemetry.isRecording -> stringResource(R.string.studio_recording)
        uiState.isImporting -> stringResource(R.string.studio_importing)
        uiState.isProcessing -> stringResource(R.string.studio_processing)
        uiState.hasTake -> stringResource(R.string.studio_preview_ready)
        else -> stringResource(R.string.studio_ready)
    }

    val statusColor = when {
        telemetry.isRecording -> SignalCoral
        uiState.isProcessing || uiState.isImporting -> MaterialTheme.colorScheme.secondary
        uiState.hasTake -> accent
        else -> MaterialTheme.colorScheme.primary
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.08f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Studio Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Text(
                        text = stringResource(R.string.studio_tagline),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                StatusPill(label = statusText, dotColor = statusColor)
            }

            Spacer(Modifier.height(18.dp))

            // Permission Notice Card if microphone is denied
            AnimatedVisibility(
                visible = !hasMicPermission && !telemetry.isRecording,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, SignalCoral.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MicOff,
                            contentDescription = null,
                            tint = SignalCoral,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.mic_permission_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = stringResource(R.string.mic_permission_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            onClick = if (showPermissionRationale) onRequestMicPermission else onOpenAppSettings,
                            modifier = Modifier.testTag("mic_permission_button")
                        ) {
                            Text(
                                text = stringResource(
                                    if (showPermissionRationale) R.string.mic_permission_allow
                                    else R.string.mic_permission_settings
                                ),
                                color = SignalCoral
                            )
                        }
                    }
                }
            }

            // Main Studio Visualizer Deck Card
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Active effect label + source name
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(accent.copy(alpha = 0.16f))
                            ) {
                                Icon(
                                    imageVector = activePreset.icon,
                                    contentDescription = stringResource(R.string.cd_preset_icon),
                                    tint = accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.studio_active_preset),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = buildString {
                                        append(activePreset.name)
                                        if (uiState.isCustomized) append(" • Custom")
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (uiState.sourceName != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                Text(
                                    text = uiState.sourceName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .widthIn(max = 110.dp)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        } else if (uiState.isProcessing || uiState.isImporting) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // Big Monospace Timer Readout
                    Text(
                        text = formatDurationMs(displayedDurationMs),
                        style = MaterialTheme.typography.displayLarge,
                        color = if (telemetry.isRecording) SignalCoral else MaterialTheme.colorScheme.onBackground
                    )

                    Spacer(Modifier.height(10.dp))

                    // Live / Interactive Waveform Canvas
                    StudioWaveform(
                        bars = displayBars,
                        accentColor = accent,
                        isRecording = telemetry.isRecording,
                        isPlaying = isStudioPlaying,
                        progress = if (isStudioActiveTag) playback.progress else 0f,
                        onSeek = if (uiState.hasTake) onSeek else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(106.dp)
                            .testTag("studio_waveform")
                    )

                    // A/B Toggle & Playback strip once a take exists
                    AnimatedVisibility(visible = uiState.hasTake && !telemetry.isRecording) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(14.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Play / Pause button
                                Surface(
                                    onClick = onTogglePlay,
                                    shape = CircleShape,
                                    color = accent,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("studio_play_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (isStudioPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = stringResource(R.string.cd_play_pause),
                                            tint = InkOnAccent,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                }

                                // Original / Morphed segmented toggle
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(3.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        AbSegmentButton(
                                            label = stringResource(R.string.studio_morphed),
                                            selected = uiState.previewTrack == PreviewTrack.MORPHED,
                                            accent = accent,
                                            onClick = { onSetPreviewTrack(PreviewTrack.MORPHED) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("ab_morphed")
                                        )
                                        AbSegmentButton(
                                            label = stringResource(R.string.studio_original),
                                            selected = uiState.previewTrack == PreviewTrack.ORIGINAL,
                                            accent = MaterialTheme.colorScheme.onSurfaceVariant,
                                            onClick = { onSetPreviewTrack(PreviewTrack.ORIGINAL) },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("ab_original")
                                        )
                                    }
                                }

                                // Loop toggle
                                IconButton(
                                    onClick = onToggleLoop,
                                    modifier = Modifier.testTag("studio_loop_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Repeat,
                                        contentDescription = stringResource(R.string.studio_loop),
                                        tint = if (playback.loop) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // Hardware Deck Controls: Import | Record | Tune
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                DeckRoundAction(
                    icon = Icons.Rounded.UploadFile,
                    label = stringResource(R.string.studio_import_audio),
                    enabled = !telemetry.isRecording && !uiState.isImporting,
                    onClick = onImportClick,
                    contentDescription = stringResource(R.string.cd_import_audio),
                    testTag = "import_audio_button"
                )

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    RecordHardwareButton(
                        isRecording = telemetry.isRecording,
                        isBusy = uiState.isImporting,
                        rmsLevel = telemetry.rmsLevel,
                        accentColor = accent,
                        onClick = onRecordClick
                    )
                    Text(
                        text = stringResource(
                            if (telemetry.isRecording) R.string.studio_tap_to_stop
                            else R.string.studio_tap_to_record
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (telemetry.isRecording) SignalCoral else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                DeckRoundAction(
                    icon = Icons.Rounded.Tune,
                    label = stringResource(R.string.studio_tune),
                    enabled = !telemetry.isRecording,
                    onClick = onOpenTune,
                    contentDescription = stringResource(R.string.studio_tune),
                    testTag = "tune_effects_button"
                )
            }

            // Save / Share / Export / Discard action row when a take is ready
            AnimatedVisibility(visible = uiState.hasTake && !telemetry.isRecording) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onSaveClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = InkOnAccent
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1.25f)
                            .height(48.dp)
                            .testTag("save_clip_button")
                    ) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.studio_save_clip), maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = onShareClick,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("share_take_button")
                    ) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.studio_share_clip),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }

                    Surface(
                        onClick = onExportClick,
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("export_take_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Download,
                                contentDescription = stringResource(R.string.studio_export_clip),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = onDiscardClick,
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("discard_take_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.cd_discard_take),
                                tint = SignalCoral,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Quick Voice Preset Carousel
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.studio_quick_presets),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = onOpenTune) {
                    Text(
                        text = stringResource(R.string.nav_effects),
                        color = accent,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(end = 4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(VoicePresets.all, key = { it.id }) { preset ->
                    PresetChipCard(
                        preset = preset,
                        selected = preset.id == activePreset.id,
                        onClick = { onSelectPreset(preset) }
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun AbSegmentButton(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(11.dp),
        color = if (selected) accent.copy(alpha = 0.2f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, accent.copy(alpha = 0.6f)) else null,
        modifier = modifier.height(48.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DeckRoundAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    testTag: String
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .size(56.dp)
                .testTag(testTag)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
