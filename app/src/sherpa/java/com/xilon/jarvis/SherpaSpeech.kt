package com.xilon.jarvis

import android.content.Context
import com.jarvis.ai.stt.SpeechToTextEngine

class SherpaSpeech(context: Context) : NeuralSpeech {
    private val engine = SpeechToTextEngine(context)
    override fun isInstalled(): Boolean = engine.isInstalled()
    override fun engineLabel(): String = engine.activeEngineLabel()
    override suspend fun listen(): String = engine.listenForCommand(null)
    override suspend fun listen(onRms: ((Float) -> Unit)?): String = engine.listenForCommand(onRms)
    override suspend fun transcribePcm16k(samples: FloatArray): String = engine.transcribePcm16k(samples)
    override fun stop() = engine.stopCapture()
    override fun close() = engine.close()
}
