package com.xilon.jarvis.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xilon.jarvis.R
import com.xilon.jarvis.VoicePersona
import com.xilon.jarvis.ui.theme.AlertRed
import com.xilon.jarvis.ui.theme.CyanMuted
import com.xilon.jarvis.ui.theme.DeepSlate
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.ElevatedPanel
import com.xilon.jarvis.ui.theme.NominalGreen
import com.xilon.jarvis.ui.theme.PanelBorder
import com.xilon.jarvis.ui.theme.SkyTelemetry
import com.xilon.jarvis.ui.theme.ThermalAmber
import com.xilon.jarvis.ui.theme.VoidObsidian
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private val VoiceQuickActions = listOf(
    "briefing" to "Briefing",
    "senzori" to "Senzori",
    "sarcini" to "Sarcini",
    "mod focus" to "Focus 25m",
    "lanterna" to "Lanternă",
)

@Composable
fun VoiceModeScreen(
    state: JarvisUiState,
    onTapOrb: () -> Unit,
    onTogglePause: () -> Unit,
    onSelectPersona: (VoicePersona) -> Unit,
    onSelectVisualMode: (VoiceVisualMode) -> Unit,
    onRequestCameraPermission: () -> Unit,
    onToggleContinuous: () -> Unit,
    onToggleFullDuplex: () -> Unit,
    onToggleCaptions: () -> Unit,
    onTogglePreferOffline: () -> Unit,
    onQuickVoiceCommand: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)
    val haptics = LocalHapticFeedback.current

    val phasePrimaryColor by animateColorAsState(
        targetValue = when (state.voicePhase) {
            VoiceSessionPhase.LISTENING -> ElectricCyan
            VoiceSessionPhase.THINKING -> ThermalAmber
            VoiceSessionPhase.SPEAKING -> NominalGreen
            VoiceSessionPhase.PAUSED, VoiceSessionPhase.IDLE -> SkyTelemetry
        },
        animationSpec = tween(durationMillis = 420),
        label = "orbPrimaryColor",
    )

    val phaseSecondaryColor by animateColorAsState(
        targetValue = when (state.voicePhase) {
            VoiceSessionPhase.LISTENING -> SkyTelemetry
            VoiceSessionPhase.THINKING -> ElectricCyan
            VoiceSessionPhase.SPEAKING -> ElectricCyan
            VoiceSessionPhase.PAUSED, VoiceSessionPhase.IDLE -> PanelBorder
        },
        animationSpec = tween(durationMillis = 420),
        label = "orbSecondaryColor",
    )

    val phaseTitle = when (state.voicePhase) {
        VoiceSessionPhase.LISTENING -> "Te ascult..."
        VoiceSessionPhase.THINKING -> "Procesez local..."
        VoiceSessionPhase.SPEAKING -> "XILON vorbește"
        VoiceSessionPhase.PAUSED -> "Microfon în pauză"
        VoiceSessionPhase.IDLE -> "Pregătit local"
    }

    val phaseHint = when (state.voicePhase) {
        VoiceSessionPhase.LISTENING -> "Vorbește natural în română • 100% pe dispozitiv"
        VoiceSessionPhase.THINKING -> "Atinge sfera pentru a întrerupe instant"
        VoiceSessionPhase.SPEAKING -> if (state.fullDuplexBargeIn) {
            "Full-Duplex AEC activ • Vorbește peste mine ca să mă întrerupi instant"
        } else {
            "Atinge sfera pentru a mă întrerupe (barge-in)"
        }
        VoiceSessionPhase.PAUSED -> "Atinge sfera sau microfonul pentru a continua"
        VoiceSessionPhase.IDLE -> state.voiceStatusHint
    }

    val sensorHudLine = remember(state.sensorSnapshot, state.telemetry.batteryPercent) {
        buildList {
            state.telemetry.batteryPercent?.let { add("BAT $it%") }
            state.sensorSnapshot.azimuthDeg?.let { add("${it}° ${state.sensorSnapshot.cardinalDirection}") }
            state.sensorSnapshot.lightLux?.let { add("${it.roundToInt()} lux") }
            add(if (state.modelLoaded) "GGUF ACTIV" else "CREIER LOCAL")
        }.joinToString("  •  ")
    }

    // Dedicated pure-black 4-Way Pepper's Ghost Acrylic Pyramid Mode (lay phone flat on desk)
    if (state.voiceVisualMode == VoiceVisualMode.PYRAMID_4X) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            PeppersGhostPyramidStage(
                phase = state.voicePhase,
                audioLevel = state.voiceRmsLevel,
                primaryColor = phasePrimaryColor,
                secondaryColor = phaseSecondaryColor,
                onTapHologram = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onTapOrb()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("voice_pyramid_4x_stage"),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssistChip(
                    onClick = { onSelectVisualMode(VoiceVisualMode.CAMERA_HOLOGRAM) },
                    label = {
                        Text(
                            text = "Piramidă 4X • ${phaseTitle}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = Color(0xCC060C18),
                        labelColor = phasePrimaryColor,
                    ),
                    border = BorderStroke(1.dp, phasePrimaryColor.copy(alpha = 0.5f)),
                    modifier = Modifier.testTag("pyramid_switch_to_cam"),
                )
                FilledIconButton(
                    onClick = onClose,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = AlertRed.copy(alpha = 0.85f),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("pyramid_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Închide modul hologramă",
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        return
    }

    val isHologramStage = state.voiceVisualMode == VoiceVisualMode.CAMERA_HOLOGRAM ||
        state.voiceVisualMode == VoiceVisualMode.VOID_HOLOGRAM
    val showLiveFrontCamera = state.voiceVisualMode == VoiceVisualMode.CAMERA_HOLOGRAM &&
        state.hologramCameraGranted

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        phasePrimaryColor.copy(alpha = 0.16f),
                        Color(0xFF0A1224),
                        VoidObsidian,
                    ),
                    radius = 1280f,
                )
            ),
    ) {
        // Layer 1: Live mirrored Front-Camera Desk AR feed when Hologramă Cam is active
        if (showLiveFrontCamera) {
            FrontCameraPreviewSurface(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("hologram_front_camera_surface"),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color(0xA6030916),
                                Color(0x6E040B1A),
                                Color(0xCC030712),
                            )
                        )
                    ),
            )
        }

        // Layer 2: Full-bleed Sci-Fi Hologram Beam emitting directly from the top-center front camera lens
        if (isHologramStage) {
            SciFiHologramStage(
                phase = state.voicePhase,
                audioLevel = state.voiceRmsLevel,
                primaryColor = phasePrimaryColor,
                secondaryColor = phaseSecondaryColor,
                tiltXDeg = state.sensorSnapshot.rollDeg,
                tiltYDeg = state.sensorSnapshot.pitchDeg,
                showCameraEmitterBeam = true,
                onTapHologram = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onTapOrb()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("voice_scifi_hologram_stage"),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top Sovereign Shield + Toggles
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = DeepSlate.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, NominalGreen.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = NominalGreen,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "100% LOCAL",
                            style = MaterialTheme.typography.labelSmall,
                            color = NominalGreen,
                        )
                    }
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    item {
                        FilterChip(
                            selected = state.fullDuplexBargeIn,
                            onClick = onToggleFullDuplex,
                            label = {
                                Text(
                                    text = "Duplex",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NominalGreen.copy(alpha = 0.22f),
                                selectedLabelColor = NominalGreen,
                                containerColor = DeepSlate,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag("voice_full_duplex_toggle"),
                        )
                    }

                    item {
                        FilterChip(
                            selected = state.voicePreferOffline,
                            onClick = onTogglePreferOffline,
                            label = {
                                Text(
                                    text = if (state.voicePreferOffline) "STT Offline" else "STT Auto",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = NominalGreen.copy(alpha = 0.18f),
                                selectedLabelColor = NominalGreen,
                                containerColor = DeepSlate,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag("voice_offline_stt_toggle"),
                        )
                    }

                    item {
                        FilterChip(
                            selected = state.voiceContinuousMode,
                            onClick = onToggleContinuous,
                            label = {
                                Text(
                                    text = "Continuu",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanMuted,
                                selectedLabelColor = ElectricCyan,
                                selectedLeadingIconColor = ElectricCyan,
                                containerColor = DeepSlate,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag("voice_continuous_toggle"),
                        )
                    }

                    item {
                        FilterChip(
                            selected = state.voiceShowCaptions,
                            onClick = onToggleCaptions,
                            label = {
                                Text(
                                    text = "Text",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CyanMuted,
                                selectedLabelColor = ElectricCyan,
                                containerColor = DeepSlate,
                                labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag("voice_captions_toggle"),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Live Stark HUD telemetry bar
            Text(
                text = sensorHudLine,
                style = MaterialTheme.typography.labelSmall,
                color = ElectricCyan.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Hologram / Visual Projection Mode selector row
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                items(VoiceVisualMode.entries) { mode ->
                    val selected = state.voiceVisualMode == mode
                    FilterChip(
                        selected = selected,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectVisualMode(mode)
                        },
                        label = {
                            Text(
                                text = mode.labelRo,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElectricCyan.copy(alpha = 0.25f),
                            selectedLabelColor = ElectricCyan,
                            containerColor = DeepSlate.copy(alpha = 0.78f),
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = PanelBorder,
                            selectedBorderColor = ElectricCyan.copy(alpha = 0.85f),
                        ),
                        modifier = Modifier.testTag("voice_visual_${mode.name.lowercase()}"),
                    )
                }
            }

            if (state.voiceVisualMode == VoiceVisualMode.CAMERA_HOLOGRAM && !state.hologramCameraGranted) {
                Spacer(modifier = Modifier.height(4.dp))
                AssistChip(
                    onClick = onRequestCameraPermission,
                    label = {
                        Text(
                            text = "Activează Camera Frontală pentru Proiecție AR",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = CyanMuted.copy(alpha = 0.85f),
                        labelColor = ElectricCyan,
                    ),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.75f)),
                    modifier = Modifier.testTag("hologram_enable_camera_chip"),
                )
            }

            // Voice persona selector row
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                items(VoicePersona.entries) { persona ->
                    val selected = state.voicePersona == persona
                    FilterChip(
                        selected = selected,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectPersona(persona)
                        },
                        label = {
                            Text(
                                text = "${persona.displayName} • ${persona.tagline}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = phasePrimaryColor.copy(alpha = 0.22f),
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                            containerColor = DeepSlate.copy(alpha = 0.72f),
                            labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            borderColor = PanelBorder,
                            selectedBorderColor = phasePrimaryColor.copy(alpha = 0.75f),
                        ),
                        modifier = Modifier.testTag("voice_persona_${persona.id}"),
                    )
                }
            }

            // Centerpiece: Full Sci-Fi Hologram window (transparent click area) OR Classic Morphing Orb
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                    modifier = Modifier.widthIn(max = 520.dp),
                ) {
                    if (!isHologramStage) {
                        HolographicVoiceOrb(
                            phase = state.voicePhase,
                            audioLevel = state.voiceRmsLevel,
                            primaryColor = phasePrimaryColor,
                            secondaryColor = phaseSecondaryColor,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onTapOrb()
                            },
                            modifier = Modifier
                                .size(252.dp)
                                .testTag("voice_live_orb"),
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                    } else {
                        // Open viewport window so the live 3D hologram projection shines unobstructed above captions
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    Text(
                        text = phaseTitle,
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Text(
                        text = phaseHint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    // Live floating subtitles
                    AnimatedVisibility(
                        visible = state.voiceShowCaptions &&
                            (state.voiceUserCaption.isNotBlank() || state.voiceAssistantCaption.isNotBlank()),
                        enter = fadeIn(tween(220)),
                        exit = fadeOut(tween(180)),
                    ) {
                        Surface(
                            color = DeepSlate.copy(alpha = 0.84f),
                            border = BorderStroke(1.dp, PanelBorder),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (state.voiceUserCaption.isNotBlank()) {
                                    Text(
                                        text = "TU: ${state.voiceUserCaption}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = ElectricCyan,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (state.voiceAssistantCaption.isNotBlank()) {
                                    Text(
                                        text = state.voiceAssistantCaption,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // One-tap local tactical voice shortcuts
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) {
                items(VoiceQuickActions) { (cmd, label) ->
                    AssistChip(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onQuickVoiceCommand(cmd)
                        },
                        label = {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = DeepSlate.copy(alpha = 0.85f),
                            labelColor = ElectricCyan,
                        ),
                        border = BorderStroke(1.dp, PanelBorder),
                        modifier = Modifier.testTag("voice_quick_${cmd.replace(' ', '_')}"),
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "${state.voicePersona.displayName} • ${state.voiceEngineSummary}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            Spacer(modifier = Modifier.height(12.dp))

            // ChatGPT Voice style bottom control dock
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 360.dp)
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val isPaused = state.voicePhase == VoiceSessionPhase.PAUSED
                FilledTonalIconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePause()
                    },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = if (isPaused) ThermalAmber.copy(alpha = 0.22f) else ElevatedPanel,
                        contentColor = if (isPaused) ThermalAmber else MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier
                        .size(58.dp)
                        .testTag("voice_mute_button"),
                ) {
                    Icon(
                        painter = painterResource(if (isPaused) R.drawable.ic_mic_off else R.drawable.ic_mic),
                        contentDescription = if (isPaused) "Reia microfonul" else "Pauză microfon",
                        modifier = Modifier.size(26.dp),
                    )
                }

                FilledIconButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onTapOrb()
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = phasePrimaryColor,
                        contentColor = VoidObsidian,
                    ),
                    modifier = Modifier
                        .size(72.dp)
                        .testTag("voice_talk_interrupt_button"),
                ) {
                    Icon(
                        painter = painterResource(
                            if (state.voicePhase == VoiceSessionPhase.SPEAKING || state.voicePhase == VoiceSessionPhase.THINKING) {
                                R.drawable.ic_stop
                            } else {
                                R.drawable.ic_waveform
                            }
                        ),
                        contentDescription = stringResource(R.string.action_voice_live),
                        modifier = Modifier.size(30.dp),
                    )
                }

                FilledIconButton(
                    onClick = onClose,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = AlertRed.copy(alpha = 0.9f),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .size(58.dp)
                        .testTag("voice_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Închide modul vocal",
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HolographicVoiceOrb(
    phase: VoiceSessionPhase,
    audioLevel: Float,
    primaryColor: Color,
    secondaryColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "voiceOrbTransition")
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (phase) {
                    VoiceSessionPhase.SPEAKING -> 1700
                    VoiceSessionPhase.THINKING -> 2000
                    VoiceSessionPhase.LISTENING -> 2500
                    else -> 4400
                },
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )

    val breathe by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orbBreathe",
    )

    val smoothLevel by animateFloatAsState(
        targetValue = when (phase) {
            VoiceSessionPhase.LISTENING -> audioLevel.coerceIn(0.08f, 1f)
            VoiceSessionPhase.SPEAKING -> (0.38f + audioLevel * 0.62f).coerceIn(0.38f, 1f)
            VoiceSessionPhase.THINKING -> 0.45f
            VoiceSessionPhase.PAUSED, VoiceSessionPhase.IDLE -> 0.05f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "smoothAudioLevel",
    )

    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .semantics {
                contentDescription = "Sferă vocală holografică XILON JARVIS. Atinge pentru a vorbi sau a întrerupe."
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val minDim = minOf(size.width, size.height)
            val baseRadius = minDim * 0.27f * breathe * (1f + smoothLevel * 0.13f)

            // Ambient radial glow
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.34f + smoothLevel * 0.18f),
                        secondaryColor.copy(alpha = 0.09f),
                        Color.Transparent,
                    ),
                    center = Offset(cx, cy),
                    radius = minDim * 0.5f,
                ),
                radius = minDim * 0.5f,
                center = Offset(cx, cy),
            )

            // 36-Bar Signature Holographic Audio Spectrum Ring
            val barCount = 36
            val ringInner = minDim * 0.36f
            val maxBarLen = minDim * 0.105f
            for (i in 0 until barCount) {
                val angle = (i.toFloat() / barCount) * (2.0 * PI).toFloat()
                val mod = abs(sin(angle * 3f + wavePhase * 1.5f) * cos(angle * 2f - wavePhase))
                val barLen = (4f + maxBarLen * smoothLevel * (0.25f + 0.75f * mod))
                    .coerceAtMost(minDim * 0.12f)
                val sx = cx + ringInner * cos(angle)
                val sy = cy + ringInner * sin(angle)
                val ex = cx + (ringInner + barLen) * cos(angle)
                val ey = cy + (ringInner + barLen) * sin(angle)
                drawLine(
                    color = if (i % 2 == 0) primaryColor.copy(alpha = 0.45f + 0.45f * smoothLevel)
                    else secondaryColor.copy(alpha = 0.30f + 0.40f * smoothLevel),
                    start = Offset(sx, sy),
                    end = Offset(ex, ey),
                    strokeWidth = 3.2f,
                    cap = StrokeCap.Round,
                )
            }

            // Fluid morphing plasma core
            val steps = 72
            val amplitude = baseRadius * (0.045f + smoothLevel * 0.12f)
            val blobPath = Path()
            for (i in 0..steps) {
                val angle = (i.toFloat() / steps) * (2.0 * PI).toFloat()
                val harmonic1 = sin(angle * 3f + wavePhase)
                val harmonic2 = cos(angle * 5f - wavePhase * 1.4f) * 0.55f
                val harmonic3 = sin(angle * 2f + wavePhase * 0.7f) * 0.4f
                val r = baseRadius + amplitude * (harmonic1 + harmonic2 + harmonic3) * 0.55f
                val x = cx + r * cos(angle)
                val y = cy + r * sin(angle)
                if (i == 0) blobPath.moveTo(x, y) else blobPath.lineTo(x, y)
            }
            blobPath.close()

            drawPath(
                path = blobPath,
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.94f),
                        primaryColor.copy(alpha = 0.92f),
                        secondaryColor.copy(alpha = 0.78f),
                        VoidObsidian.copy(alpha = 0.35f),
                    ),
                    center = Offset(
                        cx + cos(wavePhase) * baseRadius * 0.18f,
                        cy + sin(wavePhase) * baseRadius * 0.18f,
                    ),
                    radius = baseRadius * 1.25f,
                ),
            )

            // Secondary translucent counter-wave
            val innerPath = Path()
            val innerBase = baseRadius * 0.76f
            val innerAmp = amplitude * 0.75f
            for (i in 0..steps) {
                val angle = (i.toFloat() / steps) * (2.0 * PI).toFloat()
                val h1 = cos(angle * 4f - wavePhase * 1.2f)
                val h2 = sin(angle * 2f + wavePhase * 1.8f) * 0.6f
                val r = innerBase + innerAmp * (h1 + h2) * 0.5f
                val x = cx + r * cos(angle)
                val y = cy + r * sin(angle)
                if (i == 0) innerPath.moveTo(x, y) else innerPath.lineTo(x, y)
            }
            innerPath.close()

            drawPath(
                path = innerPath,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.54f),
                        primaryColor.copy(alpha = 0.36f),
                        Color.Transparent,
                    ),
                    start = Offset(cx - innerBase, cy - innerBase),
                    end = Offset(cx + innerBase, cy + innerBase),
                ),
            )

            // Crisp luminous rim highlight
            drawPath(
                path = blobPath,
                color = Color.White.copy(alpha = 0.42f),
                style = Stroke(width = 1.6f),
            )
        }
    }
}
