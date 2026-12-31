package com.xilon.jarvis

import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class BiometricPhase(val labelRo: String) {
    WAITING_FOR_FINGER("Așază degetul pe cameră și bliț"),
    CALIBRATING("Calibrare optică puls..."),
    MEASURING("Analiză cardiacă & HRV..."),
    COMPLETED("Scanare biometrică completă"),
}

data class BiometricSample(
    val timestampMs: Long,
    val redMean: Float,
    val greenMean: Float,
    val blueMean: Float,
)

data class BiometricScanSummary(
    val bpm: Int,
    val hrvRmssdMs: Int?,
    val stressScore: Int?,
    val stressLabel: String,
    val respiratoryRate: Int?,
    val signalQualityPercent: Int,
    val durationSec: Int,
    val advice: String,
    val recordedAtMs: Long = System.currentTimeMillis(),
) {
    fun formatSpokenReport(): String {
        val hrvPart = hrvRmssdMs?.let { ", variabilitate HRV estimată: $it milisecunde" } ?: ", variabilitate HRV indisponibilă"
        val stressPart = stressScore?.let { ", scor euristic de stres (neclinic): $it din 100 ($stressLabel)" } ?: ""
        val respPart = respiratoryRate?.takeIf { it > 0 }?.let { " Ritm respirator estimat: $it respirații pe minut." } ?: ""
        return "Scanare optică PPG completă. Puls estimat: $bpm bătăi pe minut$hrvPart$stressPart.$respPart $advice"
    }

    fun formatCompactBadge(): String {
        val hrvText = hrvRmssdMs?.let { "${it}ms" } ?: "N/A"
        val stressText = stressScore?.let { "$it/100 ($stressLabel)" } ?: "N/A"
        return "$bpm BPM • HRV $hrvText • Stres est. $stressText"
    }
}

data class BiometricReading(
    val phase: BiometricPhase = BiometricPhase.WAITING_FOR_FINGER,
    val fingerDetected: Boolean = false,
    val redMean: Float = 0f,
    val greenMean: Float = 0f,
    val blueMean: Float = 0f,
    val progress: Float = 0f,
    val bpm: Int? = null,
    val hrvRmssdMs: Int? = null,
    val stressScore: Int? = null,
    val stressLabel: String = "—",
    val respiratoryRate: Int? = null,
    val signalQualityPercent: Int = 0,
    val beatPulseTick: Long = 0L,
    val waveform: List<Float> = emptyList(),
    val statusHint: String = "Acoperă complet lentila camerei principale și blițul cu buricul degetului.",
    val summary: BiometricScanSummary? = null,
)

/**
 * Pure-Kotlin Optical Photoplethysmography (PPG) DSP engine.
 * Zero Android dependencies here so all mathematical transforms, finger detection,
 * spectral heart-rate extraction, RMSSD HRV, stress scoring, and respiratory RSA
 * are deterministically unit-tested on the JVM.
 */
object BiometricPpgLogic {
    const val TARGET_SCAN_DURATION_MS = 12_000L
    private const val RESAMPLE_HZ = 30.0
    private const val MIN_BPM_ANALYSIS_MS = 3_500L
    private const val MIN_HRV_ANALYSIS_MS = 6_500L
    private const val MIN_RESP_ANALYSIS_MS = 8_000L
    private const val WAVEFORM_WINDOW_POINTS = 110

    /**
     * Detects finger-on-lens under flash illumination using hemoglobin spectral absorption:
     * oxyhemoglobin absorbs blue & green strongly while transmitting deep red (>620nm).
     */
    fun isFingerPresent(redMean: Float, greenMean: Float, blueMean: Float): Boolean {
        if (redMean < 115f) return false
        if (redMean - greenMean < 24f) return false
        if (redMean - blueMean < 30f) return false
        return redMean >= greenMean * 1.25f
    }

    fun computeStressScore(bpm: Int, hrvRmssdMs: Int): Pair<Int, String> {
        val hrvComponent = (1.0 - ((hrvRmssdMs - 12.0) / 68.0).coerceIn(0.0, 1.0)) * 68.0
        val hrComponent = ((bpm - 58.0) / 52.0).coerceIn(0.0, 1.0) * 32.0
        val score = (hrvComponent + hrComponent).roundToInt().coerceIn(5, 98)
        val label = when {
            score < 30 -> "Relaxat"
            score < 55 -> "Normal / Echilibrat"
            score < 75 -> "Solicitare Moderată"
            else -> "Stres Ridicat"
        }
        return score to label
    }

    fun buildAdvice(bpm: Int, stressScore: Int?): String = when {
        (stressScore ?: 0) >= 75 || bpm >= 105 ->
            "Estimarea optică indică solicitare crescută (nu este diagnostic medical). Îți recomand 3 cicluri lente de respirație 4-4-6 și o pauză scurtă."
        (stressScore ?: 0) >= 55 ->
            "Estimare moderată de solicitare. Hidratează-te și păstrează un ritm calm în următoarele 15 minute."
        stressScore == null ->
            "Semnalul HRV a fost insuficient pentru scorul euristic de stres. Repetă scanarea ținând degetul nemișcat."
        bpm < 56 ->
            "Puls de repaus scăzut estimat optic (nu este diagnostic medical)."
        else ->
            "Valori estimate optic în interval uzual (nu înlocuiesc evaluarea medicală)."
    }

    fun analyzeSamples(samples: List<BiometricSample>): BiometricReading {
        if (samples.isEmpty()) return BiometricReading()
        val latest = samples.last()
        val startMs = samples.first().timestampMs
        val durationMs = (latest.timestampMs - startMs).coerceAtLeast(0L)
        val progress = (durationMs.toFloat() / TARGET_SCAN_DURATION_MS.toFloat()).coerceIn(0f, 1f)

        if (samples.size < 36 || durationMs < 1_200L) {
            return BiometricReading(
                phase = BiometricPhase.CALIBRATING,
                fingerDetected = true,
                redMean = latest.redMean,
                greenMean = latest.greenMean,
                blueMean = latest.blueMean,
                progress = progress,
                statusHint = "Deget detectat! Ține nemișcat pentru stabilizarea semnalului optic...",
            )
        }

        // 1. Uniformly resample onto 30 Hz grid
        val stepMs = 1000.0 / RESAMPLE_HZ
        val gridCount = ((durationMs / stepMs).toInt() + 1).coerceIn(36, 900)

        // If red channel is saturated on OEM ISP (>=250.5 median), switch cleanly to green channel across the whole window
        val sortedReds = samples.map { it.redMean }.sorted()
        val redMedian = sortedReds[sortedReds.size / 2]
        val useGreenFallback = redMedian > 250.5f && samples.all { it.greenMean > 18f }

        val uniform = DoubleArray(gridCount)
        var srcIdx = 0
        for (i in 0 until gridCount) {
            val t = startMs + i * stepMs
            while (srcIdx + 1 < samples.size && samples[srcIdx + 1].timestampMs < t) {
                srcIdx++
            }
            val s0 = samples[srcIdx]
            val v0 = if (useGreenFallback) s0.greenMean.toDouble() else s0.redMean.toDouble()
            if (srcIdx + 1 >= samples.size) {
                uniform[i] = v0
            } else {
                val s1 = samples[srcIdx + 1]
                val v1 = if (useGreenFallback) s1.greenMean.toDouble() else s1.redMean.toDouble()
                val span = (s1.timestampMs - s0.timestampMs).coerceAtLeast(1L).toDouble()
                val frac = ((t - s0.timestampMs) / span).coerceIn(0.0, 1.0)
                uniform[i] = v0 + (v1 - v0) * frac
            }
        }

        // 2. Detrend slow respiratory / motion drift (~0.65s moving average) + 5-tap cardiac smoothing
        val halfTrendWin = 10 // 21 samples ~ 0.70s at 30 Hz
        val trend = DoubleArray(gridCount)
        val detrended = DoubleArray(gridCount)
        for (i in 0 until gridCount) {
            val lo = max(0, i - halfTrendWin)
            val hi = min(gridCount - 1, i + halfTrendWin)
            var sum = 0.0
            for (k in lo..hi) sum += uniform[k]
            val mean = sum / (hi - lo + 1)
            trend[i] = mean
            detrended[i] = uniform[i] - mean
        }

        val smoothed = DoubleArray(gridCount)
        for (i in 0 until gridCount) {
            var acc = 0.0
            var wSum = 0.0
            val offsets = intArrayOf(-2, -1, 0, 1, 2)
            val weights = doubleArrayOf(0.10, 0.22, 0.36, 0.22, 0.10)
            for (j in offsets.indices) {
                val idx = i + offsets[j]
                if (idx in 0 until gridCount) {
                    acc += detrended[idx] * weights[j]
                    wSum += weights[j]
                }
            }
            smoothed[i] = if (wSum > 0.0) acc / wSum else detrended[i]
        }

        // Measure AC variance on last window to reject completely frozen / lifeless frames
        val acRms = sqrt(smoothed.fold(0.0) { acc, v -> acc + v * v } / gridCount)
        val liveWaveformRaw = smoothed.takeLast(WAVEFORM_WINDOW_POINTS)
        val wavePeak = max(0.35, liveWaveformRaw.maxOfOrNull { abs(it) } ?: 0.35)
        val quickWaveform = liveWaveformRaw.map { (it / wavePeak).toFloat().coerceIn(-1f, 1f) }

        if (durationMs < MIN_BPM_ANALYSIS_MS || acRms < 0.015) {
            return BiometricReading(
                phase = BiometricPhase.CALIBRATING,
                fingerDetected = true,
                redMean = latest.redMean,
                greenMean = latest.greenMean,
                blueMean = latest.blueMean,
                progress = progress,
                signalQualityPercent = if (acRms < 0.015) 12 else 35,
                waveform = quickWaveform,
                statusHint = if (acRms < 0.015) {
                    "Apasă ușor (nu foarte tare) cu degetul peste cameră și bliț..."
                } else {
                    "Se calibrează ritmul arterial (${(progress * 100).roundToInt()}%)..."
                },
            )
        }

        // 3. Spectral DFT over physiological cardiac band: 44..186 BPM (0.733..3.10 Hz)
        val analysisSlice = if (gridCount > 360) smoothed.copyOfRange(gridCount - 360, gridCount) else smoothed
        val n = analysisSlice.size
        var bestBpm = 72
        var bestPower = -1.0
        var totalPower = 0.0
        var binCount = 0

        for (candidateBpm in 44..186) {
            val freqHz = candidateBpm / 60.0
            val omega = 2.0 * PI * freqHz / RESAMPLE_HZ
            var re = 0.0
            var im = 0.0
            for (k in 0 until n) {
                val hann = 0.5 * (1.0 - cos(2.0 * PI * k / (n - 1).coerceAtLeast(1)))
                val s = analysisSlice[k] * hann
                val angle = omega * k
                re += s * cos(angle)
                im -= s * sin(angle)
            }
            val power = re * re + im * im
            totalPower += power
            binCount++
            if (power > bestPower) {
                bestPower = power
                bestBpm = candidateBpm
            }
        }

        val meanPower = (totalPower / binCount.coerceAtLeast(1)).coerceAtLeast(1e-9)
        val snrRatio = bestPower / meanPower
        val spectralQuality = (((snrRatio - 4.0) / 14.0) * 100.0).roundToInt().coerceIn(5, 100)

        // 4. Dual-polarity adaptive peak IBI detection
        val expectedIbiMs = 60_000.0 / bestBpm.toDouble()
        val posPeaks = detectPeakIndices(smoothed, acRms, invert = false)
        val negPeaks = detectPeakIndices(smoothed, acRms, invert = true)

        val posIbis = filterValidIbis(posPeaks, stepMs, expectedIbiMs)
        val negIbis = filterValidIbis(negPeaks, stepMs, expectedIbiMs)

        val useInvertedPolarity = negIbis.size > posIbis.size ||
            (negIbis.size == posIbis.size && ibiVariance(negIbis) < ibiVariance(posIbis))
        val validIbis = if (useInvertedPolarity) negIbis else posIbis

        val signedWave = if (useInvertedPolarity) {
            liveWaveformRaw.map { (-it / wavePeak).toFloat().coerceIn(-1f, 1f) }
        } else {
            quickWaveform
        }

        val finalBpm: Int?
        if (spectralQuality < 20 && validIbis.size < 3) {
            finalBpm = null
        } else if (validIbis.size >= 4) {
            val sortedIbis = validIbis.sorted()
            val medianIbi = sortedIbis[sortedIbis.size / 2]
            val ibiBpm = (60_000.0 / medianIbi).roundToInt().coerceIn(42, 190)
            finalBpm = ((ibiBpm * 0.65) + (bestBpm * 0.35)).roundToInt().coerceIn(42, 190)
        } else if (spectralQuality >= 28) {
            finalBpm = bestBpm
        } else {
            finalBpm = null
        }

        // 5. RMSSD HRV & Stress Score once enough cardiac intervals exist
        var hrvRmssdMs: Int? = null
        var stressScore: Int? = null
        var stressLabel = "—"

        if (finalBpm != null && durationMs >= MIN_HRV_ANALYSIS_MS && validIbis.size >= 5) {
            val diffSq = mutableListOf<Double>()
            for (i in 0 until validIbis.size - 1) {
                val delta = abs(validIbis[i + 1] - validIbis[i])
                if (delta <= 250.0) {
                    diffSq.add(delta * delta)
                }
            }
            if (diffSq.size >= 3) {
                val rmssd = sqrt(diffSq.average()).roundToInt().coerceIn(8, 160)
                hrvRmssdMs = rmssd
                val (score, label) = computeStressScore(finalBpm, rmssd)
                stressScore = score
                stressLabel = label
            }
        }

        // 6. Respiratory Rate from slow Respiratory Sinus Arrhythmia (0.14..0.42 Hz = 8..25 resp/min)
        var respiratoryRate: Int? = null
        if (finalBpm != null && durationMs >= MIN_RESP_ANALYSIS_MS && spectralQuality >= 25) {
            respiratoryRate = estimateRespiratoryRate(trend)
        }

        val readyToComplete = durationMs >= TARGET_SCAN_DURATION_MS &&
            finalBpm != null &&
            spectralQuality >= 25

        val resolvedHrv = hrvRmssdMs
        val resolvedStress = if (finalBpm != null && resolvedHrv != null && stressScore != null) {
            stressScore to stressLabel
        } else {
            null
        }

        val phase = when {
            readyToComplete -> BiometricPhase.COMPLETED
            finalBpm != null -> BiometricPhase.MEASURING
            else -> BiometricPhase.CALIBRATING
        }

        val summary = if (phase == BiometricPhase.COMPLETED && finalBpm != null) {
            val sScore = resolvedStress?.first
            val sLabel = resolvedStress?.second ?: "Indisponibil"
            BiometricScanSummary(
                bpm = finalBpm,
                hrvRmssdMs = resolvedHrv,
                stressScore = sScore,
                stressLabel = sLabel,
                respiratoryRate = respiratoryRate,
                signalQualityPercent = spectralQuality,
                durationSec = (durationMs / 1000L).toInt().coerceAtLeast(1),
                advice = buildAdvice(finalBpm, sScore),
            )
        } else {
            null
        }

        val hint = when (phase) {
            BiometricPhase.COMPLETED -> "Scanare completă! Ridică degetul sau salvează rezultatul."
            BiometricPhase.MEASURING -> "Semnal stabil ($spectralQuality% calitate). Rămâi nemișcat (${((1f - progress) * 12f).roundToInt().coerceAtLeast(1)}s)..."
            BiometricPhase.CALIBRATING -> "Calibrare unde optice... Evită mișcarea sau presiunea excesivă."
            BiometricPhase.WAITING_FOR_FINGER -> "Așază degetul pe cameră și bliț."
        }

        return BiometricReading(
            phase = phase,
            fingerDetected = true,
            redMean = latest.redMean,
            greenMean = latest.greenMean,
            blueMean = latest.blueMean,
            progress = progress,
            bpm = finalBpm,
            hrvRmssdMs = resolvedHrv,
            stressScore = resolvedStress?.first ?: stressScore,
            stressLabel = resolvedStress?.second ?: stressLabel,
            respiratoryRate = respiratoryRate,
            signalQualityPercent = spectralQuality,
            waveform = signedWave,
            statusHint = hint,
            summary = summary,
        )
    }

    private fun detectPeakIndices(smoothed: DoubleArray, acRms: Double, invert: Boolean): List<Int> {
        val peaks = mutableListOf<Int>()
        val minAmp = acRms * 0.25
        val minDist = 9 // >= 300ms (200 BPM max)
        for (i in 2 until smoothed.size - 2) {
            val v = if (invert) -smoothed[i] else smoothed[i]
            val p1 = if (invert) -smoothed[i - 1] else smoothed[i - 1]
            val p2 = if (invert) -smoothed[i - 2] else smoothed[i - 2]
            val n1 = if (invert) -smoothed[i + 1] else smoothed[i + 1]
            val n2 = if (invert) -smoothed[i + 2] else smoothed[i + 2]
            if (v > minAmp && v >= p1 && v > p2 && v >= n1 && v > n2) {
                if (peaks.isEmpty() || (i - peaks.last()) >= minDist) {
                    peaks.add(i)
                } else {
                    val prevIdx = peaks.last()
                    val prevV = if (invert) -smoothed[prevIdx] else smoothed[prevIdx]
                    if (v > prevV) {
                        peaks[peaks.lastIndex] = i
                    }
                }
            }
        }
        return peaks
    }

    private fun filterValidIbis(peakIndices: List<Int>, stepMs: Double, expectedIbiMs: Double): List<Double> {
        if (peakIndices.size < 2) return emptyList()
        val lowBound = max(315.0, expectedIbiMs * 0.65)
        val highBound = min(1450.0, expectedIbiMs * 1.38)
        val out = mutableListOf<Double>()
        for (i in 0 until peakIndices.size - 1) {
            val ibiMs = (peakIndices[i + 1] - peakIndices[i]) * stepMs
            if (ibiMs in lowBound..highBound) {
                out.add(ibiMs)
            }
        }
        return out
    }

    private fun ibiVariance(ibis: List<Double>): Double {
        if (ibis.size < 2) return Double.MAX_VALUE
        val mean = ibis.average()
        return ibis.fold(0.0) { acc, v -> acc + (v - mean) * (v - mean) } / ibis.size
    }

    private fun estimateRespiratoryRate(trend: DoubleArray): Int? {
        if (trend.size < 180) return null
        val slice = if (trend.size > 360) trend.copyOfRange(trend.size - 360, trend.size) else trend
        val n = slice.size
        // Remove ultra-slow DC drift (3.5s window)
        val halfWin = 52
        val respSignal = DoubleArray(n)
        for (i in 0 until n) {
            val lo = max(0, i - halfWin)
            val hi = min(n - 1, i + halfWin)
            var sum = 0.0
            for (k in lo..hi) sum += slice[k]
            respSignal[i] = slice[i] - sum / (hi - lo + 1)
        }
        var bestRpm = 15
        var bestPower = -1.0
        for (rpm in 9..26) {
            val freqHz = rpm / 60.0
            val omega = 2.0 * PI * freqHz / RESAMPLE_HZ
            var re = 0.0
            var im = 0.0
            for (k in 0 until n) {
                val hann = 0.5 * (1.0 - cos(2.0 * PI * k / (n - 1).coerceAtLeast(1)))
                val s = respSignal[k] * hann
                val angle = omega * k
                re += s * cos(angle)
                im -= s * sin(angle)
            }
            val power = re * re + im * im
            if (power > bestPower) {
                bestPower = power
                bestRpm = rpm
            }
        }
        return bestRpm
    }
}

/**
 * Stateful real-time PPG tracker for live camera frames.
 * Maintains a rolling ~14s optical window, detects finger lift/re-placement cleanly,
 * and triggers heartbeat visual pulse ticks synced to positive optical systolic peaks.
 */
class BiometricPpgSession {
    private val samples = ArrayDeque<BiometricSample>(512)
    private var lastFingerSeenMs = 0L
    private var lastAnalysisMs = 0L
    private var lastReading = BiometricReading()
    private var lastBeatSignal = 0f
    private var prevBeatSlopePositive = false
    private var lastBeatPulseMs = 0L
    private var beatTick = 0L

    @Synchronized
    fun reset() {
        samples.clear()
        lastFingerSeenMs = 0L
        lastAnalysisMs = 0L
        lastReading = BiometricReading()
        lastBeatSignal = 0f
        prevBeatSlopePositive = false
        lastBeatPulseMs = 0L
    }

    @Synchronized
    fun onFrame(timestampMs: Long, redMean: Float, greenMean: Float, blueMean: Float): BiometricReading {
        if (lastReading.phase == BiometricPhase.COMPLETED) {
            return lastReading
        }

        val finger = BiometricPpgLogic.isFingerPresent(redMean, greenMean, blueMean)
        if (!finger) {
            // Allow up to 850ms brief flicker before resetting active measurement
            if (samples.isNotEmpty() && lastFingerSeenMs > 0L && (timestampMs - lastFingerSeenMs) <= 850L) {
                return lastReading.copy(
                    fingerDetected = false,
                    redMean = redMean,
                    greenMean = greenMean,
                    blueMean = blueMean,
                    statusHint = "Deget ușor deplasat — menține acoperită lentila și blițul...",
                )
            }
            samples.clear()
            lastAnalysisMs = 0L
            lastReading = BiometricReading(
                phase = BiometricPhase.WAITING_FOR_FINGER,
                fingerDetected = false,
                redMean = redMean,
                greenMean = greenMean,
                blueMean = blueMean,
                statusHint = if (redMean < 45f) {
                    "Prea întuneric sau deget nealiniat — verifică blițul și acoperă lentila."
                } else {
                    "Acoperă complet lentila camerei principale și blițul cu buricul degetului."
                },
            )
            return lastReading
        }

        lastFingerSeenMs = timestampMs
        samples.addLast(BiometricSample(timestampMs, redMean, greenMean, blueMean))
        while (samples.size > 480 || (samples.isNotEmpty() && timestampMs - samples.first().timestampMs > 14_500L)) {
            samples.removeFirst()
        }

        // Run full spectral + HRV DSP every ~220ms (~4.5 Hz) to stay ultra-lightweight on CPU
        val shouldReanalyze = lastAnalysisMs == 0L || (timestampMs - lastAnalysisMs) >= 220L
        if (shouldReanalyze) {
            lastAnalysisMs = timestampMs
            val analyzed = BiometricPpgLogic.analyzeSamples(samples.toList())
            val waveLast = analyzed.waveform.lastOrNull() ?: 0f
            val slopePositive = waveLast > lastBeatSignal
            if (prevBeatSlopePositive && !slopePositive && lastBeatSignal > 0.35f &&
                (timestampMs - lastBeatPulseMs) >= 340L
            ) {
                beatTick++
                lastBeatPulseMs = timestampMs
            }
            prevBeatSlopePositive = slopePositive
            lastBeatSignal = waveLast
            lastReading = analyzed.copy(beatPulseTick = beatTick)
        } else {
            // Quick progress + RGB telemetry update between DSP ticks
            val startMs = samples.first().timestampMs
            val progress = ((timestampMs - startMs).toFloat() / BiometricPpgLogic.TARGET_SCAN_DURATION_MS.toFloat())
                .coerceIn(0f, 1f)
            lastReading = lastReading.copy(
                fingerDetected = true,
                redMean = redMean,
                greenMean = greenMean,
                blueMean = blueMean,
                progress = progress,
                beatPulseTick = beatTick,
            )
        }
        return lastReading
    }
}

/**
 * Zero-allocation center-ROI pixel sampler for CameraX `ImageAnalysis` (`RGBA_8888` & `YUV_420_888`).
 */
object BiometricFrameExtractor {
    fun extractCenterRoiRgbMeans(image: ImageProxy): Triple<Float, Float, Float>? {
        val width = image.width
        val height = image.height
        if (width < 16 || height < 16) return null

        val planes = image.planes
        if (planes.isEmpty()) return null

        return when {
            planes.size == 1 -> {
                val plane = planes[0]
                extractFromRgba(
                    buffer = plane.buffer,
                    pixelStride = plane.pixelStride.coerceAtLeast(3),
                    rowStride = plane.rowStride,
                    width = width,
                    height = height,
                )
            }
            image.format == ImageFormat.YUV_420_888 && planes.size >= 3 -> {
                extractFromYuv420(
                    yPlane = planes[0],
                    uPlane = planes[1],
                    vPlane = planes[2],
                    width = width,
                    height = height,
                )
            }
            else -> null
        }
    }

    private fun extractFromRgba(
        buffer: ByteBuffer,
        pixelStride: Int,
        rowStride: Int,
        width: Int,
        height: Int,
    ): Triple<Float, Float, Float>? {
        val xStart = (width * 0.30f).toInt()
        val xEnd = (width * 0.70f).toInt()
        val yStart = (height * 0.30f).toInt()
        val yEnd = (height * 0.70f).toInt()
        val step = max(2, min(width, height) / 48)
        val capacity = buffer.capacity()

        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var count = 0

        var y = yStart
        while (y < yEnd) {
            val rowOffset = y * rowStride
            var x = xStart
            while (x < xEnd) {
                val idx = rowOffset + x * pixelStride
                if (idx + 2 < capacity) {
                    sumR += (buffer.get(idx).toInt() and 0xFF)
                    sumG += (buffer.get(idx + 1).toInt() and 0xFF)
                    sumB += (buffer.get(idx + 2).toInt() and 0xFF)
                    count++
                }
                x += step
            }
            y += step
        }
        if (count == 0) return null
        val inv = 1f / count.toFloat()
        return Triple(sumR * inv, sumG * inv, sumB * inv)
    }

    private fun extractFromYuv420(
        yPlane: ImageProxy.PlaneProxy,
        uPlane: ImageProxy.PlaneProxy,
        vPlane: ImageProxy.PlaneProxy,
        width: Int,
        height: Int,
    ): Triple<Float, Float, Float>? {
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        val yCap = yBuf.capacity()
        val uCap = uBuf.capacity()
        val vCap = vBuf.capacity()

        val xStart = (width * 0.30f).toInt()
        val xEnd = (width * 0.70f).toInt()
        val yStart = (height * 0.30f).toInt()
        val yEnd = (height * 0.70f).toInt()
        val step = max(2, min(width, height) / 48)

        var sumR = 0.0
        var sumG = 0.0
        var sumB = 0.0
        var count = 0

        var y = yStart
        while (y < yEnd) {
            val uvRow = y shr 1
            var x = xStart
            while (x < xEnd) {
                val uvCol = x shr 1
                val yIdx = y * yRowStride + x * yPixStride
                val uIdx = uvRow * uRowStride + uvCol * uPixStride
                val vIdx = uvRow * vRowStride + uvCol * vPixStride
                if (yIdx < yCap && uIdx < uCap && vIdx < vCap) {
                    val yVal = (yBuf.get(yIdx).toInt() and 0xFF).toDouble()
                    val cb = (uBuf.get(uIdx).toInt() and 0xFF) - 128.0
                    val cr = (vBuf.get(vIdx).toInt() and 0xFF) - 128.0
                    val r = (yVal + 1.402 * cr).coerceIn(0.0, 255.0)
                    val g = (yVal - 0.344136 * cb - 0.714136 * cr).coerceIn(0.0, 255.0)
                    val b = (yVal + 1.772 * cb).coerceIn(0.0, 255.0)
                    sumR += r
                    sumG += g
                    sumB += b
                    count++
                }
                x += step
            }
            y += step
        }
        if (count == 0) return null
        val inv = 1.0 / count.toDouble()
        return Triple((sumR * inv).toFloat(), (sumG * inv).toFloat(), (sumB * inv).toFloat())
    }
}
