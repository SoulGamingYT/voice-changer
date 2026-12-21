package com.example.live

import com.example.audio.VoiceEffectParams
import com.example.audio.VoicePreset
import com.example.audio.VoicePresets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LiveSessionState(
    val isLiveRunning: Boolean = false,
    val isOverlayShowing: Boolean = false,
    val mode: LiveMode = LiveMode.IN_GAME,
    val activePreset: VoicePreset = VoicePresets.findById("female_natural"),
    val params: VoiceEffectParams = VoicePresets.findById("female_natural").params,
    val noiseGateEnabled: Boolean = true,
    val echoGuardEnabled: Boolean = true,
    val micLevel: Float = 0f,
    val latencyMs: Int = 0,
    val lastError: Boolean = false
)

/**
 * Shared process-wide session manager connecting the Compose UI and VoiceOverlayService
 * so preset changes and live mic toggles stay synchronized across app and overlay.
 */
object LiveSessionManager {
    private val _state = MutableStateFlow(LiveSessionState())
    val state: StateFlow<LiveSessionState> = _state.asStateFlow()

    val quickOverlayPresets: List<VoicePreset> = listOf(
        VoicePresets.findById("female_natural"),
        VoicePresets.findById("female_soft"),
        VoicePresets.findById("robot"),
        VoicePresets.findById("deep_bass"),
        VoicePresets.findById("alien"),
        VoicePresets.findById("monster"),
        VoicePresets.Normal
    )

    private var onLiveToggleRequest: ((Boolean) -> Unit)? = null

    private val liveEngine = LiveVoiceEngine(
        onTelemetry = { level, latency ->
            _state.update { it.copy(micLevel = level, latencyMs = latency) }
        },
        onError = {
            _state.update { it.copy(isLiveRunning = false, micLevel = 0f, lastError = true) }
        }
    )

    fun setMode(mode: LiveMode) {
        val wasRunning = _state.value.isLiveRunning
        val nextEchoGuard = if (mode == LiveMode.CALL_ASSIST) true else _state.value.echoGuardEnabled
        _state.update { it.copy(mode = mode, echoGuardEnabled = nextEchoGuard, lastError = false) }
        liveEngine.updateSettings(_state.value.params, _state.value.noiseGateEnabled, nextEchoGuard)
        if (wasRunning) {
            liveEngine.stop()
            val ok = liveEngine.start(mode)
            _state.update { it.copy(isLiveRunning = ok, lastError = !ok) }
        }
    }

    fun selectPreset(preset: VoicePreset, params: VoiceEffectParams = preset.params) {
        _state.update { it.copy(activePreset = preset, params = params) }
        liveEngine.updateSettings(params, _state.value.noiseGateEnabled, _state.value.echoGuardEnabled)
    }

    fun syncParams(params: VoiceEffectParams) {
        _state.update { it.copy(params = params) }
        liveEngine.updateSettings(params, _state.value.noiseGateEnabled, _state.value.echoGuardEnabled)
    }

    fun setNoiseGate(enabled: Boolean) {
        _state.update { it.copy(noiseGateEnabled = enabled) }
        liveEngine.updateSettings(_state.value.params, enabled, _state.value.echoGuardEnabled)
    }

    fun setEchoGuard(enabled: Boolean) {
        _state.update { it.copy(echoGuardEnabled = enabled) }
        liveEngine.updateSettings(_state.value.params, _state.value.noiseGateEnabled, enabled)
    }

    fun startLive(): Boolean {
        val cur = _state.value
        liveEngine.updateSettings(cur.params, cur.noiseGateEnabled, cur.echoGuardEnabled)
        val ok = liveEngine.start(cur.mode)
        _state.update { it.copy(isLiveRunning = ok, lastError = !ok) }
        return ok
    }

    fun stopLive() {
        liveEngine.stop()
        _state.update { it.copy(isLiveRunning = false, micLevel = 0f, latencyMs = 0) }
    }

    fun toggleLive(): Boolean {
        return if (_state.value.isLiveRunning) {
            stopLive()
            false
        } else {
            startLive()
        }
    }

    fun setOverlayShowing(showing: Boolean) {
        _state.update { it.copy(isOverlayShowing = showing) }
    }

    fun clearError() {
        _state.update { it.copy(lastError = false) }
    }

    fun cycleQuickPreset() {
        val currentId = _state.value.activePreset.id
        val idx = quickOverlayPresets.indexOfFirst { it.id == currentId }
        val next = quickOverlayPresets[(idx + 1) % quickOverlayPresets.size]
        selectPreset(next)
    }
}
