package com.example.audio

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Church
import androidx.compose.material.icons.rounded.Face3
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pets
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.SpatialAudioOff
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import org.json.JSONObject

enum class ToneFilterMode(val label: String) {
    NONE("Flat"),
    RADIO("Radio"),
    TELEPHONE("Phone"),
    DEEP_WARM("Warm Bass"),
    BRIGHT("Bright")
}

data class VoiceEffectParams(
    val pitchSemitones: Float = 0f,     // -12f .. +12f
    val speedFactor: Float = 1.0f,      // 0.5f .. 2.0f
    val echoMix: Float = 0f,            // 0f .. 0.85f
    val echoDelayMs: Float = 240f,      // 60f .. 650f
    val echoFeedback: Float = 0.42f,    // 0f .. 0.78f
    val reverbMix: Float = 0f,          // 0f .. 0.90f
    val reverbRoomSize: Float = 0.65f,  // 0.2f .. 0.95f
    val robotFreqHz: Float = 0f,        // 0f .. 160f (0 = off)
    val robotMix: Float = 0f,           // 0f .. 1f
    val distortionDrive: Float = 0f,    // 0f .. 1f
    val bitcrushAmount: Float = 0f,     // 0f .. 1f
    val formantShift: Float = 0f,       // -1f (deeper) .. +1f (brighter/feminine)
    val toneFilter: ToneFilterMode = ToneFilterMode.NONE,
    val reverse: Boolean = false
) {
    fun toJsonString(): String {
        val obj = JSONObject()
        obj.put("pitch", pitchSemitones.toDouble())
        obj.put("speed", speedFactor.toDouble())
        obj.put("echoMix", echoMix.toDouble())
        obj.put("echoDelayMs", echoDelayMs.toDouble())
        obj.put("echoFeedback", echoFeedback.toDouble())
        obj.put("reverbMix", reverbMix.toDouble())
        obj.put("reverbRoom", reverbRoomSize.toDouble())
        obj.put("robotHz", robotFreqHz.toDouble())
        obj.put("robotMix", robotMix.toDouble())
        obj.put("drive", distortionDrive.toDouble())
        obj.put("bitcrush", bitcrushAmount.toDouble())
        obj.put("formant", formantShift.toDouble())
        obj.put("tone", toneFilter.name)
        obj.put("reverse", reverse)
        return obj.toString()
    }

    val isNeutral: Boolean
        get() = pitchSemitones == 0f &&
            speedFactor == 1.0f &&
            echoMix == 0f &&
            reverbMix == 0f &&
            robotMix == 0f &&
            distortionDrive == 0f &&
            bitcrushAmount == 0f &&
            formantShift == 0f &&
            toneFilter == ToneFilterMode.NONE &&
            !reverse

    companion object {
        fun fromJsonString(json: String): VoiceEffectParams {
            return runCatching {
                val obj = JSONObject(json)
                val toneName = obj.optString("tone", ToneFilterMode.NONE.name)
                val tone = ToneFilterMode.entries.firstOrNull { it.name == toneName } ?: ToneFilterMode.NONE
                VoiceEffectParams(
                    pitchSemitones = obj.optDouble("pitch", 0.0).toFloat(),
                    speedFactor = obj.optDouble("speed", 1.0).toFloat(),
                    echoMix = obj.optDouble("echoMix", 0.0).toFloat(),
                    echoDelayMs = obj.optDouble("echoDelayMs", 240.0).toFloat(),
                    echoFeedback = obj.optDouble("echoFeedback", 0.42).toFloat(),
                    reverbMix = obj.optDouble("reverbMix", 0.0).toFloat(),
                    reverbRoomSize = obj.optDouble("reverbRoom", 0.65).toFloat(),
                    robotFreqHz = obj.optDouble("robotHz", 0.0).toFloat(),
                    robotMix = obj.optDouble("robotMix", 0.0).toFloat(),
                    distortionDrive = obj.optDouble("drive", 0.0).toFloat(),
                    bitcrushAmount = obj.optDouble("bitcrush", 0.0).toFloat(),
                    formantShift = obj.optDouble("formant", 0.0).toFloat(),
                    toneFilter = tone,
                    reverse = obj.optBoolean("reverse", false)
                )
            }.getOrDefault(VoiceEffectParams())
        }
    }
}

enum class PresetCategory(val label: String) {
    ALL("All"),
    FEMALE("Female"),
    CHARACTER("Character"),
    SCI_FI("Sci-Fi"),
    SPACE("Space"),
    CREATIVE("Creative")
}

data class VoicePreset(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: PresetCategory,
    val icon: ImageVector,
    val accentHex: Long,
    val params: VoiceEffectParams
) {
    val accentColor: Color get() = Color(accentHex)
}

object VoicePresets {
    val Normal = VoicePreset(
        id = "normal",
        name = "Natural",
        subtitle = "Clean studio pass",
        category = PresetCategory.CHARACTER,
        icon = Icons.Rounded.GraphicEq,
        accentHex = 0xFF00E5C3,
        params = VoiceEffectParams()
    )

    val all: List<VoicePreset> = listOf(
        Normal,
        VoicePreset(
            id = "female_natural",
            name = "Woman",
            subtitle = "Natural warm female",
            category = PresetCategory.FEMALE,
            icon = Icons.Rounded.RecordVoiceOver,
            accentHex = 0xFFF472B6,
            params = VoiceEffectParams(
                pitchSemitones = 4.8f,
                speedFactor = 1.0f,
                formantShift = 0.68f,
                reverbMix = 0.08f,
                reverbRoomSize = 0.32f
            )
        ),
        VoicePreset(
            id = "female_soft",
            name = "Soft Girl",
            subtitle = "Airy youthful tone",
            category = PresetCategory.FEMALE,
            icon = Icons.Rounded.Face3,
            accentHex = 0xFFFB7185,
            params = VoiceEffectParams(
                pitchSemitones = 6.5f,
                speedFactor = 1.02f,
                formantShift = 0.88f,
                toneFilter = ToneFilterMode.BRIGHT,
                reverbMix = 0.14f,
                reverbRoomSize = 0.38f
            )
        ),
        VoicePreset(
            id = "female_soprano",
            name = "Soprano",
            subtitle = "Bright singing shimmer",
            category = PresetCategory.FEMALE,
            icon = Icons.Rounded.MusicNote,
            accentHex = 0xFFC084FC,
            params = VoiceEffectParams(
                pitchSemitones = 7.4f,
                speedFactor = 1.0f,
                formantShift = 0.78f,
                toneFilter = ToneFilterMode.BRIGHT,
                reverbMix = 0.30f,
                reverbRoomSize = 0.62f,
                echoMix = 0.10f,
                echoDelayMs = 180f,
                echoFeedback = 0.28f
            )
        ),
        VoicePreset(
            id = "female_alto",
            name = "Alto Host",
            subtitle = "Warm smooth female",
            category = PresetCategory.FEMALE,
            icon = Icons.Rounded.Mic,
            accentHex = 0xFFFB923C,
            params = VoiceEffectParams(
                pitchSemitones = 3.2f,
                speedFactor = 0.99f,
                formantShift = 0.48f,
                distortionDrive = 0.06f,
                reverbMix = 0.10f,
                reverbRoomSize = 0.30f
            )
        ),
        VoicePreset(
            id = "robot",
            name = "Robot",
            subtitle = "Metallic vocoder mod",
            category = PresetCategory.SCI_FI,
            icon = Icons.Rounded.SmartToy,
            accentHex = 0xFF38BDF8,
            params = VoiceEffectParams(
                pitchSemitones = -1.5f,
                speedFactor = 1.0f,
                robotFreqHz = 62f,
                robotMix = 0.78f,
                bitcrushAmount = 0.35f,
                distortionDrive = 0.18f,
                echoMix = 0.16f,
                echoDelayMs = 85f,
                echoFeedback = 0.35f
            )
        ),
        VoicePreset(
            id = "chipmunk",
            name = "Chipmunk",
            subtitle = "High playful pitch",
            category = PresetCategory.CHARACTER,
            icon = Icons.Rounded.Pets,
            accentHex = 0xFFFFB020,
            params = VoiceEffectParams(
                pitchSemitones = 8.5f,
                speedFactor = 1.18f,
                toneFilter = ToneFilterMode.BRIGHT
            )
        ),
        VoicePreset(
            id = "deep_bass",
            name = "Deep Bass",
            subtitle = "Trailer narrator tone",
            category = PresetCategory.CHARACTER,
            icon = Icons.Rounded.Hearing,
            accentHex = 0xFFFB7185,
            params = VoiceEffectParams(
                pitchSemitones = -6.5f,
                speedFactor = 0.94f,
                reverbMix = 0.18f,
                reverbRoomSize = 0.55f,
                toneFilter = ToneFilterMode.DEEP_WARM,
                distortionDrive = 0.12f
            )
        ),
        VoicePreset(
            id = "alien",
            name = "Alien",
            subtitle = "Warped cosmic shift",
            category = PresetCategory.SCI_FI,
            icon = Icons.Rounded.Psychology,
            accentHex = 0xFFA78BFA,
            params = VoiceEffectParams(
                pitchSemitones = 3.5f,
                speedFactor = 0.92f,
                robotFreqHz = 28f,
                robotMix = 0.68f,
                echoMix = 0.36f,
                echoDelayMs = 190f,
                echoFeedback = 0.55f,
                reverbMix = 0.42f,
                reverbRoomSize = 0.78f
            )
        ),
        VoicePreset(
            id = "cave",
            name = "Cave Echo",
            subtitle = "Deep cavern repeats",
            category = PresetCategory.SPACE,
            icon = Icons.Rounded.Waves,
            accentHex = 0xFF2DD4BF,
            params = VoiceEffectParams(
                pitchSemitones = -1.0f,
                echoMix = 0.52f,
                echoDelayMs = 360f,
                echoFeedback = 0.58f,
                reverbMix = 0.55f,
                reverbRoomSize = 0.86f
            )
        ),
        VoicePreset(
            id = "radio",
            name = "Radio",
            subtitle = "Vintage AM broadcast",
            category = PresetCategory.CREATIVE,
            icon = Icons.Rounded.CellTower,
            accentHex = 0xFFF59E0B,
            params = VoiceEffectParams(
                toneFilter = ToneFilterMode.RADIO,
                distortionDrive = 0.42f,
                bitcrushAmount = 0.28f
            )
        ),
        VoicePreset(
            id = "monster",
            name = "Monster",
            subtitle = "Heavy growl overdrive",
            category = PresetCategory.CHARACTER,
            icon = Icons.Rounded.SpatialAudioOff,
            accentHex = 0xFFFF4D5E,
            params = VoiceEffectParams(
                pitchSemitones = -9.5f,
                speedFactor = 0.86f,
                distortionDrive = 0.58f,
                reverbMix = 0.34f,
                reverbRoomSize = 0.72f,
                robotFreqHz = 18f,
                robotMix = 0.24f,
                toneFilter = ToneFilterMode.DEEP_WARM
            )
        ),
        VoicePreset(
            id = "helium",
            name = "Helium",
            subtitle = "Tiny airy squeak",
            category = PresetCategory.CHARACTER,
            icon = Icons.Rounded.AutoAwesome,
            accentHex = 0xFF34D399,
            params = VoiceEffectParams(
                pitchSemitones = 11.5f,
                speedFactor = 1.06f,
                toneFilter = ToneFilterMode.BRIGHT
            )
        ),
        VoicePreset(
            id = "cathedral",
            name = "Cathedral",
            subtitle = "Vast soaring hall",
            category = PresetCategory.SPACE,
            icon = Icons.Rounded.Church,
            accentHex = 0xFF60A5FA,
            params = VoiceEffectParams(
                reverbMix = 0.74f,
                reverbRoomSize = 0.92f,
                echoMix = 0.28f,
                echoDelayMs = 280f,
                echoFeedback = 0.45f
            )
        ),
        VoicePreset(
            id = "cyber",
            name = "8-Bit",
            subtitle = "Retro arcade crush",
            category = PresetCategory.SCI_FI,
            icon = Icons.Rounded.Memory,
            accentHex = 0xFFE879F9,
            params = VoiceEffectParams(
                bitcrushAmount = 0.72f,
                robotFreqHz = 95f,
                robotMix = 0.28f,
                toneFilter = ToneFilterMode.TELEPHONE,
                distortionDrive = 0.25f
            )
        ),
        VoicePreset(
            id = "reverse",
            name = "Reverse",
            subtitle = "Backwards tape spin",
            category = PresetCategory.CREATIVE,
            icon = Icons.Rounded.Replay,
            accentHex = 0xFFFB923C,
            params = VoiceEffectParams(
                reverse = true,
                reverbMix = 0.22f,
                reverbRoomSize = 0.55f
            )
        )
    )

    fun findById(id: String): VoicePreset = all.firstOrNull { it.id == id } ?: Normal
}
