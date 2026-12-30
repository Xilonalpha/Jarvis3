package com.xilon.jarvis

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.jarvis.ai.wake.WakeWordEngine
import kotlinx.coroutines.runBlocking
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Two-Stage Ultra-Low-Power Far-Field Wake Word Controller ("Software DSP Architecture").
 *
 * **Stage 1 — Acoustic DSP VAD Gate (`AcousticVadGate`):**
 * Runs ultra-cheap RMS + speech-band Zero-Crossing Rate on 80ms PCM frames while maintaining a
 * 640ms circular pre-roll ring buffer. While the room is quiet, Stage 2 stays **completely asleep
 * (0% neural / SpeechRecognizer CPU load)**, cutting battery draw dramatically!
 *
 * **Stage 2 — Wake Recognition (Priority Chain):**
 * 1. **Sherpa-ONNX KeywordSpotter** (flushes 640ms pre-roll + live AGC-boosted frames).
 * 2. **openWakeWord ONNX** (same pre-roll + AGC boost).
 * 3. **Zero-Setup Acoustic-Gated Ambient Speech Wake** (Stage 1 `AudioRecord` waits silently in low
 *    power; ONLY when human voice energy is heard does it trigger a short `SpeechRecognizer` burst
 *    for `"Jarvis"` / `"Hey Jarvis"` + any inline one-shot command!).
 */
class WakeController(
    private val context: Context,
    private val keywords: List<String> = SherpaKwsKeywords.parsePhrases(SherpaKwsKeywords.DEFAULT_PHRASES),
    private val assistantName: String = LlmPreferences.DEFAULT_ASSISTANT_NAME,
    private val threshold: Float = SherpaKwsKeywords.DEFAULT_THRESHOLD,
    private val scoreBoost: Float = SherpaKwsKeywords.DEFAULT_SCORE_BOOST,
    private val farFieldBoost: Boolean = true,
    private val ecoVadMode: Boolean = !isDeviceCharging(context),
    private val onDetected: (keyword: String, engineName: String, inlineCommand: String?) -> Unit,
    private val onStatus: (String) -> Unit,
    private val onAudioLevel: (Float) -> Unit = {},
) {
    @Volatile
    private var stopped = false

    @Volatile
    var activeEngineLabel: String = "Sherpa-ONNX KWS"
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var speechFallback: SpeechRecognizer? = null
    @Volatile
    private var activeLatch: CountDownLatch? = null
    @Volatile
    private var activeRecorder: AudioRecord? = null
    @Volatile
    private var onDeviceSpeechUnavailable = false

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "xilon-wake-dsp").apply { priority = Thread.NORM_PRIORITY }
    }

    private sealed interface SpeechBurstOutcome {
        data class Matched(val keyword: String, val inlineCommand: String?) : SpeechBurstOutcome
        data object NoMatch : SpeechBurstOutcome
        data class Error(val code: Int) : SpeechBurstOutcome
        data object Unavailable : SpeechBurstOutcome
        data object PermissionDenied : SpeechBurstOutcome
    }

    fun start() {
        worker.execute {
            var recorder: AudioRecord? = null
            var hwAgc: AutomaticGainControl? = null
            var hwNs: NoiseSuppressor? = null
            var sherpaEngine: NeuralWakeWord? = null
            var fallbackEngine: WakeWordEngine? = null
            var whisperWakeEngine: NeuralSpeech? = null
            var detectedKeyword: String? = null
            var detectedInlineCommand: String? = null
            var lastRmsEmitAt = 0L
            var reportedFatalStatus = false

            // Calibrate ambient noise floor for 400ms (5 frames) so switch tap & mic startup transient never false-trigger
            val effectiveEcoVad = if (farFieldBoost) false else ecoVadMode
            val vadGate = AcousticVadGate(ecoMode = effectiveEcoVad, calibrationFrames = 5)
            WakePowerStats.activePowerProfile = if (farFieldBoost) {
                "Far-Field DSP (160ms + 640ms pre-roll)"
            } else if (ecoVadMode) {
                "Eco DSP VAD (Baterie)"
            } else {
                "Turbo DSP VAD (La priză)"
            }

            try {
                // 1. Prefer Sherpa-ONNX KeywordSpotter when installed (instant <160ms for ANY custom assistant name!)
                val effectiveThreshold = threshold.coerceIn(0.15f, 0.90f)
                val effectiveBoost = scoreBoost.coerceIn(1.0f, 2.5f)
                val candidateSherpa = NeuralWakeWordFactory.create(context)
                val sherpaReady = if (candidateSherpa != null && candidateSherpa.isInstalled()) {
                    if (candidateSherpa.initialize(keywords, effectiveThreshold, effectiveBoost)) {
                        sherpaEngine = candidateSherpa
                        activeEngineLabel = if (farFieldBoost) {
                            "${candidateSherpa.engineName} (Far-Field)"
                        } else if (ecoVadMode) {
                            "${candidateSherpa.engineName} + Eco DSP"
                        } else {
                            "${candidateSherpa.engineName} (Turbo)"
                        }
                        true
                    } else {
                        candidateSherpa.close()
                        false
                    }
                } else {
                    candidateSherpa?.close()
                    false
                }

                // 2. Fallback to openWakeWord ONNX ONLY when assistantName is Jarvis (openWakeWord model is hardcoded to Jarvis)
                val isJarvisIdentity = assistantName.equals("Jarvis", ignoreCase = true) ||
                    keywords.any { it.contains("jarvis", ignoreCase = true) }
                if (!sherpaReady && isJarvisIdentity) {
                    val ow = WakeWordEngine(context)
                    if (runBlocking { ow.initialize() }) {
                        fallbackEngine = ow
                        activeEngineLabel = if (farFieldBoost) "openWakeWord (Far-Field)" else "openWakeWord + Eco DSP"
                    } else {
                        ow.close()
                    }
                }

                // 3. Zero-Clip Pre-Roll Offline Whisper Wake OR Acoustic-Gated Ambient Speech Wake
                if (!sherpaReady && fallbackEngine == null) {
                    val candidateWhisper = NeuralSpeechFactory.create(context)
                    var whisperFailed = false
                    if (candidateWhisper != null && candidateWhisper.isInstalled()) {
                        whisperWakeEngine = candidateWhisper
                        activeEngineLabel = "Whisper Far-Field Pre-Roll (Offline)"
                        val phraseSummary = keywords.joinToString(" / ").ifBlank { "Hey $assistantName / $assistantName" }
                        onStatus("Wake Word activ [$activeEngineLabel] • Strigă: $phraseSummary")
                        val hit = runWhisperPreRollWakeLoop(
                            whisper = candidateWhisper,
                            vadGate = vadGate,
                            onWhisperBroken = { whisperFailed = true },
                            onFatalStatus = { fatalMsg ->
                                reportedFatalStatus = true
                                onStatus(fatalMsg)
                            },
                        )
                        if (hit != null) {
                            detectedKeyword = hit.first
                            detectedInlineCommand = hit.second
                            return@execute
                        }
                        if (!whisperFailed || stopped || reportedFatalStatus) {
                            return@execute
                        }
                        // Whisper failed to initialize/decode -> close it and fall back cleanly to Ambient Speech Wake
                        runCatching { candidateWhisper.close() }
                        whisperWakeEngine = null
                    } else {
                        runCatching { candidateWhisper?.close() }
                    }

                    if (!isAnySystemSpeechAvailable()) {
                        reportedFatalStatus = true
                        onStatus("WakeWord: Recunoașterea vocală de sistem lipsește. Apasă «Instalează KWS (18 MB)» pentru Wake Word 100% offline.")
                        return@execute
                    }

                    activeEngineLabel = if (farFieldBoost) "Far-Field Ambient Wake" else "Eco DSP + Ambient Wake"
                    val phraseSummary = keywords.joinToString(" / ").ifBlank { "Hey $assistantName / $assistantName" }
                    onStatus("Wake Word activ [$activeEngineLabel] • Strigă: $phraseSummary")
                    val hit = runAcousticGatedSpeechLoop(vadGate) { fatalMsg ->
                        reportedFatalStatus = true
                        onStatus(fatalMsg)
                    }
                    if (hit != null) {
                        detectedKeyword = hit.first
                        detectedInlineCommand = hit.second
                    }
                    return@execute
                }

                // Neural Path (Sherpa-ONNX or openWakeWord) gated by Stage 1 AcousticVadGate
                if (!stopped) {
                    WAKE_AUDIO_LOCK.lock()
                    try {
                        if (stopped) return@execute
                        // Keep hardware AGC OFF so Stage 1 VAD evaluates true raw room SNR; software AGC boosts after VAD!
                        val recBundle = openFarFieldRecorder(attachHardwareAgc = false)
                        recorder = recBundle.recorder
                        activeRecorder = recBundle.recorder
                        hwAgc = recBundle.agc
                        hwNs = recBundle.ns
                        recorder.startRecording()

                        val phraseSummary = keywords.joinToString(" / ").ifBlank { "Hey $assistantName" }
                        onStatus("Wake Word activ [$activeEngineLabel] • Strigă de oriunde: $phraseSummary")

                        val frame = ShortArray(FRAME_SAMPLES)
                        while (!stopped) {
                            if (!readFullFrame(recorder, frame)) break

                            val now = SystemClock.elapsedRealtime()
                            if (now - lastRmsEmitAt >= 200L) {
                                lastRmsEmitAt = now
                                onAudioLevel(computeNormalizedRms(frame))
                            }

                            // Stage 1 Eco DSP Gate MUST evaluate RAW PCM before software AGC boost!
                            when (val decision = vadGate.evaluate(frame)) {
                                AcousticVadGate.Decision.Sleep -> continue
                                is AcousticVadGate.Decision.WakeWithPreRoll -> {
                                    // Flush 640ms pre-roll frames first so onset syllables from across the room are 100% intact
                                    for (pre in decision.preRoll) {
                                        val boostedPre = if (farFieldBoost) pre.copyOf().also { applyFarFieldAgc(it, maxGain = 4.5) } else pre
                                        val preHit = feedNeuralFrame(sherpaEngine, fallbackEngine, boostedPre)
                                        if (preHit != null) {
                                            detectedKeyword = preHit
                                            break
                                        }
                                    }
                                    if (detectedKeyword != null) break
                                    val boostedCur = if (farFieldBoost) frame.copyOf().also { applyFarFieldAgc(it, maxGain = 4.5) } else frame
                                    val curHit = feedNeuralFrame(sherpaEngine, fallbackEngine, boostedCur)
                                    if (curHit != null) {
                                        detectedKeyword = curHit
                                        break
                                    }
                                }
                                AcousticVadGate.Decision.Active -> {
                                    val boostedCur = if (farFieldBoost) frame.copyOf().also { applyFarFieldAgc(it, maxGain = 4.5) } else frame
                                    val curHit = feedNeuralFrame(sherpaEngine, fallbackEngine, boostedCur)
                                    if (curHit != null) {
                                        detectedKeyword = curHit
                                        break
                                    }
                                }
                            }
                        }
                    } finally {
                        activeRecorder = null
                        runCatching { hwAgc?.release() }
                        runCatching { hwNs?.release() }
                        runCatching { recorder?.stop() }
                        runCatching { recorder?.release() }
                        hwAgc = null
                        hwNs = null
                        recorder = null
                        WAKE_AUDIO_LOCK.unlock()
                    }
                }
            } catch (t: Throwable) {
                reportedFatalStatus = true
                if (!stopped) onStatus("WakeWord: ${t.message ?: t.javaClass.simpleName}")
            } finally {
                activeLatch?.countDown()
                activeLatch = null
                onAudioLevel(0f)
                runCatching { hwAgc?.release() }
                runCatching { hwNs?.release() }
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                runCatching { sherpaEngine?.close() }
                runCatching { fallbackEngine?.close() }
                runCatching { whisperWakeEngine?.close() }
                mainHandler.post { destroySpeechFallback() }

                val hit = detectedKeyword
                if (!stopped) {
                    if (hit != null) {
                        playWakeChime()
                        onDetected(hit, activeEngineLabel, detectedInlineCommand)
                    } else if (!reportedFatalStatus) {
                        onStatus("Ascultare oprită.")
                    }
                }
                worker.shutdown()
            }
        }
    }

    /**
     * Zero-Clip Far-Field Pre-Roll Offline Whisper Wake Loop:
     * Keeps a single low-power `AudioRecord` open. The exact millisecond a shout arrives from across
     * the room, it collects the 640ms pre-roll + speech utterance directly from the SAME PCM stream
     * (never tearing down AudioRecord and NEVER missing the first word!), applies 6x far-field AGC,
     * and runs offline Whisper transcription to match ANY custom assistant name + inline command!
     */
    private fun runWhisperPreRollWakeLoop(
        whisper: NeuralSpeech,
        vadGate: AcousticVadGate,
        onWhisperBroken: () -> Unit,
        onFatalStatus: (String) -> Unit,
    ): Pair<String, String?>? {
        var recBundle: RecorderBundle? = null
        val frame = ShortArray(FRAME_SAMPLES)
        var lastRmsEmitAt = 0L
        var consecutiveWhisperErrors = 0
        WAKE_AUDIO_LOCK.lock()
        try {
            if (stopped) return null
            // Keep hardware AGC OFF so Stage 1 VAD measures true raw ambient floor (software AGC runs after capture!)
            recBundle = openFarFieldRecorder(attachHardwareAgc = false)
            activeRecorder = recBundle.recorder
            recBundle.recorder.startRecording()
            vadGate.reset()

            while (!stopped) {
                if (!readFullFrame(recBundle.recorder, frame)) break
                val now = SystemClock.elapsedRealtime()
                if (now - lastRmsEmitAt >= 200L) {
                    lastRmsEmitAt = now
                    onAudioLevel(computeNormalizedRms(frame))
                }

                val decision = vadGate.evaluate(frame)
                if (decision is AcousticVadGate.Decision.WakeWithPreRoll) {
                    val captured = ArrayList<ShortArray>(40)
                    for (pre in decision.preRoll) {
                        captured.add(pre)
                    }
                    captured.add(frame.copyOf())

                    // Record until ~480ms (6 frames) of silence or max ~2.8s (35 frames)
                    var silentTail = 0
                    var speechFrames = 1
                    while (!stopped && captured.size < 35) {
                        val nextFrame = ShortArray(FRAME_SAMPLES)
                        if (!readFullFrame(recBundle.recorder, nextFrame)) break
                        captured.add(nextFrame)
                        if (AcousticVadGate.isHumanSpeechFrame(nextFrame, ecoMode = false)) {
                            speechFrames++
                            silentTail = 0
                        } else {
                            silentTail++
                            if (silentTail >= 6 && captured.size >= 12) break
                        }
                    }
                    if (stopped) break

                    if (speechFrames >= 2) {
                        // Apply far-field AGC to the whole captured utterance and transcribe locally
                        val totalSamples = captured.sumOf { it.size }
                        val mergedPcm = ShortArray(totalSamples)
                        var offset = 0
                        for (chunk in captured) {
                            System.arraycopy(chunk, 0, mergedPcm, offset, chunk.size)
                            offset += chunk.size
                        }
                        if (farFieldBoost) applyFarFieldAgc(mergedPcm, maxGain = 4.5)
                        val floats = FloatArray(mergedPcm.size) { i -> mergedPcm[i] / 32768f }
                        val decodeResult = runCatching {
                            runBlocking { whisper.transcribePcm16k(floats) }
                        }
                        if (decodeResult.isFailure) {
                            consecutiveWhisperErrors++
                            if (consecutiveWhisperErrors >= 2) {
                                onWhisperBroken()
                                return null
                            }
                        } else {
                            consecutiveWhisperErrors = 0
                            val transcript = decodeResult.getOrNull().orEmpty().trim()
                            if (transcript.isNotEmpty()) {
                                val hit = matchWakePhrase(transcript, keywords, assistantName)
                                if (hit != null) {
                                    return hit
                                }
                            }
                        }
                        // Brief pause before re-arming VAD so noisy rooms never peg CPU at 100%
                        sleepInterruptible(300L)
                    }
                    vadGate.reset()
                }
            }
        } catch (t: Throwable) {
            if (!stopped) {
                onFatalStatus("WakeWord: ${t.message ?: "Microfon indisponibil."}")
            }
        } finally {
            activeRecorder = null
            runCatching { recBundle?.agc?.release() }
            runCatching { recBundle?.ns?.release() }
            runCatching { recBundle?.recorder?.stop() }
            runCatching { recBundle?.recorder?.release() }
            WAKE_AUDIO_LOCK.unlock()
        }
        return null
    }

    /**
     * Two-Stage Acoustic-Gated Speech Wake Loop (used when neither Sherpa KWS nor Whisper is installed yet):
     * - Stage 1 listens with ultra-lightweight `AudioRecord` + `AcousticVadGate` on RAW PCM
     *   (zero SpeechRecognizer CPU and zero system beeps while the room is quiet!).
     * - Only when genuine human speech energy rises above the calibrated noise floor does it release
     *   `AudioRecord` cleanly and launch a focused `SpeechRecognizer` burst.
     */
    private fun runAcousticGatedSpeechLoop(
        vadGate: AcousticVadGate,
        onFatalStatus: (String) -> Unit,
    ): Pair<String, String?>? {
        val frame = ShortArray(FRAME_SAMPLES)
        var lastRmsEmitAt = 0L
        var consecutiveAudioFailures = 0

        while (!stopped) {
            // Stage 1: Wait silently in ultra-low-power AudioRecord VAD until human voice arrives
            var voiceTriggered = false
            var recBundle: RecorderBundle? = null
            var audioReadFailed = false
            WAKE_AUDIO_LOCK.lock()
            try {
                if (stopped) break
                // Keep hardware AGC off during Stage 1 ambient VAD so room silence isn't amplified into false triggers
                recBundle = openFarFieldRecorder(attachHardwareAgc = false)
                activeRecorder = recBundle.recorder
                recBundle.recorder.startRecording()
                vadGate.reset()
                consecutiveAudioFailures = 0
                while (!stopped) {
                    if (!readFullFrame(recBundle.recorder, frame)) break
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastRmsEmitAt >= 200L) {
                        lastRmsEmitAt = now
                        onAudioLevel(computeNormalizedRms(frame))
                    }
                    val decision = vadGate.evaluate(frame)
                    if (decision !is AcousticVadGate.Decision.Sleep) {
                        voiceTriggered = true
                        break
                    }
                }
            } catch (_: Throwable) {
                if (!stopped) audioReadFailed = true
            } finally {
                activeRecorder = null
                runCatching { recBundle?.agc?.release() }
                runCatching { recBundle?.ns?.release() }
                runCatching { recBundle?.recorder?.stop() }
                runCatching { recBundle?.recorder?.release() }
                WAKE_AUDIO_LOCK.unlock()
            }

            if (stopped) break
            if (audioReadFailed) {
                consecutiveAudioFailures++
                if (consecutiveAudioFailures >= 3) {
                    onFatalStatus("WakeWord: Microfonul este ocupat de altă aplicație sau indisponibil.")
                    return null
                }
                sleepInterruptible(800L)
                continue
            }
            if (!voiceTriggered) {
                sleepInterruptible(400L)
                continue
            }

            // Allow Android AudioFlinger HAL ~80ms to finish releasing AudioRecord before SpeechRecognizer grabs mic
            sleepInterruptible(80L)
            if (stopped) break

            // Stage 2: Run one focused SpeechRecognizer burst on the detected utterance
            when (val outcome = runSingleSpeechBurst(preferOffline = !onDeviceSpeechUnavailable)) {
                is SpeechBurstOutcome.Matched -> return outcome.keyword to outcome.inlineCommand
                SpeechBurstOutcome.PermissionDenied -> {
                    onFatalStatus("WakeWord: Permisiunea microfonului este necesară.")
                    return null
                }
                SpeechBurstOutcome.Unavailable -> {
                    onFatalStatus("WakeWord: Recunoașterea vocală de sistem lipsește. Apasă «Instalează KWS (18 MB)» din Modele & Voce.")
                    return null
                }
                SpeechBurstOutcome.NoMatch -> sleepInterruptible(600L)
                is SpeechBurstOutcome.Error -> sleepInterruptible(1_400L)
            }
        }
        return null
    }

    private fun isAnySystemSpeechAvailable(): Boolean = runCatching {
        SpeechRecognizer.isRecognitionAvailable(context) ||
            (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
    }.getOrDefault(false)

    private fun runSingleSpeechBurst(preferOffline: Boolean): SpeechBurstOutcome {
        val latch = CountDownLatch(1)
        activeLatch = latch
        var outcome: SpeechBurstOutcome = SpeechBurstOutcome.NoMatch
        var pendingPartialMatch: Pair<String, String?>? = null
        var retryWithSystem = false

        mainHandler.post {
            if (stopped) {
                latch.countDown()
                return@post
            }
            destroySpeechFallback()
            val recognizer = try {
                when {
                    preferOffline && Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context) ->
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    SpeechRecognizer.isRecognitionAvailable(context) ->
                        SpeechRecognizer.createSpeechRecognizer(context)
                    Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context) ->
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    else -> null
                }
            } catch (_: Throwable) {
                null
            }

            if (recognizer == null) {
                outcome = SpeechBurstOutcome.Unavailable
                latch.countDown()
                return@post
            }

            speechFallback = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { onAudioLevel(0f) }

                override fun onRmsChanged(rmsdB: Float) {
                    if (!stopped) onAudioLevel(((rmsdB + 2f) / 10f).coerceIn(0f, 1f))
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val texts = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    for (candidate in texts) {
                        val m = matchWakePhrase(candidate, keywords, assistantName)
                        if (m != null) {
                            pendingPartialMatch = m
                            if (m.second != null) {
                                outcome = SpeechBurstOutcome.Matched(m.first, m.second)
                            }
                            break
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    for (candidate in texts) {
                        val m = matchWakePhrase(candidate, keywords, assistantName)
                        if (m != null) {
                            outcome = SpeechBurstOutcome.Matched(m.first, m.second)
                            break
                        }
                    }
                    if (outcome !is SpeechBurstOutcome.Matched && pendingPartialMatch != null) {
                        val pm = pendingPartialMatch!!
                        outcome = SpeechBurstOutcome.Matched(pm.first, pm.second)
                    }
                    destroySpeechFallback()
                    latch.countDown()
                }

                override fun onError(error: Int) {
                    val pm = pendingPartialMatch
                    if (pm != null && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        outcome = SpeechBurstOutcome.Matched(pm.first, pm.second)
                        destroySpeechFallback()
                        latch.countDown()
                        return
                    }
                    when {
                        error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            outcome = SpeechBurstOutcome.PermissionDenied
                        }
                        preferOffline && (
                            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                                error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                                error == SpeechRecognizer.ERROR_NETWORK ||
                                error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                                error == SpeechRecognizer.ERROR_SERVER
                            ) -> {
                            onDeviceSpeechUnavailable = true
                            retryWithSystem = true
                            outcome = SpeechBurstOutcome.Error(error)
                        }
                        error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            outcome = SpeechBurstOutcome.NoMatch
                        }
                        else -> {
                            outcome = SpeechBurstOutcome.Error(error)
                        }
                    }
                    destroySpeechFallback()
                    latch.countDown()
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ro-RO")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ro-RO")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1400L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
                if (preferOffline) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }
            runCatching {
                recognizer.startListening(intent)
            }.onFailure {
                outcome = SpeechBurstOutcome.Error(SpeechRecognizer.ERROR_CLIENT)
                destroySpeechFallback()
                latch.countDown()
            }
        }

        // Wait at most 5 seconds per speech burst (unblocked immediately on stop())
        runCatching { latch.await(5L, TimeUnit.SECONDS) }
        if (activeLatch === latch) activeLatch = null
        mainHandler.post { destroySpeechFallback() }

        if (outcome !is SpeechBurstOutcome.Matched && pendingPartialMatch != null) {
            val pm = pendingPartialMatch!!
            return SpeechBurstOutcome.Matched(pm.first, pm.second)
        }
        if (outcome !is SpeechBurstOutcome.Matched && retryWithSystem && !stopped) {
            return runSingleSpeechBurst(preferOffline = false)
        }
        return outcome
    }

    private fun sleepInterruptible(totalMs: Long) {
        var remaining = totalMs
        while (remaining > 0L && !stopped) {
            val step = minOf(remaining, 100L)
            runCatching { Thread.sleep(step) }
            remaining -= step
        }
    }

    private fun feedNeuralFrame(
        sherpaEngine: NeuralWakeWord?,
        fallbackEngine: WakeWordEngine?,
        pcm: ShortArray,
    ): String? {
        if (sherpaEngine != null) {
            val spotted = sherpaEngine.acceptSamples(pcm, pcm.size)
            if (!spotted.isNullOrBlank()) return spotted
        } else if (fallbackEngine != null) {
            if (runBlocking { fallbackEngine.detect(pcm) }) return "Hey $assistantName"
        }
        return null
    }

    private data class RecorderBundle(
        val recorder: AudioRecord,
        val agc: AutomaticGainControl?,
        val ns: NoiseSuppressor?,
    )

    private fun openFarFieldRecorder(attachHardwareAgc: Boolean): RecorderBundle {
        val minBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minBytes > 0) { "Format audio 16 kHz indisponibil." }
        val bufferBytes = maxOf(minBytes * 2, FRAME_SAMPLES * 4)
        val sources = if (farFieldBoost) {
            listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        } else {
            listOf(MediaRecorder.AudioSource.MIC)
        }
        var rec: AudioRecord? = null
        for (source in sources) {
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
        val initialized = rec ?: error("Microfon indisponibil.")
        var agc: AutomaticGainControl? = null
        var ns: NoiseSuppressor? = null
        if (attachHardwareAgc) {
            runCatching {
                if (AutomaticGainControl.isAvailable()) {
                    agc = AutomaticGainControl.create(initialized.audioSessionId)?.apply { enabled = true }
                }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(initialized.audioSessionId)?.apply { enabled = true }
            }
        }
        return RecorderBundle(initialized, agc, ns)
    }

    private fun readFullFrame(rec: AudioRecord, frame: ShortArray): Boolean {
        var offset = 0
        while (offset < frame.size && !stopped) {
            val n = rec.read(frame, offset, frame.size - offset)
            if (n < 0) {
                if (stopped) return false
                error("Citire audio eșuată ($n).")
            }
            if (n == 0) continue
            offset += n
        }
        return !stopped
    }

    private fun destroySpeechFallback() {
        val prev = speechFallback
        speechFallback = null
        runCatching { prev?.cancel() }
        runCatching { prev?.destroy() }
    }

    fun stop() {
        stopped = true
        runCatching { activeRecorder?.stop() }
        activeLatch?.countDown()
        mainHandler.removeCallbacksAndMessages(null)
        mainHandler.post { destroySpeechFallback() }
    }

    private fun applyFarFieldAgc(frame: ShortArray, maxGain: Double = 6.0) {
        if (frame.isEmpty()) return
        var sumSq = 0.0
        for (sample in frame) {
            val f = sample / 32768.0
            sumSq += f * f
        }
        val rms = sqrt(sumSq / frame.size)
        if (rms < 0.002) return
        val targetRms = 0.16
        val gain = (targetRms / rms).coerceIn(1.0, maxGain)
        if (gain <= 1.05) return
        for (i in frame.indices) {
            val boosted = (frame[i] / 32768.0) * gain
            val softClipped = tanh(boosted)
            frame[i] = (softClipped * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    private fun computeNormalizedRms(frame: ShortArray): Float {
        if (frame.isEmpty()) return 0f
        var sumSq = 0.0
        for (sample in frame) {
            val f = sample / 32768.0
            sumSq += f * f
        }
        val rms = sqrt(sumSq / frame.size).toFloat()
        return (rms * 5.5f).coerceIn(0f, 1f)
    }

    private fun playWakeChime() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 92)
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 150)
            Thread.sleep(170)
            tone.release()
        }
    }

    companion object {
        private val WAKE_AUDIO_LOCK = ReentrantLock()
        private const val SAMPLE_RATE = 16_000
        private const val FRAME_SAMPLES = 1_280 // 80 ms at 16 kHz

        private val JARVIS_PHONETIC_ALIASES = listOf(
            "hey jarvis", "hei jarvis", "jarvis", "giarvis", "jervis", "jarvi",
        )
        private val XILON_ALIASES = listOf(
            "hey xilon", "hei xilon", "xilon", "zilon",
        )

        fun isDeviceCharging(context: Context): Boolean = runCatching {
            val bm = context.getSystemService(BatteryManager::class.java)
            bm?.isCharging == true
        }.getOrDefault(false)

        fun matchWakePhrase(
            transcript: String,
            keywords: List<String>,
            assistantName: String = LlmPreferences.DEFAULT_ASSISTANT_NAME,
        ): Pair<String, String?>? {
            val trimmed = transcript.trim()
            if (trimmed.isEmpty()) return null
            val normTranscript = LocalSovereignBrain.normalizeDiacritics(trimmed.lowercase(Locale.ROOT))

            val cleanName = LlmPreferences.sanitizeAssistantName(assistantName)
            val normName = LocalSovereignBrain.normalizeDiacritics(cleanName.lowercase(Locale.ROOT))
            val dynamicAliases = mutableListOf(
                "hey $normName",
                "hei $normName",
                "salut $normName",
                "alo $normName",
                normName,
            )
            val usesJarvis = normName == "jarvis" || keywords.any {
                LocalSovereignBrain.normalizeDiacritics(it.lowercase(Locale.ROOT)).contains("jarvis")
            }
            if (usesJarvis) {
                dynamicAliases.addAll(JARVIS_PHONETIC_ALIASES)
            }
            if (normName == "xilon" || keywords.any { it.contains("xilon", ignoreCase = true) }) {
                dynamicAliases.addAll(XILON_ALIASES)
            }

            val candidates = (keywords + dynamicAliases)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { LocalSovereignBrain.normalizeDiacritics(it.lowercase(Locale.ROOT)) }
                .sortedByDescending { it.length }

            for (kw in candidates) {
                val normKw = LocalSovereignBrain.normalizeDiacritics(kw.lowercase(Locale.ROOT))
                val regex = Regex("\\b${Regex.escape(normKw)}\\b")
                val m = regex.find(normTranscript)
                if (m != null) {
                    val afterIdx = (m.range.last + 1).coerceAtMost(trimmed.length)
                    val trailing = trimmed.substring(afterIdx)
                        .trimStart(',', '.', ':', ';', '!', '?', '-', ' ')
                        .trim()
                    val inlineCmd = if (trailing.length >= 2) trailing else null
                    val displayKw = when {
                        normKw in setOf("giarvis", "jervis", "jarvi") -> "Jarvis"
                        normKw == normName -> cleanName
                        else -> kw
                    }
                    return displayKw to inlineCmd
                }
            }
            return null
        }
    }
}
