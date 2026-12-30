package com.xilon.jarvis

import android.content.Context
import android.os.SystemClock
import com.jarvis.ai.memory.ModelStore
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * 100% offline streaming Wake Word detector powered by Sherpa-ONNX [KeywordSpotter].
 *
 * Uses a compact Zipformer transducer KWS model (`encoder*.onnx`, `decoder*.onnx`, `joiner*.onnx`,
 * `tokens.txt`) and dynamically builds `keywords.txt` from user-defined wake phrases.
 */
class SherpaWakeWordEngine(context: Context) : NeuralWakeWord {
    private val appContext = context.applicationContext

    override val engineName: String = "Sherpa-ONNX KWS"

    @Volatile
    override var unavailableReason: String? = null
        private set

    @Volatile
    private var spotter: KeywordSpotter? = null

    @Volatile
    private var stream: OnlineStream? = null

    private var lastDetectionAt: Long = 0L

    override fun isInstalled(): Boolean = ModelStore.findSherpaKwsFiles(appContext) != null

    override fun initialize(
        keywords: List<String>,
        threshold: Float,
        scoreBoost: Float,
    ): Boolean {
        close()
        val bundle = ModelStore.findSherpaKwsFiles(appContext)
        if (bundle == null) {
            unavailableReason =
                "Lipsesc fișierele Sherpa-ONNX KWS (encoder*.onnx, decoder*.onnx, joiner*.onnx, tokens.txt). " +
                    "Importă arhiva ZIP sau fișierele KWS din fila Modele."
            return false
        }

        return try {
            val activePhrases = keywords.ifEmpty { SherpaKwsKeywords.parsePhrases(SherpaKwsKeywords.DEFAULT_PHRASES) }
            val activeKeywordsFile = SherpaKwsKeywords.prepareKeywordsFile(
                outputFile = File(appContext.filesDir, "kws_active_keywords.txt"),
                phrases = activePhrases,
                tokensFile = bundle.tokens,
                fallbackKeywordsFile = bundle.keywordsFile,
                scoreBoost = scoreBoost,
                threshold = threshold,
            )

            val config = KeywordSpotterConfig(
                featConfig = FeatureConfig(
                    sampleRate = SAMPLE_RATE,
                    featureDim = FEATURE_DIM,
                ),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = bundle.encoder.absolutePath,
                        decoder = bundle.decoder.absolutePath,
                        joiner = bundle.joiner.absolutePath,
                    ),
                    tokens = bundle.tokens.absolutePath,
                    numThreads = Runtime.getRuntime().availableProcessors().coerceIn(1, 2),
                    provider = "cpu",
                ),
                maxActivePaths = 4,
                keywordsFile = activeKeywordsFile.absolutePath,
                keywordsScore = scoreBoost.coerceIn(0.5f, 4.0f),
                keywordsThreshold = threshold.coerceIn(0.05f, 0.95f),
            )

            val createdSpotter = KeywordSpotter(assetManager = null, config = config)
            val createdStream = createdSpotter.createStream()
            spotter = createdSpotter
            stream = createdStream
            lastDetectionAt = 0L
            unavailableReason = null
            true
        } catch (t: Throwable) {
            close()
            unavailableReason = "Inițializare Sherpa KWS eșuată: ${t.message ?: t.javaClass.simpleName}"
            false
        }
    }

    override fun acceptSamples(pcm16: ShortArray, count: Int): String? {
        val activeSpotter = spotter ?: return null
        val activeStream = stream ?: return null
        if (count <= 0) return null

        return runCatching {
            val safeCount = count.coerceAtMost(pcm16.size)
            val floats = FloatArray(safeCount) { idx -> pcm16[idx] / 32768.0f }
            activeStream.acceptWaveform(floats, SAMPLE_RATE)

            var spotted: String? = null
            while (activeSpotter.isReady(activeStream)) {
                activeSpotter.decode(activeStream)
                val kw = activeSpotter.getResult(activeStream).keyword.replace('_', ' ').trim()
                if (kw.isNotEmpty()) {
                    val now = SystemClock.elapsedRealtime()
                    activeSpotter.reset(activeStream)
                    if (now - lastDetectionAt >= DETECTION_COOLDOWN_MS) {
                        lastDetectionAt = now
                        spotted = kw
                    }
                }
            }
            spotted
        }.getOrNull()
    }

    override fun reset() {
        val activeSpotter = spotter ?: return
        val activeStream = stream ?: return
        runCatching { activeSpotter.reset(activeStream) }
    }

    override fun close() {
        runCatching { stream?.release() }
        stream = null
        runCatching { spotter?.release() }
        spotter = null
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FEATURE_DIM = 80
        const val DETECTION_COOLDOWN_MS = 2_500L
    }
}
