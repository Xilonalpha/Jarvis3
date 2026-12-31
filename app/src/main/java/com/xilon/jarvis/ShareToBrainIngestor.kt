package com.xilon.jarvis

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

data class BrainIngestResult(
    val title: String,
    val category: String,
    val chunkCount: Int,
    val preview: String,
    val summaryMessage: String,
)

/**
 * 100% Offline "Share-to-Brain" Universal Ingestor.
 *
 * Accepts files shared from ANY Android app (WhatsApp, Chrome, Files, Gmail, Recorder) via
 * `ACTION_SEND` or picked via `OpenDocument()` — with ZERO broad storage permissions!
 *
 * Supported modalities:
 * - **PDF (`application/pdf`)**: Renders pages via Android [PdfRenderer] -> offline ML Kit OCR -> SQLite Vector RAG (`pdf`).
 * - **Audio (`audio/ *`)**: Decodes `.wav/.mp3/.m4a/.ogg/.opus` via [MediaExtractor] + [MediaCodec] -> resamples to 16 kHz mono PCM -> transcribes 100% offline via Sherpa-ONNX Whisper -> SQLite Vector RAG (`audio`).
 * - **Images (`image/ *`)**: Runs offline ML Kit OCR + optional local Vision VLM (`mmproj`) description -> SQLite Vector RAG (`image`).
 * - **Text / Links (`text/ *`)**: Direct semantic indexing into SQLite Vector RAG (`shared`).
 */
object ShareToBrainIngestor {
    private const val MAX_PDF_PAGES = 25
    private const val MAX_AUDIO_SECONDS = 180
    private const val TARGET_SAMPLE_RATE = 16_000

    suspend fun ingestShareIntent(
        context: Context,
        intent: Intent,
        vectorStore: LocalVectorStore,
        neuralSpeech: NeuralSpeech?,
        nativeModel: NativeModel?,
        visionProjectorLoaded: Boolean,
    ): BrainIngestResult? {
        if (intent.action != Intent.ACTION_SEND) return null
        val mime = intent.type.orEmpty().lowercase(Locale.ROOT)

        val sharedStreamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()

        return when {
            sharedStreamUri != null -> ingestUri(
                context = context,
                uri = sharedStreamUri,
                explicitMime = mime,
                fallbackTitle = sharedSubject,
                vectorStore = vectorStore,
                neuralSpeech = neuralSpeech,
                nativeModel = nativeModel,
                visionProjectorLoaded = visionProjectorLoaded,
            )
            sharedText.isNotBlank() -> ingestPlainText(
                title = sharedSubject.ifBlank { "Text distribuit (${sharedText.take(28)})" },
                text = sharedText,
                vectorStore = vectorStore,
            )
            else -> null
        }
    }

    suspend fun ingestUri(
        context: Context,
        uri: Uri,
        explicitMime: String? = null,
        fallbackTitle: String = "",
        vectorStore: LocalVectorStore,
        neuralSpeech: NeuralSpeech?,
        nativeModel: NativeModel?,
        visionProjectorLoaded: Boolean,
    ): BrainIngestResult {
        val resolvedName = resolveDisplayName(context, uri).ifBlank { fallbackTitle.ifBlank { "Document importat" } }
        val mime = (explicitMime?.takeIf { it.isNotBlank() && it != "*/*" }
            ?: context.contentResolver.getType(uri).orEmpty())
            .lowercase(Locale.ROOT)
        val ext = resolvedName.substringAfterLast('.', "").lowercase(Locale.ROOT)

        return when {
            mime == "application/pdf" || ext == "pdf" ->
                ingestPdf(context, uri, resolvedName, vectorStore)

            mime.startsWith("audio/") || ext in setOf("wav", "mp3", "m4a", "ogg", "opus", "aac", "flac", "amr") ->
                ingestAudio(context, uri, resolvedName, vectorStore, neuralSpeech)

            mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp") ->
                ingestImage(context, uri, resolvedName, vectorStore, nativeModel, visionProjectorLoaded)

            else -> {
                val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                    val buf = CharArray(4096)
                    val sb = StringBuilder()
                    while (sb.length < 250_000) {
                        val n = reader.read(buf, 0, minOf(buf.size, 250_000 - sb.length))
                        if (n <= 0) break
                        sb.append(buf, 0, n)
                    }
                    sb.toString()
                }.orEmpty().trim()
                require(raw.isNotBlank()) { "Fișierul «$resolvedName» nu conține text lizibil." }
                ingestPlainText(resolvedName, raw, vectorStore)
            }
        }
    }

    private fun ingestPlainText(
        title: String,
        text: String,
        vectorStore: LocalVectorStore,
    ): BrainIngestResult {
        val docId = "shared:${java.util.UUID.randomUUID()}"
        val chunks = vectorStore.upsertDocument(docId, title, LocalVectorStore.CATEGORY_SHARED, text)
        return BrainIngestResult(
            title = title,
            category = LocalVectorStore.CATEGORY_SHARED,
            chunkCount = chunks,
            preview = text.take(220),
            summaryMessage = "Share-to-Brain: «$title» indexat offline ($chunks fragmente RAG).",
        )
    }

    private suspend fun ingestPdf(
        context: Context,
        uri: Uri,
        title: String,
        vectorStore: LocalVectorStore,
    ): BrainIngestResult {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Nu am putut deschide fișierul PDF «$title».")
        val extracted = StringBuilder()
        var pagesProcessed = 0
        var totalPages = 0
        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                totalPages = renderer.pageCount
                val pageCount = totalPages.coerceAtMost(MAX_PDF_PAGES)
                for (i in 0 until pageCount) {
                    renderer.openPage(i).use { page ->
                        val scale = (1400f / maxOf(page.width, 1)).coerceIn(1.2f, 2.2f)
                        val width = (page.width * scale).toInt().coerceIn(400, 2200)
                        val height = (page.height * scale).toInt().coerceIn(400, 2800)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bitmap).drawColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val pageText = runOfflineOcr(bitmap)
                            if (pageText.isNotBlank()) {
                                extracted.append("[Pagina ").append(i + 1).append("]\n")
                                extracted.append(pageText).append("\n\n")
                            }
                            pagesProcessed++
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        }

        val fullText = extracted.toString().trim()
        require(fullText.isNotBlank()) { "Nu am detectat text în PDF-ul «$title» ($pagesProcessed pagini scanate)." }
        val docId = "pdf:${java.util.UUID.randomUUID()}"
        val chunks = vectorStore.upsertDocument(docId, title, LocalVectorStore.CATEGORY_PDF, fullText)
        return BrainIngestResult(
            title = title,
            category = LocalVectorStore.CATEGORY_PDF,
            chunkCount = chunks,
            preview = fullText.take(240),
            summaryMessage = "PDF indexat 100% offline: «$title» ($pagesProcessed din $totalPages pagini, maximum $MAX_PDF_PAGES → $chunks fragmente în memoria RAG). Acum mă poți întreba orice din el!",
        )
    }

    private suspend fun ingestImage(
        context: Context,
        uri: Uri,
        title: String,
        vectorStore: LocalVectorStore,
        nativeModel: NativeModel?,
        visionProjectorLoaded: Boolean,
    ): BrainIngestResult {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val maxImgBytes = 16 * 1024 * 1024
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                require(total <= maxImgBytes) { "Imaginea «$title» depășește limita de 16 MB." }
                baos.write(buf, 0, n)
            }
            baos.toByteArray()
        } ?: error("Nu am putut citi imaginea «$title».")
        val bitmap = decodeBoundedBitmap(rawBytes, 2048)
            ?: error("Imagine invalidă: «$title».")

        val ocrText = try {
            runOfflineOcr(bitmap)
        } finally {
            bitmap.recycle()
        }

        var visionDescription = ""
        if (visionProjectorLoaded && nativeModel != null && nativeModel.hasVisionProjector()) {
            val scaledJpeg = scaleToJpegBytes(rawBytes)
            if (scaledJpeg != null) {
                visionDescription = runCatching {
                    nativeModel.generateVision(
                        imageBytes = scaledJpeg,
                        systemPrompt = "Ești XILON Vision AI offline. Răspunde scurt și precis în limba română.",
                        prompt = "Descrie concis ce apare în această imagine și orice detaliu important.",
                        maxTokens = 160,
                    )
                }.getOrNull().orEmpty().trim()
            }
        }

        val combined = buildString {
            if (visionDescription.isNotBlank()) {
                append("Descriere vizuală AI:\n").append(visionDescription).append("\n\n")
            }
            if (ocrText.isNotBlank()) {
                append("Text OCR detectat:\n").append(ocrText)
            }
        }.trim()

        require(combined.isNotBlank()) { "Nu am găsit text OCR în imaginea «$title». Instalează SmolVLM din fila Modele pentru descriere vizuală AI." }
        val docId = "img:${java.util.UUID.randomUUID()}"
        val chunks = vectorStore.upsertDocument(docId, title, LocalVectorStore.CATEGORY_IMAGE, combined)
        return BrainIngestResult(
            title = title,
            category = LocalVectorStore.CATEGORY_IMAGE,
            chunkCount = chunks,
            preview = combined.take(240),
            summaryMessage = "Imagine indexată în memorie: «$title» ($chunks fragmente RAG).\n${combined.take(220)}",
        )
    }

    private suspend fun ingestAudio(
        context: Context,
        uri: Uri,
        title: String,
        vectorStore: LocalVectorStore,
        neuralSpeech: NeuralSpeech?,
    ): BrainIngestResult {
        require(neuralSpeech != null && neuralSpeech.isInstalled()) {
            "Pentru transcrierea notelor vocale / audio 100% offline, instalează mai întâi «Whisper Tiny Multilingual» (1-tap) din fila Modele."
        }
        val pcm16k = decodeAudioUriTo16kMonoFloat(context, uri)
        require(pcm16k.isNotEmpty()) { "Nu am putut decoda fluxul audio din «$title»." }
        val transcript = neuralSpeech.transcribePcm16k(pcm16k).trim()
        require(transcript.isNotBlank()) { "Nu am detectat vorbire clară în fișierul audio «$title»." }

        val durationSec = pcm16k.size / TARGET_SAMPLE_RATE
        val docId = "audio:${java.util.UUID.randomUUID()}"
        val chunks = vectorStore.upsertDocument(
            docId = docId,
            title = "Audio: $title",
            category = LocalVectorStore.CATEGORY_AUDIO,
            text = "Transcriere audio ($durationSec sec) — $title:\n$transcript",
        )
        return BrainIngestResult(
            title = title,
            category = LocalVectorStore.CATEGORY_AUDIO,
            chunkCount = chunks,
            preview = transcript.take(240),
            summaryMessage = "Audio transcris 100% offline ($durationSec s → $chunks fragmente RAG):\n„${transcript.take(280)}”",
        )
    }

    private suspend fun runOfflineOcr(bitmap: Bitmap): String = suspendCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val image = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                recognizer.close()
                cont.resume(visionText.text.trim())
            }
            .addOnFailureListener {
                recognizer.close()
                cont.resume("")
            }
    }

    private fun decodeBoundedBitmap(rawBytes: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight).toLong() > maxSide.toLong() * sample) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, options)
    }

    private fun scaleToJpegBytes(rawBytes: ByteArray): ByteArray? = runCatching {
        val orig = decodeBoundedBitmap(rawBytes, 768) ?: return@runCatching null
        val maxSide = 768
        val ratio = minOf(maxSide.toFloat() / orig.width, maxSide.toFloat() / orig.height, 1f)
        val target = if (ratio < 1f) {
            Bitmap.createScaledBitmap(orig, (orig.width * ratio).toInt().coerceAtLeast(1), (orig.height * ratio).toInt().coerceAtLeast(1), true)
                .also { orig.recycle() }
        } else {
            orig
        }
        val baos = ByteArrayOutputStream()
        target.compress(Bitmap.CompressFormat.JPEG, 86, baos)
        target.recycle()
        baos.toByteArray()
    }.getOrNull()

    /**
     * Hardware-accelerated offline audio decoder (`MediaExtractor` + `MediaCodec`) converting
     * `.mp3`, `.m4a`, `.ogg`, `.opus`, `.wav`, `.aac` into 16 kHz mono float32 PCM for Whisper.
     */
    private fun decodeAudioUriTo16kMonoFloat(context: Context, uri: Uri): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return FloatArray(0)
            extractor.selectTrack(audioTrackIndex)

            val mime = audioFormat.getString(MediaFormat.KEY_MIME) ?: return FloatArray(0)
            var srcSampleRate = audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            require(srcSampleRate in 8_000..192_000 && srcChannels in 1..8) { "Format audio nesuportat." }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(audioFormat, null, null, 0)
            codec.start()

            val maxRawSamples = srcSampleRate * MAX_AUDIO_SECONDS
            var monoBuf = FloatArray(minOf(maxRawSamples, 65_536))
            var monoSize = 0
            val decodeStartMs = System.nanoTime() / 1_000_000L
            val maxDecodeMs = 20_000L
            val info = MediaCodec.BufferInfo()
            var sawInputEos = false
            var sawOutputEos = false

            while (!sawOutputEos && monoSize < maxRawSamples) {
                if ((System.nanoTime() / 1_000_000L) - decodeStartMs > maxDecodeMs) {
                    error("Decodare audio expirată; importul nu a fost finalizat.")
                }
                if (!sawInputEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val sampleSize = if (inBuf != null) extractor.readSampleData(inBuf, 0) else -1
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEos = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        require(srcSampleRate in 8_000..192_000 && srcChannels in 1..8) { "Format PCM nesuportat." }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            require(outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_16BIT) { "Decoderul nu a furnizat PCM 16-bit." }
                        }
                    }
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val shortBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val frameCount = shortBuf.remaining() / srcChannels
                            if (monoSize + frameCount > monoBuf.size) {
                                val targetCap = minOf(maxRawSamples, maxOf(monoBuf.size * 2, monoSize + frameCount))
                                monoBuf = monoBuf.copyOf(targetCap)
                            }
                            for (f in 0 until frameCount) {
                                var sum = 0f
                                for (c in 0 until srcChannels) {
                                    sum += shortBuf.get() / 32768f
                                }
                                if (monoSize < monoBuf.size) {
                                    monoBuf[monoSize++] = sum / srcChannels
                                } else {
                                    break
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            sawOutputEos = true
                        }
                    }
                }
            }

            if (monoSize == 0) return FloatArray(0)
            if (srcSampleRate == TARGET_SAMPLE_RATE) return monoBuf.copyOf(monoSize)

            // Linear interpolation resample to 16 kHz directly from primitive FloatArray
            val ratio = srcSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
            val outLen = ((monoSize / ratio).toInt()).coerceAtMost(TARGET_SAMPLE_RATE * MAX_AUDIO_SECONDS)
            val resampled = FloatArray(outLen)
            for (i in 0 until outLen) {
                val srcPos = i * ratio
                val i0 = srcPos.toInt().coerceIn(0, monoSize - 1)
                val i1 = (i0 + 1).coerceIn(0, monoSize - 1)
                val frac = (srcPos - i0).toFloat()
                resampled[i] = monoBuf[i0] * (1f - frac) + monoBuf[i1] * frac
            }
            return resampled
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val name = c.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/').orEmpty()
    }
}
