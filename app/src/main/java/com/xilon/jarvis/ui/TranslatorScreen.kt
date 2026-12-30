package com.xilon.jarvis.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.xilon.jarvis.ui.theme.DeepSlate
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.NominalGreen
import com.xilon.jarvis.ui.theme.PanelBorder
import com.xilon.jarvis.ui.theme.ThermalAmber
import com.xilon.jarvis.ui.theme.VoidObsidian

enum class TargetLanguage(val code: String, val labelRo: String) {
    EN("en", "Engleză"),
    DE("de", "Germană"),
    FR("fr", "Franceză"),
    ES("es", "Spaniolă"),
    IT("it", "Italiană"),
}

/**
 * 100% Offline Face-to-Face Simultaneous Translator.
 * Split-screen layout: top half is rotated 180° for the person sitting across from you,
 * bottom half is for you. Fully offline (Sherpa Whisper STT + GGUF / offline translation + TTS).
 */
@Composable
fun TranslatorScreen(
    state: JarvisUiState,
    onStartListening: (targetLang: String, isTopUser: Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)
    var targetLang by remember { mutableStateOf(TargetLanguage.EN) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(VoidObsidian)
            .testTag("translator_screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // TOP HALF (Rotated 180° for interlocutor)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF070C18))
                    .rotate(180f)
                    .padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Interlocutor (${targetLang.labelRo})",
                        style = MaterialTheme.typography.labelMedium,
                        color = ElectricCyan,
                    )
                    Surface(
                        color = DeepSlate,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .padding(horizontal = 10.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = state.translatorTopText,
                                style = MaterialTheme.typography.bodyLarge,
                                color = Color.White,
                            )
                        }
                    }
                    Button(
                        onClick = { onStartListening(targetLang.code, true) },
                        enabled = !state.translatorBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = VoidObsidian),
                        modifier = Modifier.testTag("translator_top_mic"),
                    ) {
                        Text(if (state.translatorBusy) "Ascult / Traduc..." else "Vorbește (${targetLang.labelRo})")
                    }
                }
            }

            // Divider center bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(ElectricCyan),
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(36.dp)
                        .align(Alignment.Center)
                        .background(VoidObsidian, CircleShape),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Închide", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                }
            }

            // BOTTOM HALF (Normal for you in Romanian)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(VoidObsidian)
                    .padding(20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Tu (Română ↔ ${targetLang.labelRo})",
                            style = MaterialTheme.typography.labelMedium,
                            color = NominalGreen,
                        )
                        TargetLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = targetLang == lang,
                                onClick = { targetLang = lang },
                                label = { Text(lang.name, style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = NominalGreen.copy(alpha = 0.2f),
                                    selectedLabelColor = NominalGreen,
                                    containerColor = DeepSlate,
                                    labelColor = Color.White.copy(alpha = 0.8f),
                                ),
                            )
                        }
                    }

                    Surface(
                        color = DeepSlate,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .padding(horizontal = 10.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = state.translatorBottomText,
                                style = MaterialTheme.typography.bodyLarge,
                                color = Color.White,
                            )
                        }
                    }
                    Button(
                        onClick = { onStartListening(targetLang.code, false) },
                        enabled = !state.translatorBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = NominalGreen, contentColor = VoidObsidian),
                        modifier = Modifier.testTag("translator_bottom_mic"),
                    ) {
                        Text(if (state.translatorBusy) "Ascult / Traduc..." else "Vorbește (Română → ${targetLang.labelRo})")
                    }
                }
            }
        }
    }
}
