package com.xilon.jarvis.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xilon.jarvis.R
import com.xilon.jarvis.ui.theme.AlertRed
import com.xilon.jarvis.ui.theme.CyanMuted
import com.xilon.jarvis.ui.theme.DeepSlate
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.ElevatedPanel
import com.xilon.jarvis.ui.theme.NominalGreen
import com.xilon.jarvis.ui.theme.PanelBorder
import com.xilon.jarvis.ui.theme.ThermalAmber
import com.xilon.jarvis.ui.theme.VoidObsidian

private val QuickCommands = listOf(
    "hologramă" to "Hologramă",
    "piramidă 4x" to "Piramidă 4X",
    "briefing" to "Briefing",
    "senzori" to "Senzori",
    "tipare" to "Graphify",
    "sarcini" to "Sarcini",
    "mod focus" to "Focus 25m",
    "lanterna" to "Lanternă",
    "ajutor" to "Ajutor",
    "ora" to "Ora",
    "data" to "Data",
    "baterie" to "Baterie",
    "ram" to "RAM",
    "stocare" to "Stocare",
    "rețea" to "Rețea",
    "memorie" to "Memorie",
    "clipboard" to "Clipboard",
    "profil dispozitiv" to "Profil",
    "platforme" to "Platforme",
    "lista aplicații" to "Aplicații",
    "abilități" to "Abilități",
    "jurnal sarcini" to "Jurnal",
    "graf abilități" to "Graf",
)

@Composable
fun ConsoleScreen(
    state: JarvisUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onQuickCommand: (String) -> Unit,
    onStartMic: () -> Unit,
    onPickVisionPhoto: () -> Unit,
    onOpenVoiceMode: () -> Unit,
    onOpenHologramMode: () -> Unit,
    onStopAll: () -> Unit,
    onRefreshTelemetry: () -> Unit,
    onClearChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val lastMsgStreaming = state.messages.lastOrNull()?.isStreaming == true
    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }
    LaunchedEffect(lastMsgStreaming, state.messages.lastOrNull()?.text?.length) {
        if (lastMsgStreaming && state.messages.isNotEmpty()) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            if (lastVisible >= state.messages.lastIndex - 2) {
                listState.scrollToItem(state.messages.lastIndex)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A1224), VoidObsidian, VoidObsidian)
                )
            ),
    ) {
        TelemetryHeader(
            state = state,
            onOpenVoiceMode = onOpenVoiceMode,
            onOpenHologramMode = onOpenHologramMode,
            onStopAll = onStopAll,
            onRefreshTelemetry = onRefreshTelemetry,
            onClearChat = onClearChat,
            onShowHelp = { onQuickCommand("ajutor") },
        )

        AnimatedVisibility(visible = state.wakeActive) {
            Surface(
                color = CyanMuted.copy(alpha = 0.35f),
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("console_wake_banner"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size((8f + state.wakeRmsLevel * 6f).dp)
                            .clip(CircleShape)
                            .background(if (state.wakeRmsLevel > 0.25f) NominalGreen else ElectricCyan),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "WAKE WORD ACTIV • ${state.wakeEngineLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Spune „${state.wakeKeywordsText}” pentru activare hands-free",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    AssistChip(
                        onClick = onStopAll,
                        label = { Text("Oprește", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.testTag("console_wake_stop_chip"),
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("console_transcript_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(state.messages, key = { it.id }) { message ->
                MessageBubble(message = message, assistantName = state.assistantName)
            }
        }

        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(QuickCommands) { (cmd, label) ->
                AssistChip(
                    onClick = { onQuickCommand(cmd) },
                    enabled = !state.busy,
                    label = {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = DeepSlate,
                        labelColor = MaterialTheme.colorScheme.primary,
                    ),
                    border = BorderStroke(1.dp, PanelBorder),
                    modifier = Modifier.testTag("quick_cmd_${cmd.replace(' ', '_')}"),
                )
            }
        }

        CommandInputBar(
            input = state.inputText,
            busy = state.busy,
            visionReady = state.visionProjectorLoaded,
            onInputChange = onInputChange,
            onSend = onSend,
            onStartMic = onStartMic,
            onPickVisionPhoto = onPickVisionPhoto,
            onOpenVoiceMode = onOpenVoiceMode,
            onStopAll = onStopAll,
        )
    }
}

@Composable
private fun TelemetryHeader(
    state: JarvisUiState,
    onOpenVoiceMode: () -> Unit,
    onOpenHologramMode: () -> Unit,
    onStopAll: () -> Unit,
    onRefreshTelemetry: () -> Unit,
    onClearChat: () -> Unit,
    onShowHelp: () -> Unit,
) {
    val hasActiveSensors = state.busy || state.wakeActive || state.airTouchActive || state.recordingDemo
    Surface(
        color = DeepSlate.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, PanelBorder),
        shape = RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(if (state.modelLoaded) NominalGreen else ElectricCyan),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = state.modelStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    AssistChip(
                        onClick = onOpenHologramMode,
                        label = {
                            Text(
                                text = "Hologramă",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = CyanMuted,
                            labelColor = ElectricCyan,
                        ),
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.7f)),
                        modifier = Modifier.testTag("header_hologram_button"),
                    )

                    FilledTonalIconButton(
                        onClick = onOpenVoiceMode,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = CyanMuted,
                            contentColor = ElectricCyan,
                        ),
                        modifier = Modifier.testTag("header_voice_mode_button"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_waveform),
                            contentDescription = stringResource(R.string.action_voice_live),
                        )
                    }

                    IconButton(
                        onClick = onShowHelp,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("header_help_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Lista comenzilor",
                            tint = ElectricCyan,
                        )
                    }

                    IconButton(
                        onClick = onClearChat,
                        enabled = !state.busy,
                        modifier = Modifier.testTag("clear_chat_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Șterge conversația",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    IconButton(
                        onClick = onRefreshTelemetry,
                        modifier = Modifier.testTag("refresh_telemetry_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Actualizează telemetria",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    AnimatedVisibility(visible = hasActiveSensors) {
                        FilledIconButton(
                            onClick = onStopAll,
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = AlertRed,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier.testTag("header_stop_button"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_stop),
                                contentDescription = stringResource(R.string.action_stop),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TelemetryPill(
                    icon = Icons.Default.CheckCircle,
                    label = state.telemetry.batteryPercent?.let { "BAT $it%" } ?: "BAT N/A",
                    tint = NominalGreen,
                    modifier = Modifier.weight(1f),
                )
                TelemetryPill(
                    icon = Icons.Default.Star,
                    label = "${state.telemetry.availRamMiB} MiB",
                    tint = ElectricCyan,
                    modifier = Modifier.weight(1f),
                )
                val thermalColor = when (state.telemetry.thermalStatus) {
                    "severe", "critical" -> AlertRed
                    "moderate" -> ThermalAmber
                    else -> NominalGreen
                }
                TelemetryPill(
                    icon = Icons.Default.Warning,
                    label = state.telemetry.thermalStatus.uppercase(),
                    tint = thermalColor,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TelemetryPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedPanel)
            .border(1.dp, PanelBorder, RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, assistantName: String) {
    when (message.role) {
        MessageRole.SYSTEM -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    color = ElevatedPanel.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, PanelBorder.copy(alpha = 0.7f)),
                    modifier = Modifier.widthIn(max = 520.dp),
                ) {
                    SelectionContainer {
                        Text(
                            text = message.text,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
        MessageRole.USER -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Surface(
                    color = CyanMuted,
                    shape = RoundedCornerShape(topStart = 18.dp, topEnd = 4.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.widthIn(max = 320.dp),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                        SelectionContainer {
                            Text(
                                text = message.text,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "TU • ${message.timestamp}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan.copy(alpha = 0.8f),
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                }
            }
        }
        MessageRole.ASSISTANT -> {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.CenterStart,
            ) {
                Surface(
                    color = DeepSlate,
                    shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
                    border = BorderStroke(1.dp, PanelBorder),
                    modifier = Modifier.widthIn(max = 360.dp),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = assistantName.uppercase(java.util.Locale.ROOT),
                                style = MaterialTheme.typography.labelMedium,
                                color = ElectricCyan,
                            )
                            Text(
                                text = message.timestamp,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (message.isStreaming) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 2.dp,
                                    color = ElectricCyan,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        SelectionContainer {
                            Text(
                                text = message.text.ifEmpty { "Generez răspuns local..." },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommandInputBar(
    input: String,
    busy: Boolean,
    visionReady: Boolean,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStartMic: () -> Unit,
    onPickVisionPhoto: () -> Unit,
    onOpenVoiceMode: () -> Unit,
    onStopAll: () -> Unit,
) {
    Surface(
        color = DeepSlate,
        border = BorderStroke(1.dp, PanelBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilledTonalIconButton(
                onClick = onStartMic,
                enabled = !busy,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ElevatedPanel,
                    contentColor = ElectricCyan,
                ),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("mic_offline_button"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_mic),
                    contentDescription = stringResource(R.string.action_mic_offline),
                )
            }

            FilledTonalIconButton(
                onClick = onPickVisionPhoto,
                enabled = !busy,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = if (visionReady) CyanMuted else ElevatedPanel,
                    contentColor = if (visionReady) NominalGreen else ElectricCyan,
                ),
                modifier = Modifier
                    .size(48.dp)
                    .testTag("vision_photo_button"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_vision_camera),
                    contentDescription = "Analizează o poză offline cu Vision AI",
                )
            }

            OutlinedTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier
                    .weight(1f)
                    .testTag("command_input_field"),
                placeholder = {
                    Text(
                        text = stringResource(R.string.hint_command),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                maxLines = 3,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = PanelBorder,
                    focusedContainerColor = VoidObsidian,
                    unfocusedContainerColor = VoidObsidian,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
            )

            if (busy) {
                FilledIconButton(
                    onClick = onStopAll,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = AlertRed,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("input_stop_button"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_stop),
                        contentDescription = stringResource(R.string.action_stop),
                    )
                }
            } else if (input.isBlank()) {
                FilledIconButton(
                    onClick = onOpenVoiceMode,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = ElectricCyan,
                        contentColor = VoidObsidian,
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("input_voice_live_button"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_waveform),
                        contentDescription = stringResource(R.string.action_voice_live),
                    )
                }
            } else {
                FilledIconButton(
                    onClick = onSend,
                    enabled = input.isNotBlank(),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = ElectricCyan,
                        contentColor = VoidObsidian,
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("send_command_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.action_send),
                    )
                }
            }
        }
    }
}
