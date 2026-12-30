package com.xilon.jarvis.ui

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import java.io.ByteArrayOutputStream
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.ui.res.painterResource
import com.xilon.jarvis.R
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.xilon.jarvis.ui.theme.CyanMuted
import com.xilon.jarvis.ui.theme.DeepSlate
import com.xilon.jarvis.ui.theme.ElectricCyan
import com.xilon.jarvis.ui.theme.NominalGreen
import com.xilon.jarvis.ui.theme.PanelBorder
import com.xilon.jarvis.ui.theme.ThermalAmber
import com.xilon.jarvis.ui.theme.VoidObsidian
import java.util.concurrent.Executors

enum class VisionScanMode(val labelRo: String) {
    OCR("OCR Text Offline"),
    QR("Scaner QR / Coduri"),
}

@OptIn(ExperimentalGetImage::class)
@Composable
fun OfflineVisionOverlay(
    initialMode: VisionScanMode,
    autoSaveToRag: Boolean,
    visionVlmLoaded: Boolean,
    liveAnswer: String,
    liveListening: Boolean,
    liveBusy: Boolean,
    onSpeakText: (String) -> Unit,
    onIndexToRag: (title: String, content: String) -> Unit,
    onOpenQrValue: (String) -> Unit,
    onAnalyzeFrameWithVlm: (ByteArray) -> Unit,
    onAskLiveVoice: (jpegBytes: ByteArray, liveOcrText: String) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember(context) { ContextCompat.getMainExecutor(context) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    var scanMode by remember(initialMode) { mutableStateOf(initialMode) }
    var detectedText by remember { mutableStateOf("") }
    var detectedQr by remember { mutableStateOf<String?>(null) }
    var frozen by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Îndreaptă camera spre text sau cod QR...") }
    var ragSavedBanner by remember { mutableStateOf(false) }

    val textRecognizer = remember { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    val barcodeScanner = remember { BarcodeScanning.getClient() }

    val cameraHolder = remember {
        object {
            var provider: ProcessCameraProvider? = null
            var surfaceTexture: SurfaceTexture? = null
            var textureView: TextureView? = null
            var pendingRequest: SurfaceRequest? = null
            var lastAnalyzeMs = 0L

            fun tryFulfill() {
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

    DisposableEffect(lifecycleOwner, scanMode) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                runCatching {
                    val provider = future.get()
                    cameraHolder.provider = provider
                    val preview = Preview.Builder().build()
                    preview.setSurfaceProvider { req ->
                        cameraHolder.pendingRequest?.willNotProvideSurface()
                        cameraHolder.pendingRequest = req
                        cameraHolder.tryFulfill()
                    }
                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        val now = SystemClock.elapsedRealtime()
                        if (frozen || now - cameraHolder.lastAnalyzeMs < 550L) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        val mediaImage = imageProxy.image
                        if (mediaImage == null) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        cameraHolder.lastAnalyzeMs = now
                        val inputImage = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
                        if (scanMode == VisionScanMode.OCR) {
                            textRecognizer.process(inputImage)
                                .addOnSuccessListener { visionText ->
                                    val clean = visionText.text.trim()
                                    if (clean.isNotEmpty()) {
                                        detectedText = clean
                                        statusText = "Text recunoscut offline (${clean.length} caractere)"
                                        if (autoSaveToRag && !ragSavedBanner && clean.length >= 16) {
                                            ragSavedBanner = true
                                            frozen = true
                                            onIndexToRag("Scanare OCR Camera", clean)
                                            onSpeakText("Am scanat și indexat documentul în memoria ta locală RAG.")
                                        }
                                    }
                                }
                                .addOnCompleteListener { imageProxy.close() }
                        } else {
                            barcodeScanner.process(inputImage)
                                .addOnSuccessListener { barcodes ->
                                    val value = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                                    if (!value.isNullOrBlank()) {
                                        detectedQr = value
                                        detectedText = value
                                        frozen = true
                                        statusText = "Cod QR / Barcode detectat offline!"
                                    }
                                }
                                .addOnCompleteListener { imageProxy.close() }
                        }
                    }

                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                }.onFailure {
                    statusText = "Cameră indisponibilă: ${it.message}"
                }
            },
            mainExecutor,
        )

        onDispose {
            cameraHolder.pendingRequest?.willNotProvideSurface()
            cameraHolder.pendingRequest = null
            runCatching { cameraHolder.provider?.unbindAll() }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { textRecognizer.close() }
            runCatching { barcodeScanner.close() }
            analysisExecutor.shutdown()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VoidObsidian)
            .testTag("offline_vision_overlay"),
    ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    cameraHolder.textureView = this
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
            modifier = Modifier.fillMaxSize(),
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val boxW = size.width * 0.78f
            val boxH = if (scanMode == VisionScanMode.QR) boxW * 0.85f else size.height * 0.34f
            val left = (size.width - boxW) / 2f
            val top = size.height * 0.22f
            drawRoundRect(
                color = if (frozen) NominalGreen else ElectricCyan,
                topLeft = Offset(left, top),
                size = Size(boxW, boxH),
                cornerRadius = CornerRadius(24f, 24f),
                style = Stroke(width = 4f),
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(VoidObsidian.copy(alpha = 0.78f))
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "XILON Ochi Offline (ML Kit)",
                        style = MaterialTheme.typography.titleMedium,
                        color = ElectricCyan,
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (frozen) NominalGreen else Color.White.copy(alpha = 0.8f),
                    )
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("vision_close_button"),
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Închide scanerul", tint = Color.White)
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VisionScanMode.entries.forEach { mode ->
                    FilterChip(
                        selected = scanMode == mode,
                        onClick = {
                            scanMode = mode
                            frozen = false
                            detectedQr = null
                            detectedText = ""
                            ragSavedBanner = false
                            statusText = if (mode == VisionScanMode.OCR) "Scanez text offline..." else "Scanez cod QR / barcode..."
                        },
                        label = { Text(mode.labelRo, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CyanMuted,
                            selectedLabelColor = ElectricCyan,
                            containerColor = DeepSlate,
                            labelColor = Color.White.copy(alpha = 0.8f),
                        ),
                        modifier = Modifier.testTag("vision_mode_${mode.name.lowercase()}"),
                    )
                }
                FilterChip(
                    selected = frozen,
                    onClick = { frozen = !frozen },
                    label = { Text(if (frozen) "Reluare" else "Îngheață", style = MaterialTheme.typography.labelSmall) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = ThermalAmber.copy(alpha = 0.25f),
                        selectedLabelColor = ThermalAmber,
                        containerColor = DeepSlate,
                        labelColor = Color.White.copy(alpha = 0.8f),
                    ),
                    modifier = Modifier.testTag("vision_freeze_button"),
                )
            }
        }

        Surface(
            color = DeepSlate.copy(alpha = 0.94f),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            border = BorderStroke(1.dp, PanelBorder),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp)
                        .background(VoidObsidian, RoundedCornerShape(12.dp))
                        .padding(10.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = detectedText.ifBlank { "Aștept text sau cod QR în cadru (100% offline, fără internet)..." },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (detectedText.isNotBlank()) Color.White else Color.White.copy(alpha = 0.55f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            if (detectedText.isNotBlank()) {
                                frozen = true
                                onSpeakText(detectedText.take(600))
                            }
                        },
                        enabled = detectedText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = VoidObsidian),
                        modifier = Modifier.weight(1f).testTag("vision_speak_button"),
                    ) {
                        Text("Citește vocal")
                    }
                    Button(
                        onClick = {
                            if (detectedText.isNotBlank()) {
                                frozen = true
                                ragSavedBanner = true
                                val title = if (detectedQr != null) "QR Scanat" else "Scanare OCR Camera"
                                onIndexToRag(title, detectedText)
                            }
                        },
                        enabled = detectedText.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = NominalGreen, contentColor = VoidObsidian),
                        modifier = Modifier.weight(1f).testTag("vision_save_rag_button"),
                    ) {
                        Text(if (ragSavedBanner) "Salvat RAG ✓" else "Salvează RAG")
                    }
                }

                if (liveListening || liveBusy || liveAnswer.isNotBlank()) {
                    Surface(
                        color = VoidObsidian.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            when {
                                liveListening -> ThermalAmber
                                liveBusy -> ElectricCyan
                                else -> NominalGreen.copy(alpha = 0.7f)
                            },
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("vision_live_answer_card"),
                    ) {
                        Text(
                            text = when {
                                liveListening -> "🎙️ Te ascult... Întreabă ce vezi în cadru (ex: „ce scrie aici?”, „ce piesă e asta?”)"
                                liveBusy -> "⚡ Analizez cadrul live..."
                                else -> liveAnswer
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                fun captureCompressedFrame(): ByteArray? {
                    val bmp = cameraHolder.textureView?.bitmap ?: return null
                    val scale = minOf(1f, 512f / maxOf(bmp.width, bmp.height).toFloat())
                    val scaled = if (scale < 0.99f) {
                        Bitmap.createScaledBitmap(
                            bmp,
                            (bmp.width * scale).toInt().coerceAtLeast(64),
                            (bmp.height * scale).toInt().coerceAtLeast(64),
                            true,
                        ).also { bmp.recycle() }
                    } else {
                        bmp
                    }
                    return ByteArrayOutputStream().use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
                        scaled.recycle()
                        out.toByteArray()
                    }.takeIf { it.isNotEmpty() }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = {
                            val bytes = captureCompressedFrame() ?: ByteArray(0)
                            onAskLiveVoice(bytes, detectedText)
                        },
                        enabled = !liveListening && !liveBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (liveListening) ThermalAmber else ElectricCyan,
                            contentColor = VoidObsidian,
                        ),
                        modifier = Modifier
                            .weight(1.25f)
                            .testTag("vision_live_voice_ask_button"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_waveform),
                            contentDescription = "Întreabă vocal despre cadru",
                            modifier = Modifier.padding(end = 6.dp),
                        )
                        Text(
                            when {
                                liveListening -> "Ascult..."
                                liveBusy -> "Analizez..."
                                else -> "Întreabă vocal live"
                            },
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            val bytes = captureCompressedFrame() ?: return@OutlinedButton
                            onAnalyzeFrameWithVlm(bytes)
                        },
                        enabled = !liveBusy,
                        border = BorderStroke(1.dp, if (visionVlmLoaded) NominalGreen else ElectricCyan),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("vision_vlm_capture_button"),
                    ) {
                        Text(
                            if (visionVlmLoaded) "Descrie (VLM)" else "Analiză AI",
                            color = if (visionVlmLoaded) NominalGreen else ElectricCyan,
                        )
                    }
                }

                val qr = detectedQr
                if (!qr.isNullOrBlank()) {
                    OutlinedButton(
                        onClick = { onOpenQrValue(qr) },
                        border = BorderStroke(1.dp, ElectricCyan),
                        modifier = Modifier.fillMaxWidth().testTag("vision_open_qr_button"),
                    ) {
                        Text("Deschide / Copiază QR", color = ElectricCyan)
                    }
                }
            }
        }
    }
}
