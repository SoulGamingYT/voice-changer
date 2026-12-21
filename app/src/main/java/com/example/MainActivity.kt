package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.live.LiveSessionManager
import com.example.live.VoiceOverlayService
import com.example.ui.VoxDestination
import com.example.ui.VoxEvent
import com.example.ui.VoxModViewModel
import com.example.ui.screens.EffectsScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LiveScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.InkOnAccent
import com.example.ui.theme.SignalCoral
import com.example.ui.theme.VoxModTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            VoxModTheme {
                VoxModApp()
            }
        }
    }
}

private data class NavItem(
    val destination: VoxDestination,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val navItems = listOf(
    NavItem(
        destination = VoxDestination.STUDIO,
        labelRes = R.string.nav_studio,
        selectedIcon = Icons.Rounded.GraphicEq,
        unselectedIcon = Icons.Outlined.GraphicEq,
        testTag = "nav_studio"
    ),
    NavItem(
        destination = VoxDestination.LIVE,
        labelRes = R.string.nav_live,
        selectedIcon = Icons.Rounded.Podcasts,
        unselectedIcon = Icons.Outlined.Podcasts,
        testTag = "nav_live"
    ),
    NavItem(
        destination = VoxDestination.EFFECTS,
        labelRes = R.string.nav_effects,
        selectedIcon = Icons.Rounded.Tune,
        unselectedIcon = Icons.Outlined.Tune,
        testTag = "nav_effects"
    ),
    NavItem(
        destination = VoxDestination.LIBRARY,
        labelRes = R.string.nav_library,
        selectedIcon = Icons.Rounded.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
        testTag = "nav_library"
    )
)

@Composable
fun VoxModApp(viewModel: VoxModViewModel = viewModel()) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val telemetry by viewModel.recorderTelemetry.collectAsStateWithLifecycle()
    val playback by viewModel.playbackState.collectAsStateWithLifecycle()
    val allClips by viewModel.allClips.collectAsStateWithLifecycle()
    val filteredClips by viewModel.filteredClips.collectAsStateWithLifecycle()
    val liveState by LiveSessionManager.state.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasOverlayPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        )
    }
    var pendingLiveStartAfterPerm by remember { mutableStateOf(false) }
    var pendingOverlayAfterPerm by remember { mutableStateOf(false) }
    var permissionRequestedOnce by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasMicPermission = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                hasOverlayPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
                    Settings.canDrawOverlays(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Proceed regardless; notification is still attached as foreground service
        if (pendingOverlayAfterPerm) {
            pendingOverlayAfterPerm = false
            VoiceOverlayService.startOverlay(context)
        } else if (pendingLiveStartAfterPerm) {
            pendingLiveStartAfterPerm = false
            VoiceOverlayService.startLiveService(context)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        permissionRequestedOnce = true
        if (granted) {
            when {
                pendingOverlayAfterPerm -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        pendingOverlayAfterPerm = false
                        VoiceOverlayService.startOverlay(context)
                    }
                }
                pendingLiveStartAfterPerm -> {
                    pendingLiveStartAfterPerm = false
                    VoiceOverlayService.startLiveService(context)
                }
                else -> viewModel.toggleRecording()
            }
        } else {
            pendingLiveStartAfterPerm = false
            pendingOverlayAfterPerm = false
        }
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        hasOverlayPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            Settings.canDrawOverlays(context)
        if (hasOverlayPermission) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                VoiceOverlayService.startOverlay(context)
                coroutineScope.launch {
                    snackbarHostState.showSnackbar(context.getString(R.string.msg_overlay_started))
                }
            } else {
                pendingOverlayAfterPerm = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    LaunchedEffect(liveState.lastError) {
        if (liveState.lastError) {
            snackbarHostState.showSnackbar(context.getString(R.string.msg_live_failed))
            LiveSessionManager.clearError()
        }
    }

    val openAudioLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val displayName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
            }.getOrNull()
            viewModel.importAudioUri(uri, displayName)
        }
    }

    val exportWavLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("audio/wav")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.completeExport(uri)
        }
    }

    val showRationale = remember(hasMicPermission, permissionRequestedOnce) {
        if (hasMicPermission) false
        else if (!permissionRequestedOnce) true
        else {
            val act = context as? Activity
            act != null && ActivityCompat.shouldShowRequestPermissionRationale(act, Manifest.permission.RECORD_AUDIO)
        }
    }

    // Back from secondary tabs returns to Studio
    if (uiState.destination != VoxDestination.STUDIO) {
        BackHandler {
            viewModel.navigateTo(VoxDestination.STUDIO)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is VoxEvent.Snackbar -> snackbarHostState.showSnackbar(event.message)
                is VoxEvent.ShareIntent -> {
                    runCatching { context.startActivity(event.intent) }
                }
                is VoxEvent.LaunchExport -> {
                    exportWavLauncher.launch(event.suggestedName)
                }
            }
        }
    }

    val onRecordClick = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        hasMicPermission = granted
        if (granted || telemetry.isRecording) {
            viewModel.toggleRecording()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val onOpenAppSettings = {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        runCatching { context.startActivity(intent) }
        Unit
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        navItems.forEach { item ->
                            val selected = uiState.destination == item.destination
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.navigateTo(item.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = {
                                    Text(
                                        text = stringResource(item.labelRes),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = uiState.selectedPreset.accentColor,
                                    selectedTextColor = uiState.selectedPreset.accentColor,
                                    indicatorColor = uiState.selectedPreset.accentColor.copy(alpha = 0.16f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        navItems.forEach { item ->
                            val selected = uiState.destination == item.destination
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.navigateTo(item.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = {
                                    Text(stringResource(item.labelRes))
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = uiState.selectedPreset.accentColor,
                                    selectedTextColor = uiState.selectedPreset.accentColor,
                                    indicatorColor = uiState.selectedPreset.accentColor.copy(alpha = 0.16f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Crossfade(
                        targetState = uiState.destination,
                        label = "screenCrossfade"
                    ) { destination ->
                        when (destination) {
                            VoxDestination.STUDIO -> {
                                StudioScreen(
                                    uiState = uiState,
                                    telemetry = telemetry,
                                    playback = playback,
                                    hasMicPermission = hasMicPermission,
                                    showPermissionRationale = showRationale,
                                    onRequestMicPermission = {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    },
                                    onOpenAppSettings = onOpenAppSettings,
                                    onRecordClick = onRecordClick,
                                    onImportClick = {
                                        openAudioLauncher.launch(arrayOf("audio/*"))
                                    },
                                    onSelectPreset = { preset ->
                                        viewModel.selectPreset(preset, autoAudition = uiState.hasTake)
                                    },
                                    onOpenTune = { viewModel.navigateTo(VoxDestination.EFFECTS) },
                                    onTogglePlay = viewModel::toggleStudioPlayback,
                                    onSeek = viewModel::seekStudio,
                                    onToggleLoop = viewModel::toggleLoop,
                                    onSetPreviewTrack = viewModel::setPreviewTrack,
                                    onSaveClick = viewModel::openSaveDialog,
                                    onShareClick = viewModel::shareCurrentTake,
                                    onExportClick = viewModel::requestExportCurrentTake,
                                    onDiscardClick = viewModel::discardTake
                                )
                            }

                            VoxDestination.LIVE -> {
                                LiveScreen(
                                    liveState = liveState,
                                    savedClips = allClips,
                                    playback = playback,
                                    hasOverlayPermission = hasOverlayPermission,
                                    onSelectMode = LiveSessionManager::setMode,
                                    onToggleLive = {
                                        if (liveState.isLiveRunning) {
                                            LiveSessionManager.stopLive()
                                            if (!liveState.isOverlayShowing) {
                                                VoiceOverlayService.stopAll(context)
                                            }
                                        } else {
                                            val granted = ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.RECORD_AUDIO
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (granted) {
                                                VoiceOverlayService.startLiveService(context)
                                            } else {
                                                pendingLiveStartAfterPerm = true
                                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        }
                                    },
                                    onToggleOverlay = {
                                        if (liveState.isOverlayShowing) {
                                            VoiceOverlayService.stopAll(context)
                                            coroutineScope.launch {
                                                snackbarHostState.showSnackbar(
                                                    context.getString(R.string.msg_overlay_stopped)
                                                )
                                            }
                                        } else {
                                            val granted = ContextCompat.checkSelfPermission(
                                                context,
                                                Manifest.permission.RECORD_AUDIO
                                            ) == PackageManager.PERMISSION_GRANTED
                                            if (!granted) {
                                                pendingOverlayAfterPerm = true
                                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                            ) {
                                                pendingOverlayAfterPerm = true
                                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            } else {
                                                VoiceOverlayService.startOverlay(context)
                                                coroutineScope.launch {
                                                    snackbarHostState.showSnackbar(
                                                        context.getString(R.string.msg_overlay_started)
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    onRequestOverlayPermission = {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                            val intent = Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                            overlayPermissionLauncher.launch(intent)
                                        }
                                    },
                                    onSelectPreset = { preset ->
                                        viewModel.selectPreset(preset, autoAudition = false)
                                    },
                                    onNoiseGateChange = LiveSessionManager::setNoiseGate,
                                    onEchoGuardChange = LiveSessionManager::setEchoGuard,
                                    onPlayClip = viewModel::togglePlayClip
                                )
                            }

                            VoxDestination.EFFECTS -> {
                                EffectsScreen(
                                    uiState = uiState,
                                    playback = playback,
                                    onSelectCategory = viewModel::selectCategory,
                                    onSelectPreset = { preset ->
                                        viewModel.selectPreset(preset, autoAudition = uiState.hasTake)
                                    },
                                    onUpdateParams = viewModel::updateParams,
                                    onResetParams = viewModel::resetParamsToPreset,
                                    onAuditionClick = viewModel::auditionMorphedTake,
                                    onGoToStudio = { viewModel.navigateTo(VoxDestination.STUDIO) }
                                )
                            }

                            VoxDestination.LIBRARY -> {
                                LibraryScreen(
                                    uiState = uiState,
                                    allClips = allClips,
                                    filteredClips = filteredClips,
                                    playback = playback,
                                    onSearchChange = viewModel::updateSearchQuery,
                                    onFilterPreset = viewModel::setLibraryFilterPreset,
                                    onTogglePlay = viewModel::togglePlayClip,
                                    onSeek = viewModel::seekClip,
                                    onRemix = viewModel::remixClipInStudio,
                                    onRename = viewModel::openRenameDialog,
                                    onShare = viewModel::shareClip,
                                    onExport = viewModel::requestExportClip,
                                    onDelete = viewModel::openDeleteDialog,
                                    onOpenStudio = { viewModel.navigateTo(VoxDestination.STUDIO) }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Save Clip Dialog
        if (uiState.showSaveDialog) {
            val defaultName = uiState.sourceName
                ?: "${uiState.selectedPreset.name} Voice"
            var titleText by remember(defaultName) { mutableStateOf(defaultName) }
            AlertDialog(
                onDismissRequest = viewModel::dismissSaveDialog,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = { Text(stringResource(R.string.save_dialog_title)) },
                text = {
                    OutlinedTextField(
                        value = titleText,
                        onValueChange = { titleText = it.take(48) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.save_dialog_label)) },
                        modifier = Modifier.testTag("save_title_input")
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.saveCurrentTake(titleText) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = uiState.selectedPreset.accentColor,
                            contentColor = InkOnAccent
                        ),
                        modifier = Modifier.testTag("confirm_save_button")
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissSaveDialog) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }

        // Rename Clip Dialog
        uiState.renameTarget?.let { target ->
            var renameText by remember(target.id) { mutableStateOf(target.title) }
            AlertDialog(
                onDismissRequest = viewModel::dismissRenameDialog,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = { Text(stringResource(R.string.rename_dialog_title)) },
                text = {
                    OutlinedTextField(
                        value = renameText,
                        onValueChange = { renameText = it.take(48) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.save_dialog_label)) }
                    )
                },
                confirmButton = {
                    Button(
                        onClick = { viewModel.confirmRename(renameText) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = InkOnAccent
                        )
                    ) {
                        Text(stringResource(R.string.action_save))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissRenameDialog) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }

        // Delete Clip Confirmation Dialog
        uiState.deleteTarget?.let { target ->
            AlertDialog(
                onDismissRequest = viewModel::dismissDeleteDialog,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                title = { Text(stringResource(R.string.delete_dialog_title)) },
                text = { Text(stringResource(R.string.delete_dialog_body, target.title)) },
                confirmButton = {
                    Button(
                        onClick = viewModel::confirmDelete,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SignalCoral,
                            contentColor = Color.White
                        )
                    ) {
                        Text(stringResource(R.string.action_delete))
                    }
                },
                dismissButton = {
                    TextButton(onClick = viewModel::dismissDeleteDialog) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            )
        }
    }
}
