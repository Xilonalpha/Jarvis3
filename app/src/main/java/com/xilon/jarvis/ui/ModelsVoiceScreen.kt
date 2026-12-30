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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xilon.jarvis.LlmPreferences
import com.xilon.jarvis.R
import com.xilon.jarvis.ui.theme.CyanMuted
import com.xilon.jarvis.ui.theme.DeepSlate
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.ElevatedPanel
import com.xilon.jarvis.ui.theme.NominalGreen
import com.xilon.jarvis.ui.theme.PanelBorder
import com.xilon.jarvis.ui.theme.ThermalAmber
import com.xilon.jarvis.ui.theme.VoidObsidian

import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import com.xilon.jarvis.ui.theme.AlertRed
import java.util.Locale

@Composable
fun ModelsVoiceScreen(
    state: JarvisUiState,
    onPickGguf: () -> Unit,
    onPickMmproj: () -> Unit,
    onImportTxt: () -> Unit,
    onSetSpeakReplies: (Boolean) -> Unit,
    onToggleRomanianNeural: () -> Unit,
    onTestRomanianNeural: () -> Unit,
    onImportKokoroZip: () -> Unit,
    onToggleKokoroEn: () -> Unit,
    onTestKokoro: () -> Unit,
    onTogglePreferSherpaStt: () -> Unit,
    onToggleWakeWord: () -> Unit,
    onSaveWakeKeywords: (String) -> Unit,
    onSetWakeThreshold: (Float) -> Unit,
    onToggleWakeLaunchVoiceMode: () -> Unit,
    onToggleWakeAutoRearm: () -> Unit,
    onImportKwsZip: () -> Unit,
    onStartNeuralSpeech: () -> Unit,
    onImportOnnxModel: () -> Unit,
    onImportGestureModel: () -> Unit,
    onCheckVoiceModels: () -> Unit,
    onOpenDownloadUrl: (String) -> Unit,
    onCopyDownloadUrl: (HfModelEntry) -> Unit,
    onDirectDownload: (HfModelEntry) -> Unit,
    onCancelDownload: () -> Unit,
    onHfSearchQueryChange: (String) -> Unit,
    onSearchHf: () -> Unit,
    onSaveLlmPreferences: (LlmPreferences) -> Unit,
    onSetAssistantName: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedCategory by remember { mutableStateOf(HfModelCategory.ALL) }
    val ramRecommended = remember(state.telemetry.totalRamMiB) {
        HuggingFaceCatalog.recommendedGgufForRam(state.telemetry.totalRamMiB)
    }
    val filteredModels = remember(selectedCategory) {
        if (selectedCategory == HfModelCategory.ALL) {
            HuggingFaceCatalog.entries
        } else {
            HuggingFaceCatalog.entries.filter { it.category == selectedCategory }
        }
    }

    var assistantNameDraft by remember(state.assistantName) { mutableStateOf(state.assistantName) }
    var systemPrompt by remember(state.llmPreferences.systemPrompt) { mutableStateOf(state.llmPreferences.systemPrompt) }
    var maxTokens by remember(state.llmPreferences.maxTokens) { mutableIntStateOf(state.llmPreferences.maxTokens) }
    var contextPreset by remember(state.llmPreferences.contextPreset) { mutableIntStateOf(state.llmPreferences.contextPreset) }
    var wakeKeywordsDraft by remember(state.wakeKeywordsText) { mutableStateOf(state.wakeKeywordsText) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(VoidObsidian)
            .testTag("models_voice_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text(
                text = "Modele Locale & Voce",
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Inferență 100% locală pe dispozitiv — descărcare directă Hugging Face și configurare LLM.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item {
            SectionCard(
                title = "Motor LLM & Vision VLM (llama.cpp)",
                icon = Icons.Default.Star,
                statusText = when {
                    state.modelLoaded && state.visionProjectorLoaded -> "LLM + VISION"
                    state.modelLoaded -> "LLM ACTIV"
                    else -> "NEÎNCĂRCAT"
                },
                statusColor = if (state.modelLoaded) NominalGreen else ThermalAmber,
            ) {
                Text(
                    text = state.modelStatus,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Backend Hardware: ${state.hardwareBackendSummary}",
                    style = MaterialTheme.typography.labelSmall,
                    color = ElectricCyan,
                    modifier = Modifier
                        .background(CyanMuted.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Dispozitiv: ${state.telemetry.deviceModel.ifBlank { "Android" }} • ${state.telemetry.totalRamMiB / 1024} GB RAM • ${state.telemetry.cores} nuclee • ${state.telemetry.abi}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (state.visionProjectorLoaded) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Proiector Vision VLM activ: ${state.visionProjectorName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NominalGreen,
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = onPickGguf,
                        enabled = !state.busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("select_gguf_button"),
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_upload), contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Importă GGUF", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onPickMmproj,
                        enabled = !state.busy && state.modelLoaded,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("select_mmproj_button"),
                    ) {
                        Text("Importă mmproj", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        if (state.activeDownload != null) {
            item {
                val dl = state.activeDownload
                Card(
                    colors = CardDefaults.cardColors(containerColor = DeepSlate),
                    border = BorderStroke(1.5.dp, ElectricCyan),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("active_download_card"),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = dl.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ElectricCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = dl.stageLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "${dl.progressPercent}%",
                                style = MaterialTheme.typography.titleMedium,
                                color = NominalGreen,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (dl.progressPercent / 100f).coerceIn(0.02f, 1f) },
                            color = ElectricCyan,
                            trackColor = ElevatedPanel,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val statsText = if (dl.totalMiB > 0f) {
                                String.format(
                                    Locale.US,
                                    "%.1f / %.1f MiB • %.1f MB/s",
                                    dl.downloadedMiB,
                                    dl.totalMiB,
                                    dl.speedMBps,
                                )
                            } else {
                                String.format(Locale.US, "%.1f MiB descărcați...", dl.downloadedMiB)
                            }
                            Text(
                                text = statsText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            OutlinedButton(
                                onClick = onCancelDownload,
                                border = BorderStroke(1.dp, AlertRed.copy(alpha = 0.7f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("cancel_download_button"),
                            ) {
                                Text("Anulează", color = AlertRed, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Hub Modele Direct în Aplicație (HuggingFace)",
                icon = Icons.Default.Build,
                statusText = "1-TAP AUTO",
                statusColor = NominalGreen,
            ) {
                Text(
                    text = "Descărcare și activare automată direct în memoria aplicației — zero copiere manuală de fișiere!",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))

                // Automatic RAM-based recommendation spotlight (PocketPal AI / ToolNeuron style)
                Card(
                    colors = CardDefaults.cardColors(containerColor = CyanMuted.copy(alpha = 0.28f)),
                    border = BorderStroke(1.dp, NominalGreen.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ram_recommended_spotlight"),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val ramGbLabel = (state.telemetry.totalRamMiB / 1024L).coerceAtLeast(1L)
                        Text(
                            text = "RECOMANDARE AUTOMATĂ PENTRU ${ramGbLabel} GB RAM",
                            style = MaterialTheme.typography.labelSmall,
                            color = NominalGreen,
                        )
                        Text(
                            text = "${ramRecommended.name} (${ramRecommended.approxSize})",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = ramRecommended.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { onDirectDownload(ramRecommended) },
                            enabled = state.activeDownload == null && !state.busy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = NominalGreen,
                                contentColor = VoidObsidian,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("install_ram_recommended_button"),
                        ) {
                            Icon(painter = painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Instalează și Activează Recomandatul")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Căutare Live Hugging Face (orice model GGUF / VLM):",
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricCyan,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = state.hfSearchQuery,
                        onValueChange = onHfSearchQueryChange,
                        singleLine = true,
                        placeholder = { Text("ex: Qwen3, Gemma, Qwen2-VL, Llama...") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = PanelBorder,
                            focusedContainerColor = VoidObsidian,
                            unfocusedContainerColor = VoidObsidian,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hf_search_input"),
                    )
                    Button(
                        onClick = onSearchHf,
                        enabled = !state.hfSearching && state.hfSearchQuery.trim().length >= 2,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier.testTag("hf_search_button"),
                    ) {
                        if (state.hfSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = VoidObsidian,
                            )
                        } else {
                            Icon(Icons.Default.Search, contentDescription = "Caută modele Hugging Face", modifier = Modifier.size(18.dp))
                        }
                    }
                }

                if (state.hfSearchResults.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Rezultate Live Hugging Face (${state.hfSearchResults.size}):",
                        style = MaterialTheme.typography.labelSmall,
                        color = NominalGreen,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.hfSearchResults.forEach { entry ->
                            HfModelDownloadCard(
                                entry = entry,
                                recommended = false,
                                installed = false,
                                busy = state.busy || state.activeDownload != null,
                                onDirectDownload = { onDirectDownload(entry) },
                                onOpenUrl = { onOpenDownloadUrl(entry.url) },
                                onCopyUrl = { onCopyDownloadUrl(entry) },
                                onQuickImport = onPickGguf,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(HfModelCategory.entries) { category ->
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = { selectedCategory = category },
                            label = {
                                Text(
                                    text = category.label,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanMuted,
                                selectedLabelColor = ElectricCyan,
                                containerColor = ElevatedPanel,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selectedCategory == category,
                                borderColor = PanelBorder,
                                selectedBorderColor = ElectricCyan,
                            ),
                            modifier = Modifier.testTag("hf_filter_${category.name.lowercase()}"),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    filteredModels.forEach { entry ->
                        val isRecommendedForDevice = entry.id == ramRecommended.id ||
                            (state.telemetry.deviceClass.isNotBlank() && entry.recommendedClasses.contains(state.telemetry.deviceClass))
                        val isEntryInstalled = when (entry.id) {
                            "piper_ro_mihai" -> state.romanianNeuralVoiceInstalled
                            "kokoro_tts" -> state.kokoroInstalled
                            "sherpa_whisper_tiny" -> state.sherpaSttInstalled
                            "sherpa_kws_zipformer" -> state.modelSnapshot.sherpaKwsReady
                            "onnx_multilingual_embedder" -> state.neuralEmbedderInstalled
                            "mediapipe_hand" -> state.gestureModelInstalled
                            "qwen2_vl_2b_vision" -> state.visionProjectorLoaded && state.visionProjectorName.contains("qwen", ignoreCase = true)
                            "gemma3_4b_vision" -> state.visionProjectorLoaded && state.visionProjectorName.contains("gemma", ignoreCase = true)
                            else -> false
                        }
                        HfModelDownloadCard(
                            entry = entry,
                            recommended = isRecommendedForDevice,
                            installed = isEntryInstalled,
                            busy = state.busy || state.activeDownload != null,
                            onDirectDownload = { onDirectDownload(entry) },
                            onOpenUrl = { onOpenDownloadUrl(entry.url) },
                            onCopyUrl = { onCopyDownloadUrl(entry) },
                            onQuickImport = {
                                when (entry.category) {
                                    HfModelCategory.LLM_GGUF, HfModelCategory.VISION_VLM -> onPickGguf()
                                    HfModelCategory.WAKE_WORD -> {
                                        if (entry.id == "sherpa_kws_zipformer") onImportKwsZip() else onImportOnnxModel()
                                    }
                                    HfModelCategory.SPEECH_TTS -> {
                                        if (entry.id == "kokoro_tts") onImportKokoroZip() else onImportOnnxModel()
                                    }
                                    HfModelCategory.GESTURES -> onImportGestureModel()
                                    HfModelCategory.ALL -> onPickGguf()
                                }
                            },
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Nume Asistent & Identitate Vocală",
                icon = Icons.Default.Star,
                statusText = state.assistantName.uppercase(Locale.ROOT),
                statusColor = NominalGreen,
            ) {
                Text(
                    text = "Alege orice nume dorești (nu doar Jarvis). Asistentul va răspunde la noul nume din altă cameră și se va prezenta cu el în conversații. Poți spune și vocal: „Schimbă-ți numele în Nova”.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = assistantNameDraft,
                        onValueChange = { assistantNameDraft = it },
                        singleLine = true,
                        placeholder = { Text("ex: Nova, Alex, Atlas, Elena...") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = PanelBorder,
                            focusedContainerColor = VoidObsidian,
                            unfocusedContainerColor = VoidObsidian,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("assistant_name_input"),
                    )
                    Button(
                        onClick = { onSetAssistantName(assistantNameDraft) },
                        enabled = assistantNameDraft.trim().length >= 2,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NominalGreen,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier.testTag("apply_assistant_name_button"),
                    ) {
                        Text("Aplică")
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(listOf("Jarvis", "Nova", "Alex", "Atlas", "Elena", "Xilon")) { presetName ->
                        val isSelected = state.assistantName.equals(presetName, ignoreCase = true)
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                assistantNameDraft = presetName
                                onSetAssistantName(presetName)
                            },
                            label = { Text(presetName, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanMuted,
                                selectedLabelColor = ElectricCyan,
                                containerColor = ElevatedPanel,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = PanelBorder,
                                selectedBorderColor = ElectricCyan,
                            ),
                            modifier = Modifier.testTag("assistant_name_preset_${presetName.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
            }
        }

        item {
            SectionCard(
                title = "Personalitate & Parametri LLM",
                icon = Icons.Default.Settings,
                statusText = "${maxTokens} TOK",
                statusColor = ElectricCyan,
            ) {
                Text(
                    text = "System Prompt (instrucțiunea de bază a asistentului local):",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    minLines = 2,
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = PanelBorder,
                        focusedContainerColor = VoidObsidian,
                        unfocusedContainerColor = VoidObsidian,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("system_prompt_input"),
                )
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Lungime maximă răspuns (tokeni):",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(192, 384, 512, 1024).forEach { value ->
                        FilterChip(
                            selected = maxTokens == value,
                            onClick = { maxTokens = value },
                            label = { Text("$value") },
                            modifier = Modifier.testTag("max_tokens_$value"),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Fereastră context (RAM):",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Auto", 1024 to "1024", 2048 to "2048", 4096 to "4096").forEach { (preset, label) ->
                        FilterChip(
                            selected = contextPreset == preset,
                            onClick = { contextPreset = preset },
                            label = { Text(label) },
                            modifier = Modifier.testTag("ctx_preset_$preset"),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = {
                        onSaveLlmPreferences(
                            LlmPreferences(
                                systemPrompt = systemPrompt,
                                maxTokens = maxTokens,
                                contextPreset = contextPreset,
                            )
                        )
                    },
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("save_llm_prefs_button"),
                ) {
                    Text("Salvează parametrii LLM")
                }
            }
        }

        item {
            SectionCard(
                title = "Documente Locale (RAG)",
                icon = Icons.Default.Info,
                statusText = "${state.knowledgeDocCount} FIȘIERE",
                statusColor = if (state.knowledgeDocCount > 0) NominalGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Text(
                    text = "Importă fișiere .txt (max. 20 documente, 256 KiB fiecare). Folosește în consolă comenzile „documente <termen>” sau „întreabă documentele <întrebare>”.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onImportTxt,
                    enabled = !state.busy,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_txt_button"),
                ) {
                    Icon(painter = painterResource(R.drawable.ic_upload), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.action_import_txt))
                }
            }
        }

        item {
            val piperEntry = remember { HuggingFaceCatalog.entries.first { it.id == "piper_ro_mihai" } }
            val kokoroEntry = remember { HuggingFaceCatalog.entries.first { it.id == "kokoro_tts" } }
            val ttsBadge = when {
                state.romanianNeuralVoiceInstalled && state.useRomanianNeuralVoice -> "NEURAL RO OK"
                state.kokoroInstalled && state.englishNeuralVoice -> "KOKORO EN OK"
                else -> "ANDROID HD TTS"
            }
            SectionCard(
                title = "Voce Neurală Naturală (ChatGPT-Style)",
                icon = Icons.Default.PlayArrow,
                statusText = ttsBadge,
                statusColor = if (state.romanianNeuralVoiceInstalled || state.kokoroInstalled) NominalGreen else ElectricCyan,
            ) {
                ToggleRow(
                    label = stringResource(R.string.label_offline_tts),
                    subtitle = "Motor activ: ${state.voiceEngineSummary}",
                    checked = state.speakReplies,
                    onCheckedChange = onSetSpeakReplies,
                    testTag = "switch_offline_tts",
                )
                HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(vertical = 8.dp))
                ToggleRow(
                    label = "Voce Neurală Română (Piper VITS)",
                    subtitle = if (state.romanianNeuralVoiceInstalled) {
                        "Instalat 100% offline • Streaming pe propoziții cu cadență naturală și sincronizare sferă."
                    } else {
                        "Neinstalat — apasă „Instalează RO” mai jos (~63 MB) pentru voce umană neurală offline."
                    },
                    checked = state.useRomanianNeuralVoice,
                    onCheckedChange = { onToggleRomanianNeural() },
                    testTag = "switch_piper_ro",
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!state.romanianNeuralVoiceInstalled) {
                        Button(
                            onClick = { onDirectDownload(piperEntry) },
                            enabled = !state.busy && state.activeDownload == null,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = VoidObsidian),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("install_piper_ro_button"),
                        ) {
                            Text("Instalează RO (63 MB)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    OutlinedButton(
                        onClick = onTestRomanianNeural,
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("test_piper_ro_button"),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test RO Neural")
                    }
                }
                HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(vertical = 8.dp))
                ToggleRow(
                    label = stringResource(R.string.label_kokoro_en),
                    subtitle = "Voce neurală Kokoro-82M multi-speaker pentru engleză.",
                    checked = state.englishNeuralVoice,
                    onCheckedChange = { onToggleKokoroEn() },
                    testTag = "switch_kokoro_en",
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!state.kokoroInstalled) {
                        OutlinedButton(
                            onClick = { onDirectDownload(kokoroEntry) },
                            enabled = !state.busy && state.activeDownload == null,
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("install_kokoro_button"),
                        ) {
                            Text("Instalează EN", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } else {
                        OutlinedButton(
                            onClick = onImportKokoroZip,
                            enabled = !state.busy,
                            border = BorderStroke(1.dp, PanelBorder),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("import_kokoro_button"),
                        ) {
                            Text("Importă ZIP")
                        }
                    }
                    OutlinedButton(
                        onClick = onTestKokoro,
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("test_kokoro_button"),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test EN")
                    }
                }
            }
        }

        item {
            val wakeStatusBadge = when {
                state.wakeActive -> "ASCULTĂ"
                state.modelSnapshot.sherpaKwsReady -> "SHERPA KWS OK"
                state.modelSnapshot.openWakeWordReady -> "OPENWAKEWORD OK"
                else -> "MOD VOCAL GATA"
            }
            val wakeBadgeColor = when {
                state.wakeActive -> ElectricCyan
                state.modelSnapshot.wakeReady -> NominalGreen
                else -> NominalGreen
            }
            SectionCard(
                title = "Wake Word Hands-Free",
                icon = Icons.Default.Notifications,
                statusText = wakeStatusBadge,
                statusColor = wakeBadgeColor,
            ) {
                ToggleRow(
                    label = stringResource(R.string.label_hey_jarvis),
                    subtitle = if (state.wakeActive) {
                        "Activ [${state.wakeEngineLabel}] — spune „${state.wakeKeywordsText}” pentru a porni AI-ul fără atingere."
                    } else {
                        "Detectare hands-free cu Eco DSP VAD silențios (plus suport opțional Sherpa-ONNX / openWakeWord)."
                    },
                    checked = state.wakeActive,
                    onCheckedChange = { onToggleWakeWord() },
                    testTag = "switch_hey_jarvis",
                )
                if (state.wakeActive) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ElevatedPanel, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "NIVEL MIC",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                        )
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { state.wakeRmsLevel.coerceIn(0.04f, 1f) },
                            color = if (state.wakeRmsLevel > 0.35f) NominalGreen else ElectricCyan,
                            trackColor = DeepSlate,
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .testTag("wake_rms_indicator"),
                        )
                    }
                }
                if (state.wakeStatusText.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = state.wakeStatusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan,
                        modifier = Modifier.testTag("wake_status_text"),
                    )
                }
                if (!state.wakeErrorText.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = state.wakeErrorText,
                        style = MaterialTheme.typography.labelSmall,
                        color = AlertRed,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(AlertRed.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("wake_error_text"),
                    )
                }
                if (!state.lastWakeKeyword.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Ultima activare: «${state.lastWakeKeyword}» (${state.wakeEngineLabel})",
                        style = MaterialTheme.typography.labelSmall,
                        color = NominalGreen,
                    )
                }
                HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(vertical = 10.dp))
                Text(
                    text = "Cuvinte de activare (separate prin virgulă):",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = wakeKeywordsDraft,
                        onValueChange = { wakeKeywordsDraft = it },
                        singleLine = true,
                        placeholder = { Text("HEY JARVIS, JARVIS") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = PanelBorder,
                            focusedContainerColor = VoidObsidian,
                            unfocusedContainerColor = VoidObsidian,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("wake_keywords_input"),
                    )
                    OutlinedButton(
                        onClick = { onSaveWakeKeywords(wakeKeywordsDraft) },
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                        modifier = Modifier.testTag("save_wake_keywords_button"),
                    ) {
                        Text("Salvează")
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Sensibilitate Sherpa KWS (prag detectare):",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0.35f to "Strict (0.35)",
                        0.25f to "Echilibrat (0.25)",
                        0.15f to "Sensibil (0.15)",
                    ).forEach { (value, label) ->
                        val isSelected = kotlin.math.abs(state.wakeThreshold - value) < 0.03f
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSetWakeThreshold(value) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanMuted,
                                selectedLabelColor = ElectricCyan,
                                containerColor = ElevatedPanel,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag("wake_threshold_${(value * 100).toInt()}"),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                ToggleRow(
                    label = stringResource(R.string.label_wake_launch_voice),
                    subtitle = "Deschide automat studioul vocal live ChatGPT-style imediat după detectare.",
                    checked = state.wakeLaunchVoiceMode,
                    onCheckedChange = { onToggleWakeLaunchVoiceMode() },
                    testTag = "switch_wake_launch_voice",
                )
                Spacer(modifier = Modifier.height(6.dp))
                ToggleRow(
                    label = stringResource(R.string.label_wake_auto_rearm),
                    subtitle = "Re-activează automat ascultarea Wake Word când închizi modul vocal.",
                    checked = state.wakeAutoRearm,
                    onCheckedChange = { onToggleWakeAutoRearm() },
                    testTag = "switch_wake_auto_rearm",
                )
                HorizontalDivider(color = PanelBorder, modifier = Modifier.padding(vertical = 10.dp))
                ToggleRow(
                    label = "STT Offline Integrat (Sherpa Whisper RO)",
                    subtitle = if (state.sherpaSttInstalled) {
                        "Activ [${state.sherpaSttLabel}] — elimină complet dependența de Google Speech în Live Voice și Microfon!"
                    } else {
                        "Neinstalat — apasă „Instalează Whisper” (~111 MB) pentru recunoaștere vocală 100% independentă de Google."
                    },
                    checked = state.preferSherpaStt,
                    onCheckedChange = { onTogglePreferSherpaStt() },
                    testTag = "switch_prefer_sherpa_stt",
                )
                Spacer(modifier = Modifier.height(10.dp))
                val kwsEntry = remember { HuggingFaceCatalog.entries.first { it.id == "sherpa_kws_zipformer" } }
                val whisperEntry = remember { HuggingFaceCatalog.entries.first { it.id == "sherpa_whisper_tiny" } }
                if (!state.modelSnapshot.sherpaKwsReady || !state.sherpaSttInstalled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!state.modelSnapshot.sherpaKwsReady) {
                            Button(
                                onClick = { onDirectDownload(kwsEntry) },
                                enabled = !state.busy && state.activeDownload == null,
                                colors = ButtonDefaults.buttonColors(containerColor = NominalGreen, contentColor = VoidObsidian),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("install_sherpa_kws_button"),
                            ) {
                                Text("Instalează KWS (18 MB)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (!state.sherpaSttInstalled) {
                            Button(
                                onClick = { onDirectDownload(whisperEntry) },
                                enabled = !state.busy && state.activeDownload == null,
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = VoidObsidian),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("install_whisper_stt_button"),
                            ) {
                                Text("Instalează Whisper", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                val installed = if (state.modelSnapshot.installedFiles.isEmpty()) {
                    "Niciun model KWS/ONNX importat în directorul privat."
                } else {
                    "Fișiere instalate: ${state.modelSnapshot.installedFiles.joinToString(", ")}"
                }
                Text(
                    text = installed,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onImportKwsZip,
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("import_kws_zip_button"),
                    ) {
                        Text(stringResource(R.string.action_import_kws_zip), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = onImportOnnxModel,
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("import_onnx_button"),
                    ) {
                        Text("Importă ONNX", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onCheckVoiceModels,
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("check_voice_models_button"),
                    ) {
                        Text("Verifică stare")
                    }
                    OutlinedButton(
                        onClick = onStartNeuralSpeech,
                        enabled = !state.busy,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sherpa_mic_button"),
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_mic), contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Test Whisper", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun HfModelDownloadCard(
    entry: HfModelEntry,
    recommended: Boolean,
    installed: Boolean = false,
    busy: Boolean,
    onDirectDownload: () -> Unit,
    onOpenUrl: () -> Unit,
    onCopyUrl: () -> Unit,
    onQuickImport: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = ElevatedPanel),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                installed -> NominalGreen.copy(alpha = 0.75f)
                recommended -> ElectricCyan.copy(alpha = 0.65f)
                else -> PanelBorder
            },
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hf_model_card_${entry.id}"),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = entry.repoId,
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = if (installed) "INSTALAT ✓" else entry.approxSize,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (installed) NominalGreen else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .background(
                            if (installed) NominalGreen.copy(alpha = 0.16f) else DeepSlate,
                            RoundedCornerShape(6.dp),
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            if (recommended) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "RECOMANDAT PENTRU DISPOZITIVUL TĂU (${entry.minRamGb}+ GB RAM)",
                    style = MaterialTheme.typography.labelSmall,
                    color = NominalGreen,
                    modifier = Modifier
                        .background(NominalGreen.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Fișier: ${entry.targetFiles}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = entry.notes,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = entry.importActionLabel,
                style = MaterialTheme.typography.labelSmall,
                color = ThermalAmber,
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (entry.directDownloadUrl != null) {
                    Button(
                        onClick = onDirectDownload,
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (installed) NominalGreen.copy(alpha = 0.85f) else ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hf_download_${entry.id}"),
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(if (installed) "Reinstalează" else "Instalează", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else {
                    Button(
                        onClick = onOpenUrl,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hf_open_${entry.id}"),
                    ) {
                        Icon(painter = painterResource(R.drawable.ic_open_external), contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Hugging Face", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                OutlinedButton(
                    onClick = onQuickImport,
                    enabled = !busy,
                    border = BorderStroke(1.dp, PanelBorder),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("hf_import_${entry.id}"),
                ) {
                    Icon(painter = painterResource(R.drawable.ic_upload), contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Importă")
                }

                if (entry.directDownloadUrl != null) {
                    IconButton(
                        onClick = onOpenUrl,
                        modifier = Modifier.testTag("hf_open_${entry.id}"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_open_external),
                            contentDescription = "Deschide pe Hugging Face: ${entry.name}",
                            tint = ElectricCyan,
                        )
                    }
                }

                IconButton(
                    onClick = onCopyUrl,
                    modifier = Modifier.testTag("hf_copy_${entry.id}"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_copy),
                        contentDescription = "Copiază linkul Hugging Face pentru ${entry.name}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SectionCard(
    title: String,
    icon: ImageVector,
    statusText: String,
    statusColor: Color,
    content: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = DeepSlate),
        border = BorderStroke(1.dp, PanelBorder),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = ElectricCyan,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    modifier = Modifier
                        .background(ElevatedPanel, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
internal fun ToggleRow(
    label: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = VoidObsidian,
                checkedTrackColor = ElectricCyan,
            ),
            modifier = Modifier.testTag(testTag),
        )
    }
}
