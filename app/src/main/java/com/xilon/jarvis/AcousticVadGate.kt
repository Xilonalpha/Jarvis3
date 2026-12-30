package com.xilon.jarvis

import kotlin.math.sqrt

/**
 * Two-Stage Ultra-Low-Power "DSP-Style" Acoustic Voice Activity Gate.
 *
 * Stage 1 runs cheap integer RMS + speech-band Zero-Crossing Rate (ZCR) math on 80ms PCM frames.
 * While the room is quiet (or has steady non-speech hum like a fan/fridge), Stage 2 neural
 * inference (Sherpa-ONNX / openWakeWord / SpeechRecognizer) stays **completely asleep (0% neural CPU)**.
 *
 * Maintains a 640ms (8-frame) circular pre-roll ring buffer so the instant speech begins, all
 * pre-roll frames are flushed into Stage 2 with zero clipped syllables.
 */
class AcousticVadGate(
    private val preRollFrames: Int = 8, // 8 × 80ms = 640ms pre-roll
    private val hangoverFrames: Int = 30, // 30 × 80ms = 2.4s warm window after speech
    private val ecoMode: Boolean = true,
    private val calibrationFrames: Int = 0,
) {
    sealed interface Decision {
        /** Silence / non-speech background — keep Stage 2 completely asleep! */
        data object Sleep : Decision

        /** Speech just triggered — flush [preRoll] frames then current frame into Stage 2. */
        data class WakeWithPreRoll(val preRoll: List<ShortArray>) : Decision

        /** Active speech or hangover window — pass current frame straight to Stage 2. */
        data object Active : Decision
    }

    private val ring = ArrayDeque<ShortArray>(preRollFrames + 1)
    private var activeHangover = 0
    private var consecutiveVoiceFrames = 0
    private var framesSinceReset = 0
    private var noiseFloorRms = 0.0
    private var calibratedSamples = 0

    var totalFrames: Long = 0L
        private set
    var sleptFrames: Long = 0L
        private set

    val cpuSavedPercent: Int
        get() = if (totalFrames == 0L) 0 else ((sleptFrames * 100L) / totalFrames).toInt().coerceIn(0, 100)

    fun evaluate(frame: ShortArray): Decision {
        totalFrames++
        framesSinceReset++

        val stats = analyzeFrame(frame)
        val baseMinRms = if (ecoMode) ECO_MIN_RMS else TURBO_MIN_RMS
        val adaptiveMinRms = if (calibratedSamples >= 2 && noiseFloorRms > 0.0) {
            maxOf(baseMinRms, noiseFloorRms * 2.4)
        } else {
            baseMinRms
        }

        // During optional startup calibration window, absorb ambient room noise without waking Stage 2
        if (framesSinceReset <= calibrationFrames) {
            updateNoiseFloor(stats.rms, allowLoudCalibration = true)
            pushPreRoll(frame)
            sleptFrames++
            WakePowerStats.record(slept = true)
            return Decision.Sleep
        }

        val isVoice = stats.rms >= adaptiveMinRms && stats.zcr in MIN_SPEECH_ZCR..MAX_SPEECH_ZCR

        if (activeHangover > 0) {
            if (isVoice) {
                activeHangover = hangoverFrames
            } else {
                activeHangover--
            }
            WakePowerStats.record(slept = false)
            return Decision.Active
        }

        if (isVoice) {
            consecutiveVoiceFrames++
            // Require 2 consecutive speech frames (160ms) to filter single-frame switch taps/clicks
            // while flushing the full 640ms pre-roll so onset syllables are never clipped.
            val requiredFrames = 2
            if (consecutiveVoiceFrames >= requiredFrames) {
                activeHangover = hangoverFrames
                consecutiveVoiceFrames = 0
                val flushed = ring.toList()
                ring.clear()
                WakePowerStats.record(slept = false)
                return Decision.WakeWithPreRoll(flushed)
            }
        } else {
            consecutiveVoiceFrames = 0
            updateNoiseFloor(stats.rms, allowLoudCalibration = false)
        }

        pushPreRoll(frame)
        sleptFrames++
        WakePowerStats.record(slept = true)
        return Decision.Sleep
    }

    fun reset() {
        ring.clear()
        activeHangover = 0
        consecutiveVoiceFrames = 0
        framesSinceReset = 0
        noiseFloorRms = 0.0
        calibratedSamples = 0
    }

    private fun pushPreRoll(frame: ShortArray) {
        if (ring.size >= preRollFrames) ring.removeFirst()
        ring.addLast(frame.copyOf())
    }

    private fun updateNoiseFloor(rms: Double, allowLoudCalibration: Boolean) {
        val maxAllowed = if (allowLoudCalibration) 0.25 else 0.12
        if (rms <= 0.0 || rms > maxAllowed) return
        if (calibratedSamples == 0) {
            noiseFloorRms = rms
        } else {
            val alpha = if (rms < noiseFloorRms) 0.15 else 0.05
            noiseFloorRms = noiseFloorRms * (1.0 - alpha) + rms * alpha
        }
        calibratedSamples++
    }

    private data class FrameStats(val rms: Double, val zcr: Double)

    companion object {
        private const val ECO_MIN_RMS = 0.014
        private const val TURBO_MIN_RMS = 0.011
        private const val MIN_SPEECH_ZCR = 0.018
        private const val MAX_SPEECH_ZCR = 0.48

        private fun analyzeFrame(frame: ShortArray): FrameStats {
            if (frame.size < 2) return FrameStats(0.0, 0.0)
            var sumSq = 0.0
            var zeroCrossings = 0
            var prev = frame[0].toInt()
            sumSq += (prev / 32768.0) * (prev / 32768.0)
            for (i in 1 until frame.size) {
                val cur = frame[i].toInt()
                val f = cur / 32768.0
                sumSq += f * f
                if ((prev >= 0 && cur < 0) || (prev < 0 && cur >= 0)) {
                    zeroCrossings++
                }
                prev = cur
            }
            val rms = sqrt(sumSq / frame.size)
            val zcr = zeroCrossings.toDouble() / (frame.size - 1)
            return FrameStats(rms, zcr)
        }

        /**
         * Classifies whether a 16 kHz PCM frame contains human-voice band energy (vs silence or static hiss).
         * - RMS threshold: sensitive for room-to-room shouting (`0.0085` turbo / `0.011` eco)
         * - Zero-Crossing Rate (ZCR): human speech at 16 kHz falls roughly in `0.018..0.48`
         *   (filters out 50Hz electrical hum < 0.015 and ultrasonic/white hiss > 0.55).
         */
        fun isHumanSpeechFrame(frame: ShortArray, ecoMode: Boolean = true): Boolean {
            val stats = analyzeFrame(frame)
            val minRms = if (ecoMode) ECO_MIN_RMS else TURBO_MIN_RMS
            return stats.rms >= minRms && stats.zcr in MIN_SPEECH_ZCR..MAX_SPEECH_ZCR
        }
    }
}

/**
 * Lightweight thread-safe telemetry for the UI showing how much neural CPU the Eco DSP VAD Gate saves.
 */
object WakePowerStats {
    @Volatile var totalFrames: Long = 0L
        private set
    @Volatile var sleptFrames: Long = 0L
        private set
    @Volatile var activePowerProfile: String = "Eco DSP VAD"

    fun record(slept: Boolean) {
        totalFrames++
        if (slept) sleptFrames++
    }

    fun cpuSavedPercent(): Int {
        val total = totalFrames
        return if (total <= 0L) 0 else ((sleptFrames * 100L) / total).toInt().coerceIn(0, 100)
    }

    fun reset() {
        totalFrames = 0L
        sleptFrames = 0L
    }
}
