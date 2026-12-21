package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.AudioBuffer
import com.example.audio.AudioPlayerEngine
import com.example.audio.AudioRecorderEngine
import com.example.audio.PlaybackState
import com.example.audio.PresetCategory
import com.example.audio.RecorderTelemetry
import com.example.audio.VoiceDspEngine
import com.example.audio.VoiceEffectParams
import com.example.audio.VoicePreset
import com.example.audio.VoicePresets
import com.example.audio.WavCodec
import com.example.data.AppDatabase
import com.example.data.VoiceClipEntity
import com.example.data.VoiceClipRepository
import com.example.live.LiveSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class VoxDestination {
    STUDIO,
    LIVE,
    EFFECTS,
    LIBRARY
}

enum class PreviewTrack {
    MORPHED,
    ORIGINAL
}

data class VoxUiState(
    val destination: VoxDestination = VoxDestination.STUDIO,
    val selectedPreset: VoicePreset = VoicePresets.findById("robot"),
    val currentParams: VoiceEffectParams = VoicePresets.findById("robot").params,
    val selectedCategory: PresetCategory = PresetCategory.ALL,
    val isCustomized: Boolean = false,
    val isImporting: Boolean = false,
    val isProcessing: Boolean = false,
    val sourceName: String? = null,
    val hasTake: Boolean = false,
    val takeDurationMs: Long = 0L,
    val originalDurationMs: Long = 0L,
    val originalPeaks: List<Float> = emptyList(),
    val morphedPeaks: List<Float> = emptyList(),
    val previewTrack: PreviewTrack = PreviewTrack.MORPHED,
    val searchQuery: String = "",
    val libraryFilterPresetId: String? = null,
    val showSaveDialog: Boolean = false,
    val renameTarget: VoiceClipEntity? = null,
    val deleteTarget: VoiceClipEntity? = null
)

sealed class VoxEvent {
    data class Snackbar(val message: String) : VoxEvent()
    data class ShareIntent(val intent: Intent) : VoxEvent()
    data class LaunchExport(val suggestedName: String, val clip: VoiceClipEntity?) : VoxEvent()
}

class VoxModViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val repository = VoiceClipRepository(
        context = context,
        dao = AppDatabase.getInstance(context).voiceClipDao()
    )
    private val recorder = AudioRecorderEngine()
    private val player = AudioPlayerEngine()

    private val _uiState = MutableStateFlow(VoxUiState())
    val uiState: StateFlow<VoxUiState> = _uiState.asStateFlow()

    val recorderTelemetry: StateFlow<RecorderTelemetry> = recorder.telemetry
    val playbackState: StateFlow<PlaybackState> = player.state

    val allClips: StateFlow<List<VoiceClipEntity>> = repository.allClips
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val filteredClips: StateFlow<List<VoiceClipEntity>> = combine(
        repository.allClips,
        _uiState
    ) { clips, state ->
        val query = state.searchQuery.trim().lowercase()
        clips.filter { clip ->
            val matchesPreset = state.libraryFilterPresetId == null ||
                clip.presetId == state.libraryFilterPresetId
            val matchesQuery = query.isEmpty() ||
                clip.title.lowercase().contains(query) ||
                clip.presetName.lowercase().contains(query)
            matchesPreset && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _events = MutableSharedFlow<VoxEvent>(extraBufferCapacity = 8)
    val events = _events.asSharedFlow()

    private var originalBuffer: AudioBuffer? = null
    private var morphedBuffer: AudioBuffer? = null
    private var recordJob: Job? = null
    private var processJob: Job? = null
    private var pendingExportClip: VoiceClipEntity? = null

    companion object {
        const val STUDIO_PLAYBACK_TAG = "studio_take"
        fun clipTag(id: Long): String = "clip_$id"
    }

    fun navigateTo(destination: VoxDestination) {
        _uiState.update { it.copy(destination = destination) }
    }

    fun selectCategory(category: PresetCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun selectPreset(preset: VoicePreset, autoAudition: Boolean = false) {
        val currentState = _uiState.value
        _uiState.update {
            it.copy(
                selectedPreset = preset,
                currentParams = preset.params,
                isCustomized = false,
                previewTrack = PreviewTrack.MORPHED
            )
        }
        LiveSessionManager.selectPreset(preset, preset.params)
        if (originalBuffer != null) {
            reprocessCurrentTake(playAfter = autoAudition || (player.state.value.isPlaying && player.state.value.activeTag == STUDIO_PLAYBACK_TAG))
        } else if (currentState.destination == VoxDestination.EFFECTS && autoAudition) {
            emitMessage(context.getString(R.string.effects_no_clip_hint))
        }
    }

    fun updateParams(newParams: VoiceEffectParams) {
        val preset = _uiState.value.selectedPreset
        val isCustom = newParams != preset.params
        _uiState.update {
            it.copy(
                currentParams = newParams,
                isCustomized = isCustom,
                previewTrack = PreviewTrack.MORPHED
            )
        }
        LiveSessionManager.syncParams(newParams)
        if (originalBuffer != null) {
            reprocessDebounced()
        }
    }

    fun resetParamsToPreset() {
        val preset = _uiState.value.selectedPreset
        _uiState.update {
            it.copy(
                currentParams = preset.params,
                isCustomized = false
            )
        }
        LiveSessionManager.syncParams(preset.params)
        if (originalBuffer != null) {
            reprocessCurrentTake(playAfter = false)
        }
    }

    fun toggleRecording() {
        if (recorderTelemetry.value.isRecording) {
            stopRecording()
        } else {
            startRecording()
        }
    }

    private fun startRecording() {
        if (LiveSessionManager.state.value.isLiveRunning) {
            LiveSessionManager.stopLive()
        }
        player.stop()
        processJob?.cancel()
        recordJob?.cancel()
        recordJob = viewModelScope.launch {
            val captured = recorder.recordUntilStopped()
            if (captured == null) {
                emitMessage(context.getString(R.string.msg_recording_too_short))
                return@launch
            }
            originalBuffer = captured
            val origPeaks = withContext(Dispatchers.Default) {
                WavCodec.extractWaveformPeaks(captured.samples, 56).toList()
            }
            _uiState.update {
                it.copy(
                    hasTake = true,
                    sourceName = null,
                    originalDurationMs = captured.durationMs,
                    originalPeaks = origPeaks,
                    previewTrack = PreviewTrack.MORPHED
                )
            }
            reprocessCurrentTake(playAfter = true)
        }
    }

    fun stopRecording() {
        recorder.stop()
    }

    fun importAudioUri(uri: Uri, displayName: String?) {
        player.stop()
        if (recorderTelemetry.value.isRecording) recorder.stop()
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true) }
            val decoded = WavCodec.decodeUri(context, uri)
            if (decoded == null) {
                _uiState.update { it.copy(isImporting = false) }
                emitMessage(context.getString(R.string.msg_import_failed))
                return@launch
            }
            originalBuffer = decoded
            val origPeaks = withContext(Dispatchers.Default) {
                WavCodec.extractWaveformPeaks(decoded.samples, 56).toList()
            }
            _uiState.update {
                it.copy(
                    isImporting = false,
                    hasTake = true,
                    sourceName = displayName?.substringBeforeLast('.')?.take(32),
                    originalDurationMs = decoded.durationMs,
                    originalPeaks = origPeaks,
                    previewTrack = PreviewTrack.MORPHED,
                    destination = VoxDestination.STUDIO
                )
            }
            reprocessCurrentTake(playAfter = true)
        }
    }

    fun discardTake() {
        player.stop()
        processJob?.cancel()
        originalBuffer = null
        morphedBuffer = null
        _uiState.update {
            it.copy(
                hasTake = false,
                sourceName = null,
                takeDurationMs = 0L,
                originalDurationMs = 0L,
                originalPeaks = emptyList(),
                morphedPeaks = emptyList(),
                isProcessing = false
            )
        }
    }

    private fun reprocessDebounced() {
        processJob?.cancel()
        processJob = viewModelScope.launch {
            delay(110L)
            processTakeInternal(playAfter = false)
        }
    }

    private fun reprocessCurrentTake(playAfter: Boolean) {
        processJob?.cancel()
        processJob = viewModelScope.launch {
            processTakeInternal(playAfter = playAfter)
        }
    }

    private suspend fun processTakeInternal(playAfter: Boolean) {
        val src = originalBuffer ?: return
        val params = _uiState.value.currentParams
        _uiState.update { it.copy(isProcessing = true) }
        val (processed, peaks) = withContext(Dispatchers.Default) {
            val out = VoiceDspEngine.process(src, params)
            val p = WavCodec.extractWaveformPeaks(out.samples, 56).toList()
            out to p
        }
        morphedBuffer = processed
        _uiState.update {
            it.copy(
                isProcessing = false,
                takeDurationMs = processed.durationMs,
                morphedPeaks = peaks
            )
        }
        if (playAfter) {
            val track = if (_uiState.value.previewTrack == PreviewTrack.ORIGINAL) src else processed
            player.play(track, STUDIO_PLAYBACK_TAG)
        }
    }

    fun setPreviewTrack(track: PreviewTrack) {
        val prev = _uiState.value.previewTrack
        if (prev == track) return
        val wasPlayingStudio = player.state.value.isPlaying && player.state.value.activeTag == STUDIO_PLAYBACK_TAG
        _uiState.update { it.copy(previewTrack = track) }
        if (wasPlayingStudio) {
            val buf = if (track == PreviewTrack.ORIGINAL) originalBuffer else morphedBuffer
            if (buf != null) {
                player.play(buf, STUDIO_PLAYBACK_TAG)
            }
        }
    }

    fun toggleStudioPlayback() {
        val pState = player.state.value
        if (pState.isPlaying && pState.activeTag == STUDIO_PLAYBACK_TAG) {
            player.stop()
            return
        }
        val buf = if (_uiState.value.previewTrack == PreviewTrack.ORIGINAL) {
            originalBuffer
        } else {
            morphedBuffer ?: originalBuffer
        }
        if (buf == null) {
            emitMessage(context.getString(R.string.effects_no_clip_hint))
            return
        }
        player.play(buf, STUDIO_PLAYBACK_TAG)
    }

    fun auditionMorphedTake() {
        val pState = player.state.value
        if (pState.isPlaying && pState.activeTag == STUDIO_PLAYBACK_TAG) {
            player.stop()
            return
        }
        if (originalBuffer == null) {
            emitMessage(context.getString(R.string.effects_no_clip_hint))
            return
        }
        _uiState.update { it.copy(previewTrack = PreviewTrack.MORPHED) }
        val buf = morphedBuffer
        if (buf != null && !_uiState.value.isProcessing) {
            player.play(buf, STUDIO_PLAYBACK_TAG)
        } else {
            reprocessCurrentTake(playAfter = true)
        }
    }

    fun seekStudio(progress: Float) {
        val buf = if (_uiState.value.previewTrack == PreviewTrack.ORIGINAL) originalBuffer else morphedBuffer
        if (buf != null) {
            player.seekTo(buf, STUDIO_PLAYBACK_TAG, progress)
        }
    }

    fun toggleLoop() {
        player.setLoop(!player.state.value.loop)
    }

    fun openSaveDialog() {
        if (originalBuffer == null || morphedBuffer == null) return
        _uiState.update { it.copy(showSaveDialog = true) }
    }

    fun dismissSaveDialog() {
        _uiState.update { it.copy(showSaveDialog = false) }
    }

    fun saveCurrentTake(title: String) {
        val orig = originalBuffer ?: return
        val morph = morphedBuffer ?: return
        val state = _uiState.value
        _uiState.update { it.copy(showSaveDialog = false) }
        viewModelScope.launch {
            val saved = repository.saveClip(
                title = title,
                preset = state.selectedPreset,
                params = state.currentParams,
                originalBuffer = orig,
                processedBuffer = morph
            )
            emitMessage(context.getString(R.string.msg_clip_saved, saved.title))
        }
    }

    fun shareCurrentTake() {
        val morph = morphedBuffer ?: return
        val name = _uiState.value.sourceName ?: "${_uiState.value.selectedPreset.name}_voice"
        viewModelScope.launch {
            val intent = repository.createShareIntentForBuffer(
                buffer = morph,
                fileName = name,
                chooserTitle = context.getString(R.string.share_chooser_title)
            )
            if (intent != null) {
                _events.emit(VoxEvent.ShareIntent(intent))
            } else {
                emitMessage(context.getString(R.string.msg_share_failed))
            }
        }
    }

    fun requestExportCurrentTake() {
        val state = _uiState.value
        if (morphedBuffer == null) return
        pendingExportClip = null
        val base = state.sourceName ?: "voxmod_${state.selectedPreset.id}"
        _events.tryEmit(
            VoxEvent.LaunchExport(
                suggestedName = "${repository.sanitizeFileName(base)}.wav",
                clip = null
            )
        )
    }

    fun requestExportClip(clip: VoiceClipEntity) {
        pendingExportClip = clip
        _events.tryEmit(
            VoxEvent.LaunchExport(
                suggestedName = "${repository.sanitizeFileName(clip.title)}.wav",
                clip = clip
            )
        )
    }

    fun completeExport(uri: Uri) {
        val clip = pendingExportClip
        pendingExportClip = null
        viewModelScope.launch {
            val ok = if (clip != null) {
                repository.exportFileToUri(clip.filePath, uri)
            } else {
                val buf = morphedBuffer ?: return@launch
                repository.exportToUri(buf, uri)
            }
            emitMessage(
                context.getString(
                    if (ok) R.string.msg_clip_exported else R.string.msg_export_failed
                )
            )
        }
    }

    // Library actions
    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setLibraryFilterPreset(presetId: String?) {
        _uiState.update { it.copy(libraryFilterPresetId = presetId) }
    }

    fun togglePlayClip(clip: VoiceClipEntity) {
        val tag = clipTag(clip.id)
        val pState = player.state.value
        if (pState.isPlaying && pState.activeTag == tag) {
            player.stop()
            return
        }
        viewModelScope.launch {
            val buf = repository.loadAudio(clip.filePath)
            if (buf == null) {
                emitMessage(context.getString(R.string.msg_import_failed))
                return@launch
            }
            player.play(buf, tag)
        }
    }

    fun seekClip(clip: VoiceClipEntity, progress: Float) {
        val tag = clipTag(clip.id)
        viewModelScope.launch {
            val buf = repository.loadAudio(clip.filePath) ?: return@launch
            player.seekTo(buf, tag, progress)
        }
    }

    fun remixClipInStudio(clip: VoiceClipEntity) {
        player.stop()
        viewModelScope.launch {
            val orig = repository.loadAudio(clip.originalFilePath)
                ?: repository.loadAudio(clip.filePath)
            if (orig == null) {
                emitMessage(context.getString(R.string.msg_import_failed))
                return@launch
            }
            val preset = VoicePresets.findById(clip.presetId)
            val params = VoiceEffectParams.fromJsonString(clip.paramsJson)
            val origPeaks = withContext(Dispatchers.Default) {
                WavCodec.extractWaveformPeaks(orig.samples, 56).toList()
            }
            originalBuffer = orig
            _uiState.update {
                it.copy(
                    destination = VoxDestination.STUDIO,
                    selectedPreset = preset,
                    currentParams = params,
                    isCustomized = params != preset.params,
                    hasTake = true,
                    sourceName = clip.title,
                    originalDurationMs = orig.durationMs,
                    originalPeaks = origPeaks,
                    previewTrack = PreviewTrack.MORPHED
                )
            }
            reprocessCurrentTake(playAfter = false)
            emitMessage(context.getString(R.string.msg_clip_loaded_remix, clip.title))
        }
    }

    fun shareClip(clip: VoiceClipEntity) {
        val intent = repository.createShareIntentForClip(
            clip = clip,
            chooserTitle = context.getString(R.string.share_chooser_title)
        )
        if (intent != null) {
            _events.tryEmit(VoxEvent.ShareIntent(intent))
        } else {
            emitMessage(context.getString(R.string.msg_share_failed))
        }
    }

    fun openRenameDialog(clip: VoiceClipEntity) {
        _uiState.update { it.copy(renameTarget = clip) }
    }

    fun dismissRenameDialog() {
        _uiState.update { it.copy(renameTarget = null) }
    }

    fun confirmRename(newTitle: String) {
        val target = _uiState.value.renameTarget ?: return
        _uiState.update { it.copy(renameTarget = null) }
        viewModelScope.launch {
            repository.renameClip(target.id, newTitle)
        }
    }

    fun openDeleteDialog(clip: VoiceClipEntity) {
        _uiState.update { it.copy(deleteTarget = clip) }
    }

    fun dismissDeleteDialog() {
        _uiState.update { it.copy(deleteTarget = null) }
    }

    fun confirmDelete() {
        val target = _uiState.value.deleteTarget ?: return
        _uiState.update { it.copy(deleteTarget = null) }
        if (player.state.value.activeTag == clipTag(target.id)) {
            player.stop()
        }
        viewModelScope.launch {
            repository.deleteClip(target)
            emitMessage(context.getString(R.string.msg_clip_deleted))
        }
    }

    private fun emitMessage(message: String) {
        _events.tryEmit(VoxEvent.Snackbar(message))
    }

    override fun onCleared() {
        super.onCleared()
        recorder.release()
        player.release()
    }
}
