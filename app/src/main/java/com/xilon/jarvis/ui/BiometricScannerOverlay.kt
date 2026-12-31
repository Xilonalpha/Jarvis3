package com.xilon.jarvis.ui

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xilon.jarvis.BiometricFrameExtractor
import com.xilon.jarvis.BiometricPhase
import com.xilon.jarvis.BiometricPpgLogic
import com.xilon.jarvis.BiometricPpgSession
import com.xilon.jarvis.BiometricReading
import com.xilon.jarvis.BiometricScanSummary
import com.xilon.jarvis.R
import com.xilon.jarvis.ui.theme.AlertRed
import com.xilon.jarvis.ui.theme.DeepSlate
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.ElevatedPanel
import com.xilon.jarvis.ui.theme.NominalGreen
import com.xilon.jarvis.ui.theme.PanelBorder
import com.xilon.jarvis.ui.theme.ThermalAmber
import com.xilon.jarvis.ui.theme.VoidObsidian
import java.util.concurrent.Executors
import kotlin.math.roundToInt

@Composable
fun BiometricScannerOverlay(
    onScanCompleted: (BiometricScanSummary) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val session = remember { BiometricPpgSession() }

    var reading by remember { mutableStateOf(BiometricReading()) }
    var torchEnabled by remember { mutableStateOf(true) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var reportedSummary by remember { mutableStateOf(false) }

    val cameraHolder = remember {
        object {
            var provider: ProcessCameraProvider? = null
            var camera: Camera? = null
            var surfaceTexture: SurfaceTexture? = null
            var pendingRequest: SurfaceRequest? = null

            @Volatile
            var disposed: Boolean = false
            var preview: Preview? = null
            var analysis: ImageAnalysis? = null

            fun tryFulfill() {
                if (disposed) return
                val req = pendingRequest ?: return
                val st = surfaceTexture ?: return
                pendingRequest = null
                val res = req.resolution
                st.setDefaultBufferSize(res.width, res.height)
                val surface = Surface(st)
                req.provideSurface(surface, mainExecutor) { surface.release() }
            }
        }
    }

    // Keep screen illuminated cleanly during biometric measurement
    DisposableEffect(Unit) {
        val window = (context as? ComponentActivity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            analysisExecutor.shutdown()
        }
    }

    // Sync flash LED torch dynamically without re-binding CameraX
    LaunchedEffect(torchEnabled) {
        runCatching {
            cameraHolder.camera?.cameraControl?.enableTorch(torchEnabled)
        }
    }

    // Auto-announce and persist once scan finishes cleanly
    LaunchedEffect(reading.phase, reading.summary) {
        val summary = reading.summary
        if (reading.phase == BiometricPhase.COMPLETED && summary != null && !reportedSummary) {
            reportedSummary = true
            torchEnabled = false
            runCatching { cameraHolder.camera?.cameraControl?.enableTorch(false) }
            onScanCompleted(summary)
        }
    }

    DisposableEffect(lifecycleOwner) {
        cameraHolder.disposed = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (cameraHolder.disposed) return@addListener
                runCatching {
                    val provider = future.get()
                    if (cameraHolder.disposed) return@addListener
                    cameraHolder.provider = provider
                    val preview = Preview.Builder().build()
                    preview.setSurfaceProvider { req ->
                        if (cameraHolder.disposed) {
                            req.willNotProvideSurface()
                            return@setSurfaceProvider
                        }
                        cameraHolder.pendingRequest?.willNotProvideSurface()
                        cameraHolder.pendingRequest = req
                        cameraHolder.tryFulfill()
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        try {
                            if (cameraHolder.disposed) return@setAnalyzer
                            val rgb = BiometricFrameExtractor.extractCenterRoiRgbMeans(imageProxy)
                            if (rgb != null && !cameraHolder.disposed) {
                                val nextReading = session.onFrame(
                                    timestampMs = SystemClock.elapsedRealtime(),
                                    redMean = rgb.first,
                                    greenMean = rgb.second,
                                    blueMean = rgb.third,
                                )
                                mainExecutor.execute {
                                    if (!cameraHolder.disposed) {
                                        reading = nextReading
                                    }
                                }
                            }
                        } finally {
                            imageProxy.close()
                        }
                    }

                    cameraHolder.preview?.let { runCatching { provider.unbind(it) } }
                    cameraHolder.analysis?.let { runCatching { provider.unbind(it) } }
                    val boundCamera = provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                    cameraHolder.preview = preview
                    cameraHolder.analysis = analysis
                    cameraHolder.camera = boundCamera
                    boundCamera.cameraControl.enableTorch(torchEnabled)
                    cameraError = null
                }.onFailure { err ->
                    if (!cameraHolder.disposed) {
                        cameraError = "Cameră indisponibilă: ${err.message}"
                    }
                }
            },
            mainExecutor,
        )

        onDispose {
            cameraHolder.disposed = true
            runCatching { cameraHolder.camera?.cameraControl?.enableTorch(false) }
            cameraHolder.camera = null
            cameraHolder.pendingRequest?.willNotProvideSurface()
            cameraHolder.pendingRequest = null
            val provider = cameraHolder.provider
            cameraHolder.preview?.let { runCatching { provider?.unbind(it) } }
            cameraHolder.analysis?.let { runCatching { provider?.unbind(it) } }
            cameraHolder.preview = null
            cameraHolder.analysis = null
        }
    }

    val accentColor = when (reading.phase) {
        BiometricPhase.COMPLETED -> NominalGreen
        BiometricPhase.MEASURING -> if (reading.bpm != null) AlertRed else ElectricCyan
        BiometricPhase.CALIBRATING -> ThermalAmber
        BiometricPhase.WAITING_FOR_FINGER -> ElectricCyan
    }

    val beatPulseAlpha by animateFloatAsState(
        targetValue = if (reading.beatPulseTick % 2L == 1L && reading.fingerDetected) 1f else 0.45f,
        animationSpec = tween(durationMillis = 140),
        label = "beat_pulse",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF060B17), VoidObsidian, Color(0xFF0A0F1E)),
                ),
            )
            .testTag("biometric_scanner_overlay"),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            // Top Tricorder Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "XILON TRICORDER BIOMETRIC",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = ElectricCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = cameraError ?: reading.phase.labelRo,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (cameraError != null) AlertRed else accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("biometric_close_button"),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Închide tricorderul biometric", tint = Color.White)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Scrollable telemetry core
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Optical Sensor Preview Ring + Huge BPM Readout
                Surface(
                    color = DeepSlate.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // Circular Optical Camera Preview inside Radial Progress Arc
                        Box(
                            modifier = Modifier.size(124.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    TextureView(ctx).apply {
                                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                                                cameraHolder.surfaceTexture = surface
                                                cameraHolder.tryFulfill()
                                            }
                                            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}
                                            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                                cameraHolder.surfaceTexture = null
                                                return true
                                            }
                                            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .size(96.dp)
                                    .clip(CircleShape),
                            )

                            // Radial progress & heartbeat aura
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val strokePx = 7.dp.toPx()
                                val inset = strokePx / 2f
                                val arcSize = Size(size.width - strokePx, size.height - strokePx)
                                drawArc(
                                    color = PanelBorder,
                                    startAngle = -90f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                                )
                                drawArc(
                                    color = if (reading.fingerDetected) accentColor.copy(alpha = beatPulseAlpha) else ElectricCyan.copy(alpha = 0.35f),
                                    startAngle = -90f,
                                    sweepAngle = (reading.progress * 360f).coerceIn(0f, 360f),
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                                )
                            }
                        }

                        // Live BPM & Signal Lock Readout
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "PULS ARTERIAL",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = reading.bpm?.toString() ?: "--",
                                    fontSize = 52.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (reading.bpm != null) Color.White else Color.White.copy(alpha = 0.45f),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "BPM",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = AlertRed,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                            }
                            Text(
                                text = if (reading.fingerDetected) {
                                    "Semnal PPG: ${reading.signalQualityPercent}% • ${(reading.progress * 100f).roundToInt()}%"
                                } else {
                                    "Contact deget: LIPSĂ"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (reading.fingerDetected) NominalGreen else ThermalAmber,
                            )
                            LinearProgressIndicator(
                                progress = { reading.progress },
                                color = accentColor,
                                trackColor = ElevatedPanel,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                            )
                        }
                    }
                }

                // Live Arterial PPG Oscilloscope
                Surface(
                    color = DeepSlate,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, PanelBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "OSCILOSCOP OPTIC PPG (30 Hz)",
                                style = MaterialTheme.typography.labelMedium,
                                color = ElectricCyan,
                            )
                            Text(
                                text = "R:${reading.redMean.roundToInt()} G:${reading.greenMean.roundToInt()} B:${reading.blueMean.roundToInt()}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(118.dp)
                                .background(VoidObsidian, RoundedCornerShape(12.dp)),
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                // Subtle telemetry grid
                                val gridColor = PanelBorder.copy(alpha = 0.45f)
                                for (i in 1..3) {
                                    val y = size.height * i / 4f
                                    drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                                }
                                for (i in 1..5) {
                                    val x = size.width * i / 6f
                                    drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                                }

                                val pts = reading.waveform
                                if (pts.size >= 2) {
                                    val midY = size.height / 2f
                                    val ampY = size.height * 0.40f
                                    val dx = size.width / (pts.size - 1).coerceAtLeast(1)
                                    val path = Path()
                                    pts.forEachIndexed { idx, v ->
                                        val x = idx * dx
                                        val y = midY - v * ampY
                                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                                    }
                                    val traceColor = if (reading.phase == BiometricPhase.COMPLETED) NominalGreen else AlertRed
                                    drawPath(
                                        path = path,
                                        color = traceColor.copy(alpha = 0.25f),
                                        style = Stroke(width = 9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                    )
                                    drawPath(
                                        path = path,
                                        color = traceColor,
                                        style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                                    )
                                }
                            }
                            if (reading.waveform.size < 4) {
                                Text(
                                    text = "Aștept unda arterială din capilarele degetului...",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.55f),
                                    modifier = Modifier.align(Alignment.Center),
                                )
                            }
                        }
                    }
                }

                // 3 Real Derived Biomarker Cards
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BiometricMetricTile(
                        title = "HRV (RMSSD)",
                        value = reading.hrvRmssdMs?.let { "$it ms" } ?: "--",
                        subtitle = "Variabilitate",
                        accent = ElectricCyan,
                        modifier = Modifier.weight(1f),
                    )
                    val stressAccent = when (val s = reading.stressScore) {
                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                        in 0..29 -> NominalGreen
                        in 30..54 -> ElectricCyan
                        in 55..74 -> ThermalAmber
                        else -> AlertRed
                    }
                    BiometricMetricTile(
                        title = "STRES (EST.)",
                        value = reading.stressScore?.let { "$it/100" } ?: "--",
                        subtitle = if (reading.stressScore != null) "${reading.stressLabel} • neclinic" else "Necesită HRV",
                        accent = stressAccent,
                        modifier = Modifier.weight(1f),
                    )
                    BiometricMetricTile(
                        title = "RESPIRAȚIE",
                        value = reading.respiratoryRate?.let { "$it /min" } ?: "--",
                        subtitle = "Ritm RSA est.",
                        accent = NominalGreen,
                        modifier = Modifier.weight(1f),
                    )
                }

                // Placement Guide or Final Optical Summary Card
                val summary = reading.summary
                Surface(
                    color = if (summary != null) NominalGreen.copy(alpha = 0.14f) else ElevatedPanel,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        1.dp,
                        if (summary != null) NominalGreen else PanelBorder,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = if (summary != null) "Estimare Optică PPG Salvată ✓ (nu este diagnostic)" else "Ghid Senzor Optic",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (summary != null) NominalGreen else ElectricCyan,
                        )
                        Text(
                            text = summary?.advice ?: reading.statusHint,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Bottom Action Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { torchEnabled = !torchEnabled },
                    border = BorderStroke(1.dp, if (torchEnabled) ThermalAmber else PanelBorder),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("biometric_torch_button"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_flashlight),
                        contentDescription = "Comută blițul optic",
                        tint = if (torchEnabled) ThermalAmber else Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (torchEnabled) "Bliț PORNIT" else "Bliț OPRIT",
                        color = if (torchEnabled) ThermalAmber else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Button(
                    onClick = {
                        val currentBpm = reading.bpm
                        if (reading.summary == null && currentBpm != null && reading.progress >= 0.50f) {
                            val hrv = reading.hrvRmssdMs
                            val stressPair = hrv?.let { BiometricPpgLogic.computeStressScore(currentBpm, it) }
                            val manualSummary = BiometricScanSummary(
                                bpm = currentBpm,
                                hrvRmssdMs = hrv,
                                stressScore = stressPair?.first,
                                stressLabel = stressPair?.second ?: "Indisponibil",
                                respiratoryRate = reading.respiratoryRate,
                                signalQualityPercent = reading.signalQualityPercent,
                                durationSec = (reading.progress * 12f).roundToInt().coerceAtLeast(1),
                                advice = BiometricPpgLogic.buildAdvice(currentBpm, stressPair?.first),
                            )
                            reportedSummary = true
                            torchEnabled = false
                            onScanCompleted(manualSummary)
                        } else {
                            reportedSummary = false
                            session.reset()
                            reading = BiometricReading()
                            torchEnabled = true
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (reading.summary == null && reading.bpm != null && reading.progress >= 0.50f) {
                            NominalGreen
                        } else {
                            ElectricCyan
                        },
                        contentColor = VoidObsidian,
                    ),
                    modifier = Modifier
                        .weight(1.15f)
                        .height(48.dp)
                        .testTag("biometric_reset_save_button"),
                ) {
                    if (reading.summary == null && reading.bpm != null && reading.progress >= 0.50f) {
                        Text("Salvează acum", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Rescanare", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun BiometricMetricTile(
    title: String,
    value: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = DeepSlate,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, PanelBorder),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                ),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
