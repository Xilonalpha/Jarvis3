package com.jarvis.ai.stt

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.jarvis.ai.memory.ModelStore
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.ArrayDeque
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 100% offline Speech-to-Text engine powered by Sherpa-ONNX (Whisper Multilingual Romanian or SenseVoice).
 * Runs completely on-device with zero Google SpeechRecognizer dependency, hardware AGC/NS far-field
 * boost, adaptive VAD silence detection, and live RMS waveform callbacks for the voice orb.
 */
class SpeechToTextEngine(context: Context) : Closeable {
    private val appContext = context.applicationContext
    private val modelDirectory = ModelStore.modelDirectory(appContext)
    private val operationMutex = Mutex()

    @Volatile
    private var recognizer: OfflineRecognizer? = null

    @Volatile
    private var activeRecorder: AudioRecord? = null

    @Volatile
    private var closed = false

    @Volatile
    private var stopRequested = false

    fun isInstalled(): Boolean {
        val files = modelDirectory.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
        return ModelStore.whisperFiles(files) != null || ModelStore.senseVoiceFiles(files) != null
    }

    fun activeEngineLabel(): String {
        val files = modelDirectory.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
        return when {
            ModelStore.whisperFiles(files) != null -> "Sherpa-ONNX Whisper (RO Offline)"
            ModelStore.senseVoiceFiles(files) != null -> "Sherpa-ONNX SenseVoice (Offline)"
            else -> "Sherpa-ONNX STT (Neinstalat)"
        }
    }

    /** Records until speech + silence boundary is detected, then runs local Sherpa-ONNX decoding. */
    suspend fun listenForCommand(onRms: ((Float) -> Unit)? = null): String = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            check(!closed) { "Speech recognition has stopped." }
            check(
                ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED,
            ) { "Permisiunea microfonului este necesară." }

            stopRequested = false
            val activeRecognizer = ensureRecognizer()
            val recording = captureUtterance(onRms)
            onRms?.invoke(0f)
            if (recording.isEmpty() || stopRequested) return@withContext ""

            val stream = activeRecognizer.createStream()
            try {
                stream.acceptWaveform(recording, SAMPLE_RATE)
                activeRecognizer.decode(stream)
                activeRecognizer.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }
    }

    /**
     * Transcribes pre-decoded 16 kHz mono float PCM samples (e.g. shared WhatsApp voice notes,
     * meetings, or podcasts) 100% offline in 28-second Whisper windows.
     */
    suspend fun transcribePcm16k(samples: FloatArray): String = operationMutex.withLock {
        withContext(Dispatchers.IO) {
            if (samples.isEmpty()) return@withContext ""
            check(!closed) { "Speech recognition has stopped." }
            val activeRecognizer = ensureRecognizer()
            val windowSamples = SAMPLE_RATE * 28 // Whisper max window is 30s
            val sb = StringBuilder()
            var offset = 0
            while (offset < samples.size && !closed) {
                val end = (offset + windowSamples).coerceAtMost(samples.size)
                val slice = samples.copyOfRange(offset, end)
                val stream = activeRecognizer.createStream()
                try {
                    stream.acceptWaveform(slice, SAMPLE_RATE)
                    activeRecognizer.decode(stream)
                    val part = activeRecognizer.getResult(stream).text.trim()
                    if (part.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append(' ')
                        sb.append(part)
                    }
                } finally {
                    stream.release()
                }
                offset = end
            }
            sb.toString().trim()
        }
    }

    fun stopCapture() {
        stopRequested = true
        runCatching { activeRecorder?.stop() }
    }

    override fun close() {
        closed = true
        stopCapture()
        activeRecorder = null
        runCatching { recognizer?.release() }
        recognizer = null
    }

    private fun ensureRecognizer(): OfflineRecognizer {
        recognizer?.let { return it }
        val files = modelDirectory.listFiles()?.filter { it.isFile && it.length() > 0L }.orEmpty()
        val whisper = ModelStore.whisperFiles(files)
        val senseVoice = ModelStore.senseVoiceFiles(files)
        // Prefer Whisper Multilingual (excellent Romanian support) when installed; fallback to SenseVoice
        val modelConfig = when {
            whisper != null -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(
                    encoder = whisper.first.absolutePath,
                    decoder = whisper.second.absolutePath,
                    language = "ro",
                    task = "transcribe",
                    tailPaddings = 1_000,
                ),
                tokens = whisper.third.absolutePath,
                numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4),
                modelType = "whisper",
            )
            senseVoice != null -> OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = senseVoice.first.absolutePath,
                    language = "auto",
                    useInverseTextNormalization = true,
                ),
                tokens = senseVoice.second.absolutePath,
                numThreads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4),
                modelType = "sense_voice",
            )
            else -> throw IllegalStateException(
                "Lipsesc fișierele STT Sherpa-ONNX. Apasă «Instalează și Activează» pe Whisper Tiny RO din fila Modele."
            )
        }
        return OfflineRecognizer(
            assetManager = null,
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = FEATURE_DIM),
                modelConfig = modelConfig,
            ),
        ).also { recognizer = it }
    }

    private fun captureUtterance(onRms: ((Float) -> Unit)?): FloatArray {
        val minimumBufferBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minimumBufferBytes > 0) { "Captura audio 16 kHz indisponibilă." }
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minimumBufferBytes * 2, FRAME_SAMPLES * 4),
        )
        check(recorder.state == AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            "Android nu a putut inițializa microfonul."
        }
        activeRecorder = recorder
        var agc: AutomaticGainControl? = null
        var ns: NoiseSuppressor? = null
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                agc = AutomaticGainControl.create(recorder.audioSessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
            }
        }

        val captured = ArrayList<Float>(SAMPLE_RATE * MAX_RECORDING_SECONDS)
        val preRoll = ArrayDeque<FloatArray>()
        val pcm = ShortArray(FRAME_SAMPLES)
        var started = false
        var silentSamples = 0
        var waitSamples = 0
        var totalSamples = 0
        var lastRmsEmit = 0L

        try {
            recorder.startRecording()
            while (!closed && !stopRequested && totalSamples < SAMPLE_RATE * MAX_RECORDING_SECONDS) {
                val count = recorder.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                if (count < 0) {
                    if (stopRequested || closed) break
                    if (count == AudioRecord.ERROR_DEAD_OBJECT) error("Microfonul a fost deconectat.")
                    error("Eroare captură audio ($count).")
                }
                if (count == 0) continue
                totalSamples += count

                // Compute RMS + gentle far-field soft-clipped gain boost
                var energy = 0.0
                for (i in 0 until count) {
                    val s = pcm[i] / 32768.0
                    energy += s * s
                }
                val rawRms = sqrt(energy / count).toFloat()
                val gain = if (rawRms > 0.003f) (0.14f / rawRms).coerceIn(1.0f, 3.8f) else 1.0f
                val chunk = FloatArray(count) { idx ->
                    val boosted = (pcm[idx] / 32768.0f) * gain
                    if (gain > 1.05f) tanh(boosted.toDouble()).toFloat() else boosted
                }

                val now = SystemClock.elapsedRealtime()
                if (onRms != null && now - lastRmsEmit >= 70L) {
                    lastRmsEmit = now
                    onRms((rawRms * 7.5f).coerceIn(0f, 1f))
                }

                if (!started) {
                    waitSamples += count
                    preRoll.addLast(chunk)
                    while (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
                    if (rawRms >= SPEECH_RMS_THRESHOLD) {
                        started = true
                        preRoll.forEach { captured.addAll(it.asIterable()) }
                        preRoll.clear()
                        silentSamples = 0
                    } else if (waitSamples >= SAMPLE_RATE * MAX_WAIT_FOR_SPEECH_SECONDS) {
                        break
                    }
                } else {
                    captured.addAll(chunk.asIterable())
                    if (rawRms >= SPEECH_RMS_THRESHOLD * 0.85f) silentSamples = 0 else silentSamples += count
                    if (silentSamples >= SILENCE_SAMPLES) break
                }
            }
        } finally {
            runCatching { agc?.release() }
            runCatching { ns?.release() }
            runCatching { recorder.stop() }
            recorder.release()
            activeRecorder = null
        }

        if (!started || captured.isEmpty()) return FloatArray(0)
        return captured.toFloatArray()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FEATURE_DIM = 80
        const val FRAME_SAMPLES = 1_280 // 80 ms
        const val PRE_ROLL_FRAMES = 5 // 400 ms pre-roll so first syllable is never clipped
        const val SILENCE_SAMPLES = 14_400 // 900 ms natural end-of-utterance pause
        const val MAX_WAIT_FOR_SPEECH_SECONDS = 8
        const val MAX_RECORDING_SECONDS = 22
        const val SPEECH_RMS_THRESHOLD = 0.011f
    }
}
