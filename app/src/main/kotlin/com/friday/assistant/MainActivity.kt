package com.friday.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.friday.assistant.feature.vision.VisualContextRepository
import com.friday.assistant.ui.components.FridayLaunchOverlay
import com.friday.assistant.ui.screens.ControlCenterScreen
import com.friday.assistant.ui.screens.HudScreen
import com.friday.assistant.ui.screens.WorldMonitorScreen
import com.friday.assistant.ui.theme.FridayTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: FridayViewModel by viewModels()

    private var pendingAfterAudioPermission: (() -> Unit)? = null

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            viewModel.refreshCapabilities()
            if (granted) {
                pendingAfterAudioPermission?.invoke()
            }
            pendingAfterAudioPermission = null
        }

    private val locationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            viewModel.onLocationPermissionResult(granted)
        }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            viewModel.refreshCapabilities()
            if (granted) {
                cameraSnapshotLauncher.launch(null)
            }
        }

    private val cameraSnapshotLauncher =
        registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
            if (bitmap != null) {
                viewModel.attachCameraBitmap(bitmap)
            }
        }

    private val notificationPermForProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            viewModel.refreshCapabilities()
            launchMediaProjectionConsent()
        }

    private val mediaProjectionConsentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            viewModel.onMediaProjectionConsentResult(result.resultCode, result.data)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (intent?.getBooleanExtra(EXTRA_START_VOICE, false) == true || intent?.action == Intent.ACTION_ASSIST) {
            requestVoiceWithPermission()
        } else if (viewModel.shouldRequestLocationOnLaunch()) {
            viewModel.markLocationPrompted()
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            var showLaunchAnimation by rememberSaveable { mutableStateOf(true) }

            BackHandler(enabled = uiState.selectedTab != FridayTab.HUD) {
                viewModel.selectTab(FridayTab.HUD)
            }

            FridayTheme(preset = uiState.settings.themePreset) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .imePadding(),
                ) {
                    AnimatedContent(
                        targetState = uiState.selectedTab,
                        transitionSpec = {
                            (fadeIn(tween(240)) + slideInVertically(tween(240)) { it / 28 }) togetherWith fadeOut(tween(180))
                        },
                        label = "main_nav_transition",
                    ) { activeTab ->
                        when (activeTab) {
                            FridayTab.HUD -> HudScreen(
                            uiState = uiState,
                            onVisualizerTap = {
                                val hasAudio = ContextCompat.checkSelfPermission(
                                    this@MainActivity,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                viewModel.onVisualizerTapped(
                                    hasAudioPermission = hasAudio,
                                    requestAudioPermission = {
                                        pendingAfterAudioPermission = { viewModel.startVoiceCapture() }
                                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    },
                                )
                            },
                            onSubmitText = viewModel::submitUserPrompt,
                            onRequestScreenShare = { startScreenShareFlow() },
                            onStopScreenShare = viewModel::stopScreenSharing,
                            onRequestCamera = { startCameraSnapshotFlow() },
                            onClearVisualFrame = viewModel::clearVisualFrame,
                            onNewChat = viewModel::startFreshConversation,
                            onSelectSession = viewModel::selectChatSession,
                            onDeleteSession = viewModel::deleteChatSession,
                            onOpenTab = viewModel::selectTab,
                            onToggleTelemetry = viewModel::toggleTelemetryDrawer,
                            onRefreshTelemetry = viewModel::refreshTelemetry,
                            onConfirmDecision = viewModel::resolveConfirmation,
                            onDismissBanner = viewModel::dismissBanner,
                        )

                        FridayTab.WORLD_MONITOR -> WorldMonitorScreen(
                            uiState = uiState,
                            onBack = { viewModel.selectTab(FridayTab.HUD) },
                            onRefresh = viewModel::refreshWorldMonitor,
                            onToggleWorldMonitorOptIn = { v -> viewModel.updateSettings { it.copy(optInWorldMonitor = v) } },
                            onToggleWeatherOptIn = { v -> viewModel.updateSettings { it.copy(optInWeather = v) } },
                            onSelectWeatherCity = viewModel::updateWeatherCityAndRefresh,
                            onAskFridayAboutHeadline = { prompt ->
                                viewModel.selectTab(FridayTab.HUD)
                                viewModel.submitUserPrompt(prompt)
                            },
                        )

                        FridayTab.SETTINGS, FridayTab.MEMORY, FridayTab.TOOLS -> ControlCenterScreen(
                            uiState = uiState,
                            onBack = { viewModel.selectTab(FridayTab.HUD) },
                            onUpdateSettings = viewModel::updateSettings,
                            onSaveSecret = viewModel::saveSecret,
                            onClearSecret = viewModel::clearSecret,
                            onTestConnection = viewModel::testActiveAiProvider,
                            onTestTwitch = viewModel::testTwitchConnection,
                            onFetchModels = viewModel::fetchAvailableModels,
                            onFetchElevenLabsVoices = viewModel::fetchElevenLabsVoices,
                            onTestVoice = viewModel::testVoiceSample,
                            onEnrollWakeWord = {
                                ensureAudioPermissionThen { viewModel.enrollWakeWordSample() }
                            },
                            onClearWakeWord = viewModel::clearWakeWordSamples,
                            onToggleWakeWord = { enabled ->
                                if (enabled) {
                                    ensureAudioPermissionThen { viewModel.setWakeWordActive(true) }
                                } else {
                                    viewModel.setWakeWordActive(false)
                                }
                            },
                            onEnrollOwnerVoice = {
                                ensureAudioPermissionThen { viewModel.enrollOwnerVoiceSample() }
                            },
                            onTestOwnerVoice = {
                                ensureAudioPermissionThen { viewModel.testOwnerVoiceLive() }
                            },
                            onClearOwnerVoice = viewModel::clearOwnerVoiceprint,
                            onOpenNotificationAccessSettings = {
                                runCatching {
                                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }
                            },
                            onToggleLocationWeather = { enabled ->
                                if (enabled && ContextCompat.checkSelfPermission(
                                        this@MainActivity,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    viewModel.markLocationPrompted()
                                    locationPermissionLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                                } else {
                                    viewModel.setLocationWeatherEnabled(enabled)
                                }
                            },
                            onShareDiagnostics = {
                                sharePlainText("FRIDAY Diagnostic Report", viewModel.exportDiagnosticText())
                            },
                            onClearDiagnostics = viewModel::clearDiagnostics,
                            onAddFact = viewModel::addManualMemoryFact,
                            onDeleteFact = viewModel::deleteMemoryFact,
                            onAddNote = viewModel::addNote,
                            onToggleNote = viewModel::toggleNoteDone,
                            onDeleteNote = viewModel::deleteNote,
                            onExportJson = {
                                lifecycleScope.launch {
                                    val json = viewModel.exportMemoryJson()
                                    sharePlainText("FRIDAY Memory Export (Non-Secret)", json)
                                }
                            },
                            onWipeAll = viewModel::wipeAllMemoryNow,
                            onSaveWebhook = viewModel::saveWebhook,
                            onDeleteWebhook = viewModel::deleteWebhook,
                        )
                        }
                    }

                    if (showLaunchAnimation) {
                        FridayLaunchOverlay(onFinished = { showLaunchAnimation = false })
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshCapabilities()
        viewModel.refreshTelemetry()
        val hasAudio = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.resumeWakeWordIfEnabled(hasAudio)
    }

    override fun onStop() {
        super.onStop()
        viewModel.pauseTransientVoiceCapture()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_START_VOICE, false) || intent.action == Intent.ACTION_ASSIST) {
            requestVoiceWithPermission()
        }
    }

    private fun requestVoiceWithPermission() {
        ensureAudioPermissionThen { viewModel.startVoiceCapture() }
    }

    private fun ensureAudioPermissionThen(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingAfterAudioPermission = action
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startCameraSnapshotFlow() {
        if (!viewModel.uiState.value.capabilities.hasCamera) {
            viewModel.submitUserPrompt("camera status")
            return
        }
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            cameraSnapshotLauncher.launch(null)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startScreenShareFlow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasNotif = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasNotif) {
                notificationPermForProjectionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        launchMediaProjectionConsent()
    }

    private fun launchMediaProjectionConsent() {
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager ?: return
        VisualContextRepository.stateMachine.onConsentRequested()
        mediaProjectionConsentLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private fun sharePlainText(subject: String, body: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        startActivity(Intent.createChooser(intent, subject))
    }

    companion object {
        const val EXTRA_START_VOICE = "extra_start_voice"
    }
}
