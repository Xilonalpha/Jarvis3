package com.xilon.jarvis

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.ai.gesture.GestureCursorView
import com.xilon.jarvis.ui.AutomationScreen
import com.xilon.jarvis.ui.BiometricScannerOverlay
import com.xilon.jarvis.ui.ConsoleScreen
import com.xilon.jarvis.ui.HfModelEntry
import com.xilon.jarvis.ui.HudDashboardScreen
import com.xilon.jarvis.ui.JarvisController
import com.xilon.jarvis.ui.JarvisTab
import com.xilon.jarvis.ui.ModelsVoiceScreen
import com.xilon.jarvis.ui.OfflineVisionOverlay
import com.xilon.jarvis.ui.RiskConfirmationDialog
import com.xilon.jarvis.ui.VisionScanMode
import com.xilon.jarvis.ui.TranslatorScreen
import com.xilon.jarvis.ui.VoiceModeScreen
import com.xilon.jarvis.ui.VoiceVisualMode
import com.xilon.jarvis.ui.theme.CyanMuted
import com.xilon.jarvis.ui.theme.DeepSlate
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.VoidObsidian
import com.xilon.jarvis.ui.theme.XilonJarvisTheme

class MainActivity : ComponentActivity() {

    private lateinit var controller: JarvisController
    private lateinit var cursorView: GestureCursorView
    private var pendingPermissionAction: JarvisController.PermissionAction? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingPermissionAction
        pendingPermissionAction = null
        if (action != null) {
            controller.onPermissionResult(action, granted)
        }
    }

    private val pickGgufLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) controller.importGgufModel(uri) }

    private val pickMmprojLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) controller.importMmprojFile(uri) }

    // Play Policy compliant zero-permission Android Photo Picker for offline Vision VLM analysis
    private val pickVisionPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) controller.analyzeVisionPhoto(uri) }

    private val pickTxtLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) controller.importTextDocument(uri) }

    // Play Policy compliant zero-permission universal Share-to-Brain picker (PDF, Audio, Images, Text)
    private val pickBrainDocLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) controller.importBrainDocument(uri) }

    private val pickGestureLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) controller.importGestureModel(uri) }

    private val pickOnnxLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) controller.importOnnxVoiceModel(uri) }

    private val pickKokoroLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) controller.importKokoroZip(uri) }

    private val pickKwsZipLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) controller.importSherpaKwsZip(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        cursorView = GestureCursorView(this) {
            if (::controller.isInitialized) {
                controller.startMicrophone()
            }
        }.apply {
            visibility = View.GONE
        }

        controller = JarvisController(
            activity = this,
            cursorView = cursorView,
            onRequestPermission = { permission, action ->
                pendingPermissionAction = action
                permissionLauncher.launch(permission)
            },
        )

        val composeView = ComposeView(this).apply {
            setContent {
                XilonJarvisTheme {
                    XilonJarvisRoot(
                        controller = controller,
                        onPickGguf = { pickGgufLauncher.launch(arrayOf("*/*")) },
                        onPickMmproj = { pickMmprojLauncher.launch(arrayOf("*/*")) },
                        onPickVisionPhoto = {
                            pickVisionPhotoLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onImportTxt = { pickTxtLauncher.launch(arrayOf("text/plain")) },
                        onImportBrainFile = {
                            pickBrainDocLauncher.launch(
                                arrayOf("application/pdf", "audio/*", "image/*", "text/*")
                            )
                        },
                        onImportGesture = { pickGestureLauncher.launch(arrayOf("*/*")) },
                        onImportOnnx = { pickOnnxLauncher.launch(arrayOf("*/*")) },
                        onImportKokoro = { pickKokoroLauncher.launch(arrayOf("application/zip")) },
                        onImportKwsZip = { pickKwsZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        onOpenDownloadUrl = ::openExternalUrl,
                        onCopyDownloadUrl = ::copyModelUrl,
                    )
                }
            }
        }

        val rootContainer = FrameLayout(this).apply {
            addView(
                composeView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            addView(
                cursorView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        setContentView(rootContainer)
        handleWakeLaunchIntent(intent)
        handleShareLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWakeLaunchIntent(intent)
        handleShareLaunchIntent(intent)
    }

    private fun handleShareLaunchIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && ::controller.isInitialized) {
            controller.handleIncomingShareIntent(intent)
            intent.action = Intent.ACTION_MAIN
        }
    }

    private fun handleWakeLaunchIntent(intent: Intent?) {
        if (intent == null || !::controller.isInitialized) return
        if (intent.getBooleanExtra(WakeWordForegroundService.EXTRA_WAKE_TRIGGERED, false)) {
            val valid = WakeWordForegroundService.consumeWakeLaunchToken(
                intent.getStringExtra(WakeWordForegroundService.EXTRA_WAKE_LAUNCH_TOKEN)
            )
            intent.removeExtra(WakeWordForegroundService.EXTRA_WAKE_LAUNCH_TOKEN)
            intent.removeExtra(WakeWordForegroundService.EXTRA_WAKE_TRIGGERED)
            intent.removeExtra(WakeWordForegroundService.EXTRA_WAKE_INLINE_COMMAND)
            if (!valid) return
            val kw = intent.getStringExtra(WakeWordForegroundService.EXTRA_WAKE_KEYWORD)
            val fromBg = intent.getBooleanExtra(WakeWordForegroundService.EXTRA_FROM_BACKGROUND_SERVICE, false)
            val uiAction = intent.getStringExtra(WakeWordForegroundService.EXTRA_UI_ACTION)
            intent.removeExtra(WakeWordForegroundService.EXTRA_WAKE_TRIGGERED)
            intent.removeExtra(WakeWordForegroundService.EXTRA_WAKE_INLINE_COMMAND)
            intent.removeExtra(WakeWordForegroundService.EXTRA_UI_ACTION)
            when (uiAction) {
                BackgroundCommandExecutor.ACTION_OPEN_VISION_QR ->
                    controller.openVisionScanner(VisionScanMode.QR, autoSaveRag = false)
                BackgroundCommandExecutor.ACTION_OPEN_VISION_OCR ->
                    controller.openVisionScanner(VisionScanMode.OCR, autoSaveRag = false)
                BackgroundCommandExecutor.ACTION_OPEN_BIOMETRIC_SCANNER ->
                    controller.openBiometricScanner()
                else -> controller.openHologramMode(
                    mode = VoiceVisualMode.CAMERA_HOLOGRAM,
                    triggeredByWakeWord = true,
                    wakeKeyword = kw,
                    inlineCommand = null,
                    fromBackgroundService = fromBg,
                )
            }
            return
        }

        val isAssistLaunch = intent.action == Intent.ACTION_ASSIST ||
            intent.action == "android.intent.action.VOICE_ASSIST"
        val isOpenVoiceExtra = intent.getBooleanExtra("action_open_voice", false)
        if (isAssistLaunch || isOpenVoiceExtra) {
            intent.removeExtra("action_open_voice")
            if (isAssistLaunch) {
                intent.action = Intent.ACTION_MAIN
            }
            controller.openLiveVoiceMode()
        }
    }

    private fun openExternalUrl(url: String) {
        val parsed = Uri.parse(url)
        if (parsed.scheme != "https") return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, parsed))
        }.onFailure {
            Toast.makeText(this, "Nu am putut deschide browserul: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyModelUrl(entry: HfModelEntry) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(entry.name, entry.url))
        Toast.makeText(this, "Link copiat: ${entry.repoId}", Toast.LENGTH_SHORT).show()
    }

    override fun onStart() {
        super.onStart()
        controller.onStart()
    }

    override fun onStop() {
        controller.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        controller.onDestroy()
        super.onDestroy()
    }
}

@Composable
private fun XilonJarvisRoot(
    controller: JarvisController,
    onPickGguf: () -> Unit,
    onPickMmproj: () -> Unit,
    onPickVisionPhoto: () -> Unit,
    onImportTxt: () -> Unit,
    onImportBrainFile: () -> Unit,
    onImportGesture: () -> Unit,
    onImportOnnx: () -> Unit,
    onImportKokoro: () -> Unit,
    onImportKwsZip: () -> Unit,
    onOpenDownloadUrl: (String) -> Unit,
    onCopyDownloadUrl: (HfModelEntry) -> Unit,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current

    DisposableEffect(state.voiceModeOpen, state.wakeActive) {
        val window = (context as? ComponentActivity)?.window
        if (state.voiceModeOpen || state.wakeActive) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val tabs = listOf(
        Triple(JarvisTab.CONSOLE, stringResource(R.string.tab_console), Icons.AutoMirrored.Filled.List),
        Triple(JarvisTab.HUD, stringResource(R.string.tab_hud), Icons.Default.Place),
        Triple(JarvisTab.MODELS, stringResource(R.string.tab_models), Icons.Default.Star),
        Triple(JarvisTab.AUTOMATION, stringResource(R.string.tab_automation), Icons.Default.Build),
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = VoidObsidian,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    NavigationBar(containerColor = DeepSlate) {
                        tabs.forEach { (tab, label, icon) ->
                            NavigationBarItem(
                                selected = state.activeTab == tab,
                                onClick = { controller.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = ElectricCyan,
                                    selectedTextColor = ElectricCyan,
                                    indicatorColor = CyanMuted,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding(),
            ) {
                if (useRail) {
                    NavigationRail(containerColor = DeepSlate) {
                        tabs.forEach { (tab, label, icon) ->
                            NavigationRailItem(
                                selected = state.activeTab == tab,
                                onClick = { controller.selectTab(tab) },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = ElectricCyan,
                                    selectedTextColor = ElectricCyan,
                                    indicatorColor = CyanMuted,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                                modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val contentModifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 840.dp)

                    when (state.activeTab) {
                        JarvisTab.CONSOLE -> ConsoleScreen(
                            state = state,
                            onInputChange = controller::updateInput,
                            onSend = controller::submitCurrentInput,
                            onQuickCommand = { controller.submitCommand(it) },
                            onStartMic = controller::startMicrophone,
                            onPickVisionPhoto = onPickVisionPhoto,
                            onOpenVoiceMode = controller::openLiveVoiceMode,
                            onOpenHologramMode = { controller.openHologramMode(VoiceVisualMode.CAMERA_HOLOGRAM) },
                            onStopAll = controller::stopAll,
                            onRefreshTelemetry = controller::refreshSystemSnapshot,
                            onClearChat = controller::clearConversation,
                            modifier = contentModifier,
                        )
                        JarvisTab.HUD -> HudDashboardScreen(
                            state = state,
                            onRunRoutine = { controller.runTacticalRoutine(it) },
                            onAddTask = controller::addTaskItem,
                            onToggleTask = controller::toggleTaskItem,
                            onDeleteTask = controller::deleteTaskItem,
                            onClearCompletedTasks = controller::clearCompletedTasks,
                            onSpeakTasks = controller::speakTasksSummary,
                            onSpeakSensors = controller::speakSensorReport,
                            onOpenVoiceMode = controller::openLiveVoiceMode,
                            onOpenHologramMode = { controller.openHologramMode(VoiceVisualMode.CAMERA_HOLOGRAM) },
                            onToggleFlashlight = controller::toggleFlashlight,
                            modifier = contentModifier,
                        )
                        JarvisTab.MODELS -> ModelsVoiceScreen(
                            state = state,
                            onPickGguf = onPickGguf,
                            onPickMmproj = onPickMmproj,
                            onImportTxt = onImportTxt,
                            onSetSpeakReplies = controller::setSpeakReplies,
                            onToggleRomanianNeural = controller::toggleRomanianNeuralVoice,
                            onTestRomanianNeural = controller::testRomanianNeuralVoice,
                            onImportKokoroZip = onImportKokoro,
                            onToggleKokoroEn = controller::toggleEnglishNeuralVoice,
                            onTestKokoro = controller::testKokoroVoice,
                            onTogglePreferSherpaStt = controller::togglePreferSherpaStt,
                            onToggleWakeWord = controller::toggleWakeWord,
                            onSaveWakeKeywords = controller::saveWakeKeywords,
                            onSetWakeThreshold = controller::setWakeThreshold,
                            onToggleWakeLaunchVoiceMode = controller::toggleWakeLaunchVoiceMode,
                            onToggleWakeAutoRearm = controller::toggleWakeAutoRearm,
                            onImportKwsZip = onImportKwsZip,
                            onStartNeuralSpeech = controller::startNeuralSpeech,
                            onImportOnnxModel = onImportOnnx,
                            onImportGestureModel = onImportGesture,
                            onCheckVoiceModels = controller::checkVoiceModelsStatus,
                            onOpenDownloadUrl = onOpenDownloadUrl,
                            onCopyDownloadUrl = onCopyDownloadUrl,
                            onDirectDownload = controller::startDirectDownload,
                            onCancelDownload = controller::cancelActiveDownload,
                            onHfSearchQueryChange = controller::updateHfSearchQuery,
                            onSearchHf = { controller.searchHuggingFaceModels() },
                            onSaveLlmPreferences = controller::saveLlmPreferences,
                            onSetAssistantName = { controller.setAssistantName(it) },
                            modifier = contentModifier,
                        )
                        JarvisTab.AUTOMATION -> AutomationScreen(
                            state = state,
                            onImportGestureModel = onImportGesture,
                            onToggleAirTouch = controller::toggleAirTouch,
                            onToggleFlashlight = controller::toggleFlashlight,
                            onScheduleScreenObserve = controller::scheduleScreenObservation,
                            onSaveBridgeConfig = { controller.saveBridgeConfig(it) },
                            onSaveMemory = controller::saveMemoryEntry,
                            onDeleteMemory = controller::deleteMemoryEntry,
                            onImportTxt = onImportTxt,
                            onIndexRagNote = controller::indexRagNote,
                            onSearchRag = controller::searchVectorMemory,
                            onDeleteRagDoc = controller::deleteIndexedDocument,
                            onToggleAutoRag = controller::toggleAutoRag,
                            onToggleAutoApproveMedium = controller::toggleAutoApproveMediumRisk,
                            onToggleBackgroundWakeService = controller::toggleBackgroundWakeService,
                            onSelectGestureMode = controller::selectGestureActivityMode,
                            onAddTrigger = controller::addTriggerRule,
                            onToggleTrigger = controller::toggleTriggerRule,
                            onDeleteTrigger = controller::deleteTriggerRule,
                            onRunTriggerNow = controller::runTriggerRuleNow,
                            onAnalyzeHabits = controller::analyzeGraphifyHabits,
                            onRunCommand = { cmd -> controller.submitCommand(cmd, switchToConsole = true) },
                            onOpenNotificationAccess = controller::openNotificationListenerSettings,
                            onOpenBatterySettings = controller::openBatteryOptimizationSettings,
                            onOpenAccessibilitySettings = controller::openAccessibilitySettings,
                            onOpenVoiceInputSettings = controller::openVoiceInputSettings,
                            onToggleDrivingMode = controller::toggleProactiveDrivingMode,
                            onToggleBluetoothAutoHandsFree = controller::toggleBluetoothAutoHandsFree,
                            onToggleSentryMode = controller::toggleSentryMode,
                            onTriggerPhoneFinder = controller::triggerPhoneFinder,
                            onStopPhoneFinder = controller::stopPhoneFinder,
                            onOpenVisionOcr = { controller.openVisionScanner(VisionScanMode.OCR, autoSaveRag = false) },
                            onOpenVisionQr = { controller.openVisionScanner(VisionScanMode.QR, autoSaveRag = false) },
                            onOpenBiometricScanner = controller::openBiometricScanner,
                            onSaveMacro = controller::saveVoiceMacro,
                            onRunMacro = controller::runVoiceMacro,
                            onDeleteMacro = controller::deleteVoiceMacro,
                            onInstallNeuralEmbedder = controller::installNeuralEmbedder,
                            onConsolidateMemory = { controller.consolidateMemoryNow(silent = false) },
                            onImportBrainFile = onImportBrainFile,
                            onStartCopilot = controller::startOsCopilot,
                            onStopCopilot = controller::stopOsCopilot,
                            onOpenTranslator = controller::openTranslator,
                            modifier = contentModifier,
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = state.voiceModeOpen,
            enter = fadeIn(tween(240)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.fillMaxSize(),
        ) {
            VoiceModeScreen(
                state = state,
                onTapOrb = controller::onVoiceOrbTap,
                onTogglePause = controller::toggleVoicePause,
                onSelectPersona = controller::selectVoicePersona,
                onSelectVisualMode = { mode -> controller.setVoiceVisualMode(mode) },
                onRequestCameraPermission = controller::requestHologramCameraPermission,
                onToggleContinuous = controller::toggleVoiceContinuousMode,
                onToggleFullDuplex = controller::toggleFullDuplexBargeIn,
                onToggleCaptions = controller::toggleVoiceCaptions,
                onTogglePreferOffline = controller::toggleVoicePreferOffline,
                onQuickVoiceCommand = controller::triggerLiveVoiceCommand,
                onClose = controller::closeLiveVoiceMode,
            )
        }

        AnimatedVisibility(
            visible = state.translatorOpen,
            enter = fadeIn(tween(240)),
            exit = fadeOut(tween(200)),
            modifier = Modifier.fillMaxSize(),
        ) {
            TranslatorScreen(
                state = state,
                onStartListening = controller::runTranslatorListen,
                onClose = controller::closeTranslator,
            )
        }

        AnimatedVisibility(
            visible = state.visionScannerOpen,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            OfflineVisionOverlay(
                initialMode = state.visionScanMode,
                autoSaveToRag = state.visionAutoSaveRag,
                visionVlmLoaded = state.visionProjectorLoaded,
                liveAnswer = state.visionLiveAnswer,
                liveListening = state.visionLiveListening,
                liveBusy = state.visionLiveBusy,
                onSpeakText = controller::speakTextDirect,
                onIndexToRag = controller::indexRagNote,
                onOpenQrValue = controller::handleQrAction,
                onAnalyzeFrameWithVlm = { bytes -> controller.analyzeVisionImageBytes(bytes) },
                onAskLiveVoice = controller::askLiveCameraVision,
                onClose = controller::closeVisionScanner,
            )
        }

        AnimatedVisibility(
            visible = state.biometricScannerOpen,
            enter = fadeIn(tween(220)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            BiometricScannerOverlay(
                onScanCompleted = controller::completeBiometricScan,
                onClose = controller::closeBiometricScanner,
            )
        }

        state.pendingConfirmation?.let { pending ->
            RiskConfirmationDialog(
                pending = pending,
                onConfirm = controller::confirmPendingAction,
                onDeny = controller::denyPendingAction,
            )
        }
    }
}
