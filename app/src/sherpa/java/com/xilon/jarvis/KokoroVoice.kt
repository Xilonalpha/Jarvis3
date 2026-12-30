package com.xilon.jarvis

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.jarvis.assistant.voice.AudioOut
import com.jarvis.assistant.voice.Kokoro
import com.jarvis.assistant.voice.RomanianPiperVoice
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unified 100% offline ChatGPT-grade Neural Voice engine:
 * - Romanian replies -> Sherpa-ONNX Piper VITS (`ro_RO-mihai-medium`) with parallel sentence streaming
 * - English replies (or when EN Neural toggle is enabled) -> Kokoro-82M multi-speaker neural voice
 */
class KokoroVoice(private val context: Context) : NeuralVoice {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cadenceExec = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "xilon-kokoro-cadence").apply { isDaemon = true }
    }
    private val kokoroSpeaking = AtomicBoolean(false)
    private var kokoroCadenceTask: ScheduledFuture<*>? = null

    @Volatile private var streamUsingPiper = false
    @Volatile private var streamUsingKokoro = false
    @Volatile private var streamPersona = VoicePersona.SOL
    @Volatile private var streamOnSpeaking: ((Boolean) -> Unit)? = null
    @Volatile private var streamOnCadence: ((Float) -> Unit)? = null
    @Volatile private var streamOnDone: (() -> Unit)? = null
    private val kokoroStreamBuffer = StringBuilder()

    override fun installed(): Boolean = Kokoro.isInstalled(appContext) && !Kokoro.failed

    override fun romanianNeuralInstalled(): Boolean =
        RomanianPiperVoice.isInstalled(appContext) && !RomanianPiperVoice.failed

    override fun warmUp() {
        RomanianPiperVoice.resetFailure()
        Kokoro.resetFailure()
        if (RomanianPiperVoice.isInstalled(appContext)) RomanianPiperVoice.warmUp(appContext)
        if (Kokoro.isInstalled(appContext)) Kokoro.warmUp(appContext)
    }

    override fun speak(text: String) {
        speakNatural(text = text, persona = VoicePersona.SOL, preferEnglishKokoro = true)
    }

    override fun speakNatural(
        text: String,
        persona: VoicePersona,
        preferEnglishKokoro: Boolean,
        onSpeakingChanged: ((Boolean) -> Unit)?,
        onCadence: ((Float) -> Unit)?,
        onDone: (() -> Unit)?,
    ) {
        val clean = ConversationalSpeechFormatter.cleanForSpeech(text)
        if (clean.isBlank()) {
            mainHandler.post { onDone?.invoke() }
            return
        }
        val useKokoro = installed() && (preferEnglishKokoro || (!romanianNeuralInstalled() && looksEnglish(clean)))
        if (!useKokoro && romanianNeuralInstalled()) {
            RomanianPiperVoice.speak(
                context = appContext,
                text = clean,
                persona = persona,
                onSpeakingChanged = onSpeakingChanged,
                onCadence = onCadence,
                onDone = onDone,
            )
            return
        }
        check(installed()) { "Niciun motor vocal neural nu este instalat (Piper RO sau Kokoro EN)." }
        speakWithKokoro(clean, persona, onSpeakingChanged, onCadence, onDone)
    }

    override fun beginStream(
        persona: VoicePersona,
        preferEnglishKokoro: Boolean,
        onSpeakingChanged: ((Boolean) -> Unit)?,
        onCadence: ((Float) -> Unit)?,
        onDone: (() -> Unit)?,
    ) {
        stop()
        streamPersona = persona
        streamOnSpeaking = onSpeakingChanged
        streamOnCadence = onCadence
        streamOnDone = onDone
        kokoroStreamBuffer.setLength(0)

        if (preferEnglishKokoro && installed()) {
            streamUsingKokoro = true
            streamUsingPiper = false
        } else if (romanianNeuralInstalled()) {
            streamUsingPiper = true
            streamUsingKokoro = false
            RomanianPiperVoice.beginStream(
                context = appContext,
                persona = persona,
                onSpeakingChanged = onSpeakingChanged,
                onCadence = onCadence,
                onDone = onDone,
            )
        } else if (installed()) {
            streamUsingKokoro = true
            streamUsingPiper = false
        }
    }

    override fun enqueueStreamSentence(sentence: String) {
        if (sentence.isBlank()) return
        if (streamUsingPiper) {
            RomanianPiperVoice.enqueueStreamSentence(sentence)
        } else if (streamUsingKokoro) {
            if (kokoroStreamBuffer.isNotEmpty()) kokoroStreamBuffer.append(' ')
            kokoroStreamBuffer.append(sentence)
        }
    }

    override fun finishStream(trailingFragment: String) {
        if (streamUsingPiper) {
            streamUsingPiper = false
            RomanianPiperVoice.finishStream(trailingFragment)
        } else if (streamUsingKokoro) {
            streamUsingKokoro = false
            if (trailingFragment.isNotBlank()) {
                if (kokoroStreamBuffer.isNotEmpty()) kokoroStreamBuffer.append(' ')
                kokoroStreamBuffer.append(trailingFragment)
            }
            val full = kokoroStreamBuffer.toString().trim()
            kokoroStreamBuffer.setLength(0)
            if (full.isNotBlank()) {
                speakWithKokoro(full, streamPersona, streamOnSpeaking, streamOnCadence, streamOnDone)
            } else {
                mainHandler.post { streamOnDone?.invoke() }
            }
        }
    }

    override fun isSpeaking(): Boolean = RomanianPiperVoice.isSpeaking() || kokoroSpeaking.get()

    override fun stop() {
        streamUsingPiper = false
        streamUsingKokoro = false
        kokoroStreamBuffer.setLength(0)
        kokoroSpeaking.set(false)
        stopKokoroCadence()
        RomanianPiperVoice.stop()
        Kokoro.stop()
    }

    private fun speakWithKokoro(
        text: String,
        persona: VoicePersona,
        onSpeakingChanged: ((Boolean) -> Unit)?,
        onCadence: ((Float) -> Unit)?,
        onDone: (() -> Unit)?,
    ) {
        kokoroSpeaking.set(true)
        mainHandler.post { onSpeakingChanged?.invoke(true) }
        startKokoroCadence(onCadence)
        val speaker = mapKokoroSpeaker(persona)
        val speed = persona.speechRate.coerceIn(0.85f, 1.22f)
        Kokoro.speak(appContext, text.take(1200), speaker, speed) {
            kokoroSpeaking.set(false)
            stopKokoroCadence()
            mainHandler.post {
                onCadence?.invoke(0f)
                onSpeakingChanged?.invoke(false)
                onDone?.invoke()
            }
        }
    }

    private fun startKokoroCadence(onCadence: ((Float) -> Unit)?) {
        stopKokoroCadence()
        if (onCadence == null) return
        kokoroCadenceTask = cadenceExec.scheduleAtFixedRate({
            if (!kokoroSpeaking.get()) return@scheduleAtFixedRate
            val lvl = AudioOut.level()
            mainHandler.post { onCadence(lvl) }
        }, 0L, 45L, TimeUnit.MILLISECONDS)
    }

    private fun stopKokoroCadence() {
        kokoroCadenceTask?.cancel(false)
        kokoroCadenceTask = null
    }

    private fun mapKokoroSpeaker(persona: VoicePersona): Int = when (persona) {
        VoicePersona.SOL -> 0
        VoicePersona.NOVA -> 2
        VoicePersona.COVE -> 5
        VoicePersona.BREEZE -> 3
        VoicePersona.EMBER -> 4
    }

    private fun looksEnglish(text: String): Boolean {
        if (text.any { it in "ăâîșțĂÂÎȘȚ" }) return false
        val lower = text.lowercase()
        val enHits = listOf(" the ", " is ", " are ", " you ", " and ", " with ", " your ").count { lower.contains(it) }
        val roHits = listOf(" este ", " sunt ", " pentru ", " care ", " acum ", " și ", " cu ").count { lower.contains(it) }
        return enHits > roHits
    }
}
