package com.xilon.jarvis

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class OfflineListening(private val context: Context) : AutoCloseable {
    private var engine: SpeechRecognizer? = null

    /**
     * Remembers when on-device `ro-RO` recognition isn't installed on the phone so we immediately
     * fall back to the standard system `SpeechRecognizer` instead of looping on error 12/13/2.
     */
    @Volatile
    private var fallbackToSystemRecognizer = false

    fun listen(
        result: (String) -> Unit,
        error: (String) -> Unit,
        onPartial: ((String) -> Unit)? = null,
        onRms: ((Float) -> Unit)? = null,
        onReady: (() -> Unit)? = null,
        onSpeechEnd: (() -> Unit)? = null,
        preferOffline: Boolean = false,
        farFieldMode: Boolean = true,
        languageTag: String = "ro-RO",
    ) {
        startInternal(
            result = result,
            error = error,
            onPartial = onPartial,
            onRms = onRms,
            onReady = onReady,
            onSpeechEnd = onSpeechEnd,
            preferOffline = preferOffline && !fallbackToSystemRecognizer,
            farFieldMode = farFieldMode,
            languageTag = languageTag,
            allowFallbackRetry = preferOffline && !fallbackToSystemRecognizer,
        )
    }

    private fun startInternal(
        result: (String) -> Unit,
        error: (String) -> Unit,
        onPartial: ((String) -> Unit)?,
        onRms: ((Float) -> Unit)?,
        onReady: (() -> Unit)?,
        onSpeechEnd: (() -> Unit)?,
        preferOffline: Boolean,
        farFieldMode: Boolean,
        languageTag: String,
        allowFallbackRetry: Boolean,
    ) {
        close()
        val recognizer = createBestRecognizer(preferOffline)
        if (recognizer == null) {
            error("Serviciul de recunoaștere vocală Android nu este disponibil pe acest dispozitiv.")
            return
        }
        try {
            engine = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (engine === recognizer) onReady?.invoke()
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    if (engine === recognizer) {
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        onRms?.invoke(normalized)
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (engine === recognizer) {
                        onRms?.invoke(0f)
                        onSpeechEnd?.invoke()
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (engine !== recognizer) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    if (!partial.isNullOrBlank()) {
                        onPartial?.invoke(partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onError(code: Int) {
                    if (engine !== recognizer) return
                    close()
                    onRms?.invoke(0f)

                    // If on-device ro-RO pack is missing/unavailable, auto-fallback cleanly without pausing!
                    val isOfflinePackError = code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                        code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ||
                        code == SpeechRecognizer.ERROR_NETWORK ||
                        code == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                        code == SpeechRecognizer.ERROR_SERVER
                    if (allowFallbackRetry && isOfflinePackError) {
                        fallbackToSystemRecognizer = true
                        startInternal(
                            result = result,
                            error = error,
                            onPartial = onPartial,
                            onRms = onRms,
                            onReady = onReady,
                            onSpeechEnd = onSpeechEnd,
                            preferOffline = false,
                            farFieldMode = farFieldMode,
                            languageTag = languageTag,
                            allowFallbackRetry = false,
                        )
                        return
                    }

                    error(mapErrorCode(code))
                }

                override fun onResults(results: Bundle?) {
                    if (engine !== recognizer) return
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                    close()
                    onRms?.invoke(0f)
                    if (text.isNullOrBlank()) {
                        error(ERR_NO_MATCH)
                    } else {
                        result(text)
                    }
                }
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                    if (farFieldMode) 2400L else 1400L,
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                    if (farFieldMode) 1800L else 1100L,
                )
                if (preferOffline) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
            }
            recognizer.startListening(intent)
        } catch (e: Exception) {
            close()
            error(ERR_TRANSIENT_AUDIO)
        }
    }

    private fun createBestRecognizer(preferOffline: Boolean): SpeechRecognizer? {
        return try {
            if (preferOffline && Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else if (SpeechRecognizer.isRecognitionAvailable(context)) {
                SpeechRecognizer.createSpeechRecognizer(context)
            } else if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun mapErrorCode(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH -> ERR_NO_MATCH
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> ERR_SPEECH_TIMEOUT
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> ERR_RECOGNIZER_BUSY
        SpeechRecognizer.ERROR_AUDIO -> ERR_TRANSIENT_AUDIO
        SpeechRecognizer.ERROR_CLIENT -> ERR_TRANSIENT_CLIENT
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER -> ERR_TRANSIENT_NETWORK
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> ERR_PERMISSION_DENIED
        else -> ERR_TRANSIENT_CLIENT
    }

    override fun close() {
        val previous = engine
        engine = null
        runCatching { previous?.cancel() }
        runCatching { previous?.destroy() }
    }

    companion object {
        const val ERR_NO_MATCH = "NO_MATCH"
        const val ERR_SPEECH_TIMEOUT = "SPEECH_TIMEOUT"
        const val ERR_RECOGNIZER_BUSY = "RECOGNIZER_BUSY"
        const val ERR_TRANSIENT_AUDIO = "TRANSIENT_AUDIO"
        const val ERR_TRANSIENT_CLIENT = "TRANSIENT_CLIENT"
        const val ERR_TRANSIENT_NETWORK = "TRANSIENT_NETWORK"
        const val ERR_PERMISSION_DENIED = "PERMISSION_DENIED"

        fun isRecoverable(errorToken: String): Boolean = errorToken in setOf(
            ERR_NO_MATCH,
            ERR_SPEECH_TIMEOUT,
            ERR_RECOGNIZER_BUSY,
            ERR_TRANSIENT_AUDIO,
            ERR_TRANSIENT_CLIENT,
            ERR_TRANSIENT_NETWORK,
        )

        fun languageTagForCode(code: String): String = when (code.lowercase()) {
            "en" -> "en-US"
            "de" -> "de-DE"
            "fr" -> "fr-FR"
            "es" -> "es-ES"
            "it" -> "it-IT"
            "ro" -> "ro-RO"
            else -> if (code.contains('-')) code else "ro-RO"
        }
    }
}
