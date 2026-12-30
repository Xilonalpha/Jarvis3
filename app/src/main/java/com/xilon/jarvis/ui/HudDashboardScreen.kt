package com.xilon.jarvis.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xilon.jarvis.LocalTaskItem
import com.xilon.jarvis.R
import com.xilon.jarvis.SensorSnapshot
import com.xilon.jarvis.TacticalRoutine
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
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun HudDashboardScreen(
    state: JarvisUiState,
    onRunRoutine: (TacticalRoutine) -> Unit,
    onAddTask: (String) -> Unit,
    onToggleTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onClearCompletedTasks: () -> Unit,
    onSpeakTasks: () -> Unit,
    onSpeakSensors: () -> Unit,
    onOpenVoiceMode: () -> Unit,
    onOpenHologramMode: () -> Unit,
    onToggleFlashlight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var newTaskText by remember { mutableStateOf("") }
    val sensor = state.sensorSnapshot

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0A1428), VoidObsidian, VoidObsidian)
                )
            )
            .testTag("hud_dashboard_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Sovereign HUD Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "XILON HUD TACTIC",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "100% Local • Fuziune Senzori Reali • Rutine & Seif Sarcini",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(
                        onClick = onOpenHologramMode,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.75f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("hud_hologram_launch_button"),
                    ) {
                        Text("Hologramă", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                    }
                    FilledIconButton(
                        onClick = onOpenVoiceMode,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("hud_voice_launch_button"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_waveform),
                            contentDescription = "Pornește modul vocal live",
                        )
                    }
                }
            }
        }

        // Live Tactical Sensor Radar + Compass Card
        item {
            Surface(
                color = DeepSlate,
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "RADAR SENZORI HARDWARE",
                                style = MaterialTheme.typography.titleMedium,
                                color = ElectricCyan,
                            )
                            Text(
                                text = "${sensor.activeSensorsCount} senzori fizici activi în timp real",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onSpeakSensors,
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f)),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("hud_speak_sensors_button"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_waveform),
                                contentDescription = null,
                                tint = ElectricCyan,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Raport Vocal",
                                style = MaterialTheme.typography.labelMedium,
                                color = ElectricCyan,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TacticalCompassRadar(
                            sensor = sensor,
                            modifier = Modifier.size(132.dp),
                        )

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SensorMetricTile(
                                label = "LUMINĂ AMBIENTALĂ",
                                value = sensor.lightLux?.let { "${it.roundToInt()} lux" } ?: "N/A",
                                subtitle = sensor.lightLabel,
                                accent = if ((sensor.lightLux ?: 100f) < 12f) ThermalAmber else ElectricCyan,
                            )
                            SensorMetricTile(
                                label = "BATERIE & TERMIC",
                                value = sensor.batteryTempC?.let {
                                    String.format(Locale.US, "%.1f°C", it)
                                } ?: "${state.telemetry.batteryPercent ?: "--"}%",
                                subtitle = buildString {
                                    append(if (sensor.isCharging) "Încărcare" else "Pe baterie")
                                    sensor.batteryVoltageMv?.let { append(" • ${it}mV") }
                                },
                                accent = when {
                                    (sensor.batteryTempC ?: 30f) >= 42f -> AlertRed
                                    sensor.isCharging -> NominalGreen
                                    else -> SkyTelemetry
                                },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SensorMiniChip(
                            title = "MIȘCARE",
                            value = "${sensor.motionState} (${String.format(Locale.US, "%.2f", sensor.accelG)}G)",
                            accent = NominalGreen,
                            modifier = Modifier.weight(1f),
                        )
                        SensorMiniChip(
                            title = "BAROMETRU",
                            value = sensor.pressureHpa?.let {
                                "${it.roundToInt()} hPa • ${sensor.estimatedAltitudeM ?: 0}m"
                            } ?: "Indisponibil",
                            accent = SkyTelemetry,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // Smart dark-environment flashlight suggestion
                    if (sensor.lightLux != null && sensor.lightLux < 12f && !state.torchEnabled) {
                        Button(
                            onClick = onToggleFlashlight,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ThermalAmber,
                                contentColor = VoidObsidian,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("hud_dark_flashlight_button"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_flashlight),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Întuneric detectat (${sensor.lightLux.roundToInt()} lux) — Aprinde Lanterna")
                        }
                    }
                }
            }
        }

        // One-Tap Tactical Routines
        item {
            Surface(
                color = DeepSlate,
                border = BorderStroke(1.dp, PanelBorder),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "RUTINE TACTICE LOCALE",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (state.activeRoutineLabel != null) {
                            Surface(
                                color = CyanMuted,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(
                                    text = state.activeRoutineLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ElectricCyan,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }

                    val routines = TacticalRoutine.entries
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (rowIndex in routines.indices step 2) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TacticalRoutineCard(
                                    routine = routines[rowIndex],
                                    accent = when (routines[rowIndex]) {
                                        TacticalRoutine.BRIEFING -> ElectricCyan
                                        TacticalRoutine.FOCUS -> NominalGreen
                                        TacticalRoutine.NIGHT -> SkyTelemetry
                                        TacticalRoutine.DIAGNOSTIC -> ThermalAmber
                                    },
                                    onClick = { onRunRoutine(routines[rowIndex]) },
                                    modifier = Modifier.weight(1f),
                                )
                                if (rowIndex + 1 < routines.size) {
                                    val r2 = routines[rowIndex + 1]
                                    TacticalRoutineCard(
                                        routine = r2,
                                        accent = when (r2) {
                                            TacticalRoutine.BRIEFING -> ElectricCyan
                                            TacticalRoutine.FOCUS -> NominalGreen
                                            TacticalRoutine.NIGHT -> SkyTelemetry
                                            TacticalRoutine.DIAGNOSTIC -> ThermalAmber
                                        },
                                        onClick = { onRunRoutine(r2) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Local Voice Tasks & Notes Vault
        item {
            Surface(
                color = DeepSlate,
                border = BorderStroke(1.dp, PanelBorder),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "SEIF SARCINI & NOTIȚE",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val activeCount = state.tasks.count { !it.done }
                            Text(
                                text = "$activeCount active • Spune «adaugă sarcină...» în modul vocal",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(
                            onClick = onSpeakTasks,
                            modifier = Modifier.testTag("hud_speak_tasks_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Citește sarcinile vocal",
                                tint = ElectricCyan,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = newTaskText,
                            onValueChange = { newTaskText = it },
                            placeholder = { Text("Adaugă o sarcină sau notiță locală...") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = PanelBorder,
                                focusedContainerColor = VoidObsidian,
                                unfocusedContainerColor = VoidObsidian,
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (newTaskText.isNotBlank()) {
                                        onAddTask(newTaskText)
                                        newTaskText = ""
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hud_task_input"),
                        )
                        FilledIconButton(
                            onClick = {
                                if (newTaskText.isNotBlank()) {
                                    onAddTask(newTaskText)
                                    newTaskText = ""
                                }
                            },
                            enabled = newTaskText.isNotBlank(),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = ElectricCyan,
                                contentColor = VoidObsidian,
                            ),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("hud_add_task_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Adaugă sarcină",
                            )
                        }
                    }

                    if (state.tasks.isEmpty()) {
                        Surface(
                            color = ElevatedPanel.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Star,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Seiful este gol. Adaugă sarcini aici sau dictează-le direct lui XILON JARVIS.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            state.tasks.forEach { task ->
                                TaskVaultRow(
                                    task = task,
                                    onToggle = { onToggleTask(task.id) },
                                    onDelete = { onDeleteTask(task.id) },
                                )
                            }
                        }
                        if (state.tasks.any { it.done }) {
                            OutlinedButton(
                                onClick = onClearCompletedTasks,
                                border = BorderStroke(1.dp, PanelBorder),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("hud_clear_done_tasks_button"),
                            ) {
                                Text("Curăță sarcinile finalizate")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TacticalCompassRadar(
    sensor: SensorSnapshot,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "radarSweep")
    val sweepAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweepAngle",
    )
    val animatedAzimuth by animateFloatAsState(
        targetValue = (sensor.azimuthDeg ?: 0).toFloat(),
        animationSpec = tween(durationMillis = 280),
        label = "azimuth",
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val r = minOf(size.width, size.height) * 0.46f

            // Concentric radar rings
            drawCircle(
                color = VoidObsidian,
                radius = r,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = ElectricCyan.copy(alpha = 0.25f),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 2f),
            )
            drawCircle(
                color = PanelBorder.copy(alpha = 0.7f),
                radius = r * 0.66f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.2f),
            )
            drawCircle(
                color = PanelBorder.copy(alpha = 0.5f),
                radius = r * 0.34f,
                center = Offset(cx, cy),
                style = Stroke(width = 1f),
            )

            // 12 precision degree ticks
            for (i in 0 until 12) {
                val rad = Math.toRadians(i * 30.0 - 90.0)
                val inner = if (i % 3 == 0) r * 0.80f else r * 0.88f
                drawLine(
                    color = if (i == 0) AlertRed else ElectricCyan.copy(alpha = 0.55f),
                    start = Offset(cx + (inner * cos(rad)).toFloat(), cy + (inner * sin(rad)).toFloat()),
                    end = Offset(cx + (r * cos(rad)).toFloat(), cy + (r * sin(rad)).toFloat()),
                    strokeWidth = if (i % 3 == 0) 2.6f else 1.3f,
                    cap = StrokeCap.Round,
                )
            }

            // Rotating tactical radar sweep line
            val sweepRad = Math.toRadians(sweepAngle.toDouble() - 90.0)
            drawLine(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, ElectricCyan.copy(alpha = 0.55f)),
                    start = Offset(cx, cy),
                    end = Offset(cx + (r * cos(sweepRad)).toFloat(), cy + (r * sin(sweepRad)).toFloat()),
                ),
                start = Offset(cx, cy),
                end = Offset(cx + (r * cos(sweepRad)).toFloat(), cy + (r * sin(sweepRad)).toFloat()),
                strokeWidth = 2.5f,
                cap = StrokeCap.Round,
            )

            // Live compass heading pointer
            val azRad = ((animatedAzimuth - 90f) * (PI / 180.0))
            val tipX = cx + (r * 0.78f * cos(azRad)).toFloat()
            val tipY = cy + (r * 0.78f * sin(azRad)).toFloat()
            val leftRad = azRad + PI * 0.82
            val rightRad = azRad - PI * 0.82
            val needle = Path().apply {
                moveTo(tipX, tipY)
                lineTo(cx + (r * 0.18f * cos(leftRad)).toFloat(), cy + (r * 0.18f * sin(leftRad)).toFloat())
                lineTo(cx + (r * 0.18f * cos(rightRad)).toFloat(), cy + (r * 0.18f * sin(rightRad)).toFloat())
                close()
            }
            drawPath(needle, color = ElectricCyan)
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = sensor.azimuthDeg?.let { "$it°" } ?: "--°",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = sensor.cardinalDirection,
                style = MaterialTheme.typography.labelSmall,
                color = ElectricCyan,
            )
        }
    }
}

@Composable
private fun SensorMetricTile(
    label: String,
    value: String,
    subtitle: String,
    accent: Color,
) {
    Surface(
        color = ElevatedPanel,
        border = BorderStroke(1.dp, PanelBorder),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = accent,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SensorMiniChip(
    title: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = ElevatedPanel,
        border = BorderStroke(1.dp, PanelBorder),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = accent,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TacticalRoutineCard(
    routine: TacticalRoutine,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = ElevatedPanel,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("routine_${routine.id}"),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Text(
                    text = routine.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = routine.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TaskVaultRow(
    task: LocalTaskItem,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        color = ElevatedPanel.copy(alpha = if (task.done) 0.45f else 0.88f),
        border = BorderStroke(1.dp, if (task.done) NominalGreen.copy(alpha = 0.35f) else PanelBorder),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = task.done,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = NominalGreen,
                    uncheckedColor = ElectricCyan,
                    checkmarkColor = VoidObsidian,
                ),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = task.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (task.done) TextDecoration.LineThrough else TextDecoration.None,
                )
                if (task.createdAt.isNotBlank()) {
                    Text(
                        text = task.createdAt,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (task.done) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = "Finalizată",
                    tint = NominalGreen,
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_task_${task.id}"),
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Șterge sarcina",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
