package com.xilon.jarvis

import android.content.Context

interface NeuralSpeech : java.io.Closeable {
    fun isInstalled(): Boolean = false
    fun engineLabel(): String = "Sherpa-ONNX STT"
    suspend fun listen(): String
    suspend fun listen(onRms: ((Float) -> Unit)?): String = listen()
    suspend fun transcribePcm16k(samples: FloatArray): String = ""
    fun stop()
}

object NeuralSpeechFactory {
    fun create(context: Context): NeuralSpeech? {
        return try {
            Class.forName("com.xilon.jarvis.SherpaSpeech")
                .getConstructor(Context::class.java)
                .newInstance(context) as NeuralSpeech
        } catch (_: ClassNotFoundException) {
            null
        } catch (_: LinkageError) {
            null
        }
    }
}
