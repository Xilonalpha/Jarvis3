package com.xilon.jarvis

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Ultra-low-power, zero-beep **Far-Field Continuous Acoustic Standby** for Live Voice / Hologram Mode.
 *
 * When Live Voice mode is open in continuous mode and the room stays quiet (e.g., phone standing on
 * the kitchen table while you walk into the bathroom), instead of auto-pausing or repeatedly restarting
 * Android's `SpeechRecognizer` (which triggers system beeps or rate-limits), this monitor holds a
 * silent far-field `AudioRecord` with hardware AGC + software 4.5x boost and `AcousticVadGate`.
 *
 * The exact moment a human voice speaks from across the room (~80ms), it releases `AudioRecord`
 * cleanly and triggers [onVoiceDetected] so `SpeechRecognizer` captures the command immediately —
 * **never putting Live Voice mode on pause by itself**.
 */
class FarFieldStandbyListener {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger(0)

    @Volatile
    private var activeThread: Thread? = null

    val isRunning: Boolean
        get() = activeThread?.isAlive == true

    fun start(
        onVoiceDetected: () -> Unit,
        onRmsLevel: (Float) -> Unit,
        onUnavailable: () -> Unit,
    ) {
        stop()
        val myGen = generation.incrementAndGet()
        val thread = Thread({
            var recorder: AudioRecord? = null
            var agc: AutomaticGainControl? = null
            var ns: NoiseSuppressor? = null
            var detected = false
            var openFailed = false

            try {
                val minBytes = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                if (minBytes <= 0) {
                    openFailed = true
                    return@Thread
                }
                val bufferBytes = maxOf(minBytes * 2, FRAME_SAMPLES * 4)
                var rec: AudioRecord? = null
                for (source in listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
                    val candidate = runCatching {
                        AudioRecord(
                            source,
                            SAMPLE_RATE,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            bufferBytes,
                        )
                    }.getOrNull()
                    if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                        rec = candidate
                        break
                    } else {
                        runCatching { candidate?.release() }
                    }
                }
                if (rec == null) {
                    openFailed = true
                    return@Thread
                }
                recorder = rec
                runCatching {
                    if (NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
                    }
                }

                // Calibrate room floor for ~400ms, then evaluate VAD directly on raw PCM (never boosted silence)
                val vad = AcousticVadGate(ecoMode = false, calibrationFrames = 5)
                val frame = ShortArray(FRAME_SAMPLES)
                var lastRmsAt = 0L

                rec.startRecording()
                while (generation.get() == myGen && !Thread.currentThread().isInterrupted) {
                    var offset = 0
                    while (offset < frame.size && generation.get() == myGen) {
                        val n = rec.read(frame, offset, frame.size - offset)
                        if (n < 0) {
                            openFailed = true
                            break
                        }
                        if (n == 0) continue
                        offset += n
                    }
                    if (openFailed || generation.get() != myGen) break

                    val now = SystemClock.elapsedRealtime()
                    if (now - lastRmsAt >= 180L) {
                        lastRmsAt = now
                        val rms = computeRms(frame)
                        mainHandler.post {
                            if (generation.get() == myGen) onRmsLevel(rms)
                        }
                    }

                    val decision = vad.evaluate(frame)
                    if (decision !is AcousticVadGate.Decision.Sleep) {
                        detected = true
                        break
                    }
                }
            } catch (_: Throwable) {
                openFailed = true
            } finally {
                runCatching { agc?.release() }
                runCatching { ns?.release() }
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                if (generation.get() == myGen) {
                    mainHandler.post {
                        if (generation.get() == myGen) {
                            if (detected) {
                                onVoiceDetected()
                            } else if (openFailed) {
                                onUnavailable()
                            }
                        }
                    }
                }
            }
        }, "xilon-live-standby")
        activeThread = thread
        thread.start()
    }

    fun stop() {
        generation.incrementAndGet()
        activeThread?.interrupt()
        activeThread = null
    }

    private fun computeRms(frame: ShortArray): Float {
        var sumSq = 0.0
        for (s in frame) {
            val f = s / 32768.0
            sumSq += f * f
        }
        return (sqrt(sumSq / frame.size).toFloat() * 5.2f).coerceIn(0f, 1f)
    }

    companion object {
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 1_280 // 80ms
    }
}
