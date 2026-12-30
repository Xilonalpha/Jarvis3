package com.xilon.jarvis

import android.content.Context
import java.io.Closeable

/**
 * Abstraction for offline streaming neural Wake Word (Keyword Spotting) engines.
 * Implemented by [SherpaWakeWordEngine] when Sherpa-ONNX is enabled.
 */
interface NeuralWakeWord : Closeable {
    val engineName: String
    val unavailableReason: String?

    fun isInstalled(): Boolean

    fun initialize(
        keywords: List<String>,
        threshold: Float = SherpaKwsKeywords.DEFAULT_THRESHOLD,
        scoreBoost: Float = SherpaKwsKeywords.DEFAULT_SCORE_BOOST,
    ): Boolean

    /**
     * Feeds 16 kHz mono PCM16 audio samples and returns the detected wake keyword,
     * or null if no keyword was triggered on this chunk.
     */
    fun acceptSamples(pcm16: ShortArray, count: Int = pcm16.size): String?

    fun reset()
}

object NeuralWakeWordFactory {
    fun create(context: Context): NeuralWakeWord? = try {
        Class.forName("com.xilon.jarvis.SherpaWakeWordEngine")
            .getConstructor(Context::class.java)
            .newInstance(context) as NeuralWakeWord
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    fun isSherpaRuntimeLinked(): Boolean = try {
        Class.forName("com.k2fsa.sherpa.onnx.KeywordSpotter")
        true
    } catch (_: Throwable) {
        false
    }
}
