package com.xilon.jarvis.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xilon.jarvis.ActionRisk
import com.xilon.jarvis.GestureActivityMode
import com.xilon.jarvis.PendingConfirmation
import com.xilon.jarvis.TriggerType
import com.xilon.jarvis.VoiceMacro
import com.xilon.jarvis.ui.theme.AlertRed
import com.xilon.jarvis.ui.theme.CyanMuted
import com.xilon.jarvis.ui.theme.DeepSlate
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.ElevatedPanel
import com.xilon.jarvis.ui.theme.NominalGreen
import com.xilon.jarvis.ui.theme.PanelBorder
import com.xilon.jarvis.ui.theme.ThermalAmber
import com.xilon.jarvis.ui.theme.VoidObsidian

/**
 * Interactive Risk Confirmation Dialog ported from `vendor/android-jarvis` ConfirmationManager.
 */
@Composable
fun RiskConfirmationDialog(
    pending: PendingConfirmation,
    onConfirm: () -> Unit,
    onDeny: () -> Unit,
) {
    val accent = if (pending.risk == ActionRisk.HIGH) AlertRed else ThermalAmber
    AlertDialog(
        onDismissRequest = onDeny,
        containerColor = DeepSlate,
        title = {
            Text(
                text = pending.title,
                color = accent,
                style = MaterialTheme.typography.titleLarge,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Comandă: ${pending.command}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = pending.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = VoidObsidian),
                modifier = Modifier.testTag("risk_confirm_button"),
            ) {
                Text("Confirmă")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDeny,
                modifier = Modifier.testTag("risk_deny_button"),
            ) {
                Text("Anulează", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}

/**
 * Siri-Level Android System Integration Card:
 * - NotificationListener RemoteInput Direct Reply (send WhatsApp/SMS/Telegram while PIN-locked!)
 * - Lockscreen Action Queue (auto-executes queued commands immediately on unlock)
 * - Two-Stage Eco DSP Acoustic VAD Gate (skips neural/STT CPU load during silence)
 * - 1-tap Play-compliant system shortcuts (Notification Access, Battery Optimization, Accessibility, Offline Voice)
 */
@Composable
fun SiriLevelSystemCard(
    state: JarvisUiState,
    onOpenNotificationAccess: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenVoiceInputSettings: () -> Unit,
) {
    val allReady = state.notificationReplyConnected && state.batteryOptimizationExempt && state.accessibilityConnected
    SectionCard(
        title = "Mod Nivel Siri — Ecran Blocat & Eco DSP",
        icon = Icons.Default.Lock,
        statusText = if (allReady) "NIVEL MAXIM" else "CONFIGURARE 1-TAP",
        statusColor = if (allReady) NominalGreen else ThermalAmber,
    ) {
        Text(
            text = "1) Direct Reply trimite răspunsuri pe WhatsApp/SMS/Telegram în fundal chiar și cu ecranul blocat cu PIN. " +
                "2) Eco DSP VAD ține motorul neuronal adormit în liniște pentru a economisi bateria. " +
                "3) Comenzile fără notificare activă se execută automat la deblocare.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Live DSP & Lockscreen Telemetry Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ElevatedPanel, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Eco DSP VAD", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    text = if (state.vadCpuSavedPercent > 0) "${state.vadCpuSavedPercent}% CPU economisit" else state.vadPowerProfile,
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricCyan,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "Direct Reply: ${state.activeDirectReplyCount} active",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.activeDirectReplyCount > 0) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Coadă PIN: ${state.lockscreenQueuedCount} în așteptare",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (state.lockscreenQueuedCount > 0) ThermalAmber else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onOpenNotificationAccess,
                border = BorderStroke(
                    1.dp,
                    if (state.notificationReplyConnected) NominalGreen else ThermalAmber,
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("siri_setup_notification_reply"),
            ) {
                Text(
                    text = if (state.notificationReplyConnected) "Direct Reply ✓" else "Direct Reply (PIN)",
                    color = if (state.notificationReplyConnected) NominalGreen else ThermalAmber,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = onOpenBatterySettings,
                border = BorderStroke(
                    1.dp,
                    if (state.batteryOptimizationExempt) NominalGreen else ThermalAmber,
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("siri_setup_battery_exempt"),
            ) {
                Text(
                    text = if (state.batteryOptimizationExempt) "Baterie Fundal ✓" else "Fără Limite Bat.",
                    color = if (state.batteryOptimizationExempt) NominalGreen else ThermalAmber,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onOpenAccessibilitySettings,
                border = BorderStroke(
                    1.dp,
                    if (state.accessibilityConnected) NominalGreen else PanelBorder,
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("siri_setup_accessibility"),
            ) {
                Text(
                    text = if (state.accessibilityConnected) "Auto-Trimite ✓" else "Accesibilitate",
                    color = if (state.accessibilityConnected) NominalGreen else ElectricCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = onOpenVoiceInputSettings,
                border = BorderStroke(1.dp, PanelBorder),
                modifier = Modifier
                    .weight(1f)
                    .testTag("siri_setup_voice_offline"),
            ) {
                Text(
                    text = "Voce RO Offline",
                    color = ElectricCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Complete 6-Feature Offline Siri-Killer Suite Card:
 * 1) Proactive Hands-Free / Driving Mode (auto-reads incoming WhatsApp/SMS/Telegram & accepts voice replies)
 * 2) Acoustic Phone Finder ("Jarvis, unde ești?") + Real Accelerometer Sentry Mode
 * 3) Offline ML Kit Vision HUD (OCR Text & QR Scanner -> Direct 256D Vector RAG)
 * 4) Instant Screen Audiobook Reader ("citește articolul" / "continuă citirea")
 * 5) Custom Voice Macros ("Când spun X, fă A + B + C") + Multi-Command Voice Chaining
 */
@Composable
fun SiriKillerSuiteCard(
    state: JarvisUiState,
    onToggleDrivingMode: () -> Unit,
    onToggleBluetoothAutoHandsFree: () -> Unit,
    onToggleSentryMode: () -> Unit,
    onTriggerPhoneFinder: () -> Unit,
    onStopPhoneFinder: () -> Unit,
    onOpenVisionOcr: () -> Unit,
    onOpenVisionQr: () -> Unit,
    onOpenBiometricScanner: () -> Unit,
    onReadArticle: () -> Unit,
    onSaveMacro: (trigger: String, rawSteps: String) -> Unit,
    onRunMacro: (VoiceMacro) -> Unit,
    onDeleteMacro: (String) -> Unit,
) {
    var macroTrigger by remember { mutableStateOf("") }
    var macroSteps by remember { mutableStateOf("") }

    val activeBadges = buildList {
        if (state.bluetoothAudioConnected) {
            add("BT: ${(state.bluetoothDeviceName ?: "CĂȘTI").take(14).uppercase()}")
        }
        if (state.proactiveDrivingMode) add("ȘOFAT")
        if (state.sentryModeArmed) add("SANTINELĂ")
        if (state.phoneFinderActive) add("SONAR")
    }

    SectionCard(
        title = "Pachet Complet Siri-Killer (100% Local)",
        icon = Icons.Default.Star,
        statusText = if (activeBadges.isEmpty()) "6 MODULE GATA" else activeBadges.joinToString(" • "),
        statusColor = when {
            state.sentryModeArmed || state.phoneFinderActive -> AlertRed
            state.bluetoothAudioConnected || state.proactiveDrivingMode -> NominalGreen
            else -> NominalGreen
        },
    ) {
        Text(
            text = "Înlănțuire comenzi multiple, Mod Șofat & Auto Bluetooth Căști/Mașină, Găsire Telefon + Santinelă Accelerometru, Tricorder Biometric PPG (Puls & Stres), Ochi Offline OCR/QR → RAG și Macro-uri Vocale.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(10.dp))

        ToggleRow(
            label = "Mod Șofat Proactiv (Hands-Free)",
            subtitle = "Anunță vocal automat mesajele noi WhatsApp/SMS/Telegram; răspunzi cu «da, spune-i că...».",
            checked = state.proactiveDrivingMode,
            onCheckedChange = { onToggleDrivingMode() },
            testTag = "switch_proactive_driving_mode",
        )
        HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(vertical = 8.dp))
        ToggleRow(
            label = "Auto Hands-Free Bluetooth (Căști / Mașină)",
            subtitle = if (state.bluetoothAudioConnected) {
                val micTag = if (state.bluetoothHasMic) "cu microfon" else "doar redare audio"
                "Conectat la «${state.bluetoothDeviceName ?: "Bluetooth"}» ($micTag). Armează automat Modul Șofat și direcționează microfonul la dictare."
            } else {
                "La conectarea căștilor TWS sau a sistemului auto BT, armează automat anunțurile vocale și folosește microfonul căștii doar la dictare."
            },
            checked = state.bluetoothAutoHandsFree,
            onCheckedChange = { onToggleBluetoothAutoHandsFree() },
            testTag = "switch_bluetooth_auto_hands_free",
        )
        HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(vertical = 8.dp))
        ToggleRow(
            label = "Mod Santinelă (Accelerometru Anti-Mișcare)",
            subtitle = "Se armează în 3s pe masă; dacă cineva ridică telefonul, declanșează alarma vocală și blițul LED.",
            checked = state.sentryModeArmed,
            onCheckedChange = { onToggleSentryMode() },
            testTag = "switch_sentry_mode",
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Quick Hardware & Offline Vision Launchers
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = { if (state.phoneFinderActive) onStopPhoneFinder() else onTriggerPhoneFinder() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.phoneFinderActive) AlertRed else ThermalAmber,
                    contentColor = VoidObsidian,
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("button_phone_finder"),
            ) {
                Text(
                    text = if (state.phoneFinderActive) "Oprește Sonar" else "Unde ești?",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = onReadArticle,
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.7f)),
                modifier = Modifier
                    .weight(1f)
                    .testTag("button_read_article"),
            ) {
                Text("Audiobook Ecran", color = ElectricCyan, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                onClick = onOpenVisionOcr,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = VoidObsidian),
                modifier = Modifier
                    .weight(1f)
                    .testTag("button_vision_ocr"),
            ) {
                Text("Ochi OCR → RAG", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onOpenVisionQr,
                border = BorderStroke(1.dp, NominalGreen.copy(alpha = 0.75f)),
                modifier = Modifier
                    .weight(1f)
                    .testTag("button_vision_qr"),
            ) {
                Text("Scaner QR Offline", color = NominalGreen, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Button(
            onClick = onOpenBiometricScanner,
            colors = ButtonDefaults.buttonColors(
                containerColor = AlertRed,
                contentColor = Color.White,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("button_biometric_tricorder"),
        ) {
            Text(
                text = "Tricorder Biometric PPG (Puls • HRV • Stres)",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        state.lastBiometricSummary?.let { bio ->
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Ultima scanare: ${bio.formatCompactBadge()}",
                style = MaterialTheme.typography.labelMedium,
                color = NominalGreen,
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = PanelBorder)
        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "Macro-uri Vocale Personalizate («Când spun X, fă A + B + C»):",
            style = MaterialTheme.typography.labelLarge,
            color = ElectricCyan,
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = macroTrigger,
            onValueChange = { macroTrigger = it },
            placeholder = { Text("Frază vocală (ex: merg la sală)") },
            singleLine = true,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = ElectricCyan,
                unfocusedBorderColor = PanelBorder,
                focusedContainerColor = VoidObsidian,
                unfocusedContainerColor = VoidObsidian,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("macro_trigger_input"),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = macroSteps,
                onValueChange = { macroSteps = it },
                placeholder = { Text("Pași (ex: volum 80, pune rock pe Spotify)") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = PanelBorder,
                    focusedContainerColor = VoidObsidian,
                    unfocusedContainerColor = VoidObsidian,
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("macro_steps_input"),
            )
            Button(
                onClick = {
                    if (macroTrigger.isNotBlank() && macroSteps.isNotBlank()) {
                        onSaveMacro(macroTrigger.trim(), macroSteps.trim())
                        macroTrigger = ""
                        macroSteps = ""
                    }
                },
                enabled = macroTrigger.isNotBlank() && macroSteps.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = NominalGreen, contentColor = VoidObsidian),
                modifier = Modifier.testTag("save_macro_button"),
            ) {
                Text("Salvează")
            }
        }

        if (state.voiceMacros.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.voiceMacros.forEach { macro ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ElevatedPanel, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "«${macro.triggerPhrase}»",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = macro.steps.joinToString(" → "),
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { onRunMacro(macro) },
                            modifier = Modifier
                                .size(38.dp)
                                .testTag("run_macro_${macro.id}"),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Execută macro ${macro.triggerPhrase}", tint = NominalGreen)
                        }
                        IconButton(
                            onClick = { onDeleteMacro(macro.id) },
                            modifier = Modifier
                                .size(38.dp)
                                .testTag("delete_macro_${macro.id}"),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Șterge macro ${macro.triggerPhrase}", tint = AlertRed)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Safety & Background Services Card (RiskClassifier + WakeWordForegroundService + Gesture Activity Mode).
 */
@Composable
fun VendorSafetyAndGestureCard(
    state: JarvisUiState,
    onToggleAutoApproveMedium: () -> Unit,
    onToggleBackgroundWakeService: () -> Unit,
    onSelectGestureMode: (GestureActivityMode) -> Unit,
) {
    SectionCard(
        title = "Siguranță, Fundal & Moduri Gesturi",
        icon = Icons.Default.Lock,
        statusText = if (state.backgroundWakeServiceRunning) "FUNDAL ACTIV" else "PROTECȚIE OK",
        statusColor = if (state.backgroundWakeServiceRunning) NominalGreen else ElectricCyan,
    ) {
        ToggleRow(
            label = "Auto-aprobă acțiuni risc mediu",
            subtitle = "Acțiunile cu risc ridicat (apeluri, SMS, ștergere memorie, PC LAN) cer ÎNTOTDEAUNA confirmare.",
            checked = state.autoApproveMediumRisk,
            onCheckedChange = { onToggleAutoApproveMedium() },
            testTag = "switch_auto_approve_medium",
        )
        HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(vertical = 8.dp))
        ToggleRow(
            label = "Serviciu Wake Word în fundal (Android FGS)",
            subtitle = "Ascultă Sherpa-ONNX KWS în fundal și deschide automat Holograma AI la comanda vocală.",
            checked = state.backgroundWakeServiceRunning,
            onCheckedChange = { onToggleBackgroundWakeService() },
            testTag = "switch_background_wake_fgs",
        )
        HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(vertical = 10.dp))
        Text(
            text = "Mod activitate Air Touch (Gesturi mână):",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(GestureActivityMode.entries) { mode ->
                val selected = state.gestureActivityMode == mode
                FilterChip(
                    selected = selected,
                    onClick = { onSelectGestureMode(mode) },
                    label = { Text(mode.labelRo, style = MaterialTheme.typography.labelSmall) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = CyanMuted,
                        selectedLabelColor = ElectricCyan,
                        containerColor = ElevatedPanel,
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.testTag("gesture_mode_${mode.name.lowercase()}"),
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = state.gestureActivityMode.summaryRo,
            style = MaterialTheme.typography.labelSmall,
            color = ElectricCyan,
        )
    }
}

/**
 * Automated Local Triggers & Routines Card ported from `vendor/android-jarvis` TriggerEngine.
 */
@Composable
fun VendorTriggersCard(
    state: JarvisUiState,
    onAddTrigger: (String, TriggerType, String, String) -> Unit,
    onToggleTrigger: (String) -> Unit,
    onDeleteTrigger: (String) -> Unit,
    onRunTriggerNow: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(TriggerType.BATTERY_LOW) }
    var condValue by remember { mutableStateOf("20") }
    var command by remember { mutableStateOf("briefing") }

    SectionCard(
        title = "Triggere & Rutine Automate Locale",
        icon = Icons.Default.Notifications,
        statusText = "${state.triggerRules.count { it.enabled }}/${state.triggerRules.size} ACTIVE",
        statusColor = if (state.triggerRules.any { it.enabled }) NominalGreen else ElectricCyan,
    ) {
        Text(
            text = "Rulează automat comenzi sigure când bateria scade, telefonul se încarcă sau la o oră zilnică.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(TriggerType.entries) { t ->
                FilterChip(
                    selected = selectedType == t,
                    onClick = {
                        selectedType = t
                        condValue = when (t) {
                            TriggerType.BATTERY_LOW -> "20"
                            TriggerType.TIME_DAILY -> "08:00"
                            TriggerType.CHARGING -> "on"
                        }
                    },
                    label = { Text(t.labelRo, style = MaterialTheme.typography.labelSmall) },
                    modifier = Modifier.testTag("trigger_type_${t.name.lowercase()}"),
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("Nume regulă") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = PanelBorder,
                    focusedContainerColor = VoidObsidian,
                    unfocusedContainerColor = VoidObsidian,
                ),
                modifier = Modifier.weight(1f).testTag("trigger_name_input"),
            )
            OutlinedTextField(
                value = condValue,
                onValueChange = { condValue = it },
                placeholder = { Text(if (selectedType == TriggerType.TIME_DAILY) "08:00" else "20") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = PanelBorder,
                    focusedContainerColor = VoidObsidian,
                    unfocusedContainerColor = VoidObsidian,
                ),
                modifier = Modifier.width(96.dp).testTag("trigger_cond_input"),
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                placeholder = { Text("Comandă (ex: briefing, senzori)") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = PanelBorder,
                    focusedContainerColor = VoidObsidian,
                    unfocusedContainerColor = VoidObsidian,
                ),
                modifier = Modifier.weight(1f).testTag("trigger_cmd_input"),
            )
            Button(
                onClick = {
                    onAddTrigger(name, selectedType, condValue, command)
                    name = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = VoidObsidian),
                modifier = Modifier.testTag("add_trigger_button"),
            ) {
                Text("Adaugă")
            }
        }

        if (state.triggerRules.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.triggerRules.forEach { rule ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ElevatedPanel, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rule.name,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${rule.type.labelRo}: ${rule.conditionValue} → ${rule.command}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(
                            onClick = { onRunTriggerNow(rule.id) },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Rulează acum", tint = NominalGreen)
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { onToggleTrigger(rule.id) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = VoidObsidian,
                                checkedTrackColor = ElectricCyan,
                            ),
                        )
                        IconButton(
                            onClick = { onDeleteTrigger(rule.id) },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "Șterge regulă", tint = AlertRed)
                        }
                    }
                }
            }
        }

        if (state.triggerLog.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Jurnal triggere: " + state.triggerLog.take(3).joinToString(" | ") {
                    "${it.timestamp} ${it.triggerName} (${it.detail})"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Behavioral Habit & Contact Intelligence Card ported from `vendor/open-jarvis` Graphify AnalysisEngine.
 */
@Composable
fun VendorGraphifyCard(
    state: JarvisUiState,
    onAnalyzeHabits: () -> Unit,
) {
    val snap = state.graphifySnapshot
    SectionCard(
        title = "Graphify — Inteligență Obiceiuri Locale",
        icon = Icons.Default.Star,
        statusText = "${snap.patterns.size} TIPARE",
        statusColor = if (snap.patterns.isNotEmpty()) NominalGreen else ElectricCyan,
    ) {
        Text(
            text = snap.nextPrediction
                ?: "Detectează automat secvențe repetitive de 3 comenzi, ore de vârf și contacte frecvente 100% offline.",
            style = MaterialTheme.typography.bodyMedium,
            color = if (snap.nextPrediction != null) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (snap.patterns.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            snap.patterns.take(4).forEach { p ->
                Text(
                    text = "• ${p.sequence}  (${(p.confidence * 100).toInt()}%, x${p.occurrences})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        if (snap.contacts.isNotEmpty()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Contacte frecvente: " + snap.contacts.take(4).joinToString(", ") {
                    "${it.name} (${it.method} ×${it.count})"
                },
                style = MaterialTheme.typography.labelSmall,
                color = ElectricCyan,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedButton(
            onClick = onAnalyzeHabits,
            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("graphify_analyze_button"),
        ) {
            Text("Analizează & actualizează tipare Graphify")
        }
    }
}
