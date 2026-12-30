package com.jarvis.assistant.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.xilon.jarvis.ConversationalSpeechFormatter
import com.xilon.jarvis.VoicePersona
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 100% Offline ChatGPT-grade Romanian Neural TTS engine powered by Sherpa-ONNX Piper VITS
 * (`vits-piper-ro_RO-mihai-medium`).
 *
 * Streams sentences incrementally through [AudioOut] (low-latency 24 kHz float AudioTrack) while
 * synthesizing the next sentence in parallel, emitting real-time loudness pulses for orb lip-sync
 * and supporting instant (<20 ms) barge-in interruption.
 */
object RomanianPiperVoice {
    private const val TAG = "RomanianPiperVoice"
    private const val IDLE_UNLOAD_MS = 600_000L

    fun modelDir(context: Context): File = File(context.filesDir, "piper_ro")

    fun resolveModelFile(context: Context): File? {
        val dir = modelDir(context)
        if (!dir.isDirectory) return null
        return dir.listFiles()?.firstOrNull {
            it.isFile && it.extension.equals("onnx", ignoreCase = true) && it.length() > 1_000_000L
        }
    }

    fun isInstalled(context: Context): Boolean {
        val dir = modelDir(context)
        return resolveModelFile(context) != null &&
            File(dir, "tokens.txt").isFile &&
            File(dir, "espeak-ng-data").isDirectory
    }

    private val main = Handler(Looper.getMainLooper())
    private val synthExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "xilon-piper-synth").apply { priority = Thread.MAX_PRIORITY }
    }
    private val playExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "xilon-piper-play").apply { priority = Thread.MAX_PRIORITY }
    }
    private val cadenceExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "xilon-piper-cadence").apply { isDaemon = true }
    }

    @Volatile private var tts: OfflineTts? = null
    @Volatile var failed: Boolean = false
        private set
    @Volatile var lastError: String? = null
        private set

    private var unloadTask: ScheduledFuture<*>? = null
    private var cadenceTask: ScheduledFuture<*>? = null

    private val speakingFlag = AtomicBoolean(false)
    private val streamGeneration = AtomicInteger(0)

    private data class AudioPiece(val samples: FloatArray, val sampleRate: Int)
    private val END_SENTENCE = "__XILON_STREAM_END__"
    private val END_AUDIO = AudioPiece(FloatArray(0), 22050)

    @Volatile private var activeSentenceQueue: LinkedBlockingQueue<String>? = null

    fun isSpeaking(): Boolean = speakingFlag.get()

    fun resetFailure() {
        failed = false
        lastError = null
    }

    fun warmUp(context: Context) {
        val app = context.applicationContext
        if (!isInstalled(app) || failed) return
        synthExecutor.execute {
            engine(app)
            scheduleUnload()
        }
    }

    fun speak(
        context: Context,
        text: String,
        persona: VoicePersona = VoicePersona.SOL,
        onSpeakingChanged: ((Boolean) -> Unit)? = null,
        onCadence: ((Float) -> Unit)? = null,
        onDone: (() -> Unit)? = null,
    ) {
        val clean = ConversationalSpeechFormatter.cleanForSpeech(text)
        if (clean.isBlank()) {
            main.post { onDone?.invoke() }
            return
        }
        val chunks = SpeechChunks.split(clean, first = 64, max = 145)
        if (chunks.isEmpty()) {
            main.post { onDone?.invoke() }
            return
        }
        beginStream(context, persona, onSpeakingChanged, onCadence, onDone)
        chunks.forEach { enqueueStreamSentence(it) }
        finishStream()
    }

    fun beginStream(
        context: Context,
        persona: VoicePersona = VoicePersona.SOL,
        onSpeakingChanged: ((Boolean) -> Unit)? = null,
        onCadence: ((Float) -> Unit)? = null,
        onDone: (() -> Unit)? = null,
    ) {
        val app = context.applicationContext
        val ticket = AudioOut.interrupt()
        val gen = streamGeneration.incrementAndGet()
        val sentenceQueue = LinkedBlockingQueue<String>()
        val audioQueue = LinkedBlockingQueue<AudioPiece>()
        activeSentenceQueue = sentenceQueue
        speakingFlag.set(true)
        startCadencePump(ticket, onCadence)
        main.post { onSpeakingChanged?.invoke(true) }

        val speed = mapPersonaSpeed(persona)

        // Producer thread: synthesizes sentences ahead of playback
        synthExecutor.execute {
            try {
                val engine = engine(app) ?: throw IllegalStateException("Romanian Piper VITS indisponibil")
                val rate = engine.sampleRate().takeIf { it > 0 } ?: 22050
                while (AudioOut.isCurrent(ticket) && streamGeneration.get() == gen) {
                    val sentence = sentenceQueue.poll(60, TimeUnit.MILLISECONDS) ?: continue
                    if (sentence === END_SENTENCE) break
                    if (sentence.isBlank()) continue
                    val generated = engine.generate(sentence, 0, speed)
                    if (!AudioOut.isCurrent(ticket) || streamGeneration.get() != gen) break
                    if (generated.samples.isNotEmpty()) {
                        audioQueue.put(AudioPiece(generated.samples, generated.sampleRate.takeIf { it > 0 } ?: rate))
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Piper synthesis error", t)
                lastError = t.message
            } finally {
                audioQueue.put(END_AUDIO)
                scheduleUnload()
            }
        }

        // Consumer thread: plays synthesized float audio smoothly via AudioOut
        playExecutor.execute {
            try {
                val playback = AudioOut.Playback(ticket)
                while (true) {
                    val piece = audioQueue.poll(50, TimeUnit.MILLISECONDS)
                    if (piece == null) {
                        if (!AudioOut.isCurrent(ticket)) break
                        continue
                    }
                    if (piece === END_AUDIO) {
                        playback.finish()
                        break
                    }
                    if (!playback.writeAtRate(piece.samples, piece.sampleRate)) break
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Piper playback error", t)
                lastError = t.message
            } finally {
                if (streamGeneration.get() == gen) {
                    speakingFlag.set(false)
                    stopCadencePump()
                    main.post {
                        onCadence?.invoke(0f)
                        onSpeakingChanged?.invoke(false)
                        if (AudioOut.isCurrent(ticket)) onDone?.invoke()
                    }
                }
            }
        }
    }

    fun enqueueStreamSentence(sentence: String) {
        val clean = ConversationalSpeechFormatter.cleanForSpeech(sentence)
        if (clean.isBlank()) return
        activeSentenceQueue?.offer(clean)
    }

    fun finishStream(trailingFragment: String = "") {
        if (trailingFragment.isNotBlank()) {
            enqueueStreamSentence(trailingFragment)
        }
        activeSentenceQueue?.offer(END_SENTENCE)
    }

    fun stop() {
        streamGeneration.incrementAndGet()
        activeSentenceQueue?.clear()
        activeSentenceQueue?.offer(END_SENTENCE)
        activeSentenceQueue = null
        speakingFlag.set(false)
        stopCadencePump()
        AudioOut.stop()
    }

    fun unload() {
        synthExecutor.execute {
            unloadTask?.cancel(false)
            runCatching { tts?.release() }
            tts = null
        }
    }

    private fun startCadencePump(ticket: Int, onCadence: ((Float) -> Unit)?) {
        stopCadencePump()
        if (onCadence == null) return
        cadenceTask = cadenceExecutor.scheduleAtFixedRate({
            if (!AudioOut.isCurrent(ticket) || !speakingFlag.get()) {
                return@scheduleAtFixedRate
            }
            val lvl = AudioOut.level()
            main.post { onCadence(lvl) }
        }, 0L, 45L, TimeUnit.MILLISECONDS)
    }

    private fun stopCadencePump() {
        cadenceTask?.cancel(false)
        cadenceTask = null
    }

    private fun mapPersonaSpeed(persona: VoicePersona): Float = when (persona) {
        VoicePersona.SOL -> 1.03f
        VoicePersona.NOVA -> 1.10f
        VoicePersona.COVE -> 0.94f
        VoicePersona.BREEZE -> 1.06f
        VoicePersona.EMBER -> 1.14f
    }

    private fun engine(context: Context): OfflineTts? {
        tts?.let { return it }
        if (failed) return null
        val modelFile = resolveModelFile(context) ?: return null
        val dir = modelDir(context)
        return try {
            val t0 = SystemClock.elapsedRealtime()
            val vitsConfig = OfflineTtsVitsModelConfig(
                model = modelFile.absolutePath,
                tokens = File(dir, "tokens.txt").absolutePath,
                dataDir = File(dir, "espeak-ng-data").absolutePath,
                noiseScale = 0.667f,
                noiseScaleW = 0.8f,
                lengthScale = 1.0f,
            )
            OfflineTts(
                config = OfflineTtsConfig(
                    model = OfflineTtsModelConfig(
                        vits = vitsConfig,
                        numThreads = VOICE_THREADS,
                    ),
                    maxNumSentences = 1,
                ),
            ).also {
                tts = it
                Log.i(TAG, "Romanian Piper VITS loaded in ${SystemClock.elapsedRealtime() - t0} ms")
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Romanian Piper load failed", t)
            lastError = t.message
            failed = true
            null
        }
    }

    private fun scheduleUnload() {
        unloadTask?.cancel(false)
        unloadTask = synthExecutor.schedule({
            runCatching { tts?.release() }
            tts = null
        }, IDLE_UNLOAD_MS, TimeUnit.MILLISECONDS)
    }
}
