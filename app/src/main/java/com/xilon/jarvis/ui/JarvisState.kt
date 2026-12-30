package com.xilon.jarvis.ui

import com.jarvis.ai.memory.ModelStore
import com.xilon.jarvis.BiometricScanSummary
import com.xilon.jarvis.BridgeConfig
import com.xilon.jarvis.GestureActivityMode
import com.xilon.jarvis.GraphifySnapshot
import com.xilon.jarvis.IndexedDocumentSummary
import com.xilon.jarvis.LlmPreferences
import com.xilon.jarvis.LocalTaskItem
import com.xilon.jarvis.LocalTriggerRule
import com.xilon.jarvis.PendingConfirmation
import com.xilon.jarvis.SensorSnapshot
import com.xilon.jarvis.SherpaKwsKeywords
import com.xilon.jarvis.TriggerFireEvent
import com.xilon.jarvis.VectorSearchHit
import com.xilon.jarvis.VectorStoreStats
import com.xilon.jarvis.VoiceMacro
import com.xilon.jarvis.VoicePersona

enum class JarvisTab {
    CONSOLE,
    HUD,
    MODELS,
    AUTOMATION,
}

enum class MessageRole {
    USER,
    ASSISTANT,
    SYSTEM,
}

enum class VoiceSessionPhase {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    PAUSED,
}

data class ChatMessage(
    val id: Long,
    val role: MessageRole,
    val text: String,
    val timestamp: String,
    val isStreaming: Boolean = false,
)

data class TelemetrySnapshot(
    val batteryPercent: Int? = null,
    val availRamMiB: Long = 0L,
    val totalRamMiB: Long = 0L,
    val freeStorageMiB: Long = 0L,
    val thermalStatus: String = "unknown",
    val deviceModel: String = "",
    val deviceClass: String = "",
    val cores: Int = 0,
    val abi: String = "",
)

data class JarvisUiState(
    val activeTab: JarvisTab = JarvisTab.CONSOLE,
    val messages: List<ChatMessage> = emptyList(),
    val inputText: String = "",
    val busy: Boolean = false,
    val modelLoaded: Boolean = false,
    val modelStatus: String = "Selectează un model GGUF pentru inferență locală.",
    val assistantName: String = LlmPreferences.DEFAULT_ASSISTANT_NAME,
    val speakReplies: Boolean = true,
    val englishNeuralVoice: Boolean = false,
    val wakeActive: Boolean = false,
    val wakeEngineLabel: String = "Sherpa-ONNX KWS",
    val wakeKeywordsText: String = SherpaKwsKeywords.DEFAULT_PHRASES,
    val wakeThreshold: Float = SherpaKwsKeywords.DEFAULT_THRESHOLD,
    val wakeLaunchVoiceMode: Boolean = true,
    val wakeAutoRearm: Boolean = true,
    val wakeRmsLevel: Float = 0f,
    val lastWakeKeyword: String? = null,
    val wakeStatusText: String = "",
    val wakeErrorText: String? = null,
    val airTouchActive: Boolean = false,
    val recordingDemo: Boolean = false,
    val torchEnabled: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val hasObservedScreen: Boolean = false,
    val gestureModelInstalled: Boolean = false,
    val kokoroInstalled: Boolean = false,
    val knowledgeDocCount: Int = 0,
    val modelSnapshot: ModelStore.Snapshot = ModelStore.Snapshot(
        wakeReady = false,
        speechReady = false,
        localLlmReady = false,
        gestureReady = false,
        installedFiles = emptyList(),
    ),
    val telemetry: TelemetrySnapshot = TelemetrySnapshot(),
    val sensorSnapshot: SensorSnapshot = SensorSnapshot(),
    val tasks: List<LocalTaskItem> = emptyList(),
    val activeRoutineLabel: String? = null,
    val savedSkills: List<String> = emptyList(),
    val memoryEntries: Map<String, String> = emptyMap(),
    val bridgeConfig: BridgeConfig = BridgeConfig(),
    val llmPreferences: LlmPreferences = LlmPreferences(),
    val graphSummary: String = "Nicio relație observată.",
    val journalSummary: String = "Jurnal gol.",
    val canSaveLastPlan: Boolean = false,
    // 100% Local ChatGPT-style Live Voice Studio state
    val voiceModeOpen: Boolean = false,
    val voicePhase: VoiceSessionPhase = VoiceSessionPhase.IDLE,
    val voicePersona: VoicePersona = VoicePersona.SOL,
    val voiceContinuousMode: Boolean = true,
    val voiceShowCaptions: Boolean = true,
    val voicePreferOffline: Boolean = true,
    val voiceRmsLevel: Float = 0f,
    val voiceUserCaption: String = "",
    val voiceAssistantCaption: String = "",
    val voiceStatusHint: String = "Atinge sfera sau începe să vorbești...",
    val voiceEngineSummary: String = "100% Local • Română",
    // Offline SQLite Vector Store & RAG state
    val autoRagEnabled: Boolean = true,
    val vectorStats: VectorStoreStats = VectorStoreStats(),
    val indexedDocuments: List<IndexedDocumentSummary> = emptyList(),
    val ragSearchHits: List<VectorSearchHit> = emptyList(),
    // Sci-Fi Hologram + Remaining Vendor Integrations (Risk Guard, Triggers, Graphify, Gesture Mode, Background Wake FGS)
    val voiceVisualMode: VoiceVisualMode = VoiceVisualMode.CAMERA_HOLOGRAM,
    val hologramCameraGranted: Boolean = false,
    val pendingConfirmation: PendingConfirmation? = null,
    val autoApproveMediumRisk: Boolean = false,
    val backgroundWakeServiceRunning: Boolean = false,
    val gestureActivityMode: GestureActivityMode = GestureActivityMode.PHONE,
    val triggerRules: List<LocalTriggerRule> = emptyList(),
    val triggerLog: List<TriggerFireEvent> = emptyList(),
    val graphifySnapshot: GraphifySnapshot = GraphifySnapshot(),
    // Siri-Level Android Integration: Lockscreen Direct Reply, Battery Exemption & Eco DSP VAD
    val notificationReplyConnected: Boolean = false,
    val batteryOptimizationExempt: Boolean = false,
    val activeDirectReplyCount: Int = 0,
    val lockscreenQueuedCount: Int = 0,
    val vadCpuSavedPercent: Int = 0,
    val vadPowerProfile: String = "Eco DSP VAD",
    // Complete 6-Feature Offline Siri-Killer Suite
    val proactiveDrivingMode: Boolean = false,
    val sentryModeArmed: Boolean = false,
    val phoneFinderActive: Boolean = false,
    val voiceMacros: List<VoiceMacro> = emptyList(),
    val visionScannerOpen: Boolean = false,
    val visionScanMode: VisionScanMode = VisionScanMode.OCR,
    val visionAutoSaveRag: Boolean = false,
    val visionLiveAnswer: String = "",
    val visionLiveListening: Boolean = false,
    val visionLiveBusy: Boolean = false,
    // In-App HuggingFace Hub, Vision VLM, Hardware Acceleration & ChatGPT-grade Neural Voice/STT
    val activeDownload: com.xilon.jarvis.ActiveModelDownload? = null,
    val hfSearchQuery: String = "",
    val hfSearchResults: List<HfModelEntry> = emptyList(),
    val hfSearching: Boolean = false,
    val visionProjectorLoaded: Boolean = false,
    val visionProjectorName: String = "",
    val hardwareBackendSummary: String = "ARMv8-A NEON",
    val romanianNeuralVoiceInstalled: Boolean = false,
    val useRomanianNeuralVoice: Boolean = true,
    val sherpaSttInstalled: Boolean = false,
    val sherpaSttLabel: String = "Android Speech",
    val preferSherpaStt: Boolean = true,
    // Super-Intelligence #2 (Neural Semantic Memory & Sleep Consolidation), #3 (OS Visual Copilot), #6 (Full-Duplex AEC & Share-to-Brain)
    val neuralEmbedderInstalled: Boolean = false,
    val embedderLabel: String = "Local Hybrid Vector (256D)",
    val lastConsolidationSummary: String = "Încă neconsolidat — pornește automat la încărcare sau manual.",
    val consolidatingMemory: Boolean = false,
    val copilotRunning: Boolean = false,
    val copilotGoal: String = "",
    val copilotStepsLog: List<String> = emptyList(),
    val fullDuplexBargeIn: Boolean = true,
    val brainIngesting: Boolean = false,
    val translatorOpen: Boolean = false,
    val translatorBusy: Boolean = false,
    val translatorTopText: String = "Apasă microfonul de sus și vorbește în limba selectată...",
    val translatorBottomText: String = "Apasă microfonul de jos și vorbește în română...",
    // Bluetooth Headset / Car Auto Hands-Free state
    val bluetoothAutoHandsFree: Boolean = true,
    val bluetoothAudioConnected: Boolean = false,
    val bluetoothDeviceName: String? = null,
    val bluetoothHasMic: Boolean = false,
    // Optical PPG Biometric Tricorder state
    val biometricScannerOpen: Boolean = false,
    val lastBiometricSummary: BiometricScanSummary? = null,
)
