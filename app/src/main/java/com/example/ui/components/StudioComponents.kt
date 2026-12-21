package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.audio.VoicePreset
import com.example.ui.theme.InkOnAccent
import com.example.ui.theme.SignalCoral
import java.util.Locale

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    val tenths = ((ms % 1000L) / 100L).coerceIn(0L, 9L)
    return if (min > 0) {
        String.format(Locale.US, "%d:%02d", min, sec)
    } else {
        String.format(Locale.US, "%02d.%d", sec, tenths)
    }
}

fun formatClipDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", min, sec)
}

fun formatFileSize(bytes: Long): String {
    return when {
        bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576f)
        bytes >= 1024L -> String.format(Locale.US, "%d KB", bytes / 1024L)
        else -> "$bytes B"
    }
}

/**
 * Interactive mirrored waveform visualizer supporting idle breathing,
 * live mic bars during recording, and tap/drag scrubbing during playback.
 */
@Composable
fun StudioWaveform(
    bars: List<Float>,
    accentColor: Color,
    isRecording: Boolean,
    isPlaying: Boolean,
    progress: Float,
    modifier: Modifier = Modifier,
    onSeek: ((Float) -> Unit)? = null
) {
    val infinite = rememberInfiniteTransition(label = "idleWave")
    val idlePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "idlePhase"
    )

    val activeColor by animateColorAsState(
        targetValue = if (isRecording) SignalCoral else accentColor,
        animationSpec = tween(220),
        label = "waveColor"
    )
    val mutedColor = MaterialTheme.colorScheme.outlineVariant

    val gestureMod = if (onSeek != null && !isRecording && bars.isNotEmpty()) {
        Modifier
            .pointerInput(bars.size) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek(frac)
                }
            }
            .pointerInput(bars.size) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek(frac)
                }
            }
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .then(gestureMod)
    ) {
        val w = size.width
        val h = size.height
        val midY = h / 2f
        val barCount = if (bars.isNotEmpty()) bars.size else 48
        val totalSpacing = w * 0.36f
        val barWidth = ((w - totalSpacing) / barCount).coerceAtLeast(2f)
        val gap = if (barCount > 1) totalSpacing / (barCount - 1) else 0f

        // Center baseline rule
        drawLine(
            color = mutedColor.copy(alpha = 0.35f),
            start = Offset(0f, midY),
            end = Offset(w, midY),
            strokeWidth = 1.dp.toPx()
        )

        for (i in 0 until barCount) {
            val rawAmp = if (bars.isNotEmpty()) {
                bars[i].coerceIn(0.05f, 1f)
            } else {
                // Gentle breathing studio standby pattern
                val xNorm = i.toFloat() / barCount
                val wave = kotlin.math.sin(xNorm * 8.5f + idlePhase).toFloat()
                val envelope = kotlin.math.sin(xNorm * Math.PI).toFloat()
                (0.08f + 0.16f * (0.5f + 0.5f * wave) * envelope).coerceIn(0.06f, 0.35f)
            }

            val barHeight = (rawAmp * h * 0.86f).coerceAtLeast(4.dp.toPx())
            val x = i * (barWidth + gap)
            val frac = i.toFloat() / (barCount - 1).coerceAtLeast(1)

            val color = when {
                isRecording -> activeColor.copy(alpha = 0.45f + rawAmp * 0.55f)
                bars.isEmpty() -> activeColor.copy(alpha = 0.28f + rawAmp * 0.6f)
                isPlaying || progress > 0.005f -> {
                    if (frac <= progress) activeColor else mutedColor.copy(alpha = 0.72f)
                }
                else -> activeColor.copy(alpha = 0.65f + rawAmp * 0.35f)
            }

            drawRoundRect(
                color = color,
                topLeft = Offset(x, midY - barHeight / 2f),
                size = Size(barWidth, barHeight),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }

        // Crisp playhead marker when scrubbing or playing
        if (!isRecording && bars.isNotEmpty() && (isPlaying || progress > 0.005f)) {
            val px = (progress.coerceIn(0f, 1f) * w)
            drawLine(
                color = Color.White.copy(alpha = 0.9f),
                start = Offset(px, h * 0.06f),
                end = Offset(px, h * 0.94f),
                strokeWidth = 2.dp.toPx()
            )
            drawCircle(
                color = activeColor,
                radius = 4.dp.toPx(),
                center = Offset(px, h * 0.06f)
            )
        }
    }
}

/**
 * Compact deterministic mini waveform used in Library clip cards.
 */
@Composable
fun MiniWaveform(
    peaks: FloatArray,
    progress: Float,
    accentColor: Color,
    isActive: Boolean,
    modifier: Modifier = Modifier,
    onSeek: ((Float) -> Unit)? = null
) {
    val muted = MaterialTheme.colorScheme.outlineVariant
    val mod = if (onSeek != null) {
        modifier.pointerInput(peaks.size) {
            detectTapGestures { offset ->
                val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                onSeek(frac)
            }
        }
    } else {
        modifier
    }

    Canvas(modifier = mod) {
        val count = peaks.size.coerceAtLeast(1)
        val gap = 2.dp.toPx()
        val barW = ((size.width - gap * (count - 1)) / count).coerceAtLeast(1.5f)
        val midY = size.height / 2f
        for (i in 0 until count) {
            val amp = peaks[i].coerceIn(0.08f, 1f)
            val bh = (amp * size.height * 0.9f).coerceAtLeast(3.dp.toPx())
            val x = i * (barW + gap)
            val frac = i.toFloat() / (count - 1).coerceAtLeast(1)
            val col = if (isActive && frac <= progress) {
                accentColor
            } else if (isActive) {
                muted.copy(alpha = 0.7f)
            } else {
                accentColor.copy(alpha = 0.48f)
            }
            drawRoundRect(
                color = col,
                topLeft = Offset(x, midY - bh / 2f),
                size = Size(barW, bh),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

/**
 * Tactile glowing hardware Record / Stop button with pulsing audio-reactive ring.
 */
@Composable
fun RecordHardwareButton(
    isRecording: Boolean,
    isBusy: Boolean,
    rmsLevel: Float,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "recPulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )
    val scale by animateFloatAsState(
        targetValue = if (isRecording) 0.94f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "recPressScale"
    )
    val buttonColor by animateColorAsState(
        targetValue = if (isRecording) SignalCoral else accentColor,
        animationSpec = tween(220),
        label = "recBtnColor"
    )

    val outerScale = if (isRecording) pulse + rmsLevel * 0.22f else 1f

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(116.dp)
    ) {
        // Outer reactive halo ring
        Box(
            modifier = Modifier
                .size(96.dp)
                .scale(outerScale)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            buttonColor.copy(alpha = if (isRecording) 0.34f else 0.20f),
                            Color.Transparent
                        )
                    )
                )
        )

        // Crisp machined bezel ring
        Surface(
            onClick = onClick,
            enabled = !isBusy,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(2.dp, buttonColor.copy(alpha = 0.55f)),
            modifier = Modifier
                .size(84.dp)
                .scale(scale)
                .testTag("record_button")
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(7.dp)
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(buttonColor)
            ) {
                Icon(
                    imageVector = if (isRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
                    contentDescription = stringResource(
                        if (isRecording) R.string.cd_stop_recording else R.string.cd_record_button
                    ),
                    tint = if (isRecording) Color.White else InkOnAccent,
                    modifier = Modifier.size(34.dp)
                )
            }
        }
    }
}

/**
 * Horizontal preset pill for quick switching in Studio.
 */
@Composable
fun PresetChipCard(
    preset: VoicePreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) {
        preset.accentColor.copy(alpha = 0.16f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val border = if (selected) {
        BorderStroke(1.5.dp, preset.accentColor)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = bg,
        border = border,
        modifier = modifier
            .width(92.dp)
            .testTag("preset_chip_${preset.id}")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) preset.accentColor else MaterialTheme.colorScheme.surfaceContainerHigh
                    )
            ) {
                Icon(
                    imageVector = preset.icon,
                    contentDescription = stringResource(R.string.cd_preset_icon),
                    tint = if (selected) InkOnAccent else preset.accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = preset.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Studio precision slider with mono value badge.
 */
@Composable
fun DspParameterSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    heightSpacer: Dp = 6.dp
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium,
                    color = accentColor,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(heightSpacer))
    }
}

/**
 * Subtle studio LED status dot pill.
 */
@Composable
fun StatusPill(
    label: String,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = label.uppercase(Locale.US),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
