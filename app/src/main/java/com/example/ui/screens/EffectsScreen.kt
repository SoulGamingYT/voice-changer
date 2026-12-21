package com.example.ui.screens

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
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.audio.PlaybackState
import com.example.audio.PresetCategory
import com.example.audio.ToneFilterMode
import com.example.audio.VoiceEffectParams
import com.example.audio.VoicePreset
import com.example.audio.VoicePresets
import com.example.ui.VoxModViewModel
import com.example.ui.VoxUiState
import com.example.ui.components.DspParameterSlider
import com.example.ui.theme.InkOnAccent
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun EffectsScreen(
    uiState: VoxUiState,
    playback: PlaybackState,
    onSelectCategory: (PresetCategory) -> Unit,
    onSelectPreset: (VoicePreset) -> Unit,
    onUpdateParams: (VoiceEffectParams) -> Unit,
    onResetParams: () -> Unit,
    onAuditionClick: () -> Unit,
    onGoToStudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activePreset = uiState.selectedPreset
    val accent = activePreset.accentColor
    val params = uiState.currentParams
    val isAuditioning = playback.isPlaying && playback.activeTag == VoxModViewModel.STUDIO_PLAYBACK_TAG

    val visiblePresets = remember(uiState.selectedCategory) {
        if (uiState.selectedCategory == PresetCategory.ALL) {
            VoicePresets.all
        } else {
            VoicePresets.all.filter { it.category == uiState.selectedCategory }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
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
                            text = stringResource(R.string.effects_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.effects_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = if (uiState.hasTake) onAuditionClick else onGoToStudio,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = InkOnAccent
                        ),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("audition_effect_button")
                    ) {
                        Icon(
                            imageVector = if (isAuditioning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (isAuditioning) R.string.effects_stop else R.string.effects_audition
                            ),
                            maxLines = 1
                        )
                    }
                }
            }

            // Category filter chips
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(PresetCategory.entries) { category ->
                        val selected = uiState.selectedCategory == category
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectCategory(category) },
                            label = {
                                Text(
                                    text = category.label,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accent.copy(alpha = 0.2f),
                                selectedLabelColor = accent,
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = MaterialTheme.colorScheme.outline,
                                selectedBorderColor = accent
                            ),
                            modifier = Modifier.testTag("category_chip_${category.name}")
                        )
                    }
                }
            }

            // Two-column Preset Grid
            val rows = visiblePresets.chunked(2)
            items(rows) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for (preset in pair) {
                        PresetGridCard(
                            preset = preset,
                            selected = preset.id == activePreset.id,
                            onClick = { onSelectPreset(preset) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }

            // DSP Fine-Tune Console Card
            item {
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.effects_fine_tune),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = onResetParams,
                                enabled = uiState.isCustomized,
                                modifier = Modifier.testTag("reset_params_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.RestartAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.effects_reset))
                            }
                        }

                        if (!uiState.hasTake) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.effects_no_clip_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        DspParameterSlider(
                            label = stringResource(R.string.param_pitch),
                            valueText = String.format(Locale.US, "%+.1f st", params.pitchSemitones),
                            value = params.pitchSemitones,
                            valueRange = -12f..12f,
                            accentColor = accent,
                            onValueChange = { onUpdateParams(params.copy(pitchSemitones = it)) },
                            modifier = Modifier.testTag("slider_pitch")
                        )

                        DspParameterSlider(
                            label = stringResource(R.string.param_formant),
                            valueText = when {
                                params.formantShift > 0.05f -> "+${(params.formantShift * 100).roundToInt()}% Bright"
                                params.formantShift < -0.05f -> "${(params.formantShift * 100).roundToInt()}% Deep"
                                else -> "Neutral"
                            },
                            value = params.formantShift,
                            valueRange = -1f..1f,
                            accentColor = accent,
                            onValueChange = { onUpdateParams(params.copy(formantShift = it)) },
                            modifier = Modifier.testTag("slider_formant")
                        )

                        DspParameterSlider(
                            label = stringResource(R.string.param_speed),
                            valueText = String.format(Locale.US, "%.2f×", params.speedFactor),
                            value = params.speedFactor,
                            valueRange = 0.5f..2.0f,
                            accentColor = accent,
                            onValueChange = { onUpdateParams(params.copy(speedFactor = it)) },
                            modifier = Modifier.testTag("slider_speed")
                        )

                        DspParameterSlider(
                            label = stringResource(R.string.param_echo),
                            valueText = "${(params.echoMix * 100).roundToInt()}%",
                            value = params.echoMix,
                            valueRange = 0f..0.85f,
                            accentColor = accent,
                            onValueChange = { onUpdateParams(params.copy(echoMix = it)) },
                            modifier = Modifier.testTag("slider_echo")
                        )

                        if (params.echoMix > 0.02f) {
                            DspParameterSlider(
                                label = stringResource(R.string.param_echo_delay),
                                valueText = "${params.echoDelayMs.roundToInt()} ms",
                                value = params.echoDelayMs,
                                valueRange = 60f..650f,
                                accentColor = accent,
                                onValueChange = { onUpdateParams(params.copy(echoDelayMs = it)) }
                            )
                        }

                        DspParameterSlider(
                            label = stringResource(R.string.param_reverb),
                            valueText = "${(params.reverbMix * 100).roundToInt()}%",
                            value = params.reverbMix,
                            valueRange = 0f..0.90f,
                            accentColor = accent,
                            onValueChange = { onUpdateParams(params.copy(reverbMix = it)) },
                            modifier = Modifier.testTag("slider_reverb")
                        )

                        DspParameterSlider(
                            label = stringResource(R.string.param_robot),
                            valueText = if (params.robotMix < 0.02f) "OFF" else "${params.robotFreqHz.roundToInt()} Hz",
                            value = params.robotMix,
                            valueRange = 0f..1f,
                            accentColor = accent,
                            onValueChange = { mix ->
                                val hz = if (params.robotFreqHz < 5f && mix > 0.02f) 58f else params.robotFreqHz
                                onUpdateParams(params.copy(robotMix = mix, robotFreqHz = hz))
                            },
                            modifier = Modifier.testTag("slider_robot")
                        )

                        DspParameterSlider(
                            label = stringResource(R.string.param_distortion),
                            valueText = "${(params.distortionDrive * 100).roundToInt()}%",
                            value = params.distortionDrive,
                            valueRange = 0f..1f,
                            accentColor = accent,
                            onValueChange = { onUpdateParams(params.copy(distortionDrive = it)) }
                        )

                        DspParameterSlider(
                            label = stringResource(R.string.param_bitcrush),
                            valueText = "${(params.bitcrushAmount * 100).roundToInt()}%",
                            value = params.bitcrushAmount,
                            valueRange = 0f..1f,
                            accentColor = accent,
                            onValueChange = { onUpdateParams(params.copy(bitcrushAmount = it)) }
                        )

                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.param_tone),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(8.dp))

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(ToneFilterMode.entries) { mode ->
                                val selected = params.toneFilter == mode
                                FilterChip(
                                    selected = selected,
                                    onClick = { onUpdateParams(params.copy(toneFilter = mode)) },
                                    label = { Text(mode.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = accent.copy(alpha = 0.2f),
                                        selectedLabelColor = accent,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        borderColor = MaterialTheme.colorScheme.outline,
                                        selectedBorderColor = accent
                                    )
                                )
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.param_reverse),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Switch(
                                checked = params.reverse,
                                onCheckedChange = { onUpdateParams(params.copy(reverse = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = InkOnAccent,
                                    checkedTrackColor = accent
                                ),
                                modifier = Modifier.testTag("switch_reverse")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetGridCard(
    preset: VoicePreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) {
        preset.accentColor.copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val border = if (selected) {
        BorderStroke(1.5.dp, preset.accentColor)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = bg,
        border = border,
        modifier = modifier.testTag("effect_card_${preset.id}")
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(
                        if (selected) preset.accentColor else preset.accentColor.copy(alpha = 0.14f)
                    )
            ) {
                Icon(
                    imageVector = preset.icon,
                    contentDescription = stringResource(R.string.cd_preset_icon),
                    tint = if (selected) InkOnAccent else preset.accentColor,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preset.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = preset.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
