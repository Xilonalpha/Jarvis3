package com.xilon.jarvis

import android.content.Context

interface NeuralVoice {
    fun installed(): Boolean
    fun romanianNeuralInstalled(): Boolean = false
    fun anyNeuralInstalled(): Boolean = romanianNeuralInstalled() || installed()
    fun activeSummary(): String = when {
        romanianNeuralInstalled() && installed() -> "Neural RO (Piper VITS) + EN (Kokoro-82M)"
        romanianNeuralInstalled() -> "Neural RO (Piper VITS Offline)"
        installed() -> "Neural EN (Kokoro-82M Offline)"
        else -> "Android HD TTS"
    }
    fun warmUp() {}
    fun speak(text: String)
    fun speakNatural(
        text: String,
        persona: VoicePersona = VoicePersona.SOL,
        preferEnglishKokoro: Boolean = false,
        onSpeakingChanged: ((Boolean) -> Unit)? = null,
        onCadence: ((Float) -> Unit)? = null,
        onDone: (() -> Unit)? = null,
    ) {
        speak(text)
        onDone?.invoke()
    }
    fun beginStream(
        persona: VoicePersona = VoicePersona.SOL,
        preferEnglishKokoro: Boolean = false,
        onSpeakingChanged: ((Boolean) -> Unit)? = null,
        onCadence: ((Float) -> Unit)? = null,
        onDone: (() -> Unit)? = null,
    ) {}
    fun enqueueStreamSentence(sentence: String) {}
    fun finishStream(trailingFragment: String = "") {}
    fun isSpeaking(): Boolean = false
    fun stop()
}

object NeuralVoiceFactory {
    fun create(context: Context): NeuralVoice? = try {
        Class.forName("com.xilon.jarvis.KokoroVoice")
            .getConstructor(Context::class.java)
            .newInstance(context) as NeuralVoice
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }
}
