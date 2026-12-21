package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.audio.PlaybackState
import com.example.audio.VoicePreset
import com.example.audio.VoicePresets
import com.example.data.VoiceClipEntity
import com.example.live.LiveMode
import com.example.live.LiveSessionState
import com.example.ui.VoxModViewModel
import com.example.ui.components.PresetChipCard
import com.example.ui.components.StatusPill
import com.example.ui.components.formatClipDuration
import com.example.ui.theme.InkOnAccent
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SignalCoral

@Composable
fun LiveScreen(
    liveState: LiveSessionState,
    savedClips: List<VoiceClipEntity>,
    playback: PlaybackState,
    hasOverlayPermission: Boolean,
    onSelectMode: (LiveMode) -> Unit,
    onToggleLive: () -> Unit,
    onToggleOverlay: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onSelectPreset: (VoicePreset) -> Unit,
    onNoiseGateChange: (Boolean) -> Unit,
    onEchoGuardChange: (Boolean) -> Unit,
    onPlayClip: (VoiceClipEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = liveState.activePreset.accentColor
    val pulseTransition = rememberInfiniteTransition(label = "liveHalo")
    val pulse by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(950, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "livePulse"
    )
    val powerColor by animateColorAsState(
        targetValue = if (liveState.isLiveRunning) SignalCoral else accent,
        animationSpec = tween(220),
        label = "livePowerColor"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        (if (liveState.isLiveRunning) SignalCoral else accent).copy(alpha = 0.08f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 660.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.live_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.live_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        label = stringResource(
                            if (liveState.isLiveRunning) R.string.live_status_active
                            else R.string.live_status_idle
                        ),
                        dotColor = if (liveState.isLiveRunning) SignalCoral else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // In-Game / Call Assist Mode Segmented Toggle
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LiveModeTab(
                            label = stringResource(R.string.live_mode_game),
                            icon = Icons.Rounded.SportsEsports,
                            selected = liveState.mode == LiveMode.IN_GAME,
                            accent = accent,
                            onClick = { onSelectMode(LiveMode.IN_GAME) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("live_mode_game")
                        )
                        LiveModeTab(
                            label = stringResource(R.string.live_mode_call),
                            icon = Icons.Rounded.Call,
                            selected = liveState.mode == LiveMode.CALL_ASSIST,
                            accent = accent,
                            onClick = { onSelectMode(LiveMode.CALL_ASSIST) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("live_mode_call")
                        )
                    }
                }
            }

            // Central Live Monitor Deck
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (liveState.isLiveRunning) SignalCoral.copy(alpha = 0.55f)
                        else MaterialTheme.colorScheme.outline
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(20.dp)
                    ) {
                        // Telemetry badges
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TelemetryBadge(
                                label = stringResource(R.string.live_latency_label),
                                value = if (liveState.isLiveRunning && liveState.latencyMs > 0) "${liveState.latencyMs} ms" else "—",
                                color = if (liveState.isLiveRunning) accent else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TelemetryBadge(
                                label = stringResource(R.string.live_engine_label),
                                value = stringResource(R.string.live_engine_value),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Spacer(Modifier.height(18.dp))

                        // Live Power Button with Audio-Reactive Halo
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(116.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(96.dp)
                                    .scale(if (liveState.isLiveRunning) pulse + liveState.micLevel * 0.2f else 1f)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.radialGradient(
                                            listOf(
                                                powerColor.copy(alpha = if (liveState.isLiveRunning) 0.34f else 0.16f),
                                                Color.Transparent
                                            )
                                        )
                                    )
                            )
                            Surface(
                                onClick = onToggleLive,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(2.dp, powerColor.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .size(84.dp)
                                    .testTag("live_toggle_button")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .padding(7.dp)
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(powerColor)
                                ) {
                                    Icon(
                                        imageVector = if (liveState.isLiveRunning) Icons.Rounded.Stop else Icons.Rounded.Mic,
                                        contentDescription = stringResource(
                                            if (liveState.isLiveRunning) R.string.live_stop else R.string.live_start
                                        ),
                                        tint = if (liveState.isLiveRunning) Color.White else InkOnAccent,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        Text(
                            text = stringResource(
                                if (liveState.isLiveRunning) R.string.live_stop else R.string.live_start
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = if (liveState.isLiveRunning) SignalCoral else MaterialTheme.colorScheme.onBackground
                        )

                        Spacer(Modifier.height(14.dp))

                        // Live Input Level Meter Bar
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(
                                        if (liveState.isLiveRunning) liveState.micLevel.coerceIn(0.03f, 1f)
                                        else 0f
                                    )
                                    .height(8.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(accent, SignalAmber, SignalCoral)
                                        )
                                    )
                            )
                        }

                        Spacer(Modifier.height(12.dp))

                        // Headset safety tip
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Headphones,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.live_headset_tip),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Honest Call Assist Explanation Card
            item {
                AnimatedVisibility(visible = liveState.mode == LiveMode.CALL_ASSIST) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.36f),
                        border = BorderStroke(1.dp, SignalAmber.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = SignalAmber,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.live_call_notice_title),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.live_call_notice_body),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Floating Game Overlay Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(accent.copy(alpha = 0.16f))
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Layers,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.live_overlay_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = stringResource(R.string.live_overlay_desc),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        if (!hasOverlayPermission && !liveState.isOverlayShowing) {
                            OutlinedButton(
                                onClick = onRequestOverlayPermission,
                                border = BorderStroke(1.dp, accent),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("grant_overlay_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.live_overlay_permission),
                                    color = accent
                                )
                            }
                        } else {
                            Button(
                                onClick = onToggleOverlay,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (liveState.isOverlayShowing) SignalCoral else accent,
                                    contentColor = if (liveState.isOverlayShowing) Color.White else InkOnAccent
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("toggle_overlay_button")
                            ) {
                                Icon(
                                    imageVector = if (liveState.isOverlayShowing) Icons.Rounded.Close else Icons.Rounded.Layers,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(
                                        if (liveState.isOverlayShowing) R.string.live_overlay_close
                                        else R.string.live_overlay_launch
                                    )
                                )
                            }
                        }
                    }
                }
            }

            // Quick Live Presets
            item {
                Text(
                    text = stringResource(R.string.studio_quick_presets),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(VoicePresets.all, key = { it.id }) { preset ->
                        PresetChipCard(
                            preset = preset,
                            selected = preset.id == liveState.activePreset.id,
                            onClick = { onSelectPreset(preset) }
                        )
                    }
                }
            }

            // Noise Gate & Echo Guard Switches
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        LiveToggleRow(
                            title = stringResource(R.string.live_noise_gate),
                            subtitle = stringResource(R.string.live_noise_gate_desc),
                            checked = liveState.noiseGateEnabled,
                            accent = accent,
                            onCheckedChange = onNoiseGateChange,
                            testTag = "switch_noise_gate"
                        )
                        Spacer(Modifier.height(10.dp))
                        LiveToggleRow(
                            title = stringResource(R.string.live_echo_guard),
                            subtitle = stringResource(R.string.live_echo_guard_desc),
                            checked = liveState.echoGuardEnabled,
                            accent = accent,
                            onCheckedChange = onEchoGuardChange,
                            testTag = "switch_echo_guard"
                        )
                    }
                }
            }

            // Quick Soundboard from Saved Library Clips
            item {
                Text(
                    text = stringResource(R.string.live_soundboard_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Spacer(Modifier.height(8.dp))
                if (savedClips.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MicOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.live_soundboard_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(savedClips.take(12), key = { it.id }) { clip ->
                            val isPlaying = playback.isPlaying && playback.activeTag == VoxModViewModel.clipTag(clip.id)
                            val clipAccent = Color(clip.accentHex)
                            Surface(
                                onClick = { onPlayClip(clip) },
                                shape = RoundedCornerShape(16.dp),
                                color = if (isPlaying) clipAccent.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    1.dp,
                                    if (isPlaying) clipAccent else MaterialTheme.colorScheme.outline
                                ),
                                modifier = Modifier
                                    .widthIn(min = 132.dp, max = 168.dp)
                                    .testTag("soundboard_clip_${clip.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(if (isPlaying) clipAccent else clipAccent.copy(alpha = 0.16f))
                                    ) {
                                        Icon(
                                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                            contentDescription = stringResource(R.string.cd_play_pause),
                                            tint = if (isPlaying) InkOnAccent else clipAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = clip.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onBackground,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = formatClipDuration(clip.durationMs),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveModeTab(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent.copy(alpha = 0.18f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, accent.copy(alpha = 0.65f)) else null,
        modifier = modifier.height(48.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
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
private fun TelemetryBadge(
    label: String,
    value: String,
    color: Color
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = color
        )
    }
}

@Composable
private fun LiveToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = InkOnAccent,
                checkedTrackColor = accent
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}
