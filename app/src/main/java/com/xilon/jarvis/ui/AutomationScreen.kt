package com.xilon.jarvis.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.xilon.jarvis.BridgeConfig
import com.xilon.jarvis.GestureActivityMode
import com.xilon.jarvis.R
import com.xilon.jarvis.TriggerType
import com.xilon.jarvis.VoiceMacro
import com.xilon.jarvis.ui.theme.AlertRed
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.ElevatedPanel
import com.xilon.jarvis.ui.theme.NominalGreen
import com.xilon.jarvis.ui.theme.PanelBorder
import com.xilon.jarvis.ui.theme.ThermalAmber
import com.xilon.jarvis.ui.theme.VoidObsidian

@Composable
fun AutomationScreen(
    state: JarvisUiState,
    onImportGestureModel: () -> Unit,
    onToggleAirTouch: () -> Unit,
    onToggleFlashlight: () -> Unit,
    onScheduleScreenObserve: () -> Unit,
    onSaveBridgeConfig: (BridgeConfig) -> Unit,
    onSaveMemory: (String, String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onImportTxt: () -> Unit,
    onIndexRagNote: (String, String) -> Unit,
    onSearchRag: (String) -> Unit,
    onDeleteRagDoc: (String) -> Unit,
    onToggleAutoRag: () -> Unit,
    onToggleAutoApproveMedium: () -> Unit,
    onToggleBackgroundWakeService: () -> Unit,
    onSelectGestureMode: (GestureActivityMode) -> Unit,
    onAddTrigger: (String, TriggerType, String, String) -> Unit,
    onToggleTrigger: (String) -> Unit,
    onDeleteTrigger: (String) -> Unit,
    onRunTriggerNow: (String) -> Unit,
    onAnalyzeHabits: () -> Unit,
    onRunCommand: (String) -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenVoiceInputSettings: () -> Unit,
    onToggleDrivingMode: () -> Unit,
    onToggleBluetoothAutoHandsFree: () -> Unit,
    onToggleSentryMode: () -> Unit,
    onTriggerPhoneFinder: () -> Unit,
    onStopPhoneFinder: () -> Unit,
    onOpenVisionOcr: () -> Unit,
    onOpenVisionQr: () -> Unit,
    onOpenBiometricScanner: () -> Unit,
    onSaveMacro: (String, String) -> Unit,
    onRunMacro: (VoiceMacro) -> Unit,
    onDeleteMacro: (String) -> Unit,
    onInstallNeuralEmbedder: () -> Unit,
    onConsolidateMemory: () -> Unit,
    onImportBrainFile: () -> Unit,
    onStartCopilot: (String) -> Unit,
    onStopCopilot: () -> Unit,
    onOpenTranslator: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var demoName by remember { mutableStateOf("") }
    var copilotGoalInput by remember { mutableStateOf("") }
    var memKey by remember { mutableStateOf("") }
    var memVal by remember { mutableStateOf("") }
    var ragTitle by remember { mutableStateOf("") }
    var ragContent by remember { mutableStateOf("") }
    var ragQuery by remember { mutableStateOf("") }
    var haUrl by remember(state.bridgeConfig.homeAssistantUrl) { mutableStateOf(state.bridgeConfig.homeAssistantUrl) }
    var haToken by remember(state.bridgeConfig.homeAssistantToken) { mutableStateOf(state.bridgeConfig.homeAssistantToken) }
    var pcUrl by remember(state.bridgeConfig.pcAgentUrl) { mutableStateOf(state.bridgeConfig.pcAgentUrl) }
    var pcToken by remember(state.bridgeConfig.pcAgentToken) { mutableStateOf(state.bridgeConfig.pcAgentToken) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(VoidObsidian),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = "Senzori & Automatizare",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Hardware Android, Siguranță, Triggere Automate, Copilot, Translator și Memorie RAG 100% offline.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            SectionCard(
                title = "Mod Translator Simultan Față-în-Față",
                icon = Icons.Default.Face,
                statusText = "100% OFFLINE",
                statusColor = NominalGreen,
            ) {
                Text(
                    text = "Ecran împărțit în două (partea de sus rotită la 180° pentru interlocutor). Vorbești în română → Whisper transcrie local → traducere offline → vocea neurală rostește în engleză/germană/franceză/spaniolă/italiană și invers.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onOpenTranslator,
                    colors = ButtonDefaults.buttonColors(containerColor = NominalGreen, contentColor = VoidObsidian),
                    modifier = Modifier.fillMaxWidth().testTag("open_translator_screen_button"),
                ) {
                    Text("Lansează Translatorul Simultan")
                }
            }
        }

        item {
            SiriLevelSystemCard(
                state = state,
                onOpenNotificationAccess = onOpenNotificationAccess,
                onOpenBatterySettings = onOpenBatterySettings,
                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                onOpenVoiceInputSettings = onOpenVoiceInputSettings,
            )
        }

        item {
            SiriKillerSuiteCard(
                state = state,
                onToggleDrivingMode = onToggleDrivingMode,
                onToggleBluetoothAutoHandsFree = onToggleBluetoothAutoHandsFree,
                onToggleSentryMode = onToggleSentryMode,
                onTriggerPhoneFinder = onTriggerPhoneFinder,
                onStopPhoneFinder = onStopPhoneFinder,
                onOpenVisionOcr = onOpenVisionOcr,
                onOpenVisionQr = onOpenVisionQr,
                onOpenBiometricScanner = onOpenBiometricScanner,
                onReadArticle = { onRunCommand("citește articolul") },
                onSaveMacro = onSaveMacro,
                onRunMacro = onRunMacro,
                onDeleteMacro = onDeleteMacro,
            )
        }

        item {
            SectionCard(
                title = "OS Visual Copilot (Agent Autonom Multi-Pas)",
                icon = Icons.Default.PlayArrow,
                statusText = when {
                    state.copilotRunning -> "ACTIV"
                    state.accessibilityConnected -> "PREGĂTIT"
                    else -> "NECESITĂ ACCESIB."
                },
                statusColor = when {
                    state.copilotRunning -> ThermalAmber
                    state.accessibilityConnected -> NominalGreen
                    else -> AlertRed
                },
            ) {
                Text(
                    text = "Execută sarcini autonome pas cu pas în orice aplicație Android citind arborele UI live + Screen OCR (ML Kit pe Android 11+) pentru ecrane grafice/WebView. Blochează automat plățile și acțiunile ireversibile prin Risk Guard.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = copilotGoalInput,
                    onValueChange = { copilotGoalInput = it },
                    label = { Text("Obiectiv autonom (sau spune „copilot <obiectiv>”)") },
                    placeholder = { Text("Ex: deschide YouTube și caută muzică relaxantă") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = PanelBorder,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("copilot_goal_input"),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            if (copilotGoalInput.isNotBlank()) onStartCopilot(copilotGoalInput.trim())
                        },
                        enabled = copilotGoalInput.isNotBlank() && !state.copilotRunning,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier.weight(1f).testTag("copilot_start_button"),
                    ) {
                        Text(if (state.copilotRunning) "Rulează..." else "Lansează Copilot")
                    }
                    if (state.copilotRunning) {
                        Button(
                            onClick = onStopCopilot,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AlertRed,
                                contentColor = VoidObsidian,
                            ),
                            modifier = Modifier.testTag("copilot_stop_button"),
                        ) {
                            Text("Oprește")
                        }
                    } else if (!state.accessibilityConnected) {
                        OutlinedButton(
                            onClick = onOpenAccessibilitySettings,
                            border = BorderStroke(1.dp, ThermalAmber),
                            modifier = Modifier.testTag("copilot_accessibility_button"),
                        ) {
                            Text("Activează", color = ThermalAmber)
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onStartCopilot("deschide YouTube și caută muzică relaxantă") },
                        enabled = !state.copilotRunning,
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("copilot_preset_youtube"),
                    ) {
                        Text("YouTube Muzică", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { onStartCopilot("rezumă ecranul curent") },
                        enabled = !state.copilotRunning,
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("copilot_preset_summarize"),
                    ) {
                        Text("Rezumă Ecran", maxLines = 1)
                    }
                }
                if (state.copilotStepsLog.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ElevatedPanel, RoundedCornerShape(10.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Jurnal execuție OS Copilot:",
                            style = MaterialTheme.typography.labelMedium,
                            color = ElectricCyan,
                        )
                        state.copilotStepsLog.takeLast(6).forEach { stepLine ->
                            Text(
                                text = "• $stepLine",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }

        item {
            VendorSafetyAndGestureCard(
                state = state,
                onToggleAutoApproveMedium = onToggleAutoApproveMedium,
                onToggleBackgroundWakeService = onToggleBackgroundWakeService,
                onSelectGestureMode = onSelectGestureMode,
            )
        }

        item {
            VendorTriggersCard(
                state = state,
                onAddTrigger = onAddTrigger,
                onToggleTrigger = onToggleTrigger,
                onDeleteTrigger = onDeleteTrigger,
                onRunTriggerNow = onRunTriggerNow,
            )
        }

        item {
            VendorGraphifyCard(
                state = state,
                onAnalyzeHabits = onAnalyzeHabits,
            )
        }

        item {
            SectionCard(
                title = "Hardware & Acțiuni Sistem",
                icon = Icons.Default.Build,
                statusText = if (state.accessibilityConnected) "ACCESIB. OK" else "LOCAL",
                statusColor = if (state.accessibilityConnected) NominalGreen else ElectricCyan,
            ) {
                Button(
                    onClick = onToggleFlashlight,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (state.torchEnabled) ThermalAmber else ElectricCyan,
                        contentColor = VoidObsidian,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("toggle_flashlight_button"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_flashlight),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (state.torchEnabled) "Oprește lanterna" else "Pornește lanterna")
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Acțiuni globale prin Serviciul de Accesibilitate XILON:",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onRunCommand("înapoi") },
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("action_back_button"),
                    ) { Text("Înapoi") }
                    OutlinedButton(
                        onClick = { onRunCommand("acasă") },
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("action_home_button"),
                    ) { Text("Acasă") }
                    OutlinedButton(
                        onClick = { onRunCommand("notificări") },
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("action_notifications_button"),
                    ) { Text("Notif.") }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onRunCommand("derulează sus") },
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("action_scroll_up_button"),
                    ) { Text("Derulează sus") }
                    OutlinedButton(
                        onClick = { onRunCommand("derulează jos") },
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("action_scroll_down_button"),
                    ) { Text("Derulează jos") }
                }
            }
        }

        item {
            val bridgeCount = listOf(state.bridgeConfig.hasHomeAssistant, state.bridgeConfig.hasPcAgent).count { it }
            SectionCard(
                title = "Poduri LAN — Home Assistant (IoT) & PC",
                icon = Icons.Default.Share,
                statusText = if (bridgeCount > 0) "$bridgeCount CONFIGURATE" else "NECONFIGURAT",
                statusColor = if (bridgeCount > 0) NominalGreen else ThermalAmber,
            ) {
                Text(
                    text = "Conectează instanța ta locală Home Assistant sau un agent PC HTTP (ex. http://192.168.1.50:8123). Folosește apoi în consolă: „ha pornește light.living”, „ha stare” sau „pc <comandă>”.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = haUrl,
                    onValueChange = { haUrl = it },
                    label = { Text("Home Assistant URL (LAN / HTTPS)") },
                    placeholder = { Text("http://192.168.1.50:8123") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = PanelBorder,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("ha_url_input"),
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = haToken,
                    onValueChange = { haToken = it },
                    label = { Text("Home Assistant Long-Lived Token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = PanelBorder,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("ha_token_input"),
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = pcUrl,
                    onValueChange = { pcUrl = it },
                    label = { Text("Agent PC Webhook URL (LAN / HTTPS)") },
                    placeholder = { Text("http://192.168.1.20:8765/command") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = PanelBorder,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("pc_url_input"),
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = pcToken,
                    onValueChange = { pcToken = it },
                    label = { Text("Token Agent PC (opțional)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = PanelBorder,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("pc_token_input"),
                )
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        onSaveBridgeConfig(
                            BridgeConfig(
                                homeAssistantUrl = haUrl,
                                homeAssistantToken = haToken,
                                pcAgentUrl = pcUrl,
                                pcAgentToken = pcToken,
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ElectricCyan,
                        contentColor = VoidObsidian,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("save_bridge_button"),
                ) {
                    Text("Salvează podurile LAN")
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onRunCommand("ha stare") },
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("test_ha_button"),
                    ) { Text("Testează HA") }
                    OutlinedButton(
                        onClick = { onRunCommand("pc stare") },
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.weight(1f).testTag("test_pc_button"),
                    ) { Text("Testează PC") }
                }
            }
        }

        item {
            val stats = state.vectorStats
            val dbKb = (stats.dbSizeBytes / 1024L).coerceAtLeast(1L)
            SectionCard(
                title = "Memorie Semantică Neurală & RAG (${stats.vectorDimensions}D)",
                icon = Icons.AutoMirrored.Filled.List,
                statusText = if (state.neuralEmbedderInstalled) "NEURAL 384D • ${stats.chunkCount}" else "${stats.chunkCount} VECTORI • ${dbKb}KB",
                statusColor = if (state.neuralEmbedderInstalled || stats.chunkCount > 0) NominalGreen else ElectricCyan,
            ) {
                Text(
                    text = "Motor activ: ${state.embedderLabel}. Poți trimite prin „Distribuie / Share” PDF-uri, notițe vocale audio, imagini sau articole din orice aplicație direct în memoria offline XILON!",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ElevatedPanel, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Consolidare Episodică (Sleep): ${state.lastConsolidationSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!state.neuralEmbedderInstalled) {
                            Button(
                                onClick = onInstallNeuralEmbedder,
                                enabled = state.activeDownload == null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = NominalGreen,
                                    contentColor = VoidObsidian,
                                ),
                                modifier = Modifier.weight(1f).testTag("install_neural_embedder_button"),
                            ) {
                                Text("Embedder Neural (118 MB)", maxLines = 1)
                            }
                        }
                        OutlinedButton(
                            onClick = onConsolidateMemory,
                            enabled = !state.consolidatingMemory,
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.7f)),
                            modifier = Modifier.weight(1f).testTag("consolidate_memory_button"),
                        ) {
                            Text(
                                if (state.consolidatingMemory) "Se consolidează..." else "Consolidează Memoria",
                                maxLines = 1,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = onImportBrainFile,
                        enabled = !state.brainIngesting,
                        border = BorderStroke(1.dp, NominalGreen.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth().testTag("import_brain_universal_button"),
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = NominalGreen)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (state.brainIngesting) "Se indexează offline..." else "Share-to-Brain: Importă PDF / Audio / Foto",
                            color = NominalGreen,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                ToggleRow(
                    label = "Auto-RAG pentru modelul local GGUF",
                    subtitle = "Recuperează automat fragmente relevante din memoria pe termen lung la fiecare întrebare.",
                    checked = state.autoRagEnabled,
                    onCheckedChange = { onToggleAutoRag() },
                    testTag = "switch_auto_rag",
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = ragTitle,
                    onValueChange = { ragTitle = it },
                    label = { Text("Titlu cunoștință / notiță") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = PanelBorder,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("rag_note_title_input"),
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = ragContent,
                    onValueChange = { ragContent = it },
                    label = { Text("Text pentru indexare vectorială (RAG)") },
                    minLines = 2,
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = PanelBorder,
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("rag_note_content_input"),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            if (ragContent.isNotBlank()) {
                                onIndexRagNote(
                                    ragTitle.trim().ifBlank { "Notiță RAG" },
                                    ragContent.trim(),
                                )
                                ragTitle = ""
                                ragContent = ""
                            }
                        },
                        enabled = ragContent.isNotBlank() && !state.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier.weight(1f).testTag("rag_index_note_button"),
                    ) {
                        Text("Indexează")
                    }
                    OutlinedButton(
                        onClick = onImportTxt,
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                        modifier = Modifier.weight(1f).testTag("rag_import_txt_button"),
                    ) {
                        Text("Importă TXT")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = PanelBorder)
                Spacer(modifier = Modifier.height(12.dp))

                // Interactive Semantic Vector Search
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = ragQuery,
                        onValueChange = { ragQuery = it },
                        placeholder = { Text("Caută semantic în baza vectorială...") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = PanelBorder,
                        ),
                        modifier = Modifier.weight(1f).testTag("rag_search_input"),
                    )
                    Button(
                        onClick = {
                            if (ragQuery.isNotBlank()) onSearchRag(ragQuery.trim())
                        },
                        enabled = ragQuery.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier.testTag("rag_search_button"),
                    ) {
                        Text("Caută")
                    }
                }

                if (ragQuery.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = { onRunCommand("întreabă documentele ${ragQuery.trim()}") },
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, NominalGreen.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth().testTag("rag_ask_ai_button"),
                    ) {
                        Text("Întreabă AI local cu RAG pentru „${ragQuery.trim().take(28)}”", color = NominalGreen)
                    }
                }

                if (state.ragSearchHits.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.ragSearchHits.forEach { hit ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ElevatedPanel, RoundedCornerShape(10.dp))
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${hit.sourceTitle} • ${hit.category.uppercase()}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = ElectricCyan,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "${hit.matchPercent}% MATCH",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (hit.matchPercent >= 50) NominalGreen else ThermalAmber,
                                    )
                                }
                                Text(
                                    text = hit.content.take(260),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }

                if (state.indexedDocuments.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Surse indexate (${stats.documentCount} surse / ${stats.chunkCount} fragmente):",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.indexedDocuments.take(12).forEach { doc ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ElevatedPanel, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = doc.title,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "${doc.category.uppercase()} • ${doc.chunkCount} ${if (doc.chunkCount == 1) "fragment" else "fragmente"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteRagDoc(doc.docId) },
                                    modifier = Modifier.testTag("delete_rag_doc_${doc.docId}"),
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Șterge ${doc.title}", tint = AlertRed)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Memorie Locală (Fapte & Preferințe)",
                icon = Icons.Default.Star,
                statusText = "${state.memoryEntries.size} INTRĂRI",
                statusColor = if (state.memoryEntries.isNotEmpty()) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = memKey,
                        onValueChange = { memKey = it },
                        placeholder = { Text("Cheie") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("memory_key_input"),
                    )
                    OutlinedTextField(
                        value = memVal,
                        onValueChange = { memVal = it },
                        placeholder = { Text("Valoare") },
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("memory_val_input"),
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        if (memKey.isNotBlank() && memVal.isNotBlank()) {
                            onSaveMemory(memKey.trim(), memVal.trim())
                            memKey = ""
                            memVal = ""
                        }
                    },
                    enabled = memKey.isNotBlank() && memVal.isNotBlank(),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().testTag("save_memory_button"),
                ) {
                    Text("Memorează local")
                }

                if (state.memoryEntries.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.memoryEntries.forEach { (k, v) ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ElevatedPanel, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(k, style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                                    Text(v, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                }
                                IconButton(
                                    onClick = { onDeleteMemory(k) },
                                    modifier = Modifier.testTag("delete_memory_$k"),
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Șterge $k", tint = AlertRed)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Air Touch (Gesturi Cameră)",
                icon = Icons.Default.Face,
                statusText = if (state.airTouchActive) "ACTIV" else if (state.gestureModelInstalled) "PREGĂTIT" else "FĂRĂ MODEL",
                statusColor = if (state.airTouchActive) NominalGreen else if (state.gestureModelInstalled) ElectricCyan else ThermalAmber,
            ) {
                ToggleRow(
                    label = stringResource(R.string.label_air_touch),
                    subtitle = "Controlează cursorul pe ecran cu gesturi prin camera frontală (necesită hand_landmarker.task).",
                    checked = state.airTouchActive,
                    onCheckedChange = { onToggleAirTouch() },
                    testTag = "switch_air_touch",
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onImportGestureModel,
                    enabled = !state.busy,
                    border = BorderStroke(1.dp, PanelBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_gesture_model_button"),
                ) {
                    Text(stringResource(R.string.action_import_gesture))
                }
            }
        }

        item {
            SectionCard(
                title = "Observare Ecran Locală",
                icon = Icons.Default.Info,
                statusText = if (state.hasObservedScreen) "CAPTURĂ ACTIVĂ" else if (state.accessibilityConnected) "CONECTAT" else "INACTIV",
                statusColor = if (state.hasObservedScreen || state.accessibilityConnected) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(
                    text = "Captura folosește exclusiv AccessibilityService local (protejat de InjectionGuard). După captură poți scrie „analizează ecranul <întrebare>” sau „apasă <buton>”.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onScheduleScreenObserve,
                        enabled = !state.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("observe_screen_button"),
                    ) {
                        Text("Observă (5s)")
                    }
                    OutlinedButton(
                        onClick = { onRunCommand("citește ecranul") },
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("read_screen_button"),
                    ) {
                        Text("Citește acum")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onRunCommand("activează observarea") },
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("accessibility_settings_button"),
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Accesibilitate")
                    }
                    OutlinedButton(
                        onClick = { onRunCommand("șterge observația") },
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("clear_observation_button"),
                    ) {
                        Text("Șterge")
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Abilități & Demonstrații (Omega)",
                icon = Icons.Default.PlayArrow,
                statusText = if (state.recordingDemo) "ÎNREGISTREAZĂ" else "${state.savedSkills.size} SALVATE",
                statusColor = if (state.recordingDemo) AlertRed else ElectricCyan,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!state.recordingDemo) {
                        OutlinedButton(
                            onClick = { onRunCommand("începe demonstrația") },
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("start_demo_button"),
                        ) {
                            Text("Începe demonstrația")
                        }
                    } else {
                        OutlinedButton(
                            onClick = { onRunCommand("anulează demonstrația") },
                            border = BorderStroke(1.dp, AlertRed),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("cancel_demo_button"),
                        ) {
                            Text("Anulează", color = AlertRed)
                        }
                    }
                }

                if (state.recordingDemo) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = demoName,
                            onValueChange = { demoName = it },
                            placeholder = { Text("Nume demonstrație") },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = PanelBorder,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("demo_name_input"),
                        )
                        Button(
                            onClick = {
                                if (demoName.isNotBlank()) {
                                    onRunCommand("salvează demonstrația ${demoName.trim()}")
                                    demoName = ""
                                }
                            },
                            enabled = demoName.isNotBlank(),
                            modifier = Modifier.testTag("save_demo_button"),
                        ) {
                            Text("Salvează")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = PanelBorder)
                Spacer(modifier = Modifier.height(10.dp))

                if (state.savedSkills.isEmpty()) {
                    Text(
                        text = "Nicio abilitate salvată. Exemplu în consolă: „salvează abilitate status=ora;baterie;ram;rețea”",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.savedSkills.forEach { skill ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ElevatedPanel, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = skill,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                Row {
                                    IconButton(
                                        onClick = { onRunCommand("execută abilitate $skill") },
                                        modifier = Modifier.testTag("run_skill_$skill"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = "Execută abilitatea $skill",
                                            tint = NominalGreen,
                                        )
                                    }
                                    IconButton(
                                        onClick = { onRunCommand("șterge abilitate $skill") },
                                        modifier = Modifier.testTag("delete_skill_$skill"),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Șterge abilitatea $skill",
                                            tint = AlertRed,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Graf Local de Tranziții",
                icon = Icons.AutoMirrored.Filled.List,
                statusText = "SQLITE",
                statusColor = ElectricCyan,
            ) {
                Text(
                    text = state.graphSummary,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { onRunCommand("șterge graful") },
                    border = BorderStroke(1.dp, PanelBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clear_graph_button"),
                ) {
                    Text("Șterge graful local")
                }
            }
        }

        item {
            SectionCard(
                title = "Jurnal Sarcini",
                icon = Icons.Default.DateRange,
                statusText = "LOCAL",
                statusColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(
                    text = state.journalSummary,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
