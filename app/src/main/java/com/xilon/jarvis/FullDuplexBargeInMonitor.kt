package com.xilon.jarvis

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Full-Duplex Zero-Touch Voice Barge-In Monitor (Hardware AEC).
 *
 * Runs alongside XILON's TTS/Piper/Kokoro playback in Live Voice Mode using Android's hardware
 * [AcousticEchoCanceler] + [NoiseSuppressor] on `VOICE_COMMUNICATION` 16 kHz PCM.
 *
 * When the user starts speaking over XILON (sustained speech frames above the echo-compensated
 * adaptive floor + human vocal zero-crossing band), [onBargeInDetected] fires immediately on the
 * main thread so XILON halts speech in <30 ms and transitions straight to listening — zero taps!
 */
class FullDuplexBargeInMonitor(private val context: Context) {

    private val running = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var worker: Thread? = null

    @Volatile
    private var activeRecorder: AudioRecord? = null

    fun isRunning(): Boolean = running.get()

    fun start(onBargeInDetected: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        if (!running.compareAndSet(false, true)) return

        val thread = Thread({
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) {
                running.set(false)
                return@Thread
            }

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf * 2, FRAME_SAMPLES * 4),
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { recorder?.release() }
                running.set(false)
                return@Thread
            }

            activeRecorder = recorder
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            val hasHardwareAec = runCatching {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
                    aec != null
                } else {
                    false
                }
            }.getOrDefault(false)
            runCatching {
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
                }
            }

            // Require slightly higher threshold if hardware AEC isn't present so TTS bleed doesn't false-trigger
            val baseThreshold = if (hasHardwareAec) 0.055f else 0.105f
            var adaptiveFloor = baseThreshold * 0.65f
            var warmupFrames = 0
            var consecutiveVoiceFrames = 0
            val pcm = ShortArray(FRAME_SAMPLES)

            try {
                recorder.startRecording()
                while (running.get()) {
                    val count = recorder.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                    if (count <= 0) {
                        if (!running.get()) break
                        continue
                    }

                    var energy = 0.0
                    var zeroCrossings = 0
                    var prev = pcm[0].toInt()
                    for (i in 0 until count) {
                        val cur = pcm[i].toInt()
                        val norm = cur / 32768.0
                        energy += norm * norm
                        if ((cur >= 0 && prev < 0) || (cur < 0 && prev >= 0)) zeroCrossings++
                        prev = cur
                    }
                    val rms = sqrt(energy / count).toFloat()
                    val zcr = zeroCrossings.toFloat() / count

                    // First ~300 ms (6 frames) calibrates residual speaker echo floor
                    if (warmupFrames < 6) {
                        warmupFrames++
                        adaptiveFloor = adaptiveFloor * 0.6f + rms * 0.4f
                        continue
                    }

                    val triggerLevel = maxOf(baseThreshold, adaptiveFloor * 2.15f)
                    val inHumanSpeechBand = zcr in 0.02f..0.38f

                    if (rms >= triggerLevel && inHumanSpeechBand) {
                        consecutiveVoiceFrames++
                        if (consecutiveVoiceFrames >= REQUIRED_CONSECUTIVE_FRAMES) {
                            running.set(false)
                            mainHandler.post { onBargeInDetected() }
                            break
                        }
                    } else {
                        consecutiveVoiceFrames = (consecutiveVoiceFrames - 1).coerceAtLeast(0)
                        // Slowly track background / residual echo floor
                        if (abs(rms - adaptiveFloor) < 0.08f) {
                            adaptiveFloor = adaptiveFloor * 0.94f + rms * 0.06f
                        }
                    }
                }
            } catch (_: Throwable) {
                // Ignore clean stop / audio focus handoff errors
            } finally {
                running.set(false)
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { recorder.stop() }
                runCatching { recorder.release() }
                if (activeRecorder === recorder) activeRecorder = null
            }
        }, "XilonFullDuplexAEC")
        worker = thread
        thread.start()
    }

    fun stop() {
        running.set(false)
        runCatching { activeRecorder?.stop() }
        worker?.interrupt()
        worker = null
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 800 // 50 ms frames for ultra-fast barge-in detection
        const val REQUIRED_CONSECUTIVE_FRAMES = 3 // 150 ms sustained speech -> instant interrupt
    }
}
